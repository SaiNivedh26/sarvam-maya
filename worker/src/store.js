/** What is kept for each person in the database and file store. Every question names the person it is for. */

const text = (value, limit) => String(value ?? '').slice(0, limit);
const whole = (value) => (Number.isFinite(Number(value)) ? Math.round(Number(value)) : 0);
const rows = async (statement) => (await statement.all()).results;
export class Refused extends Error {
  constructor(status, message) { super(message); this.status = status; }
}
export const audioOf = (user, call) => `users/${user}/calls/${call}.wav`;

// ----- calls -----
export async function saveCall(env, user, c, sound) {
  await env.FILES.put(audioOf(user, c.id), sound, { httpMetadata: { contentType: 'audio/wav' } });
  await env.DB.batch([
    env.DB.prepare(`INSERT INTO calls (id, user, started, seconds, name, relationship, mix, receipt, audio) VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING`)
      .bind(c.id, user, whole(c.started), whole(c.seconds), text(c.name, 60), text(c.relationship, 80), text(c.mix, 80), JSON.stringify(c.receipt ?? {}).slice(0, 8000), sound.length),
    env.DB.prepare(`INSERT INTO lines (call_id, n, who, text, at, feeling)
      SELECT ?1, value ->> 'n', value ->> 'who', substr(value ->> 'text', 1, 600), value ->> 'at', value ->> 'feeling' FROM json_each(?2)
      WHERE EXISTS (SELECT 1 FROM calls WHERE id = ?1 AND user = ?3) ON CONFLICT DO NOTHING`).bind(c.id, JSON.stringify(c.lines.slice(0, 600)), user),
  ]);
}
export const listCalls = (env, user, before) => rows(env.DB.prepare(`SELECT c.id, c.started, c.seconds, c.name, c.relationship, c.mix, c.audio > 0 AS audio,
    json_extract(c.receipt, '$.summary') AS summary, json_extract(c.receipt, '$.wait') AS wait, json_extract(c.receipt, '$.range') AS range,
    avg(l.score) AS score, sum(l.who = 'Maya') AS said, sum(l.verdict <> '') AS checked
  FROM calls c LEFT JOIN lines l ON l.call_id = c.id WHERE c.user = ? AND c.started < ? GROUP BY c.id ORDER BY c.started DESC LIMIT 50`)
  .bind(user, whole(before) || Date.now() + 86_400_000));
/** The calls since then with their receipts, newest first. Never the words. */
export const callsSince = async (env, user, then) => (await rows(env.DB.prepare("SELECT id, started, seconds, name, relationship, receipt FROM calls WHERE user = ? AND started >= ? AND name NOT LIKE '% (practice)' ORDER BY started DESC LIMIT 60").bind(user, then)))
  .map((c) => ({ ...c, receipt: JSON.parse(c.receipt) }));
