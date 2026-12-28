/** The words of a call: reading what the model wrote, tidying it, and telling the model who it is talking to. */
import * as W from './words.js';
import * as style from './style.js';

export const fill = (text, values) => text.replace(/\{([a-z]+)\}/g, (all, name) => values[name] ?? all);
export const words = (text) => String(text).split(/\s+/).filter(Boolean);
export const isAscii = (text) => /^[\x00-\x7f]*$/.test(text);
export const isObject = (x) => Boolean(x) && typeof x === 'object' && !Array.isArray(x);
export const clean = (value, limit) => words(value ?? '').join(' ').slice(0, limit);
export const safe = (s) => s.replace(/[.*+?^${}()|[\]\\/-]/g, '\\$&');
const either = (list) => [...list].sort((a, b) => b.length - a.length).map(safe).join('|');
const strip = (text, chars) => {
  let a = 0, b = text.length;
  while (a < b && chars.includes(text[a])) a++;
  while (b > a && chars.includes(text[b - 1])) b--;
  return text.slice(a, b);
};

/** How alike two texts are, 0 to 1: twice what matches over the length of both, longest pieces first. */
export function alike(a, b) {
  if (!a.length && !b.length) return 1;
  const match = (al, ah, bl, bh) => {
    let best = 0, ai = 0, bi = 0, before = new Map();
    for (let i = al; i < ah; i++) {
      const row = new Map();
      for (let j = b.indexOf(a[i], bl); j >= 0 && j < bh; j = b.indexOf(a[i], j + 1)) {
        const n = (before.get(j - 1) ?? 0) + 1;
        row.set(j, n);
        if (n > best) { best = n; ai = i - n + 1; bi = j - n + 1; }
      }
      before = row;
    }
    return best ? best + match(al, ai, bl, bi) + match(ai + best, ah, bi + best, bh) : 0;
  };
  return (2 * match(0, a.length, 0, b.length)) / (a.length + b.length);
}

/** The first JSON object in a reply. Throws when there is none. */
export function objectIn(reply) {
  const start = reply.indexOf('{'), end = reply.lastIndexOf('}');
  if (start < 0 || end < start) throw new Error('no object');
  return JSON.parse(reply.slice(start, end + 1));
}

/** The day it is for people in India. */
export function today(plus = 0) {
  const d = new Date(Date.now() + 5.5 * 3_600_000 + plus * 86_400_000);
  const part = (o) => d.toLocaleDateString('en-GB', { timeZone: 'UTC', ...o });
  return { iso: d.toISOString().slice(0, 10), weekday: part({ weekday: 'long' }), long: `${d.getUTCDate()} ${part({ month: 'long' })} ${d.getUTCFullYear()}` };
}

// ----- what came back from the model -----
/** How they seem, if the model said so, and the rest of its reply. */
export function splitFeeling(reply) {
  const found = /^\s*feeling\s*:\s*(\w+)[ .]*(?:\n|$)/i.exec(reply || '');
  if (!found) return ['', reply || ''];
  const feeling = found[1].toLowerCase();
  return [feeling in W.FEELINGS ? feeling : '', reply.slice(found[0].length)];
}

/** The model's single reply without quotes or a speaker label. */
export function cleanLine(reply) {
  const line = strip((reply || '').trim().split(/\r?\n/)[0].trim().replace(W.LABEL, ''), '"“” ');
  return (line.replace(W.OPENER, '') || line).slice(0, 200);
}

/** The line as the voice reads it best: dots make long pauses, hyphenated suffixes stumble. */
export const speakable = (text) => text.replace(/\s*(\.{2,}|…)\s*(?=[^\s.…])/g, ', ').replace(/\s*(\.{2,}|…)/g, '.')
  .replace(/([?!,.]),/g, '$1').replace(/(?<=[A-Za-z0-9])-(?=[\u0900-\u0d7f])/g, '');

/** The lines finished so far in a (possibly still streaming) JSON array. */
export function suggestionsIn(reply) {
  const start = (reply || '').indexOf('['), items = [];
  if (start < 0) return items;
  for (const [quoted] of reply.slice(start).matchAll(/"(?:[^"\\\n]|\\.)*"/g)) {
    try {
      const line = JSON.parse(quoted).trim().replace(W.LABEL, '');
      if (line && line.length <= 200) items.push(line);
    } catch { /* half an escape */ }
  }
  return items.slice(0, 3);
}

