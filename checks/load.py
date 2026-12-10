import argparse
import math
import os
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from uuid import UUID

import psycopg

from .client import transfer, until


def post(i):
    # Disjoint pairs in both directions. Net transfer stays small across repeated runs.
    left = 2 * (i % 32) + 1
    sender, recipient = (left, left + 1) if (i // 32) % 2 == 0 else (left + 1, left)
    start = time.perf_counter()
    status, body = transfer(sender, recipient, 1)
    return status, body.get("id"), (time.perf_counter() - start) * 1000


def run(count, concurrency):
    start = time.perf_counter()
    with ThreadPoolExecutor(max_workers=concurrency) as executor:
        results = list(executor.map(post, range(count)))
    elapsed = time.perf_counter() - start
    statuses = Counter(row[0] for row in results)
    latencies = sorted(row[2] for row in results)
    print(f"{count} requests, concurrency={concurrency}, HTTP={dict(statuses)}, "
          f"{count / elapsed:.1f} requests/s", flush=True)
    for percentile in [50, 95, 99]:
        print(f"p{percentile}={latencies[math.ceil(count * percentile / 100) - 1]:.1f} ms")
    assert statuses == {201: count}, statuses
    keys = [UUID(row[1]) for row in results]
    with psycopg.connect(os.environ["DATABASE_URL"], autocommit=True) as db:
        def received():
            return db.execute("SELECT count(*) FROM notifications WHERE transfer_id = ANY(%s)",
                              (keys,)).fetchone()[0]
        until(received, lambda n: n == count, timeout=120)
        invariants = db.execute(Path("checks/invariants.sql").read_text()).fetchall()
        assert all(ok for _, ok in invariants), invariants
        print(f"{count} notifications visible after {time.perf_counter() - start:.2f} s total; ledger OK")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--count", type=int, default=500)
    parser.add_argument("--concurrency", type=int, default=24)
    args = parser.parse_args()
    if min(args.count, args.concurrency) < 1:
        parser.error("count and concurrency must be positive")
    run(args.count, args.concurrency)
