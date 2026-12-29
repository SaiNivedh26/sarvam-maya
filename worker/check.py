"""Checks the live Maya's locks: strangers get the download page and nothing else.

    .venv/Scripts/python worker/check.py
"""

import hashlib
import sys
import time
from pathlib import Path

import httpx
from dotenv import dotenv_values

URL = dotenv_values(Path(__file__).parent.parent / ".env")["maya_app_url"]
ID = "00000000-0000-4000-8000-00000000c0de"
BAD = {"Authorization": "Bearer " + "0" * 43}
CASES = [  # method, path, headers, what to send, expected
    ("GET", "/calls", {}, None, 404), ("GET", "/calls", BAD, None, 401), ("GET", "/book", BAD, None, 401), ("GET", "/me", BAD, None, 401),
    ("GET", "/week", BAD, None, 401), ("GET", "/week/audio", BAD, None, 401), ("GET", f"/calls/{ID}/lines/0/english", BAD, None, 401), ("POST", "/link", BAD, None, 401),
    ("POST", "/cowork", BAD, {"json": {"text": "x"}}, 401), ("POST", "/cowork/signin", BAD, {"json": {"app": "gmail"}}, 401), ("POST", "/cowork/note", BAD, {"json": {}}, 401),
    ("GET", "/cowork/apps", BAD, None, 401), ("DELETE", "/cowork/apps/gmail", BAD, None, 401), ("POST", "/practice", BAD, {"json": {"who": "1"}}, 401), ("POST", "/sarvam/signin", BAD, {"json": {"port": 40000}}, 401),
    ("POST", "/sarvam/back", BAD, {"json": {}}, 401), ("DELETE", "/sarvam", BAD, None, 401),
    ("GET", "/talk", {}, None, 404), ("GET", "/talk", {**BAD, "Upgrade": "websocket", "Connection": "Upgrade", "Sec-WebSocket-Version": "13", "Sec-WebSocket-Key": "AAAAAAAAAAAAAAAAAAAAAA=="}, None, 401),
    ("POST", "/notes", BAD, {"data": {"text": "x"}}, 401), ("POST", "/mcp", {}, {"json": {}}, 401), ("POST", "/mcp", BAD, {"json": {}}, 401),
    ("POST", "/signin", {}, {"json": {"access_token": "x" * 60}}, 401), ("POST", "/signin/judge", {}, {"json": {"email": "jury@maya.test", "password": "x"}}, 401), ("GET", f"/media/{ID}/{'a' * 48}", {}, None, 404),
    ("POST", f"/voice/merge/{ID}", {}, {"data": {"a": "1"}}, 403), ("PUT", f"/app/99?sha256={'0' * 64}", BAD, {"content": b"x"}, 404),
    ("GET", "/admin/api/users", {}, None, 401), ("POST", "/admin/api/users", {"Origin": URL}, {"json": {"email": "a@b.co"}}, 401),
    ("POST", "/admin/login", {"Origin": "https://elsewhere.example"}, {"json": {"username": "admin", "password": "x"}}, 403),
    ("POST", "/admin/login", {"Origin": URL}, {"json": {"username": "admin", "password": "x"}}, 401),
]
bad = 0
with httpx.Client(base_url=URL, timeout=60) as client:
    for method, path, headers, send, expected in CASES:
        status = client.request(method, path, headers=headers, **(send or {})).status_code
        if status == 429:  # strangers get so many tries a minute, and this has used them up
            time.sleep(61)
            status = client.request(method, path, headers=headers, **(send or {})).status_code
        bad += status != expected
        print("ok " if status == expected else "BAD", method, path.replace(ID, "…"), status)
    latest = client.get("/app/latest")
    whole = latest.status_code == 200 and hashlib.sha256(client.get("/maya.apk").content).hexdigest() == latest.json()["sha256"]
    bad += not whole
    print("ok " if whole else "BAD", "the download is the published build")
print("all locked" if not bad else f"{bad} wrong")
sys.exit(bad > 0)
