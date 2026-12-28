/** Turns a short note about a call into a memory of it and cards for the next one. Stores nothing. */
import * as W from './words.js';
import * as sarvam from './sarvam.js';
import { isObject, objectIn, today } from './talk.js';
import { Refused, getBook } from './store.js';

const MOST_CARDS = 5;

/** The cards are read on screen, so they stay in English letters whatever the mix. */
export const lineLanguage = (mix) => (W.MIXES[mix] ? `${W.MIXES[mix]} mixed with English (${mix})` : mix.slice(0, 80) || 'English');
/** The model miscounts weekdays, so it gets the dates. */
export const calendar = () => `Today: ${today().weekday} ${today().long}\nCalendar: tomorrow is ${[1, 2, 3, 4, 5, 6, 7].map((n) => `${today(n).weekday} = ${today(n).long}`).join(', ')}`;

/** The model's memory and cards, checked. Throws rather than guess at a bad one. */
export function readReply(reply, open, day) {
  const made = objectIn(reply), { memory, cards: items } = made;
  if (!isObject(memory) || typeof memory.summary !== 'string' || !Array.isArray(items)) throw new Error('bad shape');
  const summary = memory.summary.trim().slice(0, 300), left = new Map(open.map((c) => [c.id, c])), cards = [];
  for (const item of items) {
    if (isObject(item) && left.has(item.keep)) { cards.push(left.get(item.keep)); left.delete(item.keep); continue; } // copied, so the model cannot reword it
    if (!isObject(item) || !['ask', 'tell'].includes(item.kind)) throw new Error('bad kind');
    if (typeof item.line !== 'string' || typeof item.about !== 'string' || !item.line.trim() || item.line.trim().length > 160) throw new Error('bad line');
    cards.push({ id: crypto.randomUUID().replaceAll('-', ''), kind: item.kind, line: item.line.trim(), about: item.about.trim().slice(0, 200), created: day });
  }
  return { memory: summary ? { date: day, summary, feeling: memory.feeling in W.FEELINGS ? memory.feeling : '' } : null, cards: cards.slice(0, MOST_CARDS) };
}

/** What a paper said, in lines a person can check. '' when it said nothing. */
export function paperText(made) {
  if (!isObject(made)) return '';
  const one = (v) => (typeof v === 'string' ? v.replace(/\s+/g, ' ').trim().slice(0, 200) : ''), many = (v) => (Array.isArray(v) ? v.map(one).filter(Boolean).slice(0, 6).join('; ') : '');
  const parts = [one(made.date) && `date: ${one(made.date)}`, one(made.place) && `place: ${one(made.place)}`, many(made.people) && `people: ${many(made.people)}`, many(made.facts), many(made.todo) && `to do: ${many(made.todo)}`].filter(Boolean);
  return parts.length ? `${one(made.kind) || 'A paper'}. ${parts.join('. ')}`.slice(0, 1500) : '';
}
/** The names a note is likely to have, so they are spelled the owner's way. */
async function names(me, name) {
  const { data } = await getBook(me.env, me.id);
  return [...new Set([name, ...Object.values(data?.people ?? {}).flatMap((p) => [p?.name, p?.calls])].map((n) => String(n ?? '').trim().slice(0, 40)).filter(Boolean))].slice(0, 40);
}
async function hear(me, clip, name) {
  try {
    const said = await sarvam.dictate(me, clip, await names(me, name));
    if (said) return said;
  } catch (e) { me.log('dictate failed', e); }
  return sarvam.transcribe(me, clip, 'codemix', 'unknown'); // word for word, umms and all
}

export async function notes(me, form) {
  const get = (k) => String(form.get(k) ?? ''), file = form.get('file'), paper = form.get('paper'), typed = get('text').trim();
  if ([Boolean(typed), file instanceof Blob, paper instanceof Blob].filter(Boolean).length !== 1) throw new Refused(400, 'Send a recording, a picture or text');
  let open;
  try {
    open = JSON.parse(get('cards') || '[]').slice(0, MOST_CARDS).map((c) => Object.fromEntries(['id', 'kind', 'line', 'about', 'created'].map((k) => {
      if (!(k in c)) throw new Error(k);
      return [k, String(c[k]).slice(0, 200)];
    })));
  } catch { throw new Refused(400, 'Bad cards'); }
  let heard = typed.slice(0, 2000);
  try {
    if (file instanceof Blob) heard = await hear(me, new Uint8Array(await file.slice(0, 2_000_000).arrayBuffer()), get('name'));
    if (paper instanceof Blob) {
      if (paper.size > 5_000_000) throw new Refused(413, 'That picture is too large.');
      heard = paperText(await sarvam.readPaper(me, await paper.arrayBuffer(), W.PAPER));
      if (!heard) throw new Refused(422, 'I couldn’t read that. Try a clearer photo.');
    }
    if (!heard) throw new Refused(422, "I couldn't hear that. Try again, or type it.");
    const reply = await sarvam.chat(me, [{ role: 'system', content: W.NOTES }, {
      role: 'user', content: `${calendar()}\nThe person: ${get('name').slice(0, 60) || 'not said'}, ${get('relationship').slice(0, 80) || 'not said'}\n`
        + `Write each line in: ${lineLanguage(get('language'))}, using English letters\nOpen cards: ${JSON.stringify(open)}\n\n${paper ? 'What a paper says that I want to bring up with them. It is not a call, so the memory is only what the paper says, and feeling is ""' : 'My note'}:\n${heard}`,
    }], { model: W.READER, max: 900, temperature: 0.2 });
    return { heard, ...readReply(reply, open, today().iso) };
  } catch (e) {
    if (e instanceof Refused) throw e;
    me.log('notes failed', e); // never the words
    throw new Refused(502, 'Maya couldn’t make cards. Try again.');
  }
}
