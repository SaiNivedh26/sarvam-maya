"""Start the tunnel and server, and point the Twilio number at it.

The number's previous settings are saved once to data/number_backup.json.
`python run.py --restore` puts them back.
"""
import asyncio
import json
import os
import re
import subprocess
import sys
import threading
import time

import uvicorn
from twilio.rest import Client

import cloud
import config
import loop

BACKUP = config.DATA_DIR / "number_backup.json"


def number():
    client = Client(config.TWILIO_SID, config.TWILIO_TOKEN)
    return client.incoming_phone_numbers.list(phone_number=config.TWILIO_NUMBER)[0]


def restore():
    old = json.loads(BACKUP.read_text())
    number().update(**old)
    print("restored", old)


def start_tunnel() -> str:
    exe = config.ROOT / "tools" / "cloudflared.exe"
    proc = subprocess.Popen(
        [str(exe), "tunnel", "--no-autoupdate", "--url", f"http://127.0.0.1:{config.PORT}"],
        stderr=subprocess.PIPE, stdout=subprocess.DEVNULL, text=True, encoding="utf-8", errors="replace",
    )
    for line in proc.stderr:
        if found := re.search(r"https://[a-z0-9-]+\.trycloudflare\.com", line):
            # keep draining so cloudflared never blocks on a full pipe
            threading.Thread(target=lambda: [None for _ in proc.stderr], daemon=True).start()
            return found.group(0)
    sys.exit("cloudflared exited without giving a URL")


def main():
    if "--restore" in sys.argv:
        return restore()
    url = start_tunnel()
    os.environ["PUBLIC_URL"] = url
    (config.DATA_DIR / "public_url").write_text(url)

    n = number()
    if not BACKUP.exists():
        BACKUP.write_text(json.dumps({"voice_url": n.voice_url, "voice_method": n.voice_method}))
    n.update(voice_url=f"{url}/voice/incoming", voice_method="POST")

    import main as server
    for name in server.PROMPTS:
        server.prompt_audio(name)
    asyncio.run(cloud.ask("PUT", "/server", {"url": url}))  # so the phone finds this address by itself
    asyncio.run(loop.refresh())
    print("public url:", url, flush=True)
    time.sleep(1)
    uvicorn.run(server.app, host="127.0.0.1", port=config.PORT, log_level="warning")


if __name__ == "__main__":
    main()
