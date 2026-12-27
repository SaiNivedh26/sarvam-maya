/**
 * Maya's private store: calls, recordings, lessons and app builds.
 * Every route needs a key. The phone's key reads and corrects; only the server's key adds calls, lessons and builds.
 * A stranger always gets the same bare 404, so nothing here can be found or crawled.
 */
const HEADERS = {
  'cache-control': 'no-store', 'x-robots-tag': 'noindex, nofollow', 'x-content-type-options': 'nosniff',
  'referrer-policy': 'no-referrer',
};
const ID = '([0-9a-f-]{32,36})';
const MAX_AUDIO = 40_000_000;
const MAX_APK = 90_000_000;
const now = () => Date.now();
const text = (value, limit) => String(value ?? '').slice(0, limit);
const whole = (value) => (Number.isFinite(Number(value)) ? Math.round(Number(value)) : 0);

const reply = (body, status = 200) => Response.json(body, { status, headers: HEADERS });
const nothing = () => new Response(null, { status: 404, headers: HEADERS });

class Refused extends Error {
  constructor(status, message) { super(message); this.status = status; }
}

/** 'server', 'app' or null. Hashing first makes both sides the same length for a constant-time comparison. */
async function roleOf(request, env) {
  const offered = (request.headers.get('authorization') ?? '').replace(/^Bearer /, '');
  const hash = (value) => crypto.subtle.digest('SHA-256', new TextEncoder().encode(value));
  const given = await hash(offered);
  let role = null;
  for (const [name, key] of [['server', env.SERVER_KEY], ['app', env.APP_KEY]]) {
    if (key && key.length >= 32 && crypto.subtle.timingSafeEqual(given, await hash(key))) role = name;
  }
  return role;
}

async function body(request, limit = 1_000_000) {
  const raw = await request.text();
  if (raw.length > limit) throw new Refused(413, 'Too large');
  try {
    const data = JSON.parse(raw);
    if (data && typeof data === 'object') return data;
  } catch { /* falls through */ }
  throw new Refused(400, 'Bad request');
}

