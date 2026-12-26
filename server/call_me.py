"""Place one real Twilio call to the project's own mobile."""
from twilio.rest import Client

import config

call = Client(config.TWILIO_SID, config.TWILIO_TOKEN).calls.create(
    to=config.TARGET_NUMBER,
    from_=config.TWILIO_NUMBER,
    url=f"{config.public_url()}/voice/outbound",
    method="POST",
    time_limit=300,
)
print("call placed:", call.sid, call.status)
