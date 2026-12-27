"""The feedback loop: how Maya gets more casual from one call to the next, never during one.

1. After a call, a different model from the one that wrote the lines grades how spoken each one sounds.
2. What it finds becomes a lesson that waits. The owner's own corrections go live at once: they are the truth here.
3. A waiting lesson is tested on moments it has never seen, against Maya as she is, by a grader who isn't told
   which is which. Only a clear winner goes live. The owner can switch any lesson off.
"""
import asyncio
import difflib
import json
import logging
import math

from sarvamai import AsyncSarvamAI

import assistant
import casual
import cloud
import config
import style

log = logging.getLogger("maya.loop")
GRADER = "sarvam-105b"  # not the model that writes the lines, so she doesn't mark her own work
SEEN_ENOUGH = 2  # a word swap must turn up more than once
BATCH = 3  # rewrites tested together: one alone changes too little to measure
MOST_TESTED = 4
running = asyncio.Lock()

GRADE = """You judge how natural one line sounds on a phone call between two people who know each other in India.
The speaker mixes {spoken}. They are talking to: {who}.
Score only the wording, for how SPOKEN it sounds, not kindness or grammar:
5 = exactly how people talk, clipped and loose
4 = spoken, small stiffness
3 = a bit written or translated
2 = bookish, or like customer care
1 = nobody talks like this
Respectful forms towards elders or at work are right, never a fault. English words inside the line are right too.
If the score is 3 or lower, also give:
- better: THIS line with the same meaning, the way a native speaker would really say it, in the same scripts, at most 14 words
- words: its bookish words with their everyday spoken form, only when the swap is right in any sentence
{forms}Reply with only JSON: {{"score": 4, "better": "", "words": [{{"from": "", "to": ""}}]}}"""

DUEL = """Two people in India who know each other well are on the phone, mixing {spoken}.
One says a line. Which reply, 1 or 2, SOUNDS more like a native speaker talking? Judge only the wording:
clipped spoken forms, everyday words, a natural mix. Bookish, translated or stiff wording loses. So does calling
them "you" differently from how they said it (तू/तुम, তুই/তুমি), or a reply that doesn't fit the line.
Longer is not better. Reply with only 1, 2, or 0 if they are equal."""

SWAP = """In relaxed spoken {name}, mixed with English on a phone call, someone wants to replace the word "{before}"
with "{after}" wherever it appears. Say yes only if the meaning stays the same in every sentence, and it is how
people really speak, and it isn't rude to an elder. Reply with only yes or no."""


SAME = """Two versions of one line from a phone call. Say yes only if B says the same thing as A, with nothing added,
lost or turned into something else, and works as an answer to what the other person said. Reply with only yes or no."""


def client() -> AsyncSarvamAI:
    return AsyncSarvamAI(api_subscription_key=config.SARVAM_API_KEY)


async def ask(prompt: str, content: str, limit: int, model: str = GRADER) -> str:
    async with asyncio.timeout(60):
        reply = await client().chat.completions_v2(
            model=model, max_tokens=limit, temperature=0.1, reasoning_effort="none",
            messages=[{"role": "system", "content": prompt}, {"role": "user", "content": content}])
    return reply.choices[0].message.content or ""


def read_grade(reply: str, text: str) -> dict | None:
    """The grader's score if it makes sense. A bad one is dropped, never guessed at."""
    try:
        item = json.loads(reply[reply.find("{"):reply.rfind("}") + 1])
        score, better, words = item["score"], item.get("better"), item.get("words")
    except (ValueError, KeyError, TypeError, AttributeError):
        return None
    if score not in (1, 2, 3, 4, 5):
        return None
    better = better.strip()[:300] if isinstance(better, str) and score <= 3 else ""
    words = [(w["from"].strip(), w["to"].strip()) for w in (words if isinstance(words, list) and score <= 3 else [])
             if isinstance(w, dict) and isinstance(w.get("from"), str) and isinstance(w.get("to"), str)]
    return {"score": score, "better": "" if better == text else better,
            # one Indian-language word really in the line, for another: anything longer changes more than the tone
            "words": [(a, b) for a, b in words if a and b and a != b and " " not in a and not a.isascii()
                      and a in text and len(b.split()) <= 2]}