/** When the owner last talked with each person. */
export const lastTalked = (env, user) => rows(env.DB.prepare("SELECT name, relationship, max(started) AS started FROM calls WHERE user = ? AND name <> '' AND name NOT LIKE '% (practice)' GROUP BY name ORDER BY started DESC LIMIT 20").bind(user));
export const getLine = (env, user, id, n) => env.DB.prepare('SELECT text FROM lines WHERE n = ? AND call_id IN (SELECT id FROM calls WHERE id = ? AND user = ?)').bind(whole(n), id, user).first();
export async function getCall(env, user, id) {
  const call = await env.DB.prepare('SELECT id, started, seconds, name, relationship, mix, receipt, audio FROM calls WHERE id = ? AND user = ?').bind(id, user).first();
  if (!call) return null;
  return { ...call, receipt: JSON.parse(call.receipt), audio: call.audio > 0, lines: await rows(env.DB.prepare('SELECT * FROM lines WHERE call_id = ? ORDER BY n').bind(id)) };
}
const OWN = '(SELECT id FROM calls WHERE id = ? AND user = ?)';
export async function deleteCall(env, user, id) {
  await env.FILES.delete(audioOf(user, id)); // first, so a recording is never left without its call
  await env.DB.batch([
    env.DB.prepare(`DELETE FROM lines WHERE call_id IN ${OWN}`).bind(id, user),
    env.DB.prepare('DELETE FROM changes WHERE call_id = ? AND user = ?').bind(id, user),
    env.DB.prepare('DELETE FROM calls WHERE id = ? AND user = ?').bind(id, user),
  ]);
}
export async function correct(env, user, id, n, { verdict, fix }) {
  if (!['', 'good', 'formal', 'wrong'].includes(verdict)) throw new Refused(400, 'Bad verdict');
  await env.DB.prepare(`UPDATE lines SET verdict = ?, fix = ?, learned = 0 WHERE n = ? AND call_id IN ${OWN}`).bind(verdict, text(fix, 300).trim(), whole(n), id, user).run();
}
export async function saveScores(env, user, id, scores) {
  if (scores.length) await env.DB.batch(scores.map((s) => env.DB.prepare(`UPDATE lines SET score = ?, better = ? WHERE n = ? AND call_id IN ${OWN}`).bind(s.score, text(s.better, 300), s.n, id, user)));
}
/** The owner's own corrections not learned yet, each with what the other person had just said. */
export const newFixes = (env, user) => rows(env.DB.prepare(`SELECT l.call_id, l.n, l.text, l.fix, l.verdict, c.mix,
    (SELECT p.text FROM lines p WHERE p.call_id = l.call_id AND p.n < l.n AND p.who <> 'Maya' ORDER BY p.n DESC LIMIT 1) AS them
  FROM lines l JOIN calls c ON c.id = l.call_id WHERE c.user = ? AND l.learned = 0 AND l.verdict <> '' LIMIT 40`).bind(user));
export const fixesDone = (env, done) => env.DB.batch(done.map((d) => env.DB.prepare('UPDATE lines SET learned = 1 WHERE call_id = ? AND n = ?').bind(d.call_id, d.n)));

// ----- lessons and changes -----
export const listLessons = (env, user) => rows(env.DB.prepare(
  'SELECT id, mix, kind, before, after, source, status, seen, wins, losses, changed FROM lessons WHERE user = ? ORDER BY changed DESC LIMIT 500').bind(user));
/** A lesson seen again counts up; the owner's "off" and a failed test both stand. */
export const addLesson = (env, user, l, mine = false) => env.DB.prepare(`INSERT INTO lessons (id, user, mix, kind, before, after, source, status, changed) VALUES (?,?,?,?,?,?,?,?,?)
    ON CONFLICT (user, mix, kind, before, after) DO UPDATE SET seen = seen + 1,
      status = CASE WHEN excluded.source = 'you' THEN 'live' ELSE status END, source = CASE WHEN excluded.source = 'you' THEN 'you' ELSE source END`)
  .bind(crypto.randomUUID(), user, text(l.mix, 80), l.kind, text(l.before, 300), text(l.after, 300), mine ? 'you' : 'grader', mine ? 'live' : 'waiting', Date.now()).run();
export const judgeLesson = (env, user, id, status, wins = null, losses = null) => env.DB.prepare(
  'UPDATE lessons SET status = ?, wins = coalesce(?, wins), losses = coalesce(?, losses), changed = ? WHERE id = ? AND user = ?').bind(status, wins, losses, Date.now(), id, user).run();
export const listChanges = (env, user) => rows(env.DB.prepare('SELECT kind, text, call_id, at FROM changes WHERE user = ? ORDER BY at DESC LIMIT 30').bind(user));
export const addChange = (env, user, kind, what, call = '') => env.DB.prepare('INSERT INTO changes (user, kind, text, call_id, at) VALUES (?,?,?,?,?)').bind(user, kind, text(what, 300), call, Date.now()).run();

// ----- native speakers' blind ratings. A language is passed by 3 people at 4 of 5 or more -----
export const listRatings = async (env, user) => (await rows(env.DB.prepare(`SELECT mix, count(*) AS raters, avg(maya) AS maya, avg(own) AS own,
  count(*) >= 3 AND avg(maya) >= 4 AS passed FROM ratings WHERE user = ? GROUP BY mix`).bind(user))).map((r) => ({ ...r, passed: r.passed === 1 }));
