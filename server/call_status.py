"""Latest call: status, webhook requests made, and errors. No secrets or numbers printed."""
import config
from twilio.rest import Client

c = Client(config.TWILIO_SID, config.TWILIO_TOKEN)
for call in c.calls.list(limit=1):
    print(call.status, "duration", call.duration, "start", call.start_time)
    for e in call.events.list(limit=10):
        url = (e.request or {}).get("url", "")
        print("  webhook", url.split("trycloudflare.com")[-1], (e.response or {}).get("response_code"))
    for n in call.notifications.list(limit=5):
        print("  error", n.error_code, n.message_text[:300])
