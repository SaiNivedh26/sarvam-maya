"""Read-only Twilio checks plus one tiny Sarvam round trip. Prints no secrets."""
import base64, io, os, wave
from pathlib import Path
from dotenv import load_dotenv
from twilio.rest import Client
from sarvamai import SarvamAI

load_dotenv(Path(__file__).resolve().parents[1] / ".env")
TARGET = config.TARGET_NUMBER
NUMBER = config.TWILIO_NUMBER

t = Client(os.environ["twilio_sid"], os.environ["twilio_auth_token"])
acct = t.api.accounts(os.environ["twilio_sid"]).fetch()
print("account type:", acct.type, "| status:", acct.status)
nums = t.incoming_phone_numbers.list(phone_number=NUMBER)
for n in nums:
    print("number owned; voice_url:", n.voice_url, n.voice_method, "| app_sid:", n.voice_application_sid, "| trunk:", n.trunk_sid, "| status_cb:", n.status_callback)
if not nums:
    print("number NOT found on this account")
print("target verified:", bool(t.outgoing_caller_ids.list(phone_number=TARGET)))
try:
    c = t.voice.v1.dialing_permissions.countries("IN").fetch()
    print("India low-risk calling enabled:", c.low_risk_numbers_enabled)
except Exception as e:
    print("India permission check failed:", type(e).__name__, getattr(e, "status", ""))

try:
    s = SarvamAI(api_subscription_key=os.environ["sarvam_api_key"])
    r = s.text_to_speech.convert(text="नमस्ते, आप कैसे हैं?", model="bulbul:v4-flash", language_code="hi-IN", speaker="shubh_hi_ecomm", speech_sample_rate=16000)
    audio = base64.b64decode(r.audios[0])
    f = io.BytesIO(audio); f.name = "t.wav"
    out = s.speech_to_text.transcribe(file=f, model="saaras:v4", language_code="unknown")
    print("sarvam ok; heard:", out.transcript, out.language_code)
except Exception as e:
    print("sarvam failed:", type(e).__name__, str(e)[:400])
