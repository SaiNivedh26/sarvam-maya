/**
 * The owner's week, from the receipts of their calls: who to call next, what they promised, and what to ask. An agent
 * on Sarvam writes it. It gets names, dates, summaries and to-dos, never what was said or how it sounded, and the
 * conversation with it is deleted once it has answered.
 */
import * as store from './store.js';
import { agent, readAloud } from './sarvam.js';
import { isObject, today } from './talk.js';

const DAYS = 7;
const text = (v, n) => (typeof v === 'string' ? v.replace(/\s+/g, ' ').trim().slice(0, n) : '');
const list = (v, n, read) => (Array.isArray(v) ? v.filter(isObject).map(read).slice(0, n) : []);
export const dateOf = (at) => new Date(at + 5.5 * 3_600_000).toLocaleDateString('en-GB', { timeZone: 'UTC', weekday: 'long', day: 'numeric', month: 'long' });

/** What came back, checked. Only people from [names] are kept, so nobody is made up. */
export function readWeek(made, names) {
  if (!isObject(made) || !text(made.headline, 200)) throw new Error('bad week');
  const known = new Map(names.map((n) => [n.toLowerCase(), n])), who = (v) => known.get(text(v, 60).toLowerCase());
  return {
    headline: text(made.headline, 200),
    calls: list(made.calls, 3, (c) => ({ name: who(c.name), why: text(c.why, 160), ask: text(c.ask, 160) })).filter((c) => c.name && c.why),
    promises: list(made.promises, 5, (p) => ({ name: who(p.name), what: text(p.what, 140) })).filter((p) => p.name && p.what),
  };
}
/** The same, as it is read aloud. */
export const spokenWeek = (w) => [
  w.headline, ...w.calls.map((c) => `Call ${c.name}. ${c.why} ${c.ask}`),
  w.promises.length ? `You promised: ${w.promises.map((p) => `${p.what}, for ${p.name}`).join('. ')}.` : '',
].filter(Boolean).join('\n');

/** Made again when a call was added or taken away, or on a new day. Otherwise the last one stands. */
export async function week(me) {
  const calls = await store.callsSince(me.env, me.id, Date.now() - DAYS * 86_400_000);
  if (!calls.length) return { calls: [], promises: [], headline: '' };
  const place = `users/${me.id}/week.json`, mark = `${today().iso} ${calls.map((c) => c.id).join()}`;
  const kept = await (await me.env.FILES.get(place))?.json();
  if (kept?.mark === mark) return kept.week;
  const quiet = (await store.lastTalked(me.env, me.id)).filter((p) => !calls.some((c) => c.name === p.name));
  const facts = {
    today: `${today().weekday} ${today().long}`,
    calls: calls.map((c) => ({ date: dateOf(c.started), name: c.name, who: c.relationship, summary: c.receipt.summary ?? '', felt: c.receipt.feeling ?? '', todo: c.receipt.actions ?? [] })),
    last_called: quiet.map((p) => ({ name: p.name, who: p.relationship, date: dateOf(p.started) })),
  };
  const made = readWeek(await agent(me, me.env.WEEK_AGENT, JSON.stringify(facts)), [...calls, ...quiet].map((c) => c.name));
  await me.env.FILES.put(place, JSON.stringify({ mark, week: made }));
  await me.env.FILES.delete(`users/${me.id}/week.mp3`);
  return made;
}
export async function weekAloud(me) {
  const made = await week(me);
  if (!made.headline) throw new store.Refused(404, 'No calls this week yet.');
  const place = `users/${me.id}/week.mp3`, kept = await me.env.FILES.get(place);
  const sound = kept ? await kept.arrayBuffer() : await readAloud(me, spokenWeek(made));
  if (!kept) await me.env.FILES.put(place, sound);
  return new Response(sound, { headers: { 'content-type': 'audio/mpeg' } });
}
