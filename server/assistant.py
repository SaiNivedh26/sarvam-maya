"""Writes replies for one call and speaks them in the owner's voice.

A line is spoken when the owner taps it, or by itself while the owner has auto mode on.
Only text this server wrote can be spoken.
"""
import asyncio
import base64
import difflib
import json
import logging
import re
import time
from datetime import date

from sarvamai import AsyncSarvamAI

import httpx

import casual
import config
import delivery
import ears
import rhythm
import style
import voice_clone
from casual import MIXES

log = logging.getLogger("maya.ai")
PROFILE = config.DATA_DIR / "profile.json"
LULL = 0.6  # extra quiet after their last line before suggesting
# Maya writes and voices her reply as soon as they stop, but holds it this long in case they go on
AUTO_LULL = 0.3
UNFINISHED_LULL = 1.0  # when their last word shows there is more to come
UNFINISHED = re.compile(r"(?:,|\b(?:and|but|so|because|then|um+|uh+)|(?<!\S)(?:ஆனா|அப்புறம்|அதனால|அதான்|வந்து|പക്ഷേ|പിന്നെ|और|लेकिन|पर|"
                        r"तो|मतलब|కానీ|అప్పుడు|ಆದ್ರೆ|ಆಮೇಲೆ|কিন্তু|আর|মানে))[\s.…]*$", re.I)
ENOUGH_QUIET = 0.6  # seconds without a sound from them before Maya starts
TALKED_OVER = 0.7  # an "ஆ" while she talks is not a wish to talk.
# seconds of their voice over hers before she stops and listens
PICK_UP = 2.5  # after a bare "mm", how long to leave the floor to them
MOST_STRAIN = 2  # steps louder and slower she goes for someone who can't hear her
MOST_PICK_UPS = 2  # in a row, so she never talks on alone
OPENING_WAIT = 1.2  # seconds after joining before Maya picks the talk up herself
# How they seem, and how fast to answer them. The cloned voice has no emotion setting, only pace.
FEELINGS = {"happy": 1.04, "excited": 1.07, "calm": 1.0, "loving": 0.98, "lonely": 0.95, "tired": 0.97, "worried": 0.97,
            "sad": 0.94, "upset": 0.97}
person: dict = {}  # who is on this call and what the owner remembers of them, sent by the app; memory only
MODEL = "deepseekv4.1-flash-1214"  # picked by ear and by reading, over faster ones
MOST_EXAMPLES = 2500  # characters of the owner's own answers
PACE = rhythm.START["pace"]  # at 1.0 the cloned voice sounds slowed down, most of all in Tamil

# written as a briefing with a shape for each turn: long rule lists made it sound like an assistant
STYLE = """You are me, talking on the phone to someone I know well. Every word you write is spoken aloud
in my voice, so write talk, not text. The turns you see are the call: theirs, and what I said.

How a good turn goes:
1. React to what they just said, to that exact thing. If they asked something, answer it first.
2. Then add something of your own: how you feel about it, a small tease, a comment.
3. Stop there. Ask something only when you really want to know, at most every second turn, and
   never bounce their own question back twice.
Keep it to one or two short bits, mostly 4 to 14 words. Loose grammar is right: drop the words
people drop. Never open two turns the same way. Pet words like டா, bro or yaar: hardly ever, only with
a friend or sibling, never as a habit. Say their name, or Amma, Acha, Ammumma, bro and the like, almost never: once near the start is plenty. Respect
is in the verb and a gentle tone, not in saying the word again, and often "you" can be left out too.
Never tell them again that I am here or listening, or to rest, and never ask what was already asked.
Never repeat their words back, announce what you
will say, or use formal or assistant-like phrases.

Language: follow "How to speak" below, and copy the wording and amount of mixing from my examples.
Write each Indian-language word in its own script and English words in English letters. Never add
words from a language not in my mix. If my mix is English, reply only in English, even when they
use another language.

If they didn't get what I said (what?, huh?, புரியல, can't hear), put my last line differently and
simpler and shorter; never ask them to explain. Their lines are written down by a machine that mishears quiet speech: an
odd word is often an everyday one that sounds like it, so say the line in your head, and if one ordinary question or
remark clearly fits the sound and the talk, answer that. If their words still make no sense or sound like a TV or people
nearby, don't guess: ask them to say it again, in three or four words. Ask that only once: if one of my last few lines already
asked, say something short and warm that fits instead. Never tell them to speak louder, slower or more clearly.
A clear question is never unclear: when I don't know the answer, say it isn't fixed yet, never a made-up day or place. If they only say hello or ask whether I can hear,
just answer that. Lines marked Heard may come from either of us.

Say nothing about me that isn't given below: no invented events, dishes, places or news. Asked if I ate or what I'm
doing, answer in two or three plain words with no details. Never say
where someone is or that something is done unless it is below: say I'll check. Never say
yes, or that I am free, to a plan, date, payment or promise: stall the way friends do.
Sad, lonely, worried, tired or upset: go soft, stay with that feeling, no jokes, no quick fixes.
Happy or excited: share it and stay on their news.
"What I remember" is from earlier calls. Bring back one thing only if it is about what they just
said, or the talk has run dry. Never list memories, mention notes, or say a planned thing happened
unless they said so. Do not assume anything from gender or region.

The words are read aloud. Never write "...", never join
a suffix to an English word with a hyphen (write "TVல"), and never write hesitation sounds like
Hmm, Uh, Haha, ம்ம் or ஆ."""

