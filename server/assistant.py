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

import config
import voice_clone

log = logging.getLogger("maya.ai")
PROFILE = config.DATA_DIR / "profile.json"
LULL = 0.6  # extra quiet after their last line before suggesting
AUTO_LULL = 0.4  # shorter when Maya answers by herself
# How they seem, and how fast to answer them. The cloned voice has no emotion setting, only pace.
FEELINGS = {"happy": 1.04, "excited": 1.07, "calm": 1.0, "loving": 0.98, "lonely": 0.95, "tired": 0.97, "worried": 0.97,
            "sad": 0.94, "upset": 0.97}
person: dict = {}  # who is on this call and what the owner remembers of them, sent by the app; memory only
MODEL = "deepseekv4.1-flash-1214"  # picked by ear and by reading, over faster ones
PACE = 1.15  # at 1.0 the cloned voice sounds slowed down, most of all in Tamil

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
a friend or sibling, never as a habit. Never repeat their words back, announce what you
will say, or use formal or assistant-like phrases.

Language: follow "How to speak" below, and copy the wording and amount of mixing from my examples.
Write each Indian-language word in its own script and English words in English letters. Never add
words from a language not in my mix. If my mix is English, reply only in English, even when they
use another language.

If they didn't get what I said (what?, huh?, புரியல, can't hear), put my last line differently and
simpler; never ask them to explain. If their words make no sense or sound like a TV or people
nearby, don't guess: ask them to say it again. If they only say hello or ask whether I can hear,
just answer that. Lines marked Heard may come from either of us.

Say nothing about me that isn't given below: no invented events, food, places or news. Never say
yes, or that I am free, to a plan, date, payment or promise: stall the way friends do.
Sad, lonely, worried, tired or upset: go soft, stay with that feeling, no jokes, no quick fixes.
Happy or excited: share it and stay on their news.
"What I remember" is from earlier calls. Bring back one thing only if it is about what they just
said, or the talk has run dry. Never list memories, mention notes, or say a planned thing happened
unless they said so. Do not assume anything from gender or region.

The words are read aloud: punctuate for feeling with ? ! and commas. Never write "...", never join
a suffix to an English word with a hyphen (write "TVல"), and never write hesitation sounds like
Hmm, Uh, Haha, ம்ம் or ஆ."""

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


def clean_line(reply: str) -> str:
    """The model's single reply without quotes or a speaker label."""
    lines = (reply or "").strip().splitlines()
    line = re.sub(r"^(You|Me)\s*:\s*", "", lines[0].strip()) if lines else ""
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
            line = json.loads(quoted).strip()
        except ValueError:
            continue
        if 0 < len(line) <= 200:
            items.append(line)
    return items[:3]


# language mixes the app offers; each is an Indian language spoken with English
MIXES = {"Tanglish": "Tamil", "Manglish": "Malayalam", "Hinglish": "Hindi", "Tenglish": "Telugu",
         "Kanglish": "Kannada", "Benglish": "Bengali"}
MIX_CODES = {"Tamil": "ta-IN", "Malayalam": "ml-IN", "Hindi": "hi-IN", "Telugu": "te-IN", "Kannada": "kn-IN",
             "Bengali": "bn-IN"}
# how to carry each relationship, matched as a word inside what the owner wrote
TONES = {
    "mother": "warm and caring, respectful forms of address, ask after health and food",
    "father": "respectful and warm, steady, not too chatty",
    "grandparent": "very respectful and patient, simple words, gentle",
    "grandmother": "very respectful and patient, simple words, gentle",
    "grandfather": "very respectful and patient, simple words, gentle",
    "partner": "close and affectionate, playful when the mood allows",
    "sibling": "casual and teasing, very informal",
    "brother": "casual and teasing, very informal",
    "sister": "casual and teasing, very informal",
    "child": "gentle and encouraging, simple words",
    "relative": "friendly and polite, respectful forms of address",
    "friend": "casual, informal forms of address, joke freely when the mood allows",
    "colleague": "friendly but professional, no pet names or teasing",
    "manager": "polite and professional, concise, no slang or teasing",
    "boss": "polite and professional, concise, no slang or teasing",
    "client": "courteous and professional, concise, no slang or teasing",
}


# added for any mix, so replies sound spoken and not written
CASUAL = """
- Talk the relaxed, slangy way friends really talk, never like a book, a news reader or a translation: clipped
  spoken forms, not written ones. Every line mixes both languages, keeping everyday English words
  like office, work, plan, busy, free, tired, check, super, okay."""
