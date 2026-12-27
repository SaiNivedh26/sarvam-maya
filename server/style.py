"""How this owner talks in each mix, learned from what they said at setup in the app. Nothing about it is in the code.

Until someone has answered enough questions in a mix, Maya keeps to plain, neutral speech there: plain beats wrong slang.
One install belongs to one owner, so what is learned here never reaches anyone else.
"""
import hashlib
import json
import logging
import re

import casual
import config

log = logging.getLogger("maya.style")
STORE = config.DATA_DIR / "styles.json"
ENOUGH = 6  # answers in a mix before Maya talks like the owner in it
MODEL = "gemma4"

READ = """These are one person's own spoken answers in everyday {name} mixed with English. Study only these answers.
Find words where they use a short spoken form instead of the written one. "mine" is copied exactly from the answers,
   "book" is the written form of the same word. Only sure ones, at most 12. None is fine.
Reply with only JSON: {{"forms": [{{"book": "", "mine": ""}}]}}"""


def load() -> dict:
    try:
        return json.loads(STORE.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}


def of(mix: str) -> dict:
    """What is known about the owner in this mix, or {} until there is enough."""
    found = load().get(mix, {})
    return found if found.get("answers", 0) >= ENOUGH else {}


def tokens(text: str) -> list[str]:
    return [w for w in re.split(r"[\s.,!?…\"“”'‘’()|-]+", text) if w]


def english_share(text: str) -> float:
    """How much of it is English, 0 to 1. Names of moments aren't counted: only pass what was said."""
    words = tokens(text)
    return sum(w.isascii() and any(c.isalpha() for c in w) for w in words) / len(words) if words else 0.0


def said(examples: str) -> list[str]:
    """The answers alone, out of "moment: answer" lines."""
    return [a.strip() for line in examples.splitlines() if (a := line.partition(": ")[2]).strip()]


def checked(reply: str, answers: list[str]) -> dict[str, str]:
    """The forms the model noticed, {book: mine}, keeping only ones the owner really said."""
    try:
        found = json.loads(reply[reply.find("{"):reply.rfind("}") + 1])
    except ValueError:
        return {}
    mine = {w for a in answers for w in tokens(a)}
    forms = {}
    for f in found.get("forms") or []:
        book, own = (str(f.get(k, "")).strip() for k in ("book", "mine")) if isinstance(f, dict) else ("", "")
        # the owner's own word stays; a "book" word they also said themselves is theirs too
        if own in mine and book and book not in mine and " " not in book and not book.isascii() and not own.isascii():
            forms[book] = own
    return forms


async def learn(mix: str, examples: str) -> dict:
    """Read the owner's answers in a mix. Does nothing when they haven't changed."""
    import loop
    answers, mark = said(examples), hashlib.sha256(examples.encode()).hexdigest()
    everything = load()
    if not mix or not answers:
        everything.pop(mix, None)
        STORE.write_text(json.dumps(everything, ensure_ascii=False), encoding="utf-8")
        return {}
    if everything.get(mix, {}).get("mark") == mark:
        return everything[mix]
    forms, name = {}, casual.language(mix)
    if name:
        try:
            forms = checked(await loop.ask(READ.format(name=name), "\n".join(answers), 700, MODEL), answers)
        except Exception as exc:
            log.error("reading the answers failed: %s", type(exc).__name__)
            mark = ""  # so the next change of anything tries again
    made = {"mark": mark, "answers": len(answers), "english": round(english_share(" ".join(answers)), 2),
            "words": round(sum(len(tokens(a)) for a in answers) / len(answers)), "forms": forms}
    everything = load()
    everything[mix] = made
    STORE.write_text(json.dumps(everything, ensure_ascii=False), encoding="utf-8")
    return made


def is_bookish(text: str, mix: str) -> bool:
    """Whether it uses a written form where the owner has a spoken one."""
    return bool(set(tokens(text)) & set(of(mix).get("forms", {})))


# ----- the other person, from the call itself -----
def listener(theirs: list[str]) -> str:
    """How to meet them halfway, in words for the model. Empty until they have said enough."""
    recent = [t for t in theirs[-8:] if len(tokens(t)) >= 2]
    if len(recent) < 2:
        return ""
    share = english_share(" ".join(recent))
    words = sum(len(tokens(t)) for t in recent) / len(recent)
    mix = "hardly any English" if share < 0.1 else "a little English" if share < 0.3 else "about half English" if share < 0.6 else "mostly English"
    return (f"\n\nWho I'm hearing: they use {mix} and {'short' if words < 6 else 'longer'} turns. Still sound like me, but lean "
            "towards that, and be as formal or relaxed as they are. If they seem lost or ask again, use simpler words and one idea.")


def pace_for(rates: list[float]) -> float:
    """Slightly slower with a slow talker, slightly faster with a fast one. [rates] are letters a second."""
    if len(rates) < 3:
        return 1.0
    middle = sorted(rates[-7:])[len(rates[-7:]) // 2]
    return round(min(1.05, max(0.92, 1 + (middle - 12) * 0.015)), 2)