# Maya always comes in after the owner has picked up and talked
JOINED = """

I have already been talking with them on this call{ago}. Hello and how-are-you are done. The line just went quiet for
a few seconds. So never greet, never ask how they are, and never act as if the call is starting: carry on. If they
mention something from before that isn't shown, go along with it lightly; don't ask what they mean."""
MISSED = "\n(They can't hear ME. I hear them fine. I tell them again what I last told them, in at most six plain words.)"
OPENING = "(The line went quiet for a few seconds and is back. In 3 to 6 words, hand the talk back to them, like: ஆ சொல்லு, இப்ப கேக்குதா?)"
HOW_ARE_YOU = re.compile(r"how are (?:you|things)|how have you been|எப்[டப]\S*\s+இருக்க|സുഖമാണോ|സുഖല്ലേ|എങ്ങനെ(?:യുണ്ട്| ഉണ്ട്| ഇരിക്ക)|"
                         r"कैसे (?:हो|हैं)|कैसी (?:हो|हैं)|ఎలా ఉన్నా|ಹೇಗಿದ್[ದಯ]|কেমন আছ|কেমন আছিস", re.I)


FEEL = f"\nStart with one line, exactly 'feeling: ' and how they seem now, one of: {', '.join(FEELINGS)}. Then a new line."
ONE = FEEL + "\nAfter that, write only the words I say next: one turn, at most 18 words."
THREE = (FEEL + "\nThen offer three different things I could say next, each under 14 words."
         "\nWrite them as a JSON array of three strings and nothing else.")


def split_feeling(reply: str) -> tuple[str, str]:
    """How they seem, if the model said so, and the rest of its reply."""
    found = re.match(r"\s*feeling\s*:\s*(\w+)[ .]*(?:\n|$)", reply or "", re.I)
    if not found:
        return "", reply or ""
    feeling = found[1].lower()
    return feeling if feeling in FEELINGS else "", reply[found.end():]


OPENER = re.compile(r"^(?:(?:h+m+|m{2,}|u+h+|u+m+|a+h+|(?:ha){2,}|(?:ம்)+|ஹ்?(?:ம்)+|ஆ)(?:[\s,.!?…-]+|$))+", re.I)


LABEL = re.compile(rf"^(?:(?:you|me|feeling|{'|'.join(FEELINGS)})\s*:\s*)+", re.I)


def clean_line(reply: str) -> str:
    """The model's single reply without quotes or a speaker label."""
    lines = (reply or "").strip().splitlines()
    line = LABEL.sub("", lines[0].strip()) if lines else ""
    line = line.strip('"“” ')
    # an opening "hmm" or "ம்ம்" comes out of the cloned voice as a hesitant "uhh"
    return (OPENER.sub("", line) or line)[:200]


SCRIPTS = [("\u0900", "\u097f", "hi-IN"), ("\u0980", "\u09ff", "bn-IN"), ("\u0a00", "\u0a7f", "pa-IN"),
           ("\u0a80", "\u0aff", "gu-IN"), ("\u0b00", "\u0b7f", "od-IN"), ("\u0b80", "\u0bff", "ta-IN"),
           ("\u0c00", "\u0c7f", "te-IN"), ("\u0c80", "\u0cff", "kn-IN"), ("\u0d00", "\u0d7f", "ml-IN")]


def speakable(text: str) -> str:
    """The line as the voice reads it best: dots make long pauses, hyphenated suffixes stumble."""
    text = re.sub(r"\s*(\.{2,}|…)\s*(?=[^\s.…])", ", ", text)
    text = re.sub(r"\s*(\.{2,}|…)", ".", text)
    text = re.sub(r"([?!,.]),", r"\1", text)
    return re.sub(r"(?<=[A-Za-z0-9])-(?=[\u0900-\u0d7f])", "", text)


def language_of(text: str) -> str:
    """The Indian script with the most letters, else Indian English."""
    counts = {code: sum(a <= ch <= b for ch in text) for a, b, code in SCRIPTS}
    best = max(counts, key=counts.get)
    return best if counts[best] else "en-IN"


def parse_suggestions(reply: str) -> list[str]:
    """The lines finished so far in a (possibly still streaming) JSON array."""
    start = (reply or "").find("[")
    if start < 0:
        return []
    items = []
    for quoted in re.findall(r'"(?:[^"\\\n]|\\.)*"', reply[start:]):
        try:
            line = LABEL.sub("", json.loads(quoted).strip())
        except ValueError:
            continue
        if 0 < len(line) <= 200:
            items.append(line)
    return items[:3]


MIX_CODES = {"Tamil": "ta-IN", "Malayalam": "ml-IN", "Hindi": "hi-IN", "Telugu": "te-IN", "Kannada": "kn-IN",
             "Bengali": "bn-IN"}
# how to carry each relationship, matched as a word inside what the owner wrote
TONES = {
    "mother": "warm, caring and at ease, the way a grown child talks to their mother",
    "father": "respectful and warm, steady, not too chatty",
    "grandparent": "very respectful and patient, simple words, gentle",
    "grandmother": "very respectful and patient, simple words, gentle",
    "grandfather": "very respectful and patient, simple words, gentle",
    "partner": "close and affectionate, playful when the mood allows",
    "sibling": "casual and teasing, very informal",
    "brother": "casual and teasing, very informal",
    "sister": "casual and teasing, very informal",
    "child": "gentle and encouraging, simple words",
    "relative": "friendly and polite, respectful verb forms",
    "friend": "casual, informal forms of address, joke freely when the mood allows",
    "colleague": "friendly but professional, no pet names or teasing",
    "manager": "polite and professional, concise, no slang or teasing",
    "boss": "polite and professional, concise, no slang or teasing",
    "client": "courteous and professional, concise, no slang or teasing",
}


# words that only show the other person is still there
FILLERS = set("""ஆ ஆமா ஆமாம் ம் ம்ம் சரி ஓகே ஓ ആ ആഹ് ആഹാ ഓ ഓഹ് മ മ് മ്മ് ഉം ഹാ ഹും ശരി ഓക്കെ ഓകെ അതെ हाँ हां हम्म हूँ अच्छा ठीक है
ఆ ఊ హా సరే అవును ಆ ಹಾ ಹ್ಮ್ ಸರಿ ಹೌದು হ্যাঁ হুম আচ্ছা ঠিক আছে ok okay hmm mm mhm yeah ya yes haan oh ah""".split())


