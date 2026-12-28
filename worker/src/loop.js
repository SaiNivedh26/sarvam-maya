/**
 * The feedback loop: how Maya gets more casual from one call to the next, never during one.
 * 1. After a call, a different model from the one that wrote the lines grades how spoken each one sounds.
 * 2. What it finds becomes a lesson that waits. The owner's own corrections go live at once: they are the truth here.
 * 3. A waiting lesson is tested on moments it has never seen, against Maya as she is, by a grader who isn't told which is
 *    which. Only a clear winner is suggested, and the owner can switch any lesson off.
 * It runs in small jobs, because the free plan allows 50 outside requests at a time.
 */
import * as W from './words.js';
import * as store from './store.js';
import * as style from './style.js';
import { ask, decide } from './sarvam.js';
import { alike, fill, isAscii, isObject, language, objectIn, speakAs, words } from './talk.js';
import { aFewAtATime } from './delivery.js';
import { answer } from './reply.js';

const GRADED_AT_ONCE = 20;
const SEEN_ENOUGH = 2; // a word swap must turn up more than once
const BATCH = 3; // rewrites tested together: one alone changes too little to measure
const MOST_TESTED = 4;

/** Yes or no, from the model made for deciding. The clear cases come back near 0 or 1, so the middle is a safe line. */
export const agrees = async (me, question, about) => await decide(me, about, question) > 0.5;
/** The same from a chat model, for a second opinion. */
const saysYes = async (me, question, model) => (await ask(me, `${question} Reply with only yes or no.`, 'Yes or no?', 5, model)).trim().toLowerCase().startsWith('yes');
/** What the other person said last before line [n]. */
const before = (lines, n) => lines.slice(0, n).findLast((l) => l.who !== 'Maya')?.text ?? '';
/** Whether that many wins would come up by luck less than once in 20 tries. 5 to 3 is luck; 7 to 1 isn't. */
export function clearWin(wins, losses) {
  const n = wins + losses, choose = (k) => { let c = 1; for (let i = 0; i < k; i++) c = (c * (n - i)) / (i + 1); return c; };
  let sum = 0;
  for (let k = wins; k <= n; k++) sum += choose(k);
  return n > 0 && sum / 2 ** n < 0.05;
}
/** The grader's score if it makes sense. A bad one is dropped, never guessed at. */
export function readGrade(reply, text) {
  let item;
  try { item = objectIn(reply); } catch { return null; }
  const { score } = item;
  if (![1, 2, 3, 4, 5].includes(score)) return null;
  const better = score <= 3 && typeof item.better === 'string' ? item.better.trim().slice(0, 300) : '';
  const swaps = (score <= 3 && Array.isArray(item.words) ? item.words : []).filter((w) => isObject(w) && typeof w.from === 'string' && typeof w.to === 'string')
    .map((w) => [w.from.trim(), w.to.trim()])
    // one Indian-language word really in the line, for another: anything longer changes more than the tone
    .filter(([a, b]) => a && b && a !== b && !a.includes(' ') && !isAscii(a) && text.includes(a) && words(b).length <= 2);
  return { score, better: better === text ? '' : better, words: swaps };
}