async def grade(lines: list[dict], mix: str, who: str) -> list[dict]:
    """How spoken each of Maya's lines sounds. One question for each line: asked together, the grader mixes them up."""
    own = "\n".join(style.said(assistant.person.get("examples") or assistant.load_profile().get("examples", ""))[:10])
    prompt = GRADE.format(spoken=assistant.speak_as(mix), who=who or "a friend",
                          forms=f"This is how the speaker really talks. Suggest nothing more formal than this:\n{own}\n" if own else "")
    few = asyncio.Semaphore(6)

    async def one(line):
        them = before(lines, line["n"])
        async with few:
            made = read_grade(await ask(prompt, f"They said: {them}\nThe line to judge: {line['text']}", 400), line["text"])
        # graders like to "correct" சாப்டேன் into the book form. Those would teach her the wrong way
        if made and (echoes(made["better"], them) or style.is_bookish(made["better"], mix)):
            made["better"] = ""
        if made:
            made["words"] = [(a, b) for a, b in made["words"] if not style.is_bookish(b, mix)]
        return made and {"n": line["n"], **made}
    made = await asyncio.gather(*(one(l) for l in lines if l["who"] == "Maya"), return_exceptions=True)
    return [g for g in made if isinstance(g, dict)]


def echoes(line: str, them: str) -> bool:
    """Whether a suggestion only hands the other person's own words back to them."""
    return difflib.SequenceMatcher(None, line.lower(), them.lower()).ratio() > 0.65


async def agrees(prompt: str, content: str, model: str) -> bool:
    return (await ask(prompt, content, 5, model)).strip().lower().startswith("yes")


def clear_win(wins: int, losses: int) -> bool:
    """Whether that many wins would come up by luck less than once in 20 tries. 5 to 3 is luck; 7 to 1 isn't."""
    n = wins + losses
    return n > 0 and sum(math.comb(n, k) for k in range(wins, n + 1)) / 2 ** n < 0.05


def before(lines: list[dict], n: int) -> str:
    """What the other person said last before line [n]."""
    return next((l["text"] for l in reversed(lines[:n]) if l["who"] != "Maya"), "")


async def refresh() -> list[dict]:
    """Fetch the lessons, and keep a copy for the next call."""
    found = await cloud.ask("GET", "/lessons")
    if found is None:
        return []
    casual.STORE.write_text(json.dumps(found["lessons"], ensure_ascii=False), encoding="utf-8")
    return found["lessons"]


async def after_call(call_id: str, lines: list[dict], mix: str, who: str) -> None:
    grades = await grade(lines, mix, who)
    if not grades:
        return
    await cloud.ask("POST", f"/calls/{call_id}/scores", {"scores": grades})
    texts = {l["n"]: l["text"] for l in lines}
    for g in grades:
        them = before(lines, g["n"])
        # the grader sometimes answers with a different line altogether, so another model checks the meaning
        if g["better"] and them and await agrees(SAME, f"They said: {them}\nA: {texts[g['n']]}\nB: {g['better']}", "gemma4"):
            await cloud.ask("POST", "/lessons", {"mix": mix, "kind": "example", "before": them, "after": g["better"]})
        for word, spoken in g["words"]:
            await cloud.ask("POST", "/lessons", {"mix": mix, "kind": "swap", "before": word, "after": spoken})
    log.info("graded %d lines, average %.1f", len(grades), sum(g["score"] for g in grades) / len(grades))
    await learn()


async def take_fixes() -> int:
    """What the owner said they would have said instead. No test: they know how they talk."""
    found = (await cloud.ask("GET", "/fixes") or {}).get("fixes", [])
    for f in found:
        after = f["fix"] or (f["text"] if f["verdict"] == "good" else "")
        if f["fix"]:
            await cloud.ask("POST", "/changes", {"kind": "words", "text": f"She now says “{f['fix']}”, not “{f['text']}”.", "call_id": f["call_id"]})
        if after and f["them"]:
            await cloud.ask("POST", "/lessons", {"mix": f["mix"], "kind": "example", "before": f["them"],
                                                 "after": after, "source": "you"})
    if found:
        await cloud.ask("POST", "/fixes/done", {"done": [{"call_id": f["call_id"], "n": f["n"]} for f in found]})
    return len(found)