// ----- languages -----
/** The Indian language in a mix, by its nickname or its own name. Empty for English and for mixes of several. */
export function language(mix) {
  const name = W.MIXES[mix] ?? mix;
  return name in W.CODES ? name : '';
}
export function scriptOf(text) {
  const counts = W.SCRIPTS.map(([a, b, code]) => [[...text].filter((c) => c >= a && c <= b).length, code]);
  const best = counts.reduce((x, y) => (y[0] > x[0] ? y : x));
  return best[0] ? best[1] : 'en-IN';
}
/** One accent for the whole call: the mix's language, even for a line that is all English. */
export const voiceLanguage = (text, mix) => W.CODES[W.MIXES[mix] ?? mix] ?? scriptOf(text);
/** What the chosen language mix means, for the model. */
export function speakAs(mix) {
  if (!mix || mix === 'English') return 'relaxed Indian English, using another language only where my examples do';
  if (W.MIXES[mix]) return `${mix}: ${W.MIXES[mix]} and English mixed in the same sentence, the way it is really spoken`;
  if (mix in W.CODES) return `everyday spoken ${mix}, not bookish, keeping the English words people normally use`;
  return `my own mix: ${mix}`;
}
/** Whether the Indian words came out in English letters, which the voice reads as broken English. */
export function spelledOut(text, mix) {
  const known = new Set((W.SPELLED[language(mix)] ?? '').split(' '));
  return (text.toLowerCase().match(/[a-z]+/g) ?? []).filter((w) => known.has(w)).length >= 2;
}

// ----- what they said -----
const bare = (text, marks) => words(text).map((w) => strip(w, marks).toLowerCase());
const HELLOS = new Set('hello hallo helo ஹலோ ഹലോ हेलो हैलो हलो హలో ಹಲೋ হ্যালো'.split(' '));

/** Whether they are telling us that they didn't hear: "ஆ?", "hello?", "I can't hear you". */
export function missedIt(text) {
  if (W.CANT_HEAR.test(text)) return true;
  const said = bare(text, '.,!?…').filter(Boolean);
  return said.length > 0 && said.length <= 2 && (said.every((w) => HELLOS.has(w))
    || (text.includes('?') && said.every((w) => W.HELLO.has(w) || W.FILLERS.has(w))));
}
/** A sound that means "go on". With a question mark it means "what?", which wants an answer. */
export const onlyFiller = (text) => !text.includes('?') && bare(text, '.,!…').filter(Boolean).every((w) => W.FILLERS.has(w));

/** Maya's own line coming back through the other person's speaker. */
export function isEcho(heard, said) {
  const plain = (t) => words(t.toLowerCase().replace(/[.,!?…-]/g, ' ')).join(' ');
  heard = plain(heard); said = plain(said);
  return Boolean(heard && said) && ((said.includes(heard) && heard.length > 8) || alike(heard, said) > 0.6);
}

const after = (line) => line.slice(line.indexOf(': ') + 2);
/** The call as real back-and-forth turns, which flows better than one block of transcript. */
export function asChat(all) {
  let lines = all.slice(-12);
  const idle = (t) => missedIt(t) || onlyFiller(t), said = lines.length ? after(lines.at(-1)) : '';
  if (words(said).length >= 2 && !idle(said)) {
    // once they say something real, the hellos and mms before it only make it look unclear
    const mine = lines.findLastIndex((l) => l.startsWith('You: '));
    lines = [...lines.slice(0, mine + 1), ...lines.slice(mine + 1, -1).filter((l) => !idle(after(l))), lines.at(-1)];
  }
  const turns = [];
  for (const line of lines) {
    const who = line.slice(0, line.indexOf(': ')), role = who === 'You' ? 'assistant' : 'user';
    // a reply of ours always takes this shape
    const content = who === 'Heard' ? line : role === 'assistant' ? `feeling: calm\n${after(line)}` : after(line);
    if (turns.at(-1)?.role === role) turns.at(-1).content += '\n' + content;
    else turns.push({ role, content });
  }
  if (turns.length > 1 && turns.at(-1).role === 'user' && missedIt(after(lines.at(-1)))) turns.at(-1).content += W.MISSED;
  if (!turns.length || turns.at(-1).role === 'assistant') turns.push({ role: 'user', content: '(Nothing from them yet. It is my turn to speak.)' });
  return turns;
}

/** Whether my last turn already ended in a question. */
export const asked = (lines) => (lines.findLast((l) => l.startsWith('You: ')) ?? '').trimEnd().endsWith('?');
/** The line without its closing question, if something worth saying is left. */
export function dropQuestion(line) {
  const parts = line.trim().split(/(?<=[.!?])\s+/), rest = parts.slice(0, -1).join(' ');
  return parts.at(-1).endsWith('?') && words(rest).length >= 3 ? rest : line;
}
/** The line without a how-are-you, if anything else is in it. Mid-call it sounds like the call starting over. */
export const dropHowAreYou = (line) => line.trim().split(/(?<=[.!?।])\s+/).filter((p) => !W.HOW_ARE_YOU.test(p)).join(' ');

