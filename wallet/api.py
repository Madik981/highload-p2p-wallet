import os
from contextlib import asynccontextmanager
from typing import Annotated
from uuid import UUID

import psycopg
from fastapi import FastAPI, Header, HTTPException, Query, Response
from fastapi.responses import JSONResponse
from psycopg.rows import dict_row
from psycopg_pool import ConnectionPool, PoolTimeout
from pydantic import BaseModel, ConfigDict, Field

from .transfer_pb2 import TransferPosted


def pool(variable):
    return ConnectionPool(os.environ[variable], min_size=1, max_size=16,
                          open=False, timeout=4, kwargs={"row_factory": dict_row,
                          "connect_timeout": 3, "options": "-c statement_timeout=6000"})


primary = pool("DATABASE_URL")
replica = pool("REPLICA_URL")


@asynccontextmanager
async def lifespan(app):
    primary.open()
    replica.open()
    try:
        yield
    finally:
        replica.close()
        primary.close()


app = FastAPI(title="P2P Wallet", version="1.0", lifespan=lifespan)
MinorOrId = Annotated[int, Field(strict=True, gt=0, le=2**63 - 1)]


class Transfer(BaseModel):
    model_config = ConfigDict(extra="forbid")
    sender_id: MinorOrId
    recipient_id: MinorOrId
    amount_minor: MinorOrId


@app.exception_handler(PoolTimeout)
@app.exception_handler(psycopg.OperationalError)
def unavailable(request, exc):
    return JSONResponse(status_code=503, content={"detail": "Database unavailable or busy"},
                        headers={"Retry-After": "1"})


def replay(row, transfer, response):
    if any(row[k] != v for k, v in transfer.model_dump().items()):
        raise HTTPException(409, "Idempotency key already used with another payload")
    response.status_code = 200
    return row


@app.post("/transfers", status_code=201)
def post_transfer(transfer: Transfer, response: Response,
                  idempotency_key: Annotated[UUID, Header()]):
    sender, recipient, amount = transfer.sender_id, transfer.recipient_id, transfer.amount_minor
    if sender == recipient:
        raise HTTPException(422, "Sender and recipient must differ")
    with primary.connection() as db:
        lookup = "SELECT * FROM transfers WHERE id = %s"
        existing = db.execute(lookup, (idempotency_key,)).fetchone()
        if existing:
            return replay(existing, transfer, response)

        rows = db.execute("""SELECT id, balance_minor FROM accounts WHERE id IN (%s, %s)
                             ORDER BY id FOR UPDATE""", (sender, recipient)).fetchall()
        balances = {row["id"]: row["balance_minor"] for row in rows}
        if len(balances) != 2:
            raise HTTPException(404, "Unknown account")
        created = db.execute("""INSERT INTO transfers (id, sender_id, recipient_id, amount_minor)
                                VALUES (%s, %s, %s, %s) ON CONFLICT (id) DO NOTHING
                                RETURNING *""", (idempotency_key, sender, recipient, amount)).fetchone()
        if created is None:
            return replay(db.execute(lookup, (idempotency_key,)).fetchone(), transfer, response)
        if balances[sender] < amount:
            raise HTTPException(409, "Insufficient funds")

        db.execute("UPDATE accounts SET balance_minor = balance_minor - %s WHERE id = %s",
                   (amount, sender))
        db.execute("UPDATE accounts SET balance_minor = balance_minor + %s WHERE id = %s",
                   (amount, recipient))
        db.execute("""INSERT INTO ledger_entries (transfer_id, account_id, delta_minor)
                      VALUES (%s, %s, %s), (%s, %s, %s)""",
                   (idempotency_key, sender, -amount, idempotency_key, recipient, amount))
        event = TransferPosted(transfer_id=str(idempotency_key), **transfer.model_dump())
        db.execute("INSERT INTO outbox (transfer_id, sender_id, payload) VALUES (%s, %s, %s)",
                   (idempotency_key, sender, event.SerializeToString()))
        return created


@app.get("/accounts/{account_id}")
def balance(account_id: int):
    with primary.connection() as db:
        row = db.execute("SELECT id, balance_minor FROM accounts WHERE id = %s",
                         (account_id,)).fetchone()
        if row is None:
            raise HTTPException(404, "Unknown account")
        return row


@app.get("/accounts/{account_id}/history")
def history(account_id: int, before: Annotated[int, Query(gt=0, le=2**63-1)] = 2**63-1,
            limit: Annotated[int, Query(ge=1, le=100)] = 20):
    with replica.connection() as db:
        if not db.execute("SELECT 1 FROM accounts WHERE id = %s", (account_id,)).fetchone():
            raise HTTPException(404, "Unknown account")
        return db.execute("""SELECT l.id, l.transfer_id, l.delta_minor, t.created_at,
                                    t.sender_id, t.recipient_id
                             FROM ledger_entries l JOIN transfers t ON t.id = l.transfer_id
                             WHERE l.account_id = %s AND l.id < %s
                             ORDER BY l.id DESC LIMIT %s""", (account_id, before, limit)).fetchall()


@app.get("/transfers/{transfer_id}/notification")
def notification(transfer_id: UUID):
    with primary.connection() as db:
        row = db.execute("SELECT * FROM notifications WHERE transfer_id = %s",
                         (transfer_id,)).fetchone()
        if row is None:
            if not db.execute("SELECT 1 FROM transfers WHERE id = %s", (transfer_id,)).fetchone():
                raise HTTPException(404, "Unknown transfer")
            return JSONResponse(status_code=202, content={"status": "pending"})
        return row
