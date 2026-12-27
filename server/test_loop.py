"""The feedback loop, the call record and the voices for each mix. No network."""
import asyncio
import base64
import io
import json
import os
import wave

os.environ["PUBLIC_URL"] = "https://example.test"

import pytest

import assistant
import casual
import cloud
import loop
import record
import voice_clone


@pytest.fixture(autouse=True)
def nothing_saved(monkeypatch, tmp_path):
    monkeypatch.setattr(casual, "STORE", tmp_path / "lessons.json")
    monkeypatch.setattr(voice_clone, "STORE", tmp_path / "voice.json")
    monkeypatch.setattr(voice_clone, "BOOK", tmp_path / "voices.json")


def lesson(**changes):
    return {"id": "1", "mix": "Tanglish", "kind": "swap", "before": "விரைவாக", "after": "சீக்கிரம்", "source": "grader",
            "status": "live", "seen": 1, "changed": 1, **changes}


def learn(*lessons):
    casual.STORE.write_text(json.dumps(lessons), encoding="utf-8")


# ----- casual words -----
def test_book_words_become_spoken_ones_and_longer_words_stay_whole():
    assert casual.loosen("நான் வருகிறேன், நன்றாக இல்லை.", "Tanglish") == "நான் வரேன், நல்லா இல்ல."
    assert casual.loosen("இல்லையா?", "Tanglish") == "இல்லையா?"
    assert casual.loosen("അത് എന്താണ്?", "Manglish") == "അത് എന്താ?"
    assert casual.loosen("ధన్యవాదాలు, నేను ఉన్నాను.", "Tenglish") == "thanks, నేను ఉన్నా."
    assert casual.loosen("किंतु", "English") == "किंतु"


def test_only_live_lessons_of_the_same_language_are_used():
    learn(lesson(), lesson(kind="example", before="Hi", after="சொல்லு"), lesson(kind="example", before="Yo", after="off", status="off"))
    assert casual.loosen("விரைவாக வா", "Tamil") == "சீக்கிரம் வா"
    guide = casual.guide("Tanglish")
    assert "Them: Hi -> சொல்லு" in guide and "Yo" not in guide
    assert "சொல்லு" not in casual.guide("Hinglish")


def test_every_mix_has_its_own_forms_and_tests():
    for name in casual.MIXES.values():
        assert len(casual.MOMENTS[name]) == 8 and casual.SPOKEN[name] and casual.SWAPS[name] and len(loop.HELD_OUT[name]) == 8
        assert not {them for them, _ in casual.MOMENTS[name]} & set(loop.HELD_OUT[name])


def test_lines_spelled_in_english_letters_and_stray_scripts_are_caught():
    assert casual.spelled_out("Arre, kyun nahi kar raha?", "Hinglish")
    assert not casual.spelled_out("Super, what happened then?", "Hinglish")
    assert casual.loosen("কী বলছিল আমার درباره?", "Benglish") == "কী বলছিল আমার?"


def test_a_mood_label_is_never_spoken():
    assert assistant.clean_line("calm: கேக்குது, சொல்லு.") == "கேக்குது, சொல்லு."


# ----- the loop -----
def test_bad_grades_are_dropped():
    line = "நான் office வருகிறேன்"
    reply = json.dumps({"score": 2, "better": "office வரேன்", "words": [
        {"from": "வருகிறேன்", "to": "வரேன்"}, {"from": "a b", "to": "c"}, {"from": "office", "to": "ஆபீஸ்"},
        {"from": "செய்கிறேன்", "to": "பண்றேன்"}]}, ensure_ascii=False)  # the last isn't in the line
    assert loop.read_grade(reply, line) == {"score": 2, "better": "office வரேன்", "words": [("வருகிறேன்", "வரேன்")]}
    for bad in ("sorry", '{"score": 11}', "[1]", '{"better": "x"}'):
        assert loop.read_grade(bad, line) is None
    assert loop.read_grade('{"score": 5, "better": "x"}', line)["better"] == ""


def test_a_grader_that_only_likes_the_first_reply_does_not_count(monkeypatch):
    async def first(*_):
        return "1"

    async def knows(_, content, *__):
        return "1" if "Reply 1: new" in content else "2"
    monkeypatch.setattr(loop, "ask", first)
    assert asyncio.run(loop.duel("Tanglish", "Hi", "old", "new")) == 0
    monkeypatch.setattr(loop, "ask", knows)
    assert asyncio.run(loop.duel("Tanglish", "Hi", "old", "new")) == 1
    assert asyncio.run(loop.duel("Tanglish", "Hi", "new", "old")) == -1