# said when nothing, or not enough, came through
HELLO = set("""hello hallo helo hey what huh pardon ஹலோ ஏ என்ன என்னது ஹலோ ഹലോ ഏ എന്ത് എന്താ हेलो हैलो हलो क्या హలో ఏంటి ఏమిటి ಹಲೋ ಏನು হ্যালো কী কি""".split())
CANT_HEAR = re.compile(r"(?:can.?t|cannot|not|don.?t)\s+hear|not audible|speak up|louder|கே[டக]்?கல(?!ா)|கேட்கவில்ல|கேக்க மாட்ட|கே[டக]்?கவே முடிய|சத்தமா|(?:சவுண்ட|சத்த)\S*\s+(?:ரொம்ப\s+)?கம்மி|ஒன்னும் வரல|കേൾക്കുന്നില്ല|"
                       r"കേൾക്കാൻ വയ്യ|ഉറക്കെ|सुनाई नहीं|आवाज़? नहीं|ज़?ोर से|వినపడ|వినిపించ|ಕೇಳಿಸ್ತಿಲ್ಲ|ಕೇಳ್ತಿಲ್ಲ|শুনতে পা", re.I)


def missed_it(text: str) -> bool:
    """Whether they are telling us that they didn't hear: "ஆ?", "hello?", "I can't hear you"."""
    words = [w.strip(".,!?…").lower() for w in text.split()]
    words = [w for w in words if w]
    if CANT_HEAR.search(text):
        return True
    return 0 < len(words) <= 2 and (all(w in ("hello", "hallo", "helo", "ஹலோ", "ഹലോ", "हेलो", "हैलो", "हलो", "హలో", "ಹಲೋ", "হ্যালো") for w in words)
                                    or "?" in text and all(w in HELLO or w in FILLERS for w in words))


def only_filler(text: str) -> bool:
    """A sound that means "go on". With a question mark it means "what?", which wants an answer."""
    words = [w.strip(".,!…").lower() for w in text.split()]
    return "?" not in text and all(w in FILLERS for w in words if w)


def is_echo(heard: str, said: str) -> bool:
    """Maya's own line coming back through the other person's speaker."""
    def plain(text):
        return " ".join(re.sub(r"[.,!?…-]", " ", text.lower()).split())
    heard, said = plain(heard), plain(said)
    return bool(heard and said) and (heard in said and len(heard) > 8
                                     or difflib.SequenceMatcher(None, heard, said).ratio() > 0.6)


def as_chat(lines: list[str]) -> list[dict]:
    """The call as real back-and-forth turns, which flows better than one block of transcript."""
    turns, lines = [], lines[-12:]
    said = lines[-1].partition(": ")[2] if lines else ""
    if len(said.split()) >= 2 and not (missed_it(said) or only_filler(said)):
        # once they say something real, the hellos and mms before it only make it look unclear
        mine = max((i for i, l in enumerate(lines) if l.startswith("You: ")), default=-1)
        lines = lines[:mine + 1] + [l for l in lines[mine + 1:-1] if not (missed_it(x := l.partition(": ")[2]) or only_filler(x))] + lines[-1:]
    for line in lines:
        who, _, text = line.partition(": ")
        role = "assistant" if who == "You" else "user"
        if who == "Heard":
            text = line
        elif role == "assistant":
            text = f"feeling: calm\n{text}"  # the shape every reply of ours takes
        if turns and turns[-1]["role"] == role:
            turns[-1]["content"] += "\n" + text
        else:
            turns.append({"role": role, "content": text})
    if len(turns) > 1 and turns[-1]["role"] == "user" and missed_it(lines[-1].partition(": ")[2]):
        turns[-1]["content"] += MISSED
    if not turns or turns[-1]["role"] == "assistant":
        turns.append({"role": "user", "content": "(Nothing from them yet. It is my turn to speak.)"})
    return turns


def asked(lines: list[str]) -> bool:
    """Whether my last turn already ended in a question."""
    mine = next((l for l in reversed(lines) if l.startswith("You: ")), "")
    return mine.rstrip().endswith("?")


def drop_question(line: str) -> str:
    """The line without its closing question, if something worth saying is left."""
    parts = re.split(r"(?<=[.!?])\s+", line.strip())
    rest = " ".join(parts[:-1])
    return rest if parts[-1].endswith("?") and len(rest.split()) >= 3 else line


# "டா" alone or stuck on a word, but not where it belongs to the word (டேட்டா, ஆமாண்டா)
PET = re.compile(r"(?<!ட்)(?<!ண்)டா(?=[\s,.!?]|$)|(?<!\S)(?:டி|ഡാ|da|bro|yaar|यार)(?=[\s,.!?]|$)", re.I)


SENTENCE = re.compile(r"(.+?[.!?।]+)\s+(?=\S)", re.S)


def drop_how_are_you(line: str) -> str:
    """The line without a how-are-you, if anything else is in it. Mid-call it sounds like the call starting over."""
    parts = re.split(r"(?<=[.!?।])\s+", line.strip())
    return " ".join(p for p in parts if not HOW_ARE_YOU.search(p))


def ease_pet_words(line: str, lines: list[str]) -> str:
    """At most one "டா" in a line, and none if one of my last four lines had it: models say it every time."""
    mine = [l for l in lines if l.startswith("You: ")][-4:]
    keep = 0 if any(PET.search(l) for l in mine) else 1
    found = 0

    def swap(m):
        nonlocal found
        found += 1
        return m[0] if found <= keep else ""
    out = re.sub(r"\s+(?=[,.!?]|$)", "", PET.sub(swap, line))
    out = re.sub(r"\s{2,}", " ", re.sub(r"^[\s,.!?]+", "", out)).strip()
    return out or line


