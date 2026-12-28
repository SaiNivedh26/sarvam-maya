/**
 * A practice call. Sarvam's voice agent rings the owner and plays someone they know, so Maya can be tried without
 * troubling anyone. The owner signs in to their own Sarvam account for it, and it can only ring the number the admin
 * saved for them: no number is ever taken from the phone.
 */
import * as store from './store.js';
import { MIXES } from './words.js';
import { isObject } from './talk.js';

const AT = 'https://mcp.sarvam.ai/voice-agents';
const SPOKEN = ['Bengali', 'Gujarati', 'Kannada', 'Malayalam', 'Tamil', 'Telugu', 'Punjabi', 'Odia', 'Marathi', 'Hindi', 'English'];
export const PRACTICE = ' (practice)'; // after the name of a practice call, so it is never taken for a real one
const AGAIN = 'Sign in with Sarvam again, under your profile.';
const text = (v, n) => String(v ?? '').replace(/\s+/g, ' ').trim().slice(0, n);

// ----- the sign-in -----
const base64 = (bytes) => btoa(String.fromCharCode(...new Uint8Array(bytes))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=/g, '');
const bytes = (v) => Uint8Array.from(atob(v.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0));
const digest = (v) => crypto.subtle.digest('SHA-256', new TextEncoder().encode(v));
const random = () => base64(crypto.getRandomValues(new Uint8Array(32)));
const sealer = async (env) => crypto.subtle.importKey('raw', await digest(env.SEAL_KEY), 'AES-GCM', false, ['encrypt', 'decrypt']);
/** Locked with a key the database doesn't hold, and to this one person. */
export async function seal(env, user, value) {
  const iv = crypto.getRandomValues(new Uint8Array(12)), name = new TextEncoder().encode(user);
  return `${base64(iv)}.${base64(await crypto.subtle.encrypt({ name: 'AES-GCM', iv, additionalData: name }, await sealer(env), new TextEncoder().encode(JSON.stringify(value))))}`;
}
export async function unseal(env, user, sealed) {
  const [iv, data] = sealed.split('.').map(bytes);
  return JSON.parse(new TextDecoder().decode(await crypto.subtle.decrypt({ name: 'AES-GCM', iv, additionalData: new TextEncoder().encode(user) }, await sealer(env), data)));
}
const row = (env, user) => env.DB.prepare('SELECT * FROM sarvam WHERE user = ?').bind(user).first();
export const canPractise = async (env, user) => Boolean(env.PRACTICE_LINE && (await row(env, user))?.tokens);
export const signOut = (env, user) => env.DB.prepare('DELETE FROM sarvam WHERE user = ?').bind(user).run();

async function limit(env, user) {
  if (!(await env.LOGINS.limit({ key: `practice ${user}` })).success) throw new store.Refused(429, 'Too many tries. Wait a minute.');
}
/** Sarvam's own sign-in page. It comes back to the phone itself, at [port], which the app listens on. */
export async function signIn(env, user, { port }) {
  if (!Number.isInteger(port) || port < 1024 || port > 65535) throw new store.Refused(400, 'Bad request');
  await limit(env, user);
  const back = `http://127.0.0.1:${port}/back`, verifier = random(), state = random();
  const res = await fetch(`${AT}/register`, {
    method: 'POST', headers: { 'content-type': 'application/json' }, signal: AbortSignal.timeout(15_000),
    body: JSON.stringify({ client_name: 'Sarvam Maya', redirect_uris: [back], grant_types: ['authorization_code', 'refresh_token'], response_types: ['code'], token_endpoint_auth_method: 'none' }),
  });
  const client = res.ok ? (await res.json()).client_id : '';
  if (!client) { console.log('sarvam sign-in', res.status); throw new store.Refused(502, 'Sarvam’s sign-in isn’t answering. Try again.'); }
  // a sign-in that is there already stays until the new one has worked
  await env.DB.prepare('INSERT INTO sarvam (user, asked, at) VALUES (?1,?2,?3) ON CONFLICT (user) DO UPDATE SET asked = ?2, at = ?3')
    .bind(user, await seal(env, user, { client, back, verifier, state }), Date.now()).run();
  const url = new URL(`${AT}/authorize`);
  url.search = new URLSearchParams({ response_type: 'code', client_id: client, redirect_uri: back, state, code_challenge: base64(await digest(verifier)), code_challenge_method: 'S256', resource: AT });
  return { url: url.href, state };
}
async function exchange(client, fields) {
  const res = await fetch(`${AT}/token`, { method: 'POST', body: new URLSearchParams({ client_id: client, resource: AT, ...fields }), signal: AbortSignal.timeout(15_000) });
  if (res.status >= 500 || res.status === 429) throw new store.Refused(502, 'Sarvam isn’t answering. Try again.');
  const made = await res.json().catch(() => ({}));
  return res.ok && made.access_token ? { client, access: made.access_token, refresh: made.refresh_token ?? fields.refresh_token ?? '', ends: Date.now() + (made.expires_in ?? 3600) * 1000 } : null;
}
const keep = async (env, user, tokens) => env.DB.prepare("UPDATE sarvam SET tokens = ?, asked = '' WHERE user = ?").bind(await seal(env, user, tokens), user).run();
/** The other half: what the page gave back. It counts only for the person who asked, and only once. */
export async function signedIn(env, user, { code, state }) {
  const found = await row(env, user), asked = found?.asked && Date.now() - found.at < 10 * 60_000 ? await unseal(env, user, found.asked) : null;
  if (!asked || typeof code !== 'string' || !code || code.length > 4000 || state !== asked.state) throw new store.Refused(400, 'That sign-in has ended. Try again.');
  await env.DB.prepare("UPDATE sarvam SET asked = '' WHERE user = ?").bind(user).run();
  const tokens = await exchange(asked.client, { grant_type: 'authorization_code', code, redirect_uri: asked.back, code_verifier: asked.verifier });
  if (!tokens) throw new store.Refused(400, 'Sarvam didn’t accept that sign-in. Try again.');
  await keep(env, user, tokens);
  return { ok: true };
}
async function access(env, user) {
  const found = await row(env, user);
  if (!found?.tokens) throw new store.Refused(409, AGAIN);
  let tokens = await unseal(env, user, found.tokens);
  if (tokens.ends - 60_000 < Date.now()) {
    tokens = tokens.refresh ? await exchange(tokens.client, { grant_type: 'refresh_token', refresh_token: tokens.refresh }) : null;
    if (!tokens) { await signOut(env, user); throw new store.Refused(409, AGAIN); }
    await keep(env, user, tokens);
  }
  return tokens.access;
}

