"""Puts Maya online: her tables, her code and her secrets, which come from .env and are never printed.

    .venv/Scripts/python worker/deploy.py
"""

import json
import os
import secrets
import subprocess
import sys
import tempfile
from pathlib import Path

from dotenv import dotenv_values, set_key

from agents import agents

ROOT = Path(__file__).parent.parent
ENV = ROOT / ".env"


def wrangler(*args: str, **options) -> subprocess.CompletedProcess:
    run = [os.environ.get("NODE", "node"), str(ROOT / "node_modules/wrangler/bin/wrangler.js"), *args]
    return subprocess.run(run, cwd=ROOT / "worker", check=True, env={**os.environ, "WRANGLER_HIDE_BANNER": "true"}, **options)


def typed() -> str:
    """A strong password that is easy to type on a phone: four groups of four, without letters that look alike."""
    return "-".join("".join(secrets.choice("abcdefghjkmnpqrstuvwxyz23456789") for _ in range(4)) for _ in range(4))


def settings() -> dict:
    """What is in .env, with a strong password and keys made the first time."""
    env = dotenv_values(ENV)
    for name, made in {"maya_admin_user": "admin", "maya_admin_password": secrets.token_urlsafe(18), "maya_publish_key": secrets.token_urlsafe(32), "maya_seal_key": secrets.token_urlsafe(32), "maya_judge_email": "jury@maya.test", "maya_judge_password": typed()}.items():
        if name not in env or not (env[name] or name.startswith("maya_judge")):  # emptied by hand, the judges' sign-in stays closed
            set_key(ENV, name, made)
    env = dotenv_values(ENV)
    if len(env["maya_admin_password"]) < 12:
        sys.exit("maya_admin_password in .env must be at least 12 characters.")
    client = json.loads(next((ROOT / "gcp-oauth").glob("*.json")).read_text())["installed"]["client_id"]
    return {
        "SARVAM_KEY": env["sarvam_api_key"], "TWILIO_SID": env["twilio_sid"], "TWILIO_TOKEN": env["twilio_auth_token"],
        "TWILIO_NUMBER": env["twilio_number"].replace(" ", ""), "GOOGLE_CLIENT": client, "ADDRESS": env.get("maya_app_url") or "",
        "ADMIN_USER": env["maya_admin_user"], "ADMIN_PASSWORD": env["maya_admin_password"], "PUBLISH_KEY": env["maya_publish_key"],
        "JUDGE_EMAIL": env.get("maya_judge_email") or "", "JUDGE_PASSWORD": env.get("maya_judge_password") or "",
        # practice calls: which of Sarvam's voice agents rings, and the key that locks people's Sarvam sign-ins
        "PRACTICE_LINE": env.get("maya_practice_line") or "", "SEAL_KEY": env["maya_seal_key"],
        **agents(env["sarvam_api_key"]),
    }


def main() -> None:
    found = settings()
    if not found["ADDRESS"].startswith("https://"):
        sys.exit("Put the Worker's address in .env as maya_app_url first.")
    wrangler("d1", "execute", "maya-app", "--remote", "--yes", "--file", "schema.sql", stdout=subprocess.DEVNULL)
    # with the code, so there is never a moment when it runs without them
    with tempfile.TemporaryDirectory() as folder:
        path = Path(folder) / "secrets.json"
        path.write_text(json.dumps(found))
        wrangler("deploy", "--secrets-file", str(path), stdout=subprocess.DEVNULL)
    print("Maya is online.")


if __name__ == "__main__":
    main()
