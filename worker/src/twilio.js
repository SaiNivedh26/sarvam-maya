/** The phone line. It only ever rings the number the admin saved for a person: their own phone. */
const HOST = 'https://api.twilio.com/2010-04-01/Accounts/';

export class TwilioError extends Error { constructor(code, message) { super(message); this.code = code; } }
async function call(env, path, fields) {
  const res = await fetch(HOST + env.TWILIO_SID + path, {
    method: fields ? 'POST' : 'GET', body: fields && new URLSearchParams(fields),
    headers: { authorization: `Basic ${btoa(`${env.TWILIO_SID}:${env.TWILIO_TOKEN}`)}` }, signal: AbortSignal.timeout(12_000),
  });
  const body = await res.json().catch(() => ({}));
  if (!res.ok) throw new TwilioError(body.code ?? res.status, body.message ?? `Twilio said ${res.status}`);
  return body;
}
export const ring = async (env, phone, url) => (await call(env, '/Calls.json', { To: phone, From: env.TWILIO_NUMBER, Url: url, Method: 'POST', TimeLimit: 540 })).sid;
export const isAnswered = async (env, sid) => (await call(env, `/Calls/${sid}.json`)).status === 'in-progress';
export const hangUp = (env, sid) => call(env, `/Calls/${sid}.json`, { Status: 'completed' });

/** For the dashboard: what is left to spend, and which phones a trial account may ring. */
export async function account(env) {
  const [about, balance, ids] = await Promise.all([call(env, '.json'), call(env, '/Balance.json'), call(env, '/OutgoingCallerIds.json?PageSize=200')]);
  return { trial: about.type === 'Trial', balance: Number(balance.balance), currency: balance.currency, verified: ids.outgoing_caller_ids.map((i) => i.phone_number) };
}
/** Twilio rings the phone, and its owner types this code in. */
export const verify = async (env, phone, name) => (await call(env, '/OutgoingCallerIds.json', { PhoneNumber: phone, FriendlyName: name.slice(0, 60), CallDelay: 5 })).validation_code;

/** Whether Twilio really sent this: it signs the address and the fields with our token. */
export async function isSigned(env, request, url) {
  const form = await request.formData(), encoder = new TextEncoder();
  const text = url + [...form].sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0)).map(([k, v]) => k + v).join('');
  const key = await crypto.subtle.importKey('raw', encoder.encode(env.TWILIO_TOKEN), { name: 'HMAC', hash: 'SHA-1' }, false, ['verify']);
  let given;
  try { given = Uint8Array.from(atob(request.headers.get('x-twilio-signature') ?? ''), (c) => c.charCodeAt(0)); } catch { return false; }
  return crypto.subtle.verify('HMAC', key, given, encoder.encode(text));
}
