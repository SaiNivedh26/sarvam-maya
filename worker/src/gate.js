/** Who may come in: Google says who someone is, and the admin's list says whether they may use Maya. */
import { canPractise } from './practice.js';
import { Refused } from './store.js';

export const NO_ACCESS = 'You don’t have access to use this app. Contact the admin.';
export const JUDGES = '@maya.test'; // ends the emails of the judges' spaces. No real address can end like this
const LASTS = 90 * 86_400_000; // a sign-in nobody uses for this long ends
const MOST_ASKING = 200; // so strangers can't fill the list

export const secret = () => btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(32)))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=/g, '');
export const hash = async (text) => [...new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text)))].map((b) => b.toString(16).padStart(2, '0')).join('');
/** Compared as hashes, so neither the length nor the first wrong letter shows in the time it takes. */
export async function same(given, right) {
  const [a, b] = await Promise.all([given, right].map((t) => crypto.subtle.digest('SHA-256', new TextEncoder().encode(String(t ?? '')))));
  return Boolean(right) && crypto.subtle.timingSafeEqual(a, b);
}

/** The Google account behind a token, as long as Google made the token for this very app. */
async function googleAccount(env, token) {
  if (typeof token !== 'string' || token.length < 20 || token.length > 4096) throw new Refused(400, 'Sign in again.');
  const res = await fetch('https://oauth2.googleapis.com/tokeninfo', { method: 'POST', body: new URLSearchParams({ access_token: token }), signal: AbortSignal.timeout(10_000) });
  const about = await res.json().catch(() => ({}));
  if (!res.ok || about.aud !== env.GOOGLE_CLIENT || about.email_verified !== 'true' || !about.email || !(Number(about.expires_in) > 0)) {
    throw new Refused(401, 'Google didn’t confirm this sign-in. Try again.');
  }
  let name = '';
  try {
    const who = await fetch('https://openidconnect.googleapis.com/v1/userinfo', { headers: { authorization: `Bearer ${token}` }, signal: AbortSignal.timeout(5_000) });
    if (who.ok) name = String((await who.json()).name ?? '').slice(0, 60);
  } catch { /* only for the dashboard */ }
  return { email: about.email.toLowerCase(), name };
}
export async function signIn(env, { access_token, device }) {
  const { email, name } = await googleAccount(env, access_token), now = Date.now();
  const user = await env.DB.prepare('SELECT id, name, status FROM users WHERE email = ?').bind(email).first();
  if (!user) {
    await env.DB.prepare("INSERT INTO users (id, email, name, status, created, seen) SELECT ?, ?, ?, 'asked', ?, ? WHERE (SELECT count(*) FROM users WHERE status = 'asked') < ? ON CONFLICT DO NOTHING")
      .bind(crypto.randomUUID(), email, name, now, now, MOST_ASKING).run();
  }
  return begin(env, user, name, device);
}
/** A new sign-in for someone who has shown who they are, if the admin allows them. */
export async function begin(env, user, name, device) {
  if (user?.status !== 'allowed') throw new Refused(403, NO_ACCESS);
  const token = secret(), now = Date.now();
  await env.DB.batch([
    env.DB.prepare('INSERT INTO sessions (hash, user, device, created, seen) VALUES (?,?,?,?,?)').bind(await hash(token), user.id, String(device ?? '').slice(0, 60), now, now),
    env.DB.prepare("UPDATE users SET seen = ?, name = CASE WHEN name = '' THEN ? ELSE name END WHERE id = ?").bind(now, name, user.id),
    env.DB.prepare('DELETE FROM sessions WHERE seen < ?').bind(now - LASTS),
  ]);
  return { token, ...await profile(env, user.id) };
}
export async function profile(env, id) {
  const u = await env.DB.prepare('SELECT name, email, phone FROM users WHERE id = ?').bind(id).first();
  return { name: u.name, email: u.email, phone: u.phone, maya: env.TWILIO_NUMBER, practice: await canPractise(env, id) };
}
/** The person behind a request, checked against the list every time, so a block works at once. */
export async function whoIs(env, request) {
  const token = /^Bearer ([\w-]{43})$/.exec(request.headers.get('authorization') ?? '')?.[1];
  if (!token) return null;
  const session = await hash(token);
  const row = await env.DB.prepare('SELECT s.seen, u.id, u.status, u.email FROM sessions s JOIN users u ON u.id = s.user WHERE s.hash = ? AND s.seen > ?').bind(session, Date.now() - LASTS).first();
  if (!row) return null;
  // without the judges' password in the settings, all of them are out at once
  if (row.status !== 'allowed' || (row.email.endsWith(JUDGES) && !env.JUDGE_PASSWORD)) throw new Refused(403, NO_ACCESS);
  if (Date.now() - row.seen > 3_600_000) {
    await env.DB.batch([env.DB.prepare('UPDATE sessions SET seen = ? WHERE hash = ?').bind(Date.now(), session), env.DB.prepare('UPDATE users SET seen = ? WHERE id = ?').bind(Date.now(), row.id)]);
  }
  return { id: row.id, session };
}
