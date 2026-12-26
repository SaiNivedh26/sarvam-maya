# Call memory, Part 1: build plan

**Goal:** after a call, a short voice note becomes cards that appear on the next call with that person.

**Spec:** `docs/superpowers/specs/2026-12-26-call-memory-design.md` (Part 1 only)

**Architecture:** the server turns a note into cards and stores nothing. The phone stores people and cards in one private file and does all matching by number.

## Rules for every task

- The phone number never leaves the phone. Never log audio, words, names or numbers.
- At most 5 open cards per person. Recording is at most 25 seconds.
- Cards appear only after a call is answered. Nothing is stored until Save.
- One commit per task, no attribution lines.

## Decisions made while planning

- A note is always transcribed with language `unknown`: you may describe a Tamil call in English.
- Card lines use the language you share with that person, in English letters, as the live suggestions do.
- The note screen has **Never ask for this number**, because the app is the phone app for every call, deliveries included.
- With Maya on the call, only the first two open cards show, to leave room for the chat.

## Tasks

- [ ] **1. Server** `server/notes.py`, router in `main.py`, tests in `test_server.py`
  - `POST /notes`: form fields `today`, `name`, `relationship`, `language`, `cards` (JSON), and exactly one of `text` or `file`
  - returns `{"heard": str, "cards": [{id, kind, line, about, created}]}`
  - `read_cards(reply, open_cards, today) -> list[dict]` raises `ValueError` on anything malformed
  - tests: token needed; both or neither input is 400; malformed reply is 502; limit of 5; carried card keeps `id` and `created`; words are not logged
- [ ] **2. Phone storage and recorder** `People.kt`, `Recorder.kt`, `PeopleTest.kt`
  - `personKey(number): String?` is the last 10 digits, or null when there are fewer
  - `People.find / save / delete / finishCall / mute`; `recordWav(seconds, stop, left): ByteArray`
  - `VoiceActivity` uses `recordWav`
- [ ] **3. Note and review screens** `NoteActivity.kt`, `CallService.kt`
- [ ] **4. Cards on the call screen** `MainActivity.kt`
- [ ] **5. People page** `PeopleActivity.kt`, Home entry, `CALL_PHONE` permission
- [ ] **6. Checks:** server and phone tests, ten sample notes against Sarvam, lint, APK

## Most likely to go wrong for a real person

1. Withheld or short numbers: no note screen, no crash.
2. Server unreachable: the recording is kept for a retry, and cards can be written by hand.
3. A second call arriving during a note: the call wins and the recording is dropped.
4. A damaged people file: start empty rather than crash, and keep the damaged copy.
5. A note with nothing useful in it: old cards stay and none are invented.