@pytest.mark.parametrize("result,status", [((9, 2), "live"), ((5, 3), "rejected"), ((0, 0), "rejected")])
def test_only_clear_winners_go_live(monkeypatch, result, status):
    sent = []

    async def store(method, path, data=None, **_):
        sent.append((path, data["status"]))

    async def trial(*_):
        return result
    monkeypatch.setattr(cloud, "ask", store)
    monkeypatch.setattr(loop, "trial", trial)
    waiting = [lesson(id=str(n), kind="example", status="waiting") for n in range(3)]
    asyncio.run(loop.test_lessons(waiting))
    assert [s for _, s in sent] == [status] * 3
    sent.clear()
    asyncio.run(loop.test_lessons(waiting[:1] + [lesson(status="waiting", seen=1), lesson(status="off", seen=9)]))
    assert sent == []  # seen too little, or switched off by the owner


# ----- the record of a call -----
def test_recording_keeps_both_sides_in_time():
    rec = record.Recording({"call": ""}, "Tanglish")
    rec.heard(b"\xff" * 8000)
    rec.sent({"event": "media", "media": {"payload": base64.b64encode(b"\x00" * 8000).decode()}})
    rec.heard(b"\xff" * 4000)
    rec.sent({"event": "clear"})  # stopped half way through her line
    rec.line({"speaker": "You (AI)", "text": "hi", "final": True}, True, "happy")
    rec.line({"speaker": "Call", "text": "he", "final": False}, True, "")
    rec.heard(b"\xff" * 8000)
    rec.line({"speaker": "Call", "text": "hello", "final": True}, True, "")
    assert [(l["who"], l["at"], l["feeling"]) for l in rec.lines] == [("Maya", 1000, "happy"), ("Them", 1500, "")]
    sound = rec.sound()
    assert sound[:4] == b"RIFF" and len(sound) == 58 + 20000
    assert sound[58] == 0xff and sound[58 + 9000] == 0x00 and sound[58 + 13000] == 0xff
    with pytest.raises(wave.Error):  # mu-law, which Python's own reader doesn't take
        wave.open(io.BytesIO(sound))


def test_receipt_reads_actions_and_survives_a_bad_reply(monkeypatch):
    reply = {"memory": {"summary": "He has an interview.", "feeling": "excited"}, "cards": [],
             "actions": [{"who": "me", "what": "Send the resume"}, {"who": "dog", "what": "x"}, "junk"]}

    async def ask(*_):
        return json.dumps(reply)
    told = []

    async def publish(event):
        told.append(event)

    async def off(*_, **__):
        return None
    monkeypatch.setattr(loop, "ask", ask)
    monkeypatch.setattr(cloud, "ask", off)
    rec = record.Recording({}, "")
    rec.line({"speaker": "Call", "text": "send your resume", "final": True}, True, "")
    asyncio.run(record.finish(rec, publish))
    assert told[0]["actions"] == [{"who": "me", "what": "Send the resume"}] and told[0]["feeling"] == "excited"
    reply["memory"] = "bad"
    asyncio.run(record.finish(rec, publish))
    assert told[1]["type"] == "receipt" and "summary" not in told[1]  # still prints, without a summary


# ----- voices -----
def test_the_take_follows_the_mix_and_the_mood():
    assert voice_clone.saved("Tanglish") is None
    voice_clone.STORE.write_text(json.dumps({"voice_id": "main", "language": "ta-IN"}))
    voice_clone.keep({"takes": {}, "use": {"Manglish": {"everyday": "m", "soft": "s"}}})
    assert voice_clone.saved("Tanglish", "sad")["voice_id"] == "main"
    assert voice_clone.saved("Manglish", "happy")["voice_id"] == "m"
    assert voice_clone.saved("Manglish", "sad")["voice_id"] == "s"


def test_a_suggestion_that_repeats_them_is_dropped():
    assert loop.echoes("ஹலோ, என்ன பண்ற?", "Hello, என்ன பண்ற?")
    assert not loop.echoes("சும்மா தான் இருக்கேன், நீ என்ன பண்ற?", "Hello, என்ன பண்ற?")
    assert not loop.echoes("", "Hello, என்ன பண்ற?")
