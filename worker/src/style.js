/**
 * How this owner talks in each mix, learned from what they said at setup in the app. Nothing about it is in the code.
 * Until someone has answered enough questions in a mix, Maya keeps to plain, neutral speech there: plain beats wrong slang.
 */
import * as W from './words.js';
import { ask } from './sarvam.js';
import { fill, isAscii, isObject, language, objectIn } from './talk.js';

export const ENOUGH = 6; // answers in a mix before Maya talks like the owner in it

/** What is known about the owner in this mix, or null until there is enough. */
export const of = (me, mix) => ((me.data.styles[mix]?.answers ?? 0) >= ENOUGH ? me.data.styles[mix] : null);
export const tokens = (text) => text.split(/[\s.,!?…"“”'‘’()|-]+/).filter(Boolean);
/** How much of it is English, 0 to 1. */
export function englishShare(text) {
  const all = tokens(text);
  return all.length ? all.filter((w) => isAscii(w) && /[a-z]/i.test(w)).length / all.length : 0;
}
/** The answers alone, out of "moment: answer" lines. */
export const said = (examples) => (examples ?? '').split('\n').map((l) => (l.includes(': ') ? l.slice(l.indexOf(': ') + 2).trim() : '')).filter(Boolean);

/** The forms the model noticed, {book: mine}, keeping only ones the owner really said. */
export function checked(reply, answers) {
  let found;
  try { found = objectIn(reply); } catch { return {}; }
  const mine = new Set(answers.flatMap(tokens)), forms = {};
  for (const f of Array.isArray(found.forms) ? found.forms.filter(isObject) : []) {
    const book = String(f.book ?? '').trim(), own = String(f.mine ?? '').trim();
    // the owner's own word stays; a "book" word they also said themselves is theirs too
    if (mine.has(own) && book && !mine.has(book) && !book.includes(' ') && !isAscii(book) && !isAscii(own)) forms[book] = own;
  }
  return forms;
}

/** Read the owner's answers in a mix. Does nothing when they haven't changed. */
export async function learn(me, mix, examples) {
  const answers = said(examples);
  if (!mix || !answers.length) {
    if (mix in me.data.styles) { delete me.data.styles[mix]; me.keep('styles'); }
    return {};
  }
  let mark = [...new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(examples)))].map((b) => b.toString(16).padStart(2, '0')).join('');
  if (me.data.styles[mix]?.mark === mark) return me.data.styles[mix];
  let forms = {};
  if (language(mix)) {
    try {
      forms = checked(await ask(me, fill(W.READ_STYLE, { name: language(mix) }), answers.join('\n'), 700, W.READER), answers);
    } catch (e) {
      me.log('reading the answers failed', e);
      mark = ''; // so the next change of anything tries again
    }
  }
  const made = {
    mark, answers: answers.length, english: Math.round(englishShare(answers.join(' ')) * 100) / 100,
    words: Math.round(answers.reduce((n, a) => n + tokens(a).length, 0) / answers.length), forms,
  };
  me.data.styles[mix] = made;
  me.keep('styles');
  return made;
}

/** Whether it uses a written form where the owner has a spoken one. */
export function isBookish(me, text, mix) {
  const forms = of(me, mix)?.forms ?? {};
  return tokens(text).some((w) => Object.hasOwn(forms, w));
}

/** How to meet the other person halfway, in words for the model. Empty until they have said enough. */
export function listener(theirs) {
  const recent = theirs.slice(-8).filter((t) => tokens(t).length >= 2);
  if (recent.length < 2) return '';
  const share = englishShare(recent.join(' ')), long = recent.reduce((n, t) => n + tokens(t).length, 0) / recent.length;
  const mix = share < 0.1 ? 'hardly any English' : share < 0.3 ? 'a little English' : share < 0.6 ? 'about half English' : 'mostly English';
  return `\n\nWho I'm hearing: they use ${mix} and ${long < 6 ? 'short' : 'longer'} turns. Still sound like me, but lean `
    + 'towards that, and be as formal or relaxed as they are. If they seem lost or ask again, use simpler words and one idea.';
}
/** Slightly slower with a slow talker, and as chosen with anyone else. [rates] are beats a second. */
export function paceFor(rates) {
  if (rates.length < 3) return 1;
  const last = rates.slice(-7).sort((a, b) => a - b), middle = last[last.length >> 1];
  return Math.round(Math.min(1, Math.max(0.9, 1 + (middle - 5) * 0.04)) * 100) / 100;
}
