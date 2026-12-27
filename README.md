# Sarvam Maya

A voice co-pilot for live phone calls. Maya joins an ordinary call, follows the conversation,
and replies or suggests what to say next in your own cloned voice.

## Features

**Home**

- **A phone you can dial**: a rotary dial that turns, matches your contacts as you type and calls from the middle.
- **Your week**: minutes talked each day and who you haven't called in a while, worked out on the phone.

**Calls**

- **Default phone app** (Android): answer, hang up, mute and speaker controls.
- **Maya joins by herself**: as soon as you dial or answer, she rings your phone through Twilio and the app merges the calls. If a ring gets lost, the app answers her next one.
- **Live transcripts** with Sarvam Saaras, including code-mixed speech.
- **Auto replies**: your mic is muted and Maya answers the other person by herself.
- **Suggestions**: tap **Talk myself** to take over and pick from three suggested lines.
- **How they seem**: the call screen shows the other person's mood, and replies adapt to it.
- **Stop AI**: cuts off speech immediately.
- **Works without a cable**: the app reaches the server over any internet, and reconnects by itself after the phone puts it to sleep.

**People**

- **Your contacts and call history**: open **From your phone** to search contacts and recent calls, and tap one to add them.
- **Who they are to you**: set a relationship such as mother, friend or manager, and Maya changes her tone to match.
- **A page for each person**: past calls, what each was about, and a **Call** button.
- **A receipt after every call**: it prints out of a little printer with the summary, their mood, what you promised and what to ask next time. Keep it, add a note or throw it away.
- **Notes after a call**: say what mattered, check it, and Maya keeps it for the next call.

**Your voice and language**

- **A voice profile for each mix**: every take you record is listed, to hear, use or delete.
- **Everyday, lively and soft takes**: Maya picks the one that fits how the other person feels.
- **Easy to read aloud**: passages are mixed the way people talk and spelled in English letters, like "Naan weekend call panren, okay va?"
- **Language mixes**: Tanglish, Manglish, Hinglish, Tenglish, Kanglish, Benglish or your own, with a separate choice for each person.
- **Teach Maya by talking**: the first time you open the app, answer ten everyday questions out loud. She learns your words, how much English you use and the sound of your voice, then shows you what she noticed.
- **Yours alone**: your answers and corrections shape only your Maya.

**Feedback loop**

- **Every call Maya spoke on**: play the recording, read it, and tap any line to hear it.
- **A score for sounding like a friend**: another model marks each of her lines and suggests a more casual one.
- **Tell her what you'd say**: your wording is used from the next call.
- **Say it, don't type it**: speak a correction, and she keeps the way you said it as well as the words.
- **Would you say this?**: lines that won a blind test wait for your OK before she uses them.
- **What changed**: how quickly she answers and how lively she sounds, before and after, with every lesson on its own switch.
- **Speed, volume, tone and pitch**: choose how fast and how loud she talks, how much her voice rises and falls, and how high it is, and hear each choice straight away. It works on the sound itself, so it fits every language.
- **Listening test**: hear lines two ways without knowing which is new, and pick the one that sounds like you. Her tone, pitch, pauses, punctuation and speed follow your ear, in any language and any voice.
- **Where you'd pause**: tap the words you'd pause after, hear it, and she places her pauses the same way.
- **Native check**: hand the phone to a native speaker, who scores her replies mixed with your real answers without knowing which is which. A language passes with three people at 4 of 5 or more.

**Updates**

- **From inside the app**: Maya notices a new version, asks, checks the download and installs it.

## Flow diagram

From setting up your voice, through a live call, to what Maya learns afterwards:

![How Sarvam Maya works: setup, during a call, and the feedback loop after it](docs/maya-flow.svg)

## How it works

The Kotlin app talks to a Python server, which connects the call's audio from Twilio to Sarvam's speech to text,
language models and voice cloning.

Replies are written by `deepseekv4.1-flash-1214` on Sarvam and streamed as 8 kHz audio into the call.
API keys stay on the computer running the server.

Calls, recordings, lessons and app versions are kept in a private Cloudflare Worker with D1 and R2 (`cloud/`).
The server and the app have separate secret keys. Anyone without one gets an empty 404 and is rate limited.

### Learning to talk casually

1. After a call, a second model scores each of Maya's lines and writes how a friend would have said it.
2. Problems that keep coming up in one language become a candidate lesson for that language only.
3. The lesson is tried on lines from your other calls, judged blind in both orders, and is suggested to you only on a clear win.
4. She starts using it when you say yes. Your own corrections skip the test, and any lesson can be switched off.

### Natural replies

- **The call as turns**: the model gets the conversation as back-and-forth messages, reacts first, then adds something of its own in a few words.
- **Your way of talking**: her wording comes from your own answers, not from a built-in list. In a mix you haven't taught her, she keeps to simple, neutral speech.
- **Meets the listener halfway**: she follows how much English they use and how fast they talk, and uses simpler words if they seem lost.
- **Joins mid-call**: she has a short opening line ready before the calls merge, and skips the hello you already said.
- **Checks what she heard**: an English word is believed only if it sounds like what was said.
- **One reply per turn**: Maya listens while she speaks, and ignores her own echo and a bare "okay" or "ஆமா".
- **Clean-up before speaking**: hesitation sounds, repeated pet words like "டா" and back-to-back questions are trimmed.

### Natural voice