// ----- asking Sarvam's voice agents, which speak MCP -----
/** The answer to [id], sent plainly or as a stream of events. */
export function readAnswer(raw, id) {
  for (const part of raw.trimStart().startsWith('{') ? [raw] : raw.split('\n').filter((l) => l.startsWith('data:')).map((l) => l.slice(5))) {
    try { const msg = JSON.parse(part); if (msg.id === id) return msg.result ?? null; } catch { /* not this one */ }
  }
  return null;
}
async function tool(token, name, args) {
  const headers = { authorization: `Bearer ${token}`, 'content-type': 'application/json', accept: 'application/json, text/event-stream' };
  const send = async (body) => {
    const res = await fetch(AT, { method: 'POST', headers, body: JSON.stringify({ jsonrpc: '2.0', ...body }), signal: AbortSignal.timeout(30_000) });
    if (res.status === 401) throw new store.Refused(409, AGAIN);
    if (!res.ok) throw new Error(`voice agents ${res.status}`);
    const session = res.headers.get('mcp-session-id');
    if (session) headers['mcp-session-id'] = session;
    return body.id ? readAnswer(await res.text(), body.id) : null;
  };
  const hello = await send({ id: 1, method: 'initialize', params: { protocolVersion: '2025-06-18', capabilities: {}, clientInfo: { name: 'maya', version: '1.0.0' } } });
  headers['mcp-protocol-version'] = hello?.protocolVersion ?? '2025-06-18';
  await send({ method: 'notifications/initialized' });
  const made = await send({ id: 2, method: 'tools/call', params: { name, arguments: args } });
  if (!made) throw new Error('voice agents gave no answer');
  return { bad: Boolean(made.isError), text: (made.content ?? []).map((c) => c.text ?? '').join('\n') };
}

// ----- the call -----
/** What the agent is told about the part it plays. */
export function part(person, owner, mix) {
  const spoken = MIXES[person.mix || mix] ?? (person.mix || mix), language = SPOKEN.includes(spoken) ? spoken : 'English';
  const about = [person.memories?.at(-1)?.summary, ...(person.cards ?? []).filter((c) => c.kind !== 'do').map((c) => c.line)].map((v) => text(v, 160)).filter(Boolean);
  return {
    language,
    variables: {
      owner_name: text(owner, 60) || 'your friend', caller_name: text(person.name, 60), caller_relation: text(person.relationship, 80) || 'friend',
      talk_about: about.slice(0, 3).join('; ') || 'nothing in particular', language_name: language,
    },
  };
}
/** Why it didn't ring, in words the owner can do something with. */
export function whyNot(said) {
  if (/verif/i.test(said)) return 'Sarvam hasn’t verified your number yet. Verify it in Sarvam’s Voice Agents, then try again.';
  if (/credit|balance|quota/i.test(said)) return 'Your Sarvam account has no credits left for calls.';
  if (/not.?found|no such|forbidden|permission/i.test(said)) return 'The practice agent isn’t in this Sarvam account. Sign in with the account that has it.';
  return 'The practice call didn’t go through. Try again.';
}
/** Rings the owner as the person saved under [who]. */
export async function practise(env, user, { who, mix }) {
  if (!env.PRACTICE_LINE) throw new store.Refused(503, 'Practice calls aren’t set up yet.');
  const [me, book] = await Promise.all([
    env.DB.prepare("SELECT name, phone FROM users WHERE id = ? AND status = 'allowed'").bind(user).first(), store.getBook(env, user),
  ]);
  if (!me?.phone) throw new store.Refused(400, 'Maya doesn’t have your phone number yet. Ask the admin to add it.');
  const people = book.data?.people ?? {}, person = Object.hasOwn(people, String(who)) ? people[String(who)] : null;
  if (!isObject(person) || !person.name) throw new store.Refused(400, 'Save this person in People first.');
  await limit(env, user);
  const line = JSON.parse(env.PRACTICE_LINE), { language, variables } = part(person, me.name, text(mix, 80));
  let made;
  try {
    made = await tool(await access(env, user), 'place_test_call', {
      app_id: line.app, app_version: line.version, phone_numbers: [me.phone], app_variables: variables, app_overrides: { initial_language_name: language },
    });
  } catch (e) {
    if (e instanceof store.Refused) throw e;
    console.log('practice call', e.name, String(e.message).slice(0, 80));
    throw new store.Refused(502, whyNot(''));
  }
  let first;
  try { first = JSON.parse(made.text).responses?.[0]; } catch { /* only an error is plain text */ }
  if (made.bad || first?.success === false) {
    console.log('practice call refused', made.text.replace(/\d{5,}/g, '…').slice(0, 200));
    throw new store.Refused(502, whyNot(made.text));
  }
  return { number: line.number ?? '' };
}