EXAMPLES = {"Tanglish": """
- Spoken Tamil only: போயிட்டு இருக்கு (never போகிறது or போகுது), பண்ணிட்டு இருக்கேன், தெரில,
  புரியலையா, அப்டியா, அவ்ளோதான்.
How casual Tanglish sounds between friends (copy the rhythm, never the exact lines):
Them: இன்னைக்கு செம்ம வேலை. -> அய்யோ பாவம், சாப்ட கூட time இல்லையா?
Them: நான் புது phone வாங்கிட்டேன். -> ஏய் சூப்பர்! என்கிட்ட சொல்லவே இல்ல பாத்தியா.
Them: ஒன்னும் இல்ல, bore அடிக்குது. -> அதான் எனக்கு callஆ, நல்லா இருக்கு.
Them: நாளைக்கு exam இருக்கு. -> அட, அப்போ என்கூட என்ன பேசிட்டு இருக்க, போய் படி.
Them: சாப்டியா? -> இப்ப தான் சாப்டேன், நீ?
Them: Life எப்படி போகுது? -> ஏதோ போயிட்டு இருக்கு, work வீடு அவ்ளோதான்.
Them: Weekend வெளிய போலாமா? -> ஆசை தான், ஆனா பாத்துட்டு தான் சொல்லணும்.
Them: புரியல. -> work தான் ஓடிட்டு இருக்குன்னு சொன்னேன்."""}
# words that only show the other person is still there
FILLERS = {"ஆ", "ஆமா", "ஆமாம்", "ம்", "ம்ம்", "சரி", "ஓகே", "ok", "okay", "hmm", "mm", "yeah", "ya", "haan"}


def only_filler(text: str) -> bool:
    words = [w.strip(".,!?…").lower() for w in text.split()]
    return all(w in FILLERS for w in words if w)


def is_echo(heard: str, said: str) -> bool:
    """Maya's own line coming back through the other person's speaker."""
    def plain(text):
        return " ".join(re.sub(r"[.,!?…-]", " ", text.lower()).split())
    heard, said = plain(heard), plain(said)
    return bool(heard and said) and (heard in said and len(heard) > 8
                                     or difflib.SequenceMatcher(None, heard, said).ratio() > 0.6)


def as_chat(lines: list[str]) -> list[dict]:
    """The call as real back-and-forth turns, which flows better than one block of transcript."""
    turns = []
    for line in lines[-12:]:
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


def casual_for(mix: str) -> str:
    return "" if not mix or mix == "English" else CASUAL + EXAMPLES.get(mix, "")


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
                                   "style": style[:600], "mix": mix[:80], "examples": examples[:900]}),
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
        mix=text(msg.get("mix"), 80), examples=str(msg.get("examples") or "")[:900],
        memories=[f"{text(m.get('date'), 10)}: {text(m.get('summary'), 300)}"
                  + (f" They seemed {m['feeling']}." if m.get("feeling") in FEELINGS else "")
                  for m in items("memories")[-6:]],
        cards=[f"{'Ask' if c.get('kind') == 'ask' else 'Tell'}: {text(c.get('line'), 160)}" for c in items("cards")[:5]])


def build_context(profile: dict, lines: list[str]) -> str:
    who = person.get("relationship") or profile.get("relationship") or "not said"
    tone = tone_for(who)
    if person.get("name"):
        who = f"{person['name']}, {who}"
    # the person's own mix and its examples go together; otherwise the owner's default
    spoken = person if person.get("mix") else profile
    return (f"Today: {date.today():%A} {date.today()}\n"
            f"Who I'm talking to: {who}\n"
            f"My interests (use only if it fits): {profile.get('interests') or 'not said'}\n"
            + (f"How to talk to them: {tone}\n" if tone else "")
            + f"How to speak: {speak_as(spoken.get('mix', ''))}\n"
            f"Examples of how I talk: {profile.get('style') or 'none given'}\n"
            + (f"How I answer, in this mix:\n{spoken['examples']}\n" if spoken.get("examples") else "") + "\n"
            "What I remember from earlier calls, oldest first:\n" + ("\n".join(person.get("memories", [])) or "Nothing saved.")
            + "\n\nWhat I wanted to ask or tell them this time:\n" + ("\n".join(person.get("cards", [])) or "Nothing noted.")
            + "\n\nThe call so far:\n" + ("\n".join(lines[-12:]) or "Nothing yet. Give openers."))


