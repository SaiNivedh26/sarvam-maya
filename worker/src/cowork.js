/**
 * The owner's own Gmail, Calendar, Drive and Tasks, next to what Maya knows about their calls. An agent on Sarvam does the
 * work, always as one named person, so nobody can reach another's Google. They sign in on Google's page: no password or
 * Google key ever comes here. The agent gets summaries, to-dos and notes, and the conversation is deleted afterwards.
 */
import * as store from './store.js';
import { converse } from './sarvam.js';
import { TOOLS } from './connect.js';
import { isObject, today } from './talk.js';

export const APPS = { gmail: 'Gmail', googlecalendar: 'Google Calendar', googledrive: 'Google Drive', googletasks: 'Google Tasks' };
const KINDS = ['ask', 'tell', 'do'], DAYS = 14;
const text = (v, n) => (typeof v === 'string' ? v.trim().slice(0, n) : '');

/** What happened, from the agent's events: its answer, notes it suggests, the apps to sign in to, and whether it was held back. */
export function readEvents(events, names) {
  const made = { answer: '', notes: [], signIn: [], held: false, off: '' };
  const known = new Map(names.map((n) => [n.toLowerCase(), n]));
  for (const e of events) {
    const d = isObject(e?.data) ? e.data : {};
    if (e?.type === 'data-auth-request' && Object.hasOwn(APPS, d.integration) && /^https:\/\/[^/@\s]+\//.test(d.authUrl ?? '')) {
      if (!made.signIn.some((s) => s.app === d.integration)) made.signIn.push({ app: d.integration, name: APPS[d.integration], url: d.authUrl });
    } else if (e?.type === 'data-approval-request') made.held = true;
    else if (e?.type === 'off') made.off = APPS[d.app] ?? '';
    else if (e?.type === 'data-output' && isObject(d.output)) {
      made.answer = text(d.output.answer, 1500);
      made.notes = (Array.isArray(d.output.notes) ? d.output.notes : []).filter(isObject)
        .map((n) => ({ name: known.get(text(n.name, 60).toLowerCase()), kind: n.kind, line: text(n.line, 160).replace(/\s+/g, ' ') }))
        .filter((n) => n.name && n.line && KINDS.includes(n.kind)).slice(0, 3);
    }
  }
  return made;
}

/** Says so when it needed an app they took out of Maya. */
export function settle(made) {
  const { off, ...rest } = made;
  return off ? { ...rest, answer: `${off} isn’t connected to Maya now. Connect it again to use it.` } : rest;
}

// ----- which apps -----
const offOf = async (env, user) => (await env.DB.prepare('SELECT app FROM apps_off WHERE user = ?').bind(user).all()).results.map((r) => r.app);
const known = (app) => { if (!Object.hasOwn(APPS, app)) throw new store.Refused(400, 'No such app'); return app; };
/** gmail=yes and so on, for all four or not at all: a guess here would show the wrong button. */
export function readStatus(answer) {
  const found = Object.fromEntries([...answer.toLowerCase().matchAll(/\b([a-z]+) ?= ?(yes|no)\b/g)].map(([, app, on]) => [app, on === 'yes']));
  if (!Object.keys(APPS).every((app) => app in found)) throw new Error('no status');
  return found;
}
export async function apps(me) {
  const [off, events] = await Promise.all([offOf(me.env, me.id), converse(me, me.env.COWORK_AGENT, 'STATUS')]);
  const on = readStatus(readEvents(events, []).answer);
  return { apps: Object.entries(APPS).map(([app, name]) => ({ app, name, on: on[app] && !off.includes(app) })) };
}
/** Takes one app out of Maya. Sarvam has no way to end one person's sign-in, so from here on it is simply never used. */
export const dropApp = (env, user, app) => env.DB.prepare('INSERT INTO apps_off (user, app) VALUES (?,?) ON CONFLICT DO NOTHING').bind(user, known(app)).run();

/** A page to sign in to one app, or none if this person already has. */
export async function signIn(me, app) {
  await me.env.DB.prepare('DELETE FROM apps_off WHERE user = ? AND app = ?').bind(me.id, known(app)).run();
  const { signIn: asked, answer } = readEvents(await converse(me, me.env.COWORK_AGENT, `SIGN IN ${app}`), []);
  const link = asked.find((s) => s.app === app);
  if (!link && !answer) throw new Error('no answer');
  return { connected: !link, url: link?.url ?? '' };
}

/** What Maya knows of their calls, for the agent. It also notes on [me] which apps may not be used. */
export async function factsFor(me) {
  const [{ calls }, { people }, off] = await Promise.all([TOOLS.recent_calls.run(me.env, me.id, { days: DAYS }), TOOLS.people.run(me.env, me.id, {}), offOf(me.env, me.id)]);
  me.off = off;
  return {
    facts: { today: `${today().weekday} ${today().long}`, time_zone: 'Asia/Kolkata', calls: calls.slice(0, 40), people, ...(off.length && { apps_they_took_out: off }) },
    names: people.map((p) => p.name),
  };
}
export async function cowork(me, words) {
  const asked = text(words, 500);
  if (!asked) throw new store.Refused(400, 'Say what you need.');
  const { facts, names } = await factsFor(me);
  const made = settle(readEvents(await converse(me, me.env.COWORK_AGENT, `FACTS ${JSON.stringify(facts)}\n\nASK ${asked}`), names));
  if (!made.answer && !made.signIn.length && !made.held) throw new Error('no answer');
  return made;
}

/** A note the owner chose to keep for the next call. */
export const keepNote = (env, user, note) => TOOLS.save_note.run(env, user, note).catch((e) => {
  throw e.name === 'Wrong' ? new store.Refused(400, e.message) : e;
});
