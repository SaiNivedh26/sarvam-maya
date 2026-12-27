"""Checks the live store's locks: strangers see nothing, and the phone's key can't do the server's work.

    python cloud/check.py
"""
import sys
from pathlib import Path

import httpx

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "server"))
import config  # noqa: E402

ID = "00000000-0000-4000-8000-00000000c0de"
app, server = f"Bearer {config.CLOUD_APP_KEY}", f"Bearer {config.CLOUD_KEY}"
CASES = [  # method, path, key, expected
    ("GET", "/", None, 404), ("GET", "/calls", None, 404), ("GET", "/calls", "Bearer wrong", 404),
    ("GET", f"/calls/{ID}/audio", None, 404), ("GET", "/app/latest", None, 404), ("DELETE", f"/calls/{ID}", None, 404),
    ("GET", "/calls", app, 200), ("GET", "/stats", app, 200), ("GET", "/lessons", app, 200), ("GET", "/changes", app, 200),
    ("GET", "/changes", None, 404), ("GET", "/ratings", app, 200), ("GET", "/ratings", None, 404),
    ("POST", "/ratings", app, 400), ("POST", "/ratings", server, 404), ("POST", "/changes", app, 404), ("POST", "/changes", server, 400),
    ("POST", "/calls", app, 404), ("PUT", "/server", app, 404), ("POST", "/lessons", app, 404), ("PUT", "/app/1", app, 404),
    ("PUT", f"/calls/{ID}/audio", app, 404), ("GET", "/fixes", app, 404),
    ("PUT", "/server", server, 400), ("PUT", "/app/1", server, 400), ("POST", "/calls", server, 400),
    ("GET", "/calls/../calls", app, 200), ("GET", "/calls/' OR 1=1", app, 404),
]
bad = 0
with httpx.Client(base_url=config.CLOUD_URL, timeout=20) as client:
    for method, path, key, expected in CASES:
        res = client.request(method, path, headers={"Authorization": key} if key else {}, content=b"{}" if method != "GET" else None)
        ok = res.status_code == expected and (key or not res.content)
        bad += not ok
        print("ok " if ok else "BAD", method, path, "stranger" if key in (None, "Bearer wrong") else "app" if key == app else "server", res.status_code)
print("all locked" if not bad else f"{bad} wrong")
sys.exit(bad > 0)