// ----- names and pet words -----
const mineOf = (lines, last) => lines.filter((l) => l.startsWith('You: ')).slice(-last);
/** At most one "டா" in a line, and none if one of my last four lines had it: models say it every time. */
export function easePetWords(line, lines) {
  const keep = mineOf(lines, 4).some((l) => new RegExp(W.PET, 'i').test(l)) ? 0 : 1;
  let found = 0;
  const out = line.replace(new RegExp(W.PET, 'gi'), (m) => (++found <= keep ? m : ''))
    .replace(/\s+(?=[,.!?]|$)/g, '').replace(/^[\s,.!?]+/, '').replace(/\s{2,}/g, ' ').trim();
  return out || line;
}

const kin = (group) => W.KIN[group].split(' ');
/** Which family word this is, so that thatha and தாத்தா are the same. */
export const kinOf = (calls) => (calls && Object.keys(W.KIN).find((k) => kin(k).includes(calls.toLowerCase()))) || '';

/** What we call them, at most once in a line and not again for the next six: saying it every time is no respect. */
export function easeNames(line, lines, person) {
  const who = (person.relationship ?? '').toLowerCase(), calls = person.calls ?? '', named = words(person.name ?? '').filter((w) => w.length > 2);
  const group = kinOf(calls) || ['grand', 'mother', 'father'].find((k) => who.includes(k)) || 'other';
  if (calls) { // any other name for them, said to their face, is wrong
    const right = new Set([...words(calls), calls.toLowerCase(), ...kin(group)]);
    const wrong = new Set([...Object.keys(W.KIN).filter((k) => k !== group).flatMap(kin), ...named].filter((w) => !right.has(w)));
    line = line.replace(new RegExp(`(?:^|(?<=[,.!?।]))\\s*(?:${either(wrong)})\\s*(?=[,.!?।]|$)`, 'gi'), '');
    line = line.replace(/[,\s]+([,.!?।])/g, '$1').replace(/^[ ,.!?।]+/, '').replace(/[ ,]+$/, '') || line;
  }
  const known = new Set([...(calls ? [calls] : []), ...kin(group), ...named.filter((w) => /^\p{L}+$/u.test(w))]);
  const called = `(?:,\\s*)?(?<![^\\s"'(,.!?।])(?:${either(known)})(?=[\\s,.!?।]|$)`;
  let left = mineOf(lines, 6).some((l) => new RegExp(called, 'i').test(l)) ? 0 : 1;
  const out = line.replace(new RegExp(called, 'gi'), (m) => (--left >= 0 ? m : '')).replace(/\s+(?=[,.!?।])/g, '')
    .replace(/^[\s,.!?।]+/, '').replace(/([.!?।])\s*,\s*/g, '$1 ');
  return out.replace(/\s{2,}/g, ' ').trim() || line;
}

// ----- who this is -----
export function toneFor(relationship) {
  const word = (relationship.toLowerCase().match(/[a-z]+/g) ?? []).find((w) => w in W.TONES);
  return word ? W.TONES[word] : '';
}
/** What the app said about the person on this call, checked. */
export function readPerson(msg) {
  const items = (key) => (Array.isArray(msg[key]) ? msg[key].filter(isObject) : []), cards = items('cards').slice(0, 5);
  return {
    name: clean(msg.name, 60), relationship: clean(msg.relationship, 80), calls: clean(msg.calls, 30), mix: clean(msg.mix, 80),
    examples: String(msg.examples ?? '').slice(0, 2500), call: /^[0-9a-f-]{36}$/.test(msg.call) ? msg.call : '', practice: msg.practice === true,
    memories: items('memories').slice(-6).map((m) => `${clean(m.date, 10)}: ${clean(m.summary, 300)}${m.feeling in W.FEELINGS ? ` They seemed ${m.feeling}.` : ''}`),
    cards: cards.map((c) => `${c.kind === 'ask' ? 'Ask' : 'Tell'}: ${clean(c.line, 160)}`),
    // the same cards whole, for the receipt to keep the ones not talked about
    open: cards.filter((c) => c.id).map((c) => Object.fromEntries(['id', 'kind', 'line', 'about', 'created'].map((k) => [k, clean(c[k], 200)]))),
  };
}
function about(profile, person) {
  let who = person.relationship || profile.relationship || 'not said', tone = toneFor(who);
  const calls = person.calls ?? '', day = today();
  if (person.name) who = `${person.name}, ${who}`; // a contact's name isn't always what they are called
  if (calls) tone = `${tone}. I call them ${calls}, written in the script of my mix. Never call them anything else`.replace(/^[. ]+/, '');
  const spoken = person.mix ? person : profile; // the person's own mix and its examples go together
  const elder = W.ELDERS.test(who) || ['grand', 'father'].includes(kinOf(calls)) || ['sir', 'madam'].includes(calls.toLowerCase());
  return `Today: ${day.weekday} ${day.iso}\nWho I'm talking to: ${who}\nMy interests (use only if it fits): ${profile.interests || 'not said'}\n`
    + (tone ? `How to talk to them: ${tone}\n` : '') + (elder ? W.ELDER : '') + `How to speak: ${speakAs(spoken.mix ?? '')}\n`
    + `Examples of how I talk: ${profile.style || 'none given'}\n` + (spoken.examples ? `How I answer, in this mix:\n${spoken.examples}\n` : '')
    + `\nWhat I remember from earlier calls, oldest first:\n${(person.memories ?? []).join('\n') || 'Nothing saved.'}`
    + `\n\nWhat I wanted to ask or tell them this time:\n${(person.cards ?? []).join('\n') || 'Nothing noted.'}`;
}