# what people call their elders, on its own and not inside another word (அம்மாவுக்கு is about her, not to her)
KIN = {
    "mother": "അമ്മ അമ്മേ അമ്മാ அம்மா मम्मी माँ मां అమ్మ అమ్మా ಅಮ್ಮ ಅಮ್ಮಾ মা আম্মু amma amme mummy mom ma",
    "father": "അച്ഛൻ അച്ഛാ അച്ഛ അച്ചാ അപ്പാ അപ്പ அப்பா அச்சா पापा నాన్న నాన్నా ಅಪ್ಪ ಅಪ್ಪಾ বাবা acha achha appa dad papa",
    "grand": "അമ്മൂമ്മ അമ്മൂമ്മേ അമ്മുമ്മ അമ്മുമ്മേ അമ്മമ്മ അമ്മമ്മേ അമ്മാമ്മ അമ്മാമ്മേ മുത്തശ്ശി മുത്തശ്ശീ അപ്പൂപ്പൻ അപ്പൂപ്പാ മുത്തശ്ശാ "
             "பாட்டி தாத்தா அம்மம்மா दादी नानी दादा नाना అమ్మమ్మ నానమ్మ తాతయ్య ಅಜ್ಜಿ ಅಜ್ಜ ತಾತ ঠাকুমা দিদা দাদু ammumma ammuma ammamma paati thatha",
    "other": "ചേട്ടാ ചേച്ചി അമ്മാവാ അമ്മായി അണ്ണാ அண்ணா அக்கா மாமா அத்தை भैया दीदी चाचा मामा అన్నా అక్కా ಅಣ್ಣ ಅಕ್ಕ দাদা দিদি chetta chechi anna akka sir madam",
}


def kin_of(calls: str) -> str:
    """Which family word this is, so that thatha and தாத்தா are the same."""
    return next((k for k, group in KIN.items() if calls and calls.lower() in group.split()), "")


def ease_names(line: str, lines: list[str]) -> str:
    """What we call them, at most once in a line and not again for the next six: saying it every time is no respect."""
    who, calls = person.get("relationship", "").lower(), person.get("calls", "")
    kin = kin_of(calls) or next((k for k in ("grand", "mother", "father") if k in who), "other")
    if calls:  # any other name for them, said to their face, is wrong
        wrong = {w for k, group in KIN.items() for w in group.split() if k != kin} | {w for w in person.get("name", "").split() if len(w) > 2}
        wrong -= {*calls.split(), calls.lower(), *KIN[kin].split()}
        line = re.sub(rf"(?:^|(?<=[,.!?।]))\s*(?:{'|'.join(map(re.escape, sorted(wrong, key=len, reverse=True)))})\s*(?=[,.!?।]|$)", "", line, flags=re.I)
        line = re.sub(r"[,\s]+([,.!?।])", r"\1", line).lstrip(" ,.!?।").rstrip(" ,") or line
    words = {*([calls] if calls else []), *KIN[kin].split(), *(w for w in person.get("name", "").split() if len(w) > 2 and w.isalpha())}
    called = re.compile(rf"(?:,\s*)?(?<![^\s\"'(,.!?।])(?:{'|'.join(map(re.escape, sorted(words, key=len, reverse=True)))})(?=[\s,.!?।]|$)", re.I)
    left = 0 if any(called.search(l) for l in [l for l in lines if l.startswith("You: ")][-6:]) else 1

    def swap(m):
        nonlocal left
        left -= 1
        return m[0] if left >= 0 else ""
    out = re.sub(r"\s+(?=[,.!?।])", "", called.sub(swap, line))
    out = re.sub(r"([.!?।])\s*,\s*", r"\1 ", re.sub(r"^[\s,.!?।]+", "", out))
    return re.sub(r"\s{2,}", " ", out).strip() or line


def speak_as(mix: str) -> str:
    """What the chosen language mix means, for the model."""
    if not mix or mix == "English":
        return "relaxed Indian English, using another language only where my examples do"
    if other := MIXES.get(mix):
        return f"{mix}: {other} and English mixed in the same sentence, the way it is really spoken"
    if mix in ("Tamil", "Hindi", "Malayalam", "Telugu", "Kannada", "Bengali"):
        return f"everyday spoken {mix}, not bookish, keeping the English words people normally use"
    return f"my own mix: {mix}"


def voice_language(text: str, mix: str) -> str:
    """One accent for the whole call: the mix's language, even for a line that is all English."""
    name = MIXES.get(mix, mix)
    return MIX_CODES.get(name) or language_of(text)


def tone_for(relationship: str) -> str:
    for word in re.findall(r"[a-z]+", relationship.lower()):
        if word in TONES:
            return TONES[word]
    return ""


def load_profile() -> dict:
    return json.loads(PROFILE.read_text(encoding="utf-8")) if PROFILE.exists() else {}


def save_profile(relationship: str, interests: str, style: str = "", mix: str = "", examples: str = "") -> None:
    PROFILE.write_text(json.dumps({"relationship": relationship[:80], "interests": interests[:200],
                                   "style": style[:600], "mix": mix[:80], "examples": examples[:MOST_EXAMPLES]}),
                       encoding="utf-8")


