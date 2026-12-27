"""How each language mix really sounds between people who know each other.

The owner's own answers (style.py) and corrections decide it. Without them Maya speaks plainly.
"""
import json
import re

import config

STORE = config.DATA_DIR / "lessons.json"  # the last lessons fetched, so a call never waits for the store

# language mixes the app offers; each is an Indian language spoken with English
MIXES = {"Tanglish": "Tamil", "Manglish": "Malayalam", "Hinglish": "Hindi", "Tenglish": "Telugu",
         "Kanglish": "Kannada", "Benglish": "Bengali"}

LANGUAGES = set(MIXES.values())

# once the owner has shown how they talk in this mix
LIKE_ME = """
- My own answers above are the only guide to my style. Use the same words, short forms and amount of English. Don't add
  slang, filler or pet words that aren't in them.
- Spoken, never like a book, a news reader or a translation. Write each word worn down the way the mouth says it at
  home, endings swallowed and sounds run together, even where a careful writer would spell it in full.
- Call them "you" the way they call me: तू, तुम or आप, তুই or তুমি, നീ or നിങ്ങൾ, நீ or நீங்க. Never switch."""
# until then, and in any mix nobody has shown her
PLAIN = """
- You haven't heard me talk in this mix yet. Keep to simple, neutral, everyday speech that nobody would find odd:
  common words, short sentences. No slang, no pet words, nothing bookish either. When unsure of a word, take the plainest.
- Call them "you" the way they call me. If you can't tell, use the respectful form."""

SAY_AGAIN = re.compile(r"clear-?ஆ|தெளிவா|புரியல|திருப்பி சொல்ல|கே[டக]்?க மாட்ட|say (?:that|it) again|(?:can.?t|didn.?t) (?:hear|catch|get)|"
                       r"വ്യക്തമായി|മനസ്സിലായില്ല|കേൾക്കുന്നില്ല|फिर से बोल|समझ नहीं|सुनाई नहीं|అర్థం కాలేదు|వినపడ|ಅರ್ಥ ಆಗ್ಲಿಲ್ಲ|বুঝতে পারি", re.I)
MOST_LEARNED = 10  # lessons shown to the model at once: more would slow every reply


def language(mix: str) -> str:
    """The Indian language in a mix, by its nickname or its own name. Empty for English and for mixes of several."""
    name = MIXES.get(mix, mix)
    return name if name in LANGUAGES else ""


def lessons(mix: str, kind: str) -> list[dict]:
    """The live lessons for a mix, the owner's own first, then the newest."""
    try:
        found = json.loads(STORE.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return []
    found = [l for l in found if l["status"] == "live" and l["kind"] == kind and language(l["mix"]) == language(mix)
             and (language(mix) or l["mix"] == mix)]
    return sorted(found, key=lambda l: (l["source"] != "you", -l["changed"]))


def guide(mix: str, trying: list[dict] = ()) -> str:
    """What the model is told about this mix. [trying] are lessons being tested."""
    learned = [*trying, *lessons(mix, "example")][:MOST_LEARNED]
    # "say it again" was right for one unclear moment. Shown on every turn, it becomes her answer to clear questions too
    learned = [l for l in learned if not SAY_AGAIN.search(l["after"])]
    shown = "\n".join(f"Them: {l['before']} -> {l['after']}" for l in learned if l["before"])
    shown = f"\nWhat I would really say (closest to me, follow these first):\n{shown}" if shown else ""
    if not mix or mix == "English":
        return shown
    import style
    name, mine = language(mix), style.of(mix)
    script = f"\n- {name} words always in {name} script, never spelled in English letters: my voice can't read those." if name else ""
    if not mine:
        return PLAIN + script + shown
    share = round(mine["english"] * 10) * 10
    forms = ", ".join(f"{own} (never {book})" for book, own in list(mine["forms"].items())[:12])
    return (LIKE_ME + script + f"\n- About {share}% of my words are English, and I say around {mine['words']} words at a time."
            + (f"\n- My short forms: {forms}." if forms else "") + shown)


# everyday words that show a line was spelled in English letters. None of them is an English word
SPELLED = {
    "Hindi": "kya kyun kyu nahi nahin hai hain tha thi arre yaar kuch kaisa kaise mera tera tumhare raha rahi accha",
    "Tamil": "enna illa naan nee eppadi romba saptiya iruken irukku pannitu sollu ponga vaanga theriyala konjam",
    "Malayalam": "enna entha onnumilla njan nee evideya alla undo ippo kazhicho sheri engane irikkunnu",
    "Telugu": "enti nenu nuvvu ela ledu undi chesthunnav bagundi tinnava avunu ikkada cheppu",
    "Kannada": "yenu nanu neenu hegidiya illa ide madtidiya oota ayta gottilla swalpa houdu",
    "Bengali": "ki keno ami tumi tui kemon achho khabar bhalo korchis korcho hocche accha",
}


def spelled_out(text: str, mix: str) -> bool:
    """Whether the Indian words came out in English letters, which the voice reads as broken English."""
    words = re.findall(r"[a-z]+", text.lower())
    return sum(w in SPELLED.get(language(mix), "").split() for w in words) >= 2


def loosen(text: str, mix: str) -> str:
    """The line in the owner's own short forms, and without letters from scripts nobody here uses."""
    import style
    text = re.sub(r"\s*[\u0370-\u06ff\u3040-\u9fff\uac00-\ud7af]+", "", text)
    swaps = {**style.of(mix).get("forms", {}), **{l["before"]: l["after"] for l in lessons(mix, "swap")}}
    if not swaps:
        return text
    words = "|".join(re.escape(w) for w in sorted(swaps, key=len, reverse=True))
    # \b breaks inside Indian words, where vowel signs aren't letters, so look for real edges
    return re.sub(rf"(?<![^\s\"'(,.!?])(?:{words})(?=[\s,.!?।\"')]|$)", lambda m: swaps[m[0]], text)