/** Everything the model gets for one turn. [me] is the owner (user.js), [trying] are lessons being tested. */
export function prompt(me, { profile = me.data.profile, person = {}, lines, mix, shape, trying = [], again = false, joined = '' }) {
  return [{
    role: 'system',
    content: W.STYLE + guide(me, mix, trying) + marks(me.rhythm(mix)) + shape + '\n\n' + about(profile, person) + joined
      + (again ? '\n\nThis turn: ask nothing. React and say your own bit.' : ''),
  }, ...asChat(lines)];
}

/** What the model is told about punctuation in this mix. */
function marks(mine) {
  const shown = mine.shown.join('\n');
  return '\n\nEvery mark you write is a pause that can be heard.' + (mine.marks === 'full' ? W.FULL : W.LIGHT)
    + (shown ? `\nLines I marked myself. Learn only where the pauses go, never reuse the words:\n${shown}` : '');
}

/** The live lessons for a mix, the owner's own first, then the newest. */
export function lessons(me, mix, kind) {
  return me.data.lessons.filter((l) => l.status === 'live' && l.kind === kind && language(l.mix) === language(mix) && (language(mix) || l.mix === mix))
    .sort((a, b) => (a.source !== 'you') - (b.source !== 'you') || b.changed - a.changed);
}
/** What the model is told about this mix. */
export function guide(me, mix, trying = []) {
  // "say it again" was right for one unclear moment. Shown on every turn, it becomes her answer to clear questions too
  const learned = [...trying, ...lessons(me, mix, 'example')].slice(0, 10).filter((l) => !W.SAY_AGAIN.test(l.after));
  let shown = learned.filter((l) => l.before).map((l) => `Them: ${l.before} -> ${l.after}`).join('\n');
  if (shown) shown = `\nWhat I would really say (closest to me, follow these first):\n${shown}`;
  if (!mix || mix === 'English') return shown;
  const name = language(mix), mine = style.of(me, mix);
  const script = name ? `\n- ${name} words always in ${name} script, never spelled in English letters: my voice can't read those.` : '';
  if (!mine) return W.PLAIN + script + shown;
  const forms = Object.entries(mine.forms).slice(0, 12).map(([book, own]) => `${own} (never ${book})`).join(', ');
  return W.LIKE_ME + script + `\n- About ${Math.round(mine.english * 10) * 10}% of my words are English, and I say around ${mine.words} words at a time.`
    + (forms ? `\n- My short forms: ${forms}.` : '') + shown;
}
/** The line in the owner's own short forms, and without letters from scripts nobody here uses. */
export function loosen(me, text, mix) {
  text = text.replace(/\s*[\u0370-\u06ff\u3040-\u9fff\uac00-\ud7af]+/g, '');
  const swaps = { ...style.of(me, mix)?.forms };
  for (const l of lessons(me, mix, 'swap')) swaps[l.before] = l.after;
  if (!Object.keys(swaps).length) return text;
  // \b breaks inside Indian words, where vowel signs aren't letters, so look for real edges
  return text.replace(new RegExp(`(?<![^\\s"'(,.!?])(?:${either(Object.keys(swaps))})(?=[\\s,.!?।"')]|$)`, 'g'), (m) => swaps[m]);
}

// ----- pace -----
/** Roughly how many beats a line has, in any Indian script or English. Vowel signs belong to their letter. */
export function syllables(text) {
  let beats = 0;
  for (const word of words(text)) {
    const letters = [...word].filter((c) => c >= '\u0900' && c <= '\u0d7f');
    // each letter is a beat, unless a virama takes its vowel away
    if (letters.length) beats += Math.max(1, letters.filter((c) => /\p{Lo}/u.test(c)).length - letters.filter((c) => /[\u094d\u09cd\u0a4d\u0acd\u0b4d\u0bcd\u0c4d\u0ccd\u0d4d\u0d3b\u0d3c]/.test(c)).length);
    else beats += (word.toLowerCase().match(/[aeiouy]+/g) ?? []).length;
  }
  return beats;
}