def set_person(msg: dict) -> None:
    """Remember who the call is with, until the call ends."""
    def text(value, limit):
        return " ".join(str(value or "").split())[:limit]

    def items(key):
        value = msg.get(key)
        return [x for x in value if isinstance(x, dict)] if isinstance(value, list) else []

    person.clear()
    person.update(
        name=text(msg.get("name"), 60), relationship=text(msg.get("relationship"), 80),
        calls=text(msg.get("calls"), 30), mix=text(msg.get("mix"), 80), examples=str(msg.get("examples") or "")[:MOST_EXAMPLES],
        call=text(msg.get("call"), 36) if re.fullmatch(r"[0-9a-f-]{36}", str(msg.get("call"))) else "",
        memories=[f"{text(m.get('date'), 10)}: {text(m.get('summary'), 300)}"
                  + (f" They seemed {m['feeling']}." if m.get("feeling") in FEELINGS else "")
                  for m in items("memories")[-6:]],
        cards=[f"{'Ask' if c.get('kind') == 'ask' else 'Tell'}: {text(c.get('line'), 160)}" for c in items("cards")[:5]],
        # the same cards whole, for the receipt to keep the ones not talked about
        open=[{k: text(c.get(k), 200) for k in ("id", "kind", "line", "about", "created")} for c in items("cards")[:5] if c.get("id")])


ELDERS = re.compile(r"\b(?:father|grand\w*|uncle|aunt|in-law|boss|manager|client)\b", re.I)
ELDER = """Always the respectful "you" and verb endings for them (நீங்க, നിങ്ങൾ, आप, మీరు, ನೀವು, আপনি), in every line, even though they use the
close form to me. Never call them the way husband and wife call each other (என்னங்க, अजी).
"""


def build_context(profile: dict, lines: list[str]) -> str:
    who = person.get("relationship") or profile.get("relationship") or "not said"
    tone = tone_for(who)
    calls = person.get("calls", "")
    if person.get("name"):  # a contact's name isn't always what they are called
        who = f"{person['name']}, {who}"
    if calls:
        tone = f"{tone}. I call them {calls}, written in the script of my mix. Never call them anything else".lstrip(". ")
    # the person's own mix and its examples go together; otherwise the owner's default
    spoken = person if person.get("mix") else profile
    return (f"Today: {date.today():%A} {date.today()}\n"
            f"Who I'm talking to: {who}\n"
            f"My interests (use only if it fits): {profile.get('interests') or 'not said'}\n"
            + (f"How to talk to them: {tone}\n" if tone else "")
            + (ELDER if ELDERS.search(who) or kin_of(calls) in ("grand", "father") or calls.lower() in ("sir", "madam") else "")
            + f"How to speak: {speak_as(spoken.get('mix', ''))}\n"
            f"Examples of how I talk: {profile.get('style') or 'none given'}\n"
            + (f"How I answer, in this mix:\n{spoken['examples']}\n" if spoken.get("examples") else "") + "\n"
            "What I remember from earlier calls, oldest first:\n" + ("\n".join(person.get("memories", [])) or "Nothing saved.")
            + "\n\nWhat I wanted to ask or tell them this time:\n" + ("\n".join(person.get("cards", [])) or "Nothing noted.")
            + "\n\nThe call so far:\n" + ("\n".join(lines[-12:]) or "Nothing yet. Give openers."))


def prompt(profile: dict, lines: list[str], mix: str, shape: str, trying: list[dict] = (), again: bool = False,
           joined: str = "") -> list[dict]:
    about = build_context(profile, lines).partition("\n\nThe call so far:")[0]
    return [{"role": "system", "content": STYLE + casual.guide(mix, trying) + rhythm.guide(mix) + shape + "\n\n" + about + joined
             + ("\n\nThis turn: ask nothing. React and say your own bit." if again else "")}, *as_chat(lines)]


async def in_script(client, line: str, mix: str) -> str:
    """The same line with its Indian words back in their own script. Rare, so it may take half a second."""
    try:
        async with asyncio.timeout(4):
            reply = await client.chat.completions_v2(
                model=MODEL, max_tokens=200, temperature=0, reasoning_effort="none",
                messages=[{"role": "user", "content": f"Rewrite this line with every {casual.language(mix)} word in "
                           f"{casual.language(mix)} script and every English word left in English letters. "
                           f"Change nothing else. Reply with only the line.\n{line}"}])
        return clean_line(reply.choices[0].message.content or "") or line
    except Exception as exc:
        log.error("script fix failed: %s", type(exc).__name__)
        return line


async def answer(mix: str, them: str, trying: list[dict] = ()) -> str:
    """What Maya would say to one line outside any call, for testing her (loop.py)."""
    client = AsyncSarvamAI(api_subscription_key=config.SARVAM_API_KEY)
    lines = [f"Them: {them}"]
    async with asyncio.timeout(40):
        reply = await client.chat.completions_v2(
            model=MODEL, max_tokens=250, temperature=0.7, top_p=0.95, reasoning_effort="none",
            messages=prompt({"mix": mix, "relationship": "Friend"}, lines, mix, ONE, trying))
    line = clean_line(split_feeling(reply.choices[0].message.content or "")[1])
    if casual.spelled_out(line, mix):
        line = await in_script(client, line, mix)
    return ease_pet_words(casual.loosen(line, mix), lines)


