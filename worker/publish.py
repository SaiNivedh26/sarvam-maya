"""Builds the app and offers it: on the download page, and to every phone the next time the app opens.

    .venv/Scripts/python worker/publish.py 0.2 "What is new, in a sentence or two"
"""

import hashlib
import os
import subprocess
import sys
from pathlib import Path

import httpx
from dotenv import dotenv_values

ROOT = Path(__file__).parent.parent
ANDROID = ROOT / "android"
APK = ANDROID / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"
FIRST = 12  # builds before this one were kept elsewhere


def main(name: str, notes: str) -> None:
    if not name.replace(".", "").isalnum():
        sys.exit("Use a version like 0.3")
    env = dotenv_values(ROOT / ".env")
    server = env["maya_app_url"]
    latest = httpx.get(f"{server}/app/latest", timeout=20)
    code = max(latest.json()["code"] + 1 if latest.status_code == 200 else FIRST, FIRST)
    gradle = os.environ.get("GRADLE", "gradle")
    subprocess.run(f'"{gradle}" --console=plain -q testReleaseUnitTest assembleRelease -PmayaCode={code} -PmayaName={name}',
                   cwd=ANDROID, shell=True, check=True)
    apk = APK.read_bytes()
    res = httpx.put(f"{server}/app/{code}", params={"sha256": hashlib.sha256(apk).hexdigest(), "name": name, "notes": notes},
                    content=apk, headers={"Authorization": f"Bearer {env['maya_publish_key']}"}, timeout=180)
    if res.status_code != 200:
        sys.exit(f"The store did not take the build ({res.status_code}).")
    print(f"Published {name} ({code}), {len(apk) / 1e6:.1f} MB")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(*sys.argv[1:])
