"""How Maya breathes: her pauses, how much she punctuates, and her speed, tuned by ear for each mix.

The owner hears the same line two ways without knowing which is which, and picks one. The other way differs from how
she talks now in a single thing. It takes over only when it clearly wins, so any language and any voice can be tuned
without anything about it being written here.
"""
import asyncio
import audioop
import base64
import io
import json
import logging
import random
import re
import secrets
import wave

from fastapi import APIRouter, Form, HTTPException, Response
from sarvamai import AsyncSarvamAI

import casual
import config
import style

log = logging.getLogger("maya.rhythm")
router = APIRouter(prefix="/rhythm")
STORE = config.DATA_DIR / "rhythm.json"
START = {"marks": "full", "pause": 440, "pace": 1.15}
# the voice itself rarely stops for longer than 440 ms, so there is nothing above it to compare
STEPS = {"marks": ["light", "full"], "pause": [150, 300, 440], "pace": [0.95, 1.05, 1.15, 1.25]}
PAIRS = 3  # lines for each thing tested
CLEAR = 2  # how many more of them the other way must win
MOST_SHOWN = 8
MARK = re.compile(r"[,.!?।]+(?=\s+\S)")
SAID = {("marks", 1): "She pauses more often", ("marks", -1): "She pauses less often", ("pause", 1): "Her pauses are longer",
        ("pause", -1): "Her pauses are shorter", ("pace", 1): "She talks a little faster", ("pace", -1): "She talks a little slower"}

FULL = """
So punctuate the way I'd breathe: a comma after an opening word or a name, and between two thoughts; a full stop when
a thought ends; ! where I'd light up; ? on a question. Never run more than about five words without a mark, and never
put one inside a phrase that is said in one breath."""
LIGHT = """
So use few: a full stop when a thought ends, ? on a question, ! where I'd light up, and a comma only where I'd really stop."""

sessions: dict[str, dict] = {}  # tests being taken now


def load() -> dict:
    try:
        return json.loads(STORE.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}


def of(mix: str) -> dict:
    return {**START, "lost": [], "shown": [], "tests": 0, "take": "", **load().get(mix, {})}


def keep(mix: str, **changed) -> dict:
    everything = load()
    everything[mix] = {**of(mix), **changed}
    STORE.write_text(json.dumps(everything, ensure_ascii=False), encoding="utf-8")
    return everything[mix]


def guide(mix: str) -> str:
    """What the model is told about punctuation in this mix."""
    mine = of(mix)
    shown = "\n".join(mine["shown"])
    return ("\n\nEvery mark you write is a pause that can be heard." + (FULL if mine["marks"] == "full" else LIGHT)
            + (f"\nLines I marked myself. Learn only where the pauses go, never reuse the words:\n{shown}" if shown else ""))


def rival(mine: dict, what: str):
    """The next setting to try for one thing, or None when both neighbours have lost."""
    steps = STEPS[what]
    at = steps.index(mine[what]) if mine[what] in steps else steps.index(START[what])
    near = [steps[i] for i in (at + 1, at - 1) if 0 <= i < len(steps) and [what, steps[i]] not in mine["lost"]]
    return near[0] if near else None


def decide(mine: dict, tested: dict, votes: list[tuple[str, int]]) -> tuple[dict, list[str]]:
    """The settings after a test, and what changed. A vote is (what, 1 for the other way, -1 for now, 0 for no difference)."""
    now, lost, changed = {k: mine[k] for k in START}, [list(x) for x in mine["lost"]], []
    for what, other in tested.items():
        cast = [v for w, v in votes if w == what]
        if len(cast) < CLEAR:
            continue  # too few answers to say anything
        if sum(cast) >= CLEAR:
            up = STEPS[what].index(other) > STEPS[what].index(now[what])
            changed.append(SAID[what, 1 if up else -1])
            lost = [x for x in lost if x[0] != what] + [[what, now[what]]]
            now[what] = other
        else:
            lost.append([what, other])
    return {**now, "lost": lost}, changed


def lighter(line: str) -> str:
    return re.sub(r",(?=\s)", "", line)


async def fuller(line: str) -> str:
    """The same words with more marks, or the line itself when the model changed a word."""
    import loop
    made = (await loop.ask("Add commas and full stops to this spoken line where a person would breathe. Keep every word "
                           "and its order. Reply with only the line.", line, 200, style.MODEL)).strip().strip('"“”')
    return made if style.tokens(made) == style.tokens(line) else line