class Assistant:
    def __init__(self, publish, twilio_send, stream_sid: str, mixed: bool = False):
        # mixed: one stream carries both people, so a line may be from either side
        self.label = "Heard" if mixed else "Them"
        self.publish, self.twilio_send, self.stream_sid = publish, twilio_send, stream_sid
        self.client = AsyncSarvamAI(api_subscription_key=config.SARVAM_API_KEY)
        self.lines: list[str] = []
        self.suggestions: list[str] = []
        self.set_id = 0
        self.speaking = False
        self.auto = False
        self.feeling = ""
        self.saying = ""  # the line being spoken
        self.turns = self.answered = 0  # their turns, and how many have had a reply
        self._speak_task = self._suggest_task = None
        self._tts_lock = asyncio.Lock()

    # ----- suggestions -----
    async def start(self):
        self._suggest_task = asyncio.create_task(self._suggest(0))

    def heard(self, event: dict):
        """A transcript of the other person. New speech cancels a pending suggestion."""
        if self.speaking and is_echo(event["text"], self.saying):
            return
        if self._suggest_task:
            self._suggest_task.cancel()
        if event["final"]:
            # with the owner's mic muted, every line is the other person's
            self.lines.append(f"{'Them' if self.auto else self.label}: {event['text']}")
            # an "mm" or "okay" after our reply is not a turn to answer
            if not (self.auto and self.answered and only_filler(event["text"])):
                self.turns += 1
            self._suggest_task = asyncio.create_task(self._suggest(AUTO_LULL if self.auto else LULL))

    async def _suggest(self, wait: float):
        await asyncio.sleep(wait)
        auto = self.auto
        # never cut off the reply that is still playing
        for _ in range(200):
            if not (auto and self.speaking):
                break
            await asyncio.sleep(0.1)
        if auto and (not self.lines or self.turns == self.answered > 0):
            return  # let them speak first, and answer each turn once
        profile = load_profile()
        about = build_context(profile, self.lines).partition("\n\nThe call so far:")[0]
        again = auto and asked(self.lines)  # two questions running sounds like an interview
        casual = casual_for(person.get("mix") or profile.get("mix", ""))
        turns = self.turns
        started = time.monotonic()
        reply, items, set_id = "", [], self.set_id + 1
        try:
            stream = await self.client.chat.completions_v2(
                model=MODEL, max_tokens=250, temperature=0.7, top_p=0.95, stream=True,
                reasoning_effort="none",  # left unset this model thinks first: seconds of silence, or no reply
                messages=[{"role": "system", "content": STYLE + casual + (ONE if auto else THREE) + "\n\n" + about
                           + ("\n\nThis turn: ask nothing. React and say your own bit." if again else "")},
                          *as_chat(self.lines)])
            async for chunk in stream:
                if not chunk.choices or not chunk.choices[0].delta.content:
                    continue
                reply += chunk.choices[0].delta.content
                if auto:
                    continue
                ready = parse_suggestions(reply)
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
        if not auto:
            log.info("%d suggestions done in %.2fs", len(items), time.monotonic() - started)
        elif self.auto and (line := clean_line(reply)):  # still on after the wait
            line = ease_pet_words(drop_question(line) if again else line, self.lines)
            log.info("auto reply ready in %.2fs", time.monotonic() - started)
            self.answered = turns
            self.suggestions, self.set_id = [line], set_id
            await self.publish({"type": "suggestions", "id": set_id, "items": []})
            await self.speak(set_id, 0)

    # ----- speaking -----
    async def speak(self, set_id: int, index: int) -> bool:
        if set_id != self.set_id or not 0 <= index < len(self.suggestions):
            return False
        await self.stop()
        self.speaking = True
        self.saying = self.suggestions[index]
        self._speak_task = asyncio.create_task(self._speak(self.suggestions[index]))
        return True

    async def _speak(self, text: str):
        tapped = time.monotonic()
        async with self._tts_lock:
            sent = False
            voice = voice_clone.saved()
            if not voice:
                await self.publish({"type": "status", "text": "No cloned voice saved"})
            for attempt in (1, 2) if voice else ():
                try:
                    # The websocket all but ignores pace and leaves long gaps between words; this route doesn't.
                    async with asyncio.timeout(15):
                        async for audio in self.client.voice_cloning.convert_stream(
                                text=speakable(text), voice_id=voice["voice_id"],
                                language_code=voice_language(text, person.get("mix") or load_profile().get("mix", "")),
                                output_audio_codec="mulaw", speech_sample_rate=8000,
                                pace=round(PACE * FEELINGS.get(self.feeling, 1.0), 2)):
                            if not sent:
                                log.info("tap to first audio %.2fs", time.monotonic() - tapped)
                                sent = True
                            await self.twilio_send({"event": "media", "streamSid": self.stream_sid,
                                                    "media": {"payload": base64.b64encode(audio).decode()}})
                    break
                except Exception as exc:
                    log.error("speak attempt %d failed: %s: %s", attempt, type(exc).__name__, str(exc)[:200])
                    if sent:
                        break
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
        for task in (self._suggest_task, self._speak_task):
            if task:
                task.cancel()
