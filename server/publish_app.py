"""Builds the app and puts it in Maya's store. Phones offer it to their owner the next time the app opens.

    .venv/Scripts/python server/publish_app.py 0.2 "What is new, in a sentence or two"
"""

import asyncio
import hashlib
import os
import subprocess
import sys
from urllib.parse import urlencode

import cloud
import config

ANDROID = config.ROOT / "android"
APK = ANDROID / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk"


async def main(name: str, notes: str) -> None:
    if not name.replace(".", "").isalnum():
        sys.exit("Use a version like 0.3")
    latest = await cloud.ask("GET", "/app/latest") or {}
    code = max(latest.get("code", 1), 1) + 1
    gradle = os.environ.get("GRADLE", "gradle")
    subprocess.run(f'"{gradle}" --console=plain -q testDebugUnitTest assembleDebug -PmayaCode={code} -PmayaName={name}',
                   cwd=ANDROID, shell=True, check=True)
    apk = APK.read_bytes()
    about = urlencode({"sha256": hashlib.sha256(apk).hexdigest(), "name": name, "notes": notes})
    if await cloud.ask("PUT", f"/app/{code}?{about}", content=apk, timeout=120) is None:
        sys.exit("The store did not take the build.")
    print(f"Published {name} ({code}), {len(apk) / 1e6:.1f} MB")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    asyncio.run(main(*sys.argv[1:]))