export async function rate(env, user, r) {
  const good = (n) => Number.isFinite(n) && n >= 1 && n <= 5;
  if (!text(r.mix, 80) || !text(r.rater, 40).trim() || !good(r.maya) || !good(r.own)) throw new Refused(400, 'Bad rating');
  // one vote each: rating again replaces the first
  await env.DB.prepare('INSERT OR REPLACE INTO ratings (user, mix, rater, maya, own, at) VALUES (?,?,?,?,?,?)').bind(user, text(r.mix, 80), text(r.rater, 40).trim().toLowerCase(), r.maya, r.own, Date.now()).run();
}

// ----- the owner's own way of talking -----
export const listAnswers = (env, user) => rows(env.DB.prepare('SELECT mix, moment, text FROM answers WHERE user = ? ORDER BY changed').bind(user));
export async function saveAnswers(env, user, { mix, answers }) {
  if (!mix || !Array.isArray(answers)) throw new Refused(400, 'Bad answers');
  const good = answers.filter((a) => text(a?.text, 300).trim()).slice(0, 60).map((a) => ({ moment: text(a.moment, 120), text: text(a.text, 300).trim() }));
  await env.DB.batch([
    env.DB.prepare('DELETE FROM answers WHERE user = ? AND mix = ?').bind(user, text(mix, 80)),
    env.DB.prepare(`INSERT OR REPLACE INTO answers (user, mix, moment, text, changed) SELECT ?, ?, value ->> 'moment', value ->> 'text', ? FROM json_each(?)`).bind(user, text(mix, 80), Date.now(), JSON.stringify(good)),
  ]);
}
/** How she is doing. The trend is each call's score in order, so the app can draw whether she is getting better. */
export async function stats(env, user) {
  const [mixes, trend, lessons] = await env.DB.batch([
    env.DB.prepare(`SELECT c.mix, count(DISTINCT c.id) AS calls, sum(l.who = 'Maya') AS said, avg(l.score) AS score, sum(l.verdict = 'good') AS good,
      sum(l.verdict IN ('formal', 'wrong')) AS off FROM calls c LEFT JOIN lines l ON l.call_id = c.id WHERE c.user = ? GROUP BY c.mix`).bind(user),
    env.DB.prepare(`SELECT * FROM (SELECT c.id, c.started, c.mix, avg(l.score) AS score FROM calls c JOIN lines l ON l.call_id = c.id
      WHERE c.user = ? AND l.score IS NOT NULL GROUP BY c.id ORDER BY c.started DESC LIMIT 20) ORDER BY started`).bind(user),
    env.DB.prepare('SELECT mix, status, count(*) AS n FROM lessons WHERE user = ? GROUP BY mix, status').bind(user),
  ]);
  return { mixes: mixes.results, trend: trend.results, lessons: lessons.results };
}

// ----- the phone's people, notes and settings, so a new phone starts where the old one was -----
export async function getBook(env, user) {
  const row = await env.DB.prepare('SELECT version, data FROM books WHERE user = ?').bind(user).first();
  return row ? { version: row.version, data: JSON.parse(row.data) } : { version: 0, data: null };
}
/** Saved only over the version it was made from, so two phones never undo each other. */
export async function putBook(env, user, { version, data }) {
  const all = JSON.stringify(data ?? null);
  if (!data || typeof data !== 'object' || all.length > 900_000 || !Number.isInteger(version)) throw new Refused(400, 'Bad data');
  const { meta } = version
    ? await env.DB.prepare('UPDATE books SET data = ?, version = version + 1, changed = ? WHERE user = ? AND version = ?').bind(all, Date.now(), user, version).run()
    : await env.DB.prepare('INSERT INTO books (user, version, data, changed) VALUES (?, 1, ?, ?) ON CONFLICT DO NOTHING').bind(user, all, Date.now()).run();
  if (!meta.changes) throw new Refused(409, 'Changed on another phone');
  return { version: version + 1 };
}