def fit(line: str, mix: str) -> bool:
    """Whether a line can be compared: long enough, with a mark inside, and in this mix's own script and no other."""
    import assistant
    import sarvam_stt
    code = sarvam_stt.CODES.get(casual.language(mix))
    scripts = {lang for low, high, lang in assistant.SCRIPTS if any(low <= c <= high for c in line.replace("।", ""))}
    return bool(MARK.search(line)) and len(line.split()) >= 4 and (scripts == {code} if code else True)


def wav(ulaw: bytes) -> bytes:
    out = io.BytesIO()
    with wave.open(out, "wb") as w:
        w.setparams((1, 2, 8000, 0, "NONE", ""))
        w.writeframes(audioop.ulaw2lin(ulaw, 2))
    return out.getvalue()


def trimmed(raw: bytes, text: str, pause: int) -> bytes:
    import delivery
    tight = delivery.Tight(text, pause)
    return tight.feed(raw) + tight.end()


class Voice:
    """Says lines the way a call would, a few at a time."""

    def __init__(self, mix: str):
        import voice_clone
        self.mix, self.saved = mix, voice_clone.saved(mix)
        if not self.saved:
            raise HTTPException(409, "Record your voice first, under My voice.")
        self.client, self.few = AsyncSarvamAI(api_subscription_key=config.SARVAM_API_KEY), asyncio.Semaphore(5)

    async def say(self, text: str, pace: float) -> bytes:
        import assistant
        async with self.few, asyncio.timeout(25):
            return b"".join([x async for x in self.client.voice_cloning.convert_stream(
                text=assistant.speakable(text), voice_id=self.saved["voice_id"], pace=pace,
                language_code=assistant.voice_language(text, self.mix), output_audio_codec="mulaw", speech_sample_rate=8000)])


async def pair(voice: Voice, mine: dict, what: str, other, line: str) -> dict | None:
    """One line both ways, or None if nobody could hear a difference."""
    pace = mine["pace"]
    if what == "pause":
        raw = await voice.say(line, pace)
        now, new = trimmed(raw, line, mine["pause"]), trimmed(raw, line, other)
        if abs(len(now) - len(new)) < 800:  # a tenth of a second
            return None
    else:
        text = line if what == "pace" else lighter(line) if other == "light" else await fuller(line)
        if what == "marks" and text == line:
            return None
        now, new = await asyncio.gather(voice.say(line, pace), voice.say(text, other if what == "pace" else pace))
        now, new = trimmed(now, line, mine["pause"]), trimmed(new, text, mine["pause"])
        if what == "pace":  # no two takes are alike, so make sure the faster one is faster
            for left in (2, 1, 0):
                if (len(new) / max(1, len(now)) - 1) * (other - pace) < 0 and abs(len(new) / len(now) - 1) > 0.04:
                    break
                if not left:
                    return None
                new = trimmed(await voice.say(line, other), line, mine["pause"])
    return {"what": what, "line": line, "now": wav(now), "new": wav(new)} if now and new else None


@router.get("")
def status(mix: str):
    import voice_clone
    mine, voice = of(mix), voice_clone.saved(mix)
    return {"tests": mine["tests"], "shown": len(mine["shown"]), "settled": not any(rival(mine, w) for w in STEPS),
            "stale": bool(mine["tests"] and voice and voice["take"] != mine["take"])}


