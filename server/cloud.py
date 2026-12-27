"""Maya's private store on Cloudflare (see cloud/). Nothing here may ever break a call, so failures are only logged."""
import logging

import httpx

import config

log = logging.getLogger("maya.cloud")


def ready() -> bool:
    return bool(config.CLOUD_URL and config.CLOUD_KEY)


async def ask(method: str, path: str, data: dict | None = None, content: bytes | None = None, timeout: float = 20) -> dict | None:
    """The reply, or None when the store is off or refused."""
    if not ready():
        return None
    try:
        async with httpx.AsyncClient(timeout=timeout) as client:
            res = await client.request(method, config.CLOUD_URL + path, json=data, content=content,
                                       headers={"Authorization": f"Bearer {config.CLOUD_KEY}"})
        res.raise_for_status()
        return res.json()
    except (httpx.HTTPError, ValueError) as exc:
        log.error("%s %s failed: %s", method, path.split("?")[0], type(exc).__name__)
        return None
