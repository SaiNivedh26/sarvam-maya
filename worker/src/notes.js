/** Turns a short note about a call into a memory of it and cards for the next one. Stores nothing. */
import * as W from './words.js';
import * as sarvam from './sarvam.js';
import { isObject, objectIn, today } from './talk.js';
import { Refused } from './store.js';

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

export async function notes(me, form) {
  const get = (k) => String(form.get(k) ?? ''), file = form.get('file'), typed = get('text').trim();
  if (Boolean(typed) === file instanceof Blob) throw new Refused(400, 'Send a recording or text');
  let open;
  try {
    open = JSON.parse(get('cards') || '[]').slice(0, MOST_CARDS).map((c) => Object.fromEntries(['id', 'kind', 'line', 'about', 'created'].map((k) => {
      if (!(k in c)) throw new Error(k);
      return [k, String(c[k]).slice(0, 200)];
    })));
  } catch { throw new Refused(400, 'Bad cards'); }
  let heard = typed.slice(0, 2000);
  try {
    if (file instanceof Blob) heard = await sarvam.transcribe(me, new Uint8Array(await file.slice(0, 2_000_000).arrayBuffer()), 'codemix', 'unknown');
    if (!heard) throw new Refused(422, "I couldn't hear that. Try again, or type it.");
    const reply = await sarvam.chat(me, [{ role: 'system', content: W.NOTES }, {
      role: 'user', content: `${calendar()}\nThe person: ${get('name').slice(0, 60) || 'not said'}, ${get('relationship').slice(0, 80) || 'not said'}\n`
        + `Write each line in: ${lineLanguage(get('language'))}, using English letters\nOpen cards: ${JSON.stringify(open)}\n\nMy note:\n${heard}`,
    }], { model: W.READER, max: 900, temperature: 0.2 });
    return { heard, ...readReply(reply, open, today().iso) };
  } catch (e) {
    if (e instanceof Refused) throw e;
    me.log('notes failed', e); // never the words
    throw new Refused(502, 'Maya couldn’t make cards. Try again.');
  }
}