async def duel(mix: str, them: str, now: str, new: str) -> int:
    """1 if the new reply wins, -1 if it loses, 0 if they are equal. Asked in both orders, and a grader who
    changes its mind with the order doesn't count: one-way judging mostly measured which reply came first."""
    if now == new:
        return 0
    prompt = DUEL.format(spoken=assistant.speak_as(mix))
    one, two = await asyncio.gather(ask(prompt, f"They say: {them}\nReply 1: {now}\nReply 2: {new}", 5),
                                    ask(prompt, f"They say: {them}\nReply 1: {new}\nReply 2: {now}", 5))
    votes = (one.strip()[:1], two.strip()[:1])
    return {("2", "1"): 1, ("1", "2"): -1}.get(votes, 0)


async def real_moments(mix: str, seen: set[str]) -> list[str]:
    """Things people really said to the owner in this mix, that the lessons being tested have not seen."""
    calls = [c for c in (await cloud.ask("GET", "/calls") or {}).get("calls", []) if c["mix"] == mix][:6]
    found = await asyncio.gather(*(cloud.ask("GET", f"/calls/{c['id']}") for c in calls))
    said = [l["text"] for c in found if c for l in c["lines"] if l["who"] != "Maya" and len(l["text"].split()) >= 3]
    return [t for t in dict.fromkeys(said) if t not in seen]


async def trial(mix: str, trying: list[dict]) -> tuple[int, int]:
    """Maya with the new examples against Maya as she is, on moments neither has seen."""
    async def one(them):
        now, new = await asyncio.gather(assistant.answer(mix, them), assistant.answer(mix, them, trying))
        return await duel(mix, them, now, new)
    moments = await real_moments(mix, {l["before"] for l in trying})
    if len(moments) < 6:
        return 0, 0
    moments = moments[:8] * 2  # twice, since the same line gets a different reply each time
    results = await asyncio.gather(*(one(them) for them in moments), return_exceptions=True)
    results = [r for r in results if isinstance(r, int)]
    return results.count(1), results.count(-1)


async def test_lessons(lessons: list[dict]) -> int:
    """Try what is waiting, and let only clear winners through."""
    passed = 0
    waiting = [l for l in lessons if l["status"] == "waiting" and casual.language(l["mix"])]

    for l in [l for l in waiting if l["kind"] == "swap" and l["seen"] >= SEEN_ENOUGH][:MOST_TESTED]:
        prompt = SWAP.format(name=casual.language(l["mix"]), before=l["before"], after=l["after"])
        votes = await asyncio.gather(*(agrees(prompt, "Yes or no?", model) for model in (GRADER, assistant.MODEL, "gemma4")))
        yes = sum(votes)
        good = yes * 2 > len(votes)  # most of them: the owner still has the last word on it
        passed += good
        await cloud.ask("POST", f"/lessons/{l['id']}", {"status": "suggested" if good else "rejected",
                                                       "wins": yes, "losses": len(votes) - yes})

    for name in {casual.language(l["mix"]) for l in waiting}:
        batch = [l for l in waiting if l["kind"] == "example" and casual.language(l["mix"]) == name]
        if len(batch) < BATCH:
            continue
        batch = batch[:MOST_TESTED]
        wins, losses = await trial(batch[0]["mix"], batch)
        better = clear_win(wins, losses)
        passed += len(batch) if better else 0
        log.info("%s: %d lessons won %d and lost %d", name, len(batch), wins, losses)
        for l in batch:
            await cloud.ask("POST", f"/lessons/{l['id']}", {"status": "suggested" if better else "rejected", "wins": wins, "losses": losses})
    return passed


async def learn() -> None:
    """One turn of the loop. Safe to call at any time: turns never overlap, and a call in progress is left alone."""
    async with running:
        fixes = await take_fixes()
        passed = await test_lessons(await refresh())
        if fixes or passed:
            await refresh()
        log.info("learned %d corrections and %d tested lessons", fixes, passed)
