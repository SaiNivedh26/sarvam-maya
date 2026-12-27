"""Settings. Secrets come only from the project .env, read with python-dotenv."""
import os
import secrets
from pathlib import Path

from dotenv import load_dotenv

ROOT = Path(__file__).resolve().parents[1]
load_dotenv(ROOT / ".env")

SARVAM_API_KEY = os.environ["sarvam_api_key"]
TWILIO_SID = os.environ["twilio_sid"]
TWILIO_TOKEN = os.environ["twilio_auth_token"]

TWILIO_NUMBER = os.environ["twilio_number"]
TARGET_NUMBER = os.environ["target_number"]  # the only number this project may call
# the private store for calls and lessons. Without these Maya still works, but keeps nothing
CLOUD_URL = os.environ.get("maya_cloud_url", "").rstrip("/")
CLOUD_KEY = os.environ.get("maya_cloud_server_key", "")
CLOUD_APP_KEY = os.environ.get("maya_cloud_app_key", "")  # handed to the paired phone, which can read and correct only
PORT = 8000
DATA_DIR = ROOT / "server" / "data"
DATA_DIR.mkdir(exist_ok=True)


def pairing_token() -> str:
    """Shared secret between the app and this server."""
    path = ROOT / ".pairing_token"
    if not path.exists():
        path.write_text(secrets.token_urlsafe(24))
    return path.read_text().strip()


def public_url() -> str:
    """The https address of the tunnel, written by run.py."""
    return os.environ.get("PUBLIC_URL") or (DATA_DIR / "public_url").read_text().strip()
