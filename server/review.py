"""What a call says about Maya herself: how fast she answered and how lively she sounded, both measured on the recording."""
import asyncio
import audioop
import logging

import numpy as np
import parselmouth

import delivery
import loop
import voice_clone

log = logging.getLogger("maya.review")
TOO_FLAT = 7.0  # semitones. Below this a line sounds read out

UNEASY = """Lines marked Them are from a person on the phone. Do they say that the voice or the way of talking they hear
sounds artificial, robotic, stuck, slow or not natural? Reply with only yes or no."""


def pcm(ulaw: bytes) -> np.ndarray:
    return np.frombuffer(audioop.ulaw2lin(bytes(ulaw), 2), dtype="<i2") / 32768


def measure(rec) -> dict:
    """The usual silence before Maya answers, in seconds, and how far her melody moves, in semitones."""
    theirs, waits = pcm(rec.theirs), []
    step = 160
    level = np.sqrt(np.mean(theirs[:len(theirs) // step * step].reshape(-1, step) ** 2, axis=1)) if len(theirs) >= step else np.zeros(0)
    loud = level > max(0.006, float(np.percentile(level, 95)) * 0.12) if len(level) else level
    for before, l in zip(rec.lines, rec.lines[1:]):
        if l["who"] == "Maya" and before["who"] != "Maya":
            start = l["at"] // 20
            spoke = np.nonzero(loud[max(0, start - 400):start])[0]  # the last 8 seconds
            if len(spoke):
                waits.append((min(400, start) - spoke[-1]) * 0.02)
    mine = pcm(rec.mine)
    ranges = []
    lines = [l["at"] * 8 for l in rec.lines if l["who"] == "Maya"]
    for at, end in zip(lines, [*lines[1:], len(mine)]):
        piece = mine[at:min(end, at + 8 * 8000)]
        if len(piece) > 8000 and (r := delivery.moves(parselmouth.Sound(piece, 8000))):
            ranges.append(r)
    return {"wait": round(float(np.median(waits)), 1) if waits else None,
            "range": round(float(np.mean(ranges)), 1) if ranges else None}


async def improve(rec, found: dict) -> None:
    """Act on what the call showed, and tell the owner what changed."""
    said = "\n".join(f"{'Me' if l['who'] == 'Maya' else 'Them'}: {l['text']}" for l in rec.lines[-120:])
    flat = found["range"] is not None and found["range"] < TOO_FLAT
    if not (flat or await loop.agrees(UNEASY, said, loop.GRADER)):
        return
    voice = voice_clone.saved(rec.mix)
    b = voice_clone.book()
    now = b.get("tuned", {}).get(voice and voice["take"], {})
    ladder = sorted({(m["range"], m["voice_id"]) for m in now.values()})
    # one step livelier for everyday talk, never past the liveliest version of the owner's own recording
    higher = [v for v in ladder if v[0] > now.get("everyday", {}).get("range", 99) + 0.3]
    if higher:
        old = now["everyday"]["range"]
        now["everyday"] = {"voice_id": higher[0][1], "range": higher[0][0]}
        voice_clone.keep(b)
        await delivery.tell("voice", f"She sounded flat on this call, so her everyday voice moves more now: {higher[0][0]:.0f} notes up and down, not {old:.0f}.", rec.id)


async def look(rec) -> dict:
    """Measure the call before it is stored."""
    found = {"wait": None, "range": None}
    try:
        found.update(await asyncio.to_thread(measure, rec))
    except Exception as exc:
        log.error("review failed: %s", type(exc).__name__)
    return found