@router.post("/test")
async def test(mix: str = Form(...), moments: str = Form(...)):
    """A blind test: up to nine pairs, in random order, each with its two sides shuffled."""
    import assistant
    mix, mine, voice = mix[:80], of(mix[:80]), Voice(mix[:80])
    if voice.saved["take"] != mine["take"]:
        mine = {**mine, "lost": []}  # what lost in another voice may win in this one
    if not any(rival(mine, w) for w in STEPS):
        mine = {**mine, "lost": []}  # all compared: go round again, since ears and voices change
    tested = {w: other for w in STEPS if (other := rival(mine, w)) is not None}
    asked = [m.strip()[:80] for m in moments.splitlines() if m.strip()][:12]
    made = await asyncio.gather(*(assistant.answer(mix, f"({m})") for m in asked), return_exceptions=True)
    lines = list(dict.fromkeys(m for m in made if isinstance(m, str) and fit(m, mix)))
    if len(lines) < PAIRS:
        raise HTTPException(502, "Couldn't get enough lines. Try again.")
    random.shuffle(lines)
    # a different line for each pair while they last, since hearing one six times wears thin
    jobs = [(w, tested[w], lines[(i * PAIRS + n) % len(lines)]) for i, w in enumerate(tested) for n in range(PAIRS)]
    found = await asyncio.gather(*(pair(voice, mine, *job) for job in jobs), return_exceptions=True)
    failed = sum(isinstance(p, BaseException) for p in found)
    pairs = [p for p in found if isinstance(p, dict)]
    if failed > len(jobs) // 2:
        raise HTTPException(502, "Couldn't make the clips. Try again.")
    # a way that can't be told apart from now isn't worth asking about again
    silent = [[w, o] for w, o in tested.items() if sum(p is None for (j, *_), p in zip(jobs, found) if j == w) >= CLEAR]
    pairs = [p for p in pairs if [p["what"], tested[p["what"]]] not in silent]
    if silent:
        mine = {**mine, "lost": mine["lost"] + silent}
    if not pairs:
        keep(mix, lost=mine["lost"], take=voice.saved["take"])
        raise HTTPException(409, "You couldn't hear a difference between these. Try again for others.")
    random.shuffle(pairs)
    for p in pairs:
        p["first"] = random.choice(("now", "new"))
    name = secrets.token_hex(8)
    sessions[name] = {"mix": mix, "mine": mine, "take": voice.saved["take"], "pairs": pairs, "lines": lines,
                      "tested": {w: o for w, o in tested.items() if [w, o] not in silent}}
    for old in list(sessions)[:-4]:
        del sessions[old]

    def side(p, which):
        return base64.b64encode(p[which]).decode()
    return {"id": name, "teach": lines[:3], "pairs": [
        {"text": re.sub(r"[,.!?।]+(?=\s|$)", "", p["line"]),  # without marks, which would give it away
         "a": side(p, p["first"]),
         "b": side(p, "new" if p["first"] == "now" else "now")} for p in pairs]}


@router.post("/result")
async def result(id: str = Form(...), votes: str = Form(...)):
    """[votes] is a, b or - for each pair, in order."""
    import delivery
    s = sessions.get(id)
    if not s:
        raise HTTPException(404, "This test has ended. Start a new one.")
    if len(votes) > len(s["pairs"]) or set(votes) - set("ab-"):
        raise HTTPException(400, "Bad votes")
    del sessions[id]
    cast = [(p["what"], 0 if v == "-" else 1 if (v == "a") == (p["first"] == "new") else -1) for v, p in zip(votes, s["pairs"])]
    now, changed = decide(s["mine"], s["tested"], cast)
    mine = keep(s["mix"], **now, take=s["take"], tests=of(s["mix"])["tests"] + 1)
    log.info("%s: %d votes, changed %s", s["mix"], len(cast), changed or "nothing")
    for text in changed:
        await delivery.tell("voice", f"{text} in {s['mix'] or 'English'}. You picked it by ear.")
    return {"changed": changed, "settled": not any(rival(mine, w) for w in STEPS)}


def same_words(text: str, line: str) -> bool:
    return style.tokens(text) == style.tokens(line)


@router.post("/say")
async def say(mix: str = Form(...), text: str = Form(...)):
    """A line with the owner's own pauses, to hear before keeping it."""
    mine, text = of(mix[:80]), text.strip()[:200]
    try:
        return Response(wav(trimmed(await Voice(mix[:80]).say(text, mine["pace"]), text, mine["pause"])), media_type="audio/wav")
    except HTTPException:
        raise
    except Exception as exc:
        log.error("say failed: %s", type(exc).__name__)
        raise HTTPException(502, "Couldn't play that. Try again.")


@router.post("/teach")
def teach(mix: str = Form(...), text: str = Form(...)):
    """Keep a line with the pauses where the owner put them."""
    text = " ".join(text.split())[:200]
    if not text:
        raise HTTPException(400, "Empty line")
    others = [t for t in of(mix[:80])["shown"] if not same_words(t, text)]
    return {"shown": len(keep(mix[:80], shown=[*others, text][-MOST_SHOWN:])["shown"])}


@router.delete("")
def start_over(mix: str):
    everything = load()
    everything.pop(mix, None)
    STORE.write_text(json.dumps(everything, ensure_ascii=False), encoding="utf-8")
    return {"ok": True}