const routes = [
  // ----- calls -----
  ['POST', '/calls', 'server', async ({ env, request }) => {
    const c = await body(request);
    if (!new RegExp(`^${ID}$`).test(c.id)) throw new Refused(400, 'Bad id');
    const lines = (Array.isArray(c.lines) ? c.lines : []).slice(0, 600);
    await env.DB.batch([
      env.DB.prepare(`INSERT INTO calls (id, started, seconds, name, relationship, mix, receipt) VALUES (?,?,?,?,?,?,?)
        ON CONFLICT (id) DO UPDATE SET seconds = excluded.seconds, receipt = excluded.receipt`)
        .bind(c.id, whole(c.started), whole(c.seconds), text(c.name, 60), text(c.relationship, 80), text(c.mix, 80),
          JSON.stringify(c.receipt ?? {}).slice(0, 8000)),
      ...lines.map((l, n) => env.DB.prepare(`INSERT INTO lines (call_id, n, who, text, at, feeling) VALUES (?,?,?,?,?,?)
        ON CONFLICT DO NOTHING`).bind(c.id, n, text(l.who, 12), text(l.text, 600), whole(l.at), text(l.feeling, 12))),
    ]);
    return reply({ ok: true });
  }],
  ['PUT', `/calls/${ID}/audio`, 'server', async ({ env, request, parts }) => {
    if (whole(request.headers.get('content-length')) > MAX_AUDIO) throw new Refused(413, 'Too large');
    const file = await env.FILES.put(`calls/${parts[0]}.wav`, request.body, { httpMetadata: { contentType: 'audio/wav' } });
    await env.DB.prepare('UPDATE calls SET audio = ? WHERE id = ?').bind(file.size, parts[0]).run();
    return reply({ ok: true });
  }],
  ['GET', '/calls', 'any', async ({ env, url }) => {
    const before = whole(url.searchParams.get('before')) || now() + 86_400_000;
    const { results } = await env.DB.prepare(`SELECT c.id, c.started, c.seconds, c.name, c.relationship, c.mix, c.audio > 0 AS audio,
        json_extract(c.receipt, '$.summary') AS summary, json_extract(c.receipt, '$.wait') AS wait,
        json_extract(c.receipt, '$.range') AS range, avg(l.score) AS score,
        sum(l.who = 'Maya') AS said, sum(l.verdict <> '') AS checked
      FROM calls c LEFT JOIN lines l ON l.call_id = c.id WHERE c.started < ? GROUP BY c.id ORDER BY c.started DESC LIMIT 50`)
      .bind(before).all();
    return reply({ calls: results });
  }],
  ['GET', `/calls/${ID}`, 'any', async ({ env, parts }) => {
    const call = await env.DB.prepare('SELECT * FROM calls WHERE id = ?').bind(parts[0]).first();
    if (!call) return nothing();
    const { results } = await env.DB.prepare('SELECT * FROM lines WHERE call_id = ? ORDER BY n').bind(parts[0]).all();
    return reply({ ...call, receipt: JSON.parse(call.receipt), audio: call.audio > 0, lines: results });
  }],
  ['GET', `/calls/${ID}/audio`, 'any', async ({ env, parts }) => {
    const file = await env.FILES.get(`calls/${parts[0]}.wav`);
    return file ? new Response(file.body, { headers: { ...HEADERS, 'content-type': 'audio/wav', 'content-length': file.size } }) : nothing();
  }],
  ['DELETE', `/calls/${ID}`, 'any', async ({ env, parts }) => {
    await env.FILES.delete(`calls/${parts[0]}.wav`); // first, so a recording is never left without its call
    await env.DB.batch(['DELETE FROM lines WHERE call_id = ?', 'DELETE FROM changes WHERE call_id = ?', 'DELETE FROM calls WHERE id = ?']
      .map((sql) => env.DB.prepare(sql).bind(parts[0])));
    return reply({ ok: true });
  }],

  // ----- what was wrong with a line -----
  ['POST', `/calls/${ID}/lines/(\\d{1,3})`, 'app', async ({ env, request, parts }) => {
    const { verdict, fix } = await body(request);
    if (!['', 'good', 'formal', 'wrong'].includes(verdict)) throw new Refused(400, 'Bad verdict');
    await env.DB.prepare('UPDATE lines SET verdict = ?, fix = ?, learned = 0 WHERE call_id = ? AND n = ?')
      .bind(verdict, text(fix, 300).trim(), parts[0], whole(parts[1])).run();
    return reply({ ok: true });
  }],
  ['POST', `/calls/${ID}/scores`, 'server', async ({ env, request, parts }) => {
    const { scores } = await body(request);
    const good = (Array.isArray(scores) ? scores : []).filter((s) => s.score >= 1 && s.score <= 5).slice(0, 300);
    if (good.length) {
      await env.DB.batch(good.map((s) => env.DB.prepare('UPDATE lines SET score = ?, better = ? WHERE call_id = ? AND n = ?')
        .bind(whole(s.score), text(s.better, 300), parts[0], whole(s.n))));
    }
    return reply({ ok: true });
  }],
  /** The owner's own corrections not learned yet, each with what the other person had just said. */
  ['GET', '/fixes', 'server', async ({ env }) => {
    const { results } = await env.DB.prepare(`SELECT l.call_id, l.n, l.text, l.fix, l.verdict, c.mix,
        (SELECT p.text FROM lines p WHERE p.call_id = l.call_id AND p.n < l.n AND p.who <> 'Maya' ORDER BY p.n DESC LIMIT 1) AS them
      FROM lines l JOIN calls c ON c.id = l.call_id WHERE l.learned = 0 AND l.verdict <> '' LIMIT 200`).all();
    return reply({ fixes: results });
  }],
  ['POST', '/fixes/done', 'server', async ({ env, request }) => {
    const { done } = await body(request);
    if (Array.isArray(done) && done.length) {
      await env.DB.batch(done.slice(0, 200).map((d) => env.DB.prepare(
        'UPDATE lines SET learned = 1 WHERE call_id = ? AND n = ?').bind(text(d.call_id, 36), whole(d.n))));
    }
    return reply({ ok: true });
  }],

  // ----- lessons -----
  ['GET', '/lessons', 'any', async ({ env }) => {
    const { results } = await env.DB.prepare('SELECT * FROM lessons ORDER BY changed DESC LIMIT 500').all();
    return reply({ lessons: results });
  }],
  ['POST', '/lessons', 'server', async ({ env, request }) => {
    const l = await body(request);
    if (!['swap', 'example'].includes(l.kind) || !text(l.after, 1)) throw new Refused(400, 'Bad lesson');
    // a lesson seen again counts up; the owner's "off" and a failed test both stand
    await env.DB.prepare(`INSERT INTO lessons (id, mix, kind, before, after, source, status, changed) VALUES (?,?,?,?,?,?,?,?)
      ON CONFLICT (mix, kind, before, after) DO UPDATE SET seen = seen + 1,
        status = CASE WHEN excluded.source = 'you' THEN 'live' ELSE status END,
        source = CASE WHEN excluded.source = 'you' THEN 'you' ELSE source END`)
      .bind(crypto.randomUUID(), text(l.mix, 80), l.kind, text(l.before, 300), text(l.after, 300),
        l.source === 'you' ? 'you' : 'grader', l.source === 'you' ? 'live' : 'waiting', now()).run();
    return reply({ ok: true });
  }],
  ['POST', `/lessons/${ID}`, 'any', async ({ env, request, parts, role }) => {
    const l = await body(request);
    if (!(role === 'app' ? ['live', 'off'] : ['suggested', 'rejected']).includes(l.status)) throw new Refused(400, 'Bad status');
    await env.DB.prepare('UPDATE lessons SET status = ?, wins = coalesce(?, wins), losses = coalesce(?, losses), changed = ? WHERE id = ?')
      .bind(l.status, role === 'server' ? whole(l.wins) : null, role === 'server' ? whole(l.losses) : null, now(), parts[0]).run();
    return reply({ ok: true });
  }],

  // ----- what is different about Maya, newest first -----
  ['GET', '/changes', 'any', async ({ env }) => {
    const { results } = await env.DB.prepare('SELECT kind, text, call_id, at FROM changes ORDER BY at DESC LIMIT 30').all();
    return reply({ changes: results });
  }],
  ['POST', '/changes', 'server', async ({ env, request }) => {
    const c = await body(request);
    if (!['voice', 'words'].includes(c.kind) || !text(c.text, 1)) throw new Refused(400, 'Bad change');
    await env.DB.prepare('INSERT INTO changes (kind, text, call_id, at) VALUES (?,?,?,?)')
      .bind(c.kind, text(c.text, 300), text(c.call_id, 36), now()).run();
    return reply({ ok: true });
  }],

  // ----- native speakers' blind ratings. A language is passed by 3 people at 4 of 5 or more -----
  ['GET', '/ratings', 'any', async ({ env }) => {
    const { results } = await env.DB.prepare(`SELECT mix, count(*) AS raters, avg(maya) AS maya, avg(own) AS own,
      count(*) >= 3 AND avg(maya) >= 4 AS passed FROM ratings GROUP BY mix`).all();
    return reply({ ratings: results.map((r) => ({ ...r, passed: r.passed === 1 })) });
  }],
  ['POST', '/ratings', 'app', async ({ env, request }) => {
    const r = await body(request);
    const good = (n) => Number.isFinite(n) && n >= 1 && n <= 5;
    if (!text(r.mix, 80) || !text(r.rater, 40).trim() || !good(r.maya) || !good(r.own)) throw new Refused(400, 'Bad rating');
    // one vote each: rating again replaces the first
    await env.DB.prepare('INSERT OR REPLACE INTO ratings (mix, rater, maya, own, at) VALUES (?,?,?,?,?)')
      .bind(text(r.mix, 80), text(r.rater, 40).trim().toLowerCase(), r.maya, r.own, now()).run();
    return reply({ ok: true });
  }],

  // ----- the owner's own way of talking -----
  ['GET', '/answers', 'any', async ({ env }) => {
    const { results } = await env.DB.prepare('SELECT mix, moment, text FROM answers ORDER BY changed').all();
    return reply({ answers: results });
  }],
  ['PUT', '/answers', 'app', async ({ env, request }) => {
    const { mix, answers } = await body(request);
    if (!mix || !Array.isArray(answers)) throw new Refused(400, 'Bad answers');
    await env.DB.batch([
      env.DB.prepare('DELETE FROM answers WHERE mix = ?').bind(text(mix, 80)),
      ...answers.filter((a) => text(a.text, 300).trim()).slice(0, 60).map((a) => env.DB.prepare(
        'INSERT OR REPLACE INTO answers VALUES (?,?,?,?)').bind(text(mix, 80), text(a.moment, 120), text(a.text, 300).trim(), now())),
    ]);
    return reply({ ok: true });
  }],

  // ----- how she is doing -----
  ['GET', '/stats', 'any', async ({ env }) => {
    const [mixes, weeks, lessons] = await env.DB.batch([
      env.DB.prepare(`SELECT c.mix, count(DISTINCT c.id) AS calls, sum(l.who = 'Maya') AS said, avg(l.score) AS score,
        sum(l.verdict = 'good') AS good, sum(l.verdict IN ('formal', 'wrong')) AS off
        FROM calls c LEFT JOIN lines l ON l.call_id = c.id GROUP BY c.mix`),
      // each call's score in order, so the app can draw whether she is getting better
      env.DB.prepare(`SELECT * FROM (SELECT c.id, c.started, c.mix, avg(l.score) AS score FROM calls c JOIN lines l ON l.call_id = c.id
        WHERE l.score IS NOT NULL GROUP BY c.id ORDER BY c.started DESC LIMIT 20) ORDER BY started`),
      env.DB.prepare('SELECT mix, status, count(*) AS n FROM lessons GROUP BY mix, status'),
    ]);
    return reply({ mixes: mixes.results, trend: weeks.results, lessons: lessons.results });
  }],

  // ----- where Maya's server is right now, so the phone finds it by itself -----
  ['GET', '/server', 'any', async ({ env }) => {
    const row = await env.DB.prepare("SELECT value FROM settings WHERE key = 'server'").first();
    return reply({ url: row?.value ?? '' });
  }],
  ['PUT', '/server', 'server', async ({ env, request }) => {
    const { url } = await body(request);
    if (!/^https:\/\/[a-z0-9.-]+$/.test(url)) throw new Refused(400, 'Bad address');
    await env.DB.prepare("INSERT OR REPLACE INTO settings VALUES ('server', ?)").bind(url).run();
    return reply({ ok: true });
  }],

  // ----- app builds -----
  ['GET', '/app/latest', 'any', async ({ env }) => {
    const latest = await env.DB.prepare('SELECT * FROM releases ORDER BY code DESC LIMIT 1').first();
    return latest ? reply(latest) : nothing();
  }],
  ['GET', '/app/(\\d{1,9})', 'any', async ({ env, parts }) => {
    const file = await env.FILES.get(`app/${whole(parts[0])}.apk`);
    return file ? new Response(file.body, {
      headers: { ...HEADERS, 'content-type': 'application/vnd.android.package-archive', 'content-length': file.size },
    }) : nothing();
  }],
  ['PUT', '/app/(\\d{1,9})', 'server', async ({ env, request, url, parts }) => {
    const sha256 = url.searchParams.get('sha256') ?? '';
    if (!/^[0-9a-f]{64}$/.test(sha256)) throw new Refused(400, 'Bad checksum');
    if (whole(request.headers.get('content-length')) > MAX_APK) throw new Refused(413, 'Too large');
    // R2 checks the bytes against the checksum, so a broken upload is never offered
    const file = await env.FILES.put(`app/${whole(parts[0])}.apk`, request.body, { sha256 });
    await env.DB.prepare('INSERT INTO releases VALUES (?,?,?,?,?,?)').bind(whole(parts[0]), text(url.searchParams.get('name'), 20),
      text(url.searchParams.get('notes'), 600), file.size, sha256, now()).run();
    return reply({ ok: true });
  }],
].map(([method, path, role, run]) => ({ method, path: new RegExp(`^${path}$`), role, run }));

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const role = await roleOf(request, env);
    if (!role) {
      const { success } = await env.STRANGERS.limit({ key: request.headers.get('cf-connecting-ip') ?? 'unknown' });
      return success ? nothing() : new Response(null, { status: 429, headers: HEADERS });
    }
    for (const route of routes) {
      const found = route.method === request.method && route.path.exec(url.pathname);
      if (!found || (route.role !== 'any' && route.role !== role)) continue;
      try {
        return await route.run({ env, request, url, role, parts: found.slice(1) });
      } catch (error) {
        if (error instanceof Refused) return reply({ detail: error.message }, error.status);
        console.error(route.method, route.path.source, error.message);
        return reply({ detail: 'Something went wrong' }, 500);
      }
    }
    return nothing();
  },
};