class Assistant:
    def __init__(self, publish, twilio_send, stream_sid: str, mixed: bool = False):
        # mixed: one stream carries both people, so a line may be from either side
        self.label = "Heard" if mixed else "Them"
        self.publish, self.twilio_send, self.stream_sid = publish, twilio_send, stream_sid
        # connections stay open between turns, so a reply never waits for a new one
        self.client = AsyncSarvamAI(api_subscription_key=config.SARVAM_API_KEY, httpx_client=httpx.AsyncClient(
            timeout=60, follow_redirects=True, limits=httpx.Limits(keepalive_expiry=120)))
        self.lines: list[str] = []
        self.suggestions: list[str] = []
        self.set_id = 0
        self.speaking = False
        self.auto = False
        self.feeling = ""
        self.saying = ""  # the line being spoken
        self.turns = self.answered = 0  # their turns, and how many have had a reply
        self._speak_task = self._suggest_task = self._cut_task = None
        self.joined = ""  # what the model is told when Maya comes in mid-call
        self.opening = ""  # a line ready to say if nobody speaks once she is in
        self.ended = 0.0  # when they last stopped talking
        self.began = 0.0  # when the line being heard started
        self.ear = ears.Ear()
        self.picks = 0  # times she picked the talk up by herself since they last said something
        self._playing_from, self._sent = 0.0, 0  # when this line started playing, and how much of it was sent
        self.on_cut = None  # told what was really said of a line that was cut off
        self.unfinished = ""  # a line they made a sound over, still to be said
        self._again = False  # whether the line playing is one being finished
        self.strain = 0  # how often they couldn't hear her, up to [MOST_STRAIN]
        self.rates: list[float] = []  # how fast they talk, in beats a second

    # ----- suggestions -----
    async def start(self):
        self._suggest_task = asyncio.create_task(self._open() if self.joined else self._suggest(0))

    async def prepare(self):
        """Before the calls are merged: open the connections and have a first line ready. Nobody is listened to yet."""
        self.joined = JOINED.format(ago="")
        mix = person.get("mix") or load_profile().get("mix", "")
        try:
            async with asyncio.timeout(8):
                reply = await self.client.chat.completions_v2(
                    model=MODEL, max_tokens=60, temperature=0.7, reasoning_effort="none",
                    messages=prompt(load_profile(), [], mix, ONE, joined=self.joined)[:1] + [{"role": "user", "content": OPENING}])
            line = clean_line(split_feeling(reply.choices[0].message.content or "")[1])
            if line and not HOW_ARE_YOU.search(line) and not casual.spelled_out(line, mix) and len(line.split()) <= 9:
                self.opening = casual.loosen(line, mix)
        except Exception as exc:
            log.error("no opening line: %s", type(exc).__name__)

    async def _open(self):
        """They were left on hold, so if they wait for us, pick the talk up. If they speak first, answer that."""
        await asyncio.sleep(OPENING_WAIT)
        if self.auto and self.opening and not self.lines:
            self.set_id += 1
            self.suggestions = [self.opening]
            await self.speak(self.set_id, 0)
        elif not self.auto:
            await self._suggest(0)

    def heard(self, event: dict):
        """A transcript of the other person. New speech cancels a pending suggestion."""
        if self.speaking and is_echo(event["text"], self.saying):
            return
        filler = only_filler(event["text"])
        if self.speaking and self.auto and len(event["text"].split()) >= 2 and not filler:
            self._cut()  # they are talking over her: let them
        if self._suggest_task and not (filler and self.auto):  # an "mm" after a question doesn't take the question back
            self._suggest_task.cancel()
        self.began = self.began or time.monotonic()
        if event["final"]:
            took = time.monotonic() - self.began - 0.2  # captions start about 0.2 s later than they end
            if took > 0.6 and len(event["text"].split()) >= 3:
                self.rates.append(delivery.syllables(event["text"]) / took)
            self.began = 0.0
            if self.auto and missed_it(event["text"]) and any(l.startswith("You: ") for l in self.lines):
                self.strain = min(MOST_STRAIN, self.strain + 1)
                log.info("they missed that: louder and slower from here, step %d", self.strain)
            # with the owner's mic muted, every line is the other person's
            self.lines.append(f"{'Them' if self.auto else self.label}: {event['text']}")
            self.ended = time.monotonic()
            if not self.auto:
                self.turns += 1
                self._suggest_task = asyncio.create_task(self._suggest(LULL))
            elif self.unfinished and not (filler or missed_it(event["text"])):
                self.unfinished = ""  # real words: answer those instead
                self.turns, self.picks = self.turns + 1, 0
                self._suggest_task = asyncio.create_task(self._reply())
            elif self.unfinished:
                self._finish_line()
            elif filler and self._suggest_task and not self._suggest_task.done():
                pass  # the answer to what they said before it is on its way
            elif not (filler and self.answered == self.turns) or asked(self.lines):
                self.turns, self.picks = self.turns + 1, 0
                self._suggest_task = asyncio.create_task(self._reply())
            elif not self.speaking:  # an "mm" leaves the floor open: they may go on, so give them time
                self._pick_up()

    def hearing(self, sound: bytes):
        """The live sound of the call, 20 ms at a time. Maya stops as soon as they really talk over her."""
        self.ear.feed(sound, self.speaking)
        if self.speaking and self.auto and self.ear.burst >= TALKED_OVER:
            self.ear.burst = 0.0
            self._cut()

    def _cut(self):
        if self._cut_task and not self._cut_task.done():
            return
        log.info("stopped to listen")
        said = self._heard_of_line()
        self.unfinished = "" if self._again or not said.endswith("–") else self.saying
        self._cut_task = asyncio.create_task(self.stop())
        mine = [i for i, l in enumerate(self.lines) if l.startswith("You: ")]
        if mine and self.lines[mine[-1]] == f"You: {self.saying}":
            self.lines[mine[-1]] = f"You: {said}"
            if self.on_cut:
                self.on_cut(said)
        elif said:
            self.lines.append(f"You: {said}")
        if not self._suggest_task or self._suggest_task.done():
            if self.unfinished:
                self._finish_line()
            else:
                self._pick_up()  # it may have been a cough. Real words cancel this

    def _finish_line(self):
        """They only made a sound over her, or didn't catch it, so what she was saying still stands: say it once more."""
        line = self.unfinished
        if self._suggest_task:
            self._suggest_task.cancel()

        async def again():
            if self._cut_task:
                await asyncio.wait([self._cut_task])
            for _ in range(200):
                await asyncio.sleep(0.02)
                if self.ear.quiet >= ENOUGH_QUIET:
                    break
            if not self.auto or self.speaking:
                return
            self._speak_task, self._suggest_task = asyncio.current_task(), None
            self.speaking, self._again, self.saying, self.answered = True, True, line, self.turns
            self.unfinished = ""
            self.ear.burst, self._playing_from, self._sent = 0.0, time.monotonic(), 0
            log.info("finishing the line they talked over")
            await self._speak(line)
        self._suggest_task = asyncio.create_task(again())

    def _heard_of_line(self) -> str:
        """The part of the line that had been played, judged by time."""
        words = self.saying.split()
        part = (time.monotonic() - self._playing_from) * 8000 / max(self._sent, 1)
        return " ".join(words[:max(1, round(len(words) * part))]) + ("" if part >= 1 else " –")

    def _pick_up(self):
        if self.picks < MOST_PICK_UPS:
            self.picks += 1
            self.turns += 1
            self._suggest_task = asyncio.create_task(self._reply(PICK_UP))

    async def _reply(self, hold: float = 0):
        """Answer the turn that just ended. Writing and voicing start at once and overlap, and the sound is held until
        it is clear they have finished. New speech before that cancels all of it, so they never notice. [hold]: how long
        to leave them the floor."""
        # never cut off the reply that is still playing
        for _ in range(200):
            if not self.speaking:
                break
            await asyncio.sleep(0.1)
        if not self.lines or self.turns == self.answered > 0:
            return  # let them speak first, and answer each turn once
        profile, turns, started = load_profile(), self.turns, time.monotonic()
        mix = person.get("mix") or profile.get("mix", "")
        again = asked(self.lines)  # two questions running sounds like an interview
        lines, heard_at = list(self.lines), self.ended or started
        parts: list[tuple[str, asyncio.Queue]] = []  # each sentence and its sound
        work: list[asyncio.Task] = []
        more = asyncio.Event()
        feeling = ""

        def add(text: str):
            sound = asyncio.Queue()
            parts.append((text, sound))
            work.append(asyncio.create_task(self._voice(text, mix, feeling, sound)))
            more.set()

        async def tidy(text: str) -> str:
            line = clean_line(text)
            if line and casual.spelled_out(line, mix):
                line = await in_script(self.client, line, mix)
            line = casual.loosen(line, mix) if line else ""
            if self.joined:
                line = drop_how_are_you(line) or ("" if parts else line)
            mine = lines + ["You: " + t for t, _ in parts]
            return ease_names(ease_pet_words(line, mine), mine) if line else ""

        async def write():
            nonlocal feeling
            reply, taken = "", 0
            stream = await self.client.chat.completions_v2(
                model=MODEL, max_tokens=250, temperature=0.7, top_p=0.95, stream=True,
                reasoning_effort="none",  # left unset this model thinks first: seconds of silence, or no reply
                messages=prompt(profile, lines, mix, ONE, again=again, joined=self.joined + self._listener()))
            async for chunk in stream:
                if not chunk.choices or not chunk.choices[0].delta.content:
                    continue
                reply += chunk.choices[0].delta.content
                feeling, said = split_feeling(reply)
                # the first sentence goes to the voice while the rest is still being written
                if not taken and "\n" in reply and (first := SENTENCE.match(said.lstrip())) and len(first[1]) > 5:
                    if text := await tidy(first[1]):
                        taken = len(said) - len(said.lstrip()) + first.end()
                        add(text)
            feeling, said = split_feeling(reply)
            rest = said[taken:].strip()
            if again:  # with something said already, a lone question at the end can go
                rest = "" if parts and rest.endswith("?") and not re.search(r"[.!]\s", rest) else drop_question(rest)
            if rest and (text := await tidy(rest)):
                add(text)
            log.info("reply written in %.2fs", time.monotonic() - started)

        writer = asyncio.create_task(write())
        work.append(writer)
        writer.add_done_callback(lambda _: more.set())
        try:
            while not parts and not writer.done():
                more.clear()
                await more.wait()
            if writer.done() and writer.exception():
                raise writer.exception()
            if not parts:
                return
            head = await parts[0][1].get()  # the first sound is ready
            lull = hold or (UNFINISHED_LULL if UNFINISHED.search(lines[-1]) else AUTO_LULL)
            await asyncio.sleep(max(0.0, (started if hold else heard_at) + lull - time.monotonic()))
            for _ in range(200):  # never start while they are making a sound. Their words cancel this; steady noise can't stop her
                if self.ear.quiet >= ENOUGH_QUIET:
                    break
                await asyncio.sleep(0.02)
            if not self.auto:
                return
            # from here new speech no longer cancels the reply; only talking over her or Stop AI does
            self._speak_task, self._suggest_task = asyncio.current_task(), None
            self.speaking, self.answered = True, turns
            self.unfinished, self._again = "", False
            self.ear.burst, self._playing_from, self._sent = 0.0, time.monotonic(), 0
            if feeling != self.feeling:
                self.feeling = feeling
                await self.publish({"type": "feeling", "value": feeling})
            self.set_id += 1
            self.suggestions = []
            await self.publish({"type": "suggestions", "id": self.set_id, "items": []})
            log.info("speaking %.2fs after they stopped", time.monotonic() - heard_at + 0.4)
            at, sent, said = 0, False, []
            while True:
                if at == len(parts):
                    if writer.done():
                        break
                    more.clear()
                    if at == len(parts) and not writer.done():
                        await more.wait()
                    continue
                text, sound = parts[at]
                self.saying = " ".join([*said, text])
                part_sent = False
                while (audio := head if head is not None else await sound.get()) is not None:
                    head = None
                    if sent and not part_sent:
                        audio = b"\xff" * int(8 * 0.7 * rhythm.of(mix)["pause"]) + audio  # voiced apart, so without a pause of their own
                    part_sent = sent = True
                    await self._play(audio)
                head = None
                if part_sent:
                    said.append(text)
                at += 1
            await self._said(" ".join(said), sent)
        except Exception as exc:
            log.error("reply failed: %s: %s", type(exc).__name__, str(exc)[:200])
            if self._speak_task is asyncio.current_task():
                self.speaking = False
        finally:
            for task in work:
                task.cancel()

    def _listener(self) -> str:
        return style.listener([l.partition(": ")[2] for l in self.lines if l.startswith("Them: ")])

    async def _suggest(self, wait: float):
        """Three lines for the owner to pick from."""
        await asyncio.sleep(wait)
        if self.auto:
            return await self._reply()  # switched on while waiting
        profile = load_profile()
        mix = person.get("mix") or profile.get("mix", "")
        started = time.monotonic()
        reply, items, set_id = "", [], self.set_id + 1
        try:
            stream = await self.client.chat.completions_v2(
                model=MODEL, max_tokens=250, temperature=0.7, top_p=0.95, stream=True,
                reasoning_effort="none",  # left unset this model thinks first: seconds of silence, or no reply
                messages=prompt(profile, self.lines, mix, THREE, joined=self.joined + self._listener()))
            async for chunk in stream:
                if not chunk.choices or not chunk.choices[0].delta.content:
                    continue
                reply += chunk.choices[0].delta.content
                ready = [casual.loosen(line, mix) for line in parse_suggestions(reply)]
                if len(ready) > len(items):  # show each line as soon as it is complete
                    if not items:
                        log.info("first suggestion in %.2fs", time.monotonic() - started)
                    items = ready
                    self.suggestions, self.set_id = items, set_id
                    await self.publish({"type": "suggestions", "id": set_id, "items": items})
        except Exception as exc:
            log.error("suggestions failed: %s: %s", type(exc).__name__, str(exc)[:200])
            return
        feeling, reply = split_feeling(reply)
        if self.lines and feeling != self.feeling:  # nothing to go by before they speak
            self.feeling = feeling
            await self.publish({"type": "feeling", "value": feeling})
        log.info("%d suggestions done in %.2fs", len(items), time.monotonic() - started)

    # ----- speaking -----
    async def speak(self, set_id: int, index: int) -> bool:
        if set_id != self.set_id or not 0 <= index < len(self.suggestions):
            return False
        await self.stop()
        self.speaking = True
        self.saying = self.suggestions[index]
        self.ear.burst, self._playing_from, self._sent = 0.0, time.monotonic(), 0
        self._speak_task = asyncio.create_task(self._speak(self.suggestions[index]))
        return True

    async def _speak(self, text: str):
        """One whole line: something the owner tapped, or the opening."""
        mix = person.get("mix") or load_profile().get("mix", "")
        sound, sent = asyncio.Queue(), False
        voicing = asyncio.create_task(self._voice(text, mix, self.feeling, sound))
        try:
            while (audio := await sound.get()) is not None:
                sent = True
                await self._play(audio)
        finally:
            voicing.cancel()
        await self._said(text, sent)

    async def _voice(self, text: str, mix: str, feeling: str, out: asyncio.Queue):
        """Put the sound of a line into [out] as it is made, without dead air, then None."""
        started, sent = time.monotonic(), False
        try:
            voice = voice_clone.saved(mix, feeling)
            if not voice:
                await self.publish({"type": "status", "text": "No cloned voice saved"})
            mine = rhythm.of(mix)
            for attempt in (1, 2) if voice else ():
                try:
                    # The websocket all but ignores pace and leaves long gaps between words; this route doesn't.
                    pace = round(mine["pace"] * FEELINGS.get(feeling, 1.0) * style.pace_for(self.rates) * 0.94 ** self.strain, 2)
                    async with asyncio.timeout(15):
                        made = await delivery.spoken(self.client, speakable(text), voice["voice_id"], voice_language(text, mix), pace)
                    if audio := await asyncio.to_thread(delivery.perform, made, text, {**mine, "pace": pace, "volume": max(mine["volume"], min(-11, mine["volume"] + 2 * self.strain))}, f"{mix} {voice['voice_id']}",
                                                        delivery.MOOD_MOVES.get(voice_clone.mood_of(feeling), 0)):
                        log.info("first sound in %.2fs", time.monotonic() - started)
                        sent = True
                        out.put_nowait(audio)
                    break
                except Exception as exc:
                    log.error("speak attempt %d failed: %s: %s", attempt, type(exc).__name__, str(exc)[:200])
                    if sent:
                        break
        finally:
            out.put_nowait(None)

    async def _play(self, audio: bytes):
        self._sent += len(audio)
        await self.twilio_send({"event": "media", "streamSid": self.stream_sid,
                                "media": {"payload": base64.b64encode(audio).decode()}})

    async def _said(self, text: str, sent: bool):
        if sent:
            self.lines.append(f"You: {text}")
            await self.publish({"type": "transcript", "speaker": "You (AI)", "text": text, "final": True})
            # Twilio echoes this once the audio has actually played
            await self.twilio_send({"event": "mark", "streamSid": self.stream_sid, "mark": {"name": "spoken"}})
        else:
            self.speaking = False
            await self.publish({"type": "status", "text": "Could not speak that line"})

    def played(self):
        if not self._speak_task or self._speak_task.done():
            self.speaking = False

    async def stop(self):
        """Stop AI: cancel synthesis and empty Twilio's playback buffer."""
        task, self._speak_task = self._speak_task, None
        if task and not task.done():
            task.cancel()
            await asyncio.gather(task, return_exceptions=True)
        if self.speaking:
            self.speaking = False
            await self.twilio_send({"event": "clear", "streamSid": self.stream_sid})

    async def stop_ai(self):
        """The owner's Stop AI: no more auto replies, nothing pending, silence now."""
        self.auto = False
        if self._suggest_task:
            self._suggest_task.cancel()
        await self.stop()

    async def close(self):
        for task in (self._suggest_task, self._speak_task, self._cut_task):
            if task:
                task.cancel()
