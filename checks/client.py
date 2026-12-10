import json
import time
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import uuid4


def request(path, data=None, key=None):
    headers = {"Content-Type": "application/json"}
    if key:
        headers["Idempotency-Key"] = str(key)
    req = Request("http://api:8000" + path, headers=headers,
                  data=json.dumps(data).encode() if data is not None else None)
    try:
        with urlopen(req, timeout=12) as response:
            return response.status, json.load(response)
    except HTTPError as error:
        return error.code, json.load(error)


def transfer(sender, recipient, amount, key=None):
    return request("/transfers", {"sender_id": sender, "recipient_id": recipient,
                                  "amount_minor": amount}, key or uuid4())


def until(read, predicate, timeout=60):
    deadline = time.monotonic() + timeout
    while True:
        value = read()
        if predicate(value):
            return value
        if time.monotonic() >= deadline:
            raise AssertionError(f"Timed out, last observation: {value!r}")
        time.sleep(0.2)