- **Recording clean-up**: long pauses are shortened, sound between words is silenced and background noise is removed before cloning.
- **Ups and downs**: the melody in your recording is widened a little before cloning, so it isn't flattened on the phone.
- **Tone that moves**: every line's ups and downs are measured and widened to match everyday talk before it plays, following the tune the voice already chose.
- **Louder and slower when it's needed**: when someone says "hello?" or that they can't hear, Maya repeats herself in fewer words, louder and slower, for the rest of the call.
- **The name you use**: set what you call each person, such as Thatha, Acha or Sir, and Maya calls them that and nothing else.
- **Finishes what she was saying**: if someone only says "mm" or "what?" over her, she says the line again instead of dropping it.
- **Respect for elders**: grandparents, fathers and in-laws always get the respectful "you".
- **Even speed, clear volume**: a rushed line is brought back to the speed you chose, and quiet lines are raised without cracking.
- **Pauses where you'd breathe**: replies are punctuated for speaking, and a comma or full stop is a pause you can hear.
- **Overlapping steps**: she starts writing and voicing a reply while the other person is finishing, and drops it if they go on.
- **Pace**: speech runs at 1.15 times normal speed and shifts slightly with the other person's mood.
- **One accent for the whole call**, chosen from the language mix.

| Folder | Contents |
| --- | --- |
| `server/` | FastAPI server: Twilio webhooks, media stream, app socket, replies, notes, voice cloning |
| `cloud/` | Cloudflare Worker, database schema and a check that it refuses strangers |
| `android/` | Kotlin app |

## Progress

How Maya has grown, from the point of view of someone using her:

| | At first | Now |
| --- | --- | --- |
| **Joining a call** | You added her and merged the calls yourself | She joins by herself when you dial or answer |
| **Her voice** | Your voice, but slow and with long pauses | Your voice at an everyday talking speed, with its ups and downs |
| **How she talks** | Polite, written-sounding lines | Your own words and short forms, learned from your answers |
| **Languages** | Mostly English | Tanglish, Manglish, Hinglish and more, chosen for each person |
| **Conversation** | Answered line by line, often with another question | Reacts first, takes turns and says it more simply if they didn't follow |
| **Knowing people** | Every caller was the same | Knows who they are to you and what you last talked about |
| **After a call** | A blank note to fill in | A printed receipt with the summary and what to do next |
| **Answering** | A long quiet gap before each reply | Replies while the conversation is still warm |
| **Getting better** | The same wording every time | Learns from your spoken corrections and shows what changed |
| **Getting started** | Typed each person in | Picks up your phone's contacts and recent calls |

## Requirements

- Python 3.12
- JDK 21, Gradle 9.2 and the Android SDK (platform 34)
- An Android 12+ phone with USB debugging
- A Sarvam API key
- A Twilio account with a voice number, your mobile as a verified or callable number,
  and voice permission for your country
- A Cloudflare account, and Node 22.19+ for `wrangler`
- `cloudflared` saved as `tools/cloudflared.exe`

## Setup

Create `.env` in the project root:

```
sarvam_api_key=...
twilio_sid=...
twilio_auth_token=...
twilio_number=+1XXXXXXXXXX
target_number=+91XXXXXXXXXX
maya_cloud_url=<your Worker's address>
maya_cloud_server_key=<long random text>
maya_cloud_app_key=<another long random text>
```

`target_number` is your own mobile, the only number the server calls.

Install the server's packages:

```powershell
python -m venv .venv
```

```powershell
.venv\Scripts\python.exe -m pip install -r server\requirements.txt pytest httpx
```

Set up the private store from `cloud/`. Create the database and bucket, put the database id in `wrangler.jsonc`,
and give the Worker the same two keys as `.env`:

```powershell
npx wrangler d1 create maya-db
```

```powershell
npx wrangler r2 bucket create maya-files
```

```powershell
npx wrangler d1 execute maya-db --remote --file schema.sql
```

```powershell
npx wrangler deploy
```

```powershell
npx wrangler secret put SERVER_KEY
```

```powershell
npx wrangler secret put APP_KEY
```

## Run

Start the tunnel and server. This also points the Twilio number at the server.

```powershell
.venv\Scripts\python.exe -X utf8 server\run.py
```

Build the app (set `sdk.dir` in `android/local.properties` or set `ANDROID_HOME`):

```powershell
gradle -p android :app:assembleDebug
```

Install it:

```powershell
adb install -r android\app\build\outputs\apk\debug\app-debug.apk
```

Pair it on the app's **Server** page. The address is in `server/data/public_url` and the token in `.pairing_token`.
Both stay on your computer and are ignored by Git.

Pair once. When the tunnel address changes, the app finds the new one by itself.

Publish a new version to every paired phone (`GRADLE` is the path to Gradle if it isn't on `PATH`):

```powershell
.venv\Scripts\python.exe server\publish_app.py 0.11 "What is new"
```

## Use

1. In the app, tap **Make Maya my phone app**.
2. Answer the ten questions out loud in a quiet room, the way you would on the phone. To do it again or add a mix, open **My voice**.
3. Tap **Hear her** to check how she sounds. You can also record a take of 10 to 15 seconds under **My voice**.
4. Tap **People**, then **From your phone**, to add someone. Set who they are to you and how you talk with them.
5. Make or answer a call. Maya joins it by herself; tap **Talk myself** to take over.
6. Afterwards, keep the receipt, and open **Feedback loop** to correct anything she said.

To restore the Twilio number's earlier webhook:

```powershell
.venv\Scripts\python.exe server\run.py --restore
```

## Tests

```powershell
.venv\Scripts\python.exe -m pytest server
```

```powershell
.venv\Scripts\python.exe cloud\check.py
```

```powershell
gradle -p android :app:testDebugUnitTest
```
