# Sarvam Maya

A voice co-pilot for live phone calls. Maya joins an ordinary call, follows the conversation,
and replies or suggests what to say next in your own cloned voice.

## Features

**Home**

- **A phone you can dial**: a rotary dial that turns, matches your contacts as you type and calls from the middle.
- **Your week**: minutes talked each day and who you haven't called in a while, worked out on the phone.

**Calls**

- **Default phone app** (Android): answer, hang up, mute and speaker controls.
- **Maya joins by herself**: as soon as you dial or answer, she rings your phone through Twilio and the app merges the calls.
- **Live transcripts** with Sarvam Saaras, including code-mixed speech.
- **Auto replies**: your mic is muted and Maya answers the other person by herself.
- **Suggestions**: tap **Talk myself** to take over and pick from three suggested lines.
- **How they seem**: the call screen shows the other person's mood, and replies adapt to it.
- **Stop AI**: cuts off speech immediately.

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
- **Show Maya how you talk**: answer twelve everyday moments by voice or text, and she copies your wording.

**Feedback loop**

- **Every call Maya spoke on**: play the recording, read it, and tap any line to hear it.
- **A score for sounding like a friend**: another model marks each of her lines and suggests a more casual one.
- **Tell her what you'd say**: your wording is used from the next call.
- **What she has learned**: every lesson is listed with a switch to turn it off.

**Updates**

- **From inside the app**: Maya notices a new version, asks, checks the download and installs it.

## How it works

```
Phone (Kotlin app) <--WebSocket--> Python server <--> Sarvam (speech to text, LLM, voice cloning)
        |                               |
        +------- merged call ------- Twilio media stream
```

Replies are written by `deepseekv4.1-flash-1214` on Sarvam and streamed as 8 kHz audio into the call.
API keys stay on the computer running the server.

Calls, recordings, lessons and app versions are kept in a private Cloudflare Worker with D1 and R2 (`cloud/`).
The server and the app have separate secret keys. Anyone without one gets an empty 404 and is rate limited.

### Learning to talk casually

1. After a call, a second model scores each of Maya's lines and writes how a friend would have said it.
2. Problems that keep coming up in one language become a candidate lesson for that language only.
3. The lesson is tried on conversations it has never seen, judged blind in both orders, and goes live only on a clear win.
4. Your own corrections skip the test, and any lesson can be switched off.

### Natural replies

- **The call as turns**: the model gets the conversation as back-and-forth messages, reacts first, then adds something of its own in a few words.
- **Spoken language**: casual spoken forms and example exchanges guide the wording, together with your own saved lines.
- **One reply per turn**: Maya listens while she speaks, and ignores her own echo and a bare "okay" or "ஆமா".
- **Clean-up before speaking**: hesitation sounds, repeated pet words like "டா" and back-to-back questions are trimmed.

### Natural voice

- **Recording clean-up**: long pauses are shortened, sound between words is silenced and background noise is removed before cloning.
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
| **Her voice** | Your voice, but slow and with long pauses | Your voice at an everyday talking speed, with a steady flow |
| **How she talks** | Polite, written-sounding lines | Short, casual lines, the way friends talk |
| **Languages** | Mostly English | Tanglish, Manglish, Hinglish and more, chosen for each person |
| **Conversation** | Answered line by line, often with another question | Reacts first, takes turns and says it more simply if they didn't follow |
| **Knowing people** | Every caller was the same | Knows who they are to you and what you last talked about |
| **After a call** | A blank note to fill in | A printed receipt with the summary and what to do next |
| **Getting better** | The same wording every time | Learns from your corrections after each call |
| **Getting started** | Typed each person in | Picks up your phone's contacts and recent calls |

## Requirements

- Python 3.12
- JDK 21, Gradle 9.2 and the Android SDK (platform 34)
- An Android 12+ phone with USB debugging
- A Sarvam API key
- A Twilio account with a voice number, your mobile as a verified or callable number,
  and voice permission for your country
- A Cloudflare account, and Node 22.19+ for `wrangler`
- [cloudflared](https://github.com/cloudflare/cloudflared/releases) saved as `tools/cloudflared.exe`

## Setup

Create `.env` in the project root:

```
sarvam_api_key=...
twilio_sid=...
twilio_auth_token=...
twilio_number=+1XXXXXXXXXX
target_number=+91XXXXXXXXXX
maya_cloud_url=https://maya-cloud.<your-subdomain>.workers.dev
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

Pair it with the server (debug builds):

```powershell
adb shell am start -n com.sarvammaya.app/.MainActivity --es url (Get-Content server\data\public_url) --es token (Get-Content .pairing_token)
```

Pair once. When the tunnel address changes, the app finds the new one by itself.

Publish a new version to every paired phone (`GRADLE` is the path to Gradle if it isn't on `PATH`):

```powershell
.venv\Scripts\python.exe server\publish_app.py 0.3 "What is new"
```

## Use

1. In the app, tap **Make Maya my phone app**.
2. Tap **My voice**, choose the mix you talk in and record 10 to 15 seconds in a quiet room, in the lively tone you want Maya to have.
3. Under **What would you say?**, answer the moments the way you would on the phone.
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