export const jobs = {
  /** Grade the next few lines of a call, and put aside what could be better. */
  async grade(me, { call, from = 0, examples = '' }) {
    const found = await store.getCall(me.env, me.id, call);
    if (!found) return;
    const { lines, mix, relationship } = found, hers = lines.filter((l) => l.who === 'Maya'), now = hers.slice(from, from + GRADED_AT_ONCE);
    const own = style.said(examples || me.data.profile.examples).slice(0, 10).join('\n');
    const prompt = fill(W.GRADE, {
      spoken: speakAs(mix), who: relationship || 'a friend',
      forms: own ? `This is how the speaker really talks. Suggest nothing more formal than this:\n${own}\n` : '',
    });
    const grades = (await aFewAtATime(now.map((line) => async () => {
      const them = before(lines, line.n), made = readGrade(await ask(me, prompt, `They said: ${them}\nThe line to judge: ${line.text}`, 400), line.text);
      if (!made) return null;
      // graders like to "correct" சாப்டேன் into the book form, or hand the other person's words back. Those teach the wrong way
      if (alike(made.better.toLowerCase(), them.toLowerCase()) > 0.65 || style.isBookish(me, made.better, mix)) made.better = '';
      made.words = made.words.filter(([, b]) => !style.isBookish(me, b, mix));
      // the grader sometimes answers with a different line altogether, so another model checks the meaning
      const same = made.better && them && await agrees(me, W.SAME, `They said: ${them}\nA: ${line.text}\nB: ${made.better}`);
      return { n: line.n, them, same, ...made };
    }))).filter(isObject).filter((g) => g.score);
    await store.saveScores(me.env, me.id, call, grades);
    for (const g of grades) {
      if (g.same) await store.addLesson(me.env, me.id, { mix, kind: 'example', before: g.them, after: g.better });
      for (const [a, b] of g.words) await store.addLesson(me.env, me.id, { mix, kind: 'swap', before: a, after: b });
    }
    if (from + GRADED_AT_ONCE < hers.length) await me.job({ do: 'grade', call, from: from + GRADED_AT_ONCE, examples });
    else await me.job({ do: 'learn' });
  },

  /** Take in the owner's corrections, then test what is waiting. */
  async learn(me) {
    const { env, id } = me, fixes = await store.newFixes(env, id);
    // no test for these: they know how they talk
    for (const f of fixes) {
      const after = f.fix || (f.verdict === 'good' ? f.text : '');
      if (f.fix) await store.addChange(env, id, 'words', `She now says “${f.fix}”, not “${f.text}”.`, f.call_id);
      if (after && f.them) await store.addLesson(env, id, { mix: f.mix, kind: 'example', before: f.them, after }, true);
    }
    if (fixes.length) await store.fixesDone(env, fixes);
    const waiting = (await me.refresh()).filter((l) => l.status === 'waiting' && language(l.mix));
    for (const l of waiting.filter((w) => w.kind === 'swap' && w.seen >= SEEN_ENOUGH).slice(0, MOST_TESTED)) {
      const prompt = fill(W.SWAP, { name: language(l.mix), before: l.before, after: l.after });
      const yes = (await Promise.all([agrees(me, prompt, `${l.before} → ${l.after}`), saysYes(me, prompt, W.GRADER), saysYes(me, prompt, W.READER)])).filter(Boolean).length;
      await store.judgeLesson(env, id, l.id, yes >= 2 ? 'suggested' : 'rejected', yes, 3 - yes); // the owner still has the last word on it
    }
    for (const name of new Set(waiting.map((l) => language(l.mix)))) {
      const batch = waiting.filter((l) => l.kind === 'example' && language(l.mix) === name).slice(0, MOST_TESTED);
      if (batch.length >= BATCH) await me.job({ do: 'trial', mix: batch[0].mix, ids: batch.map((l) => l.id) });
    }
    await me.refresh();
  },

  /** Maya with the new examples against Maya as she is, on moments neither has seen. Twice, since a line gets a different reply each time. */
  async trial(me, { mix, ids, round = 0, wins = 0, losses = 0 }) {
    const trying = me.data.lessons.filter((l) => ids.includes(l.id) && l.status === 'waiting');
    if (trying.length < BATCH) return;
    const calls = (await store.listCalls(me.env, me.id)).filter((c) => c.mix === mix).slice(0, 6), seen = new Set(trying.map((l) => l.before));
    const said = (await Promise.all(calls.map((c) => store.getCall(me.env, me.id, c.id)))).flatMap((c) => c?.lines ?? [])
      .filter((l) => l.who !== 'Maya' && words(l.text).length >= 3 && !seen.has(l.text)).map((l) => l.text);
    const moments = [...new Set(said)].slice(0, 8);
    if (moments.length >= 6) {
      const results = await aFewAtATime(moments.map((them) => async () => {
        const [now, next] = await Promise.all([answer(me, mix, them), answer(me, mix, them, trying)]);
        return duel(me, mix, them, now, next);
      }), 3);
      wins += results.filter((r) => r === 1).length; losses += results.filter((r) => r === -1).length;
      if (!round) return me.job({ do: 'trial', mix, ids, round: 1, wins, losses });
    }
    const better = clearWin(wins, losses);
    for (const l of trying) await store.judgeLesson(me.env, me.id, l.id, better ? 'suggested' : 'rejected', wins, losses);
    await me.refresh();
  },
};

/** 1 if the new reply wins, -1 if it loses, 0 if they are equal. Asked both ways round: judging one way mostly measured which came first. */
async function duel(me, mix, them, now, next) {
  if (now === next) return 0;
  const prompt = fill(W.DUEL, { spoken: speakAs(mix) }), one = (a, b) => ask(me, prompt, `They say: ${them}\nReply 1: ${a}\nReply 2: ${b}`, 5);
  const votes = (await Promise.all([one(now, next), one(next, now)])).map((v) => v.trim()[0]).join('');
  return { 21: 1, 12: -1 }[votes] ?? 0;
}
