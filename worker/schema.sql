-- status: allowed, blocked, or asked (signed in with Google, but the admin hasn't let them in)
CREATE TABLE IF NOT EXISTS users (
  id TEXT PRIMARY KEY, email TEXT NOT NULL UNIQUE, name TEXT NOT NULL DEFAULT '', phone TEXT NOT NULL DEFAULT '',
  status TEXT NOT NULL, created INTEGER NOT NULL, seen INTEGER NOT NULL DEFAULT 0
);
-- only a hash of each sign-in is kept, so the database alone lets nobody in
CREATE TABLE IF NOT EXISTS sessions (
  hash TEXT PRIMARY KEY, user TEXT NOT NULL, device TEXT NOT NULL DEFAULT '', created INTEGER NOT NULL, seen INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS sessions_user ON sessions (user);
-- the one key a person has given their own assistant. It opens /mcp and nothing else, and only its hash is kept
CREATE TABLE IF NOT EXISTS links (user TEXT PRIMARY KEY, hash TEXT NOT NULL UNIQUE, created INTEGER NOT NULL, seen INTEGER NOT NULL DEFAULT 0);
-- Google apps a person took out of Maya, so they are never used even while Sarvam still holds the sign-in
CREATE TABLE IF NOT EXISTS apps_off (user TEXT NOT NULL, app TEXT NOT NULL, PRIMARY KEY (user, app));
-- a person's sign-in to their own Sarvam account, for practice calls. tokens and asked are locked with SEAL_KEY, which is not in here
CREATE TABLE IF NOT EXISTS sarvam (user TEXT PRIMARY KEY, tokens TEXT NOT NULL DEFAULT '', asked TEXT NOT NULL DEFAULT '', at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS admin_sessions (hash TEXT PRIMARY KEY, ends INTEGER NOT NULL);
-- settings brought over from an older Maya, taken in the first time someone signs in
CREATE TABLE IF NOT EXISTS moving (user TEXT NOT NULL, name TEXT NOT NULL, value TEXT NOT NULL, PRIMARY KEY (user, name));
-- each phone's people, notes and answers
CREATE TABLE IF NOT EXISTS books (user TEXT PRIMARY KEY, version INTEGER NOT NULL, data TEXT NOT NULL, changed INTEGER NOT NULL);

CREATE TABLE IF NOT EXISTS calls (
  id TEXT PRIMARY KEY, user TEXT NOT NULL, started INTEGER NOT NULL, seconds INTEGER NOT NULL DEFAULT 0,
  name TEXT NOT NULL DEFAULT '', relationship TEXT NOT NULL DEFAULT '', mix TEXT NOT NULL DEFAULT '',
  receipt TEXT NOT NULL DEFAULT '{}', audio INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS calls_user ON calls (user, started DESC);
-- score: 1 (bookish) to 5 (how friends talk), from the grader. verdict and fix: from the owner.
CREATE TABLE IF NOT EXISTS lines (
  call_id TEXT NOT NULL, n INTEGER NOT NULL, who TEXT NOT NULL, text TEXT NOT NULL, at INTEGER NOT NULL DEFAULT 0,
  feeling TEXT NOT NULL DEFAULT '', score INTEGER, better TEXT NOT NULL DEFAULT '',
  verdict TEXT NOT NULL DEFAULT '', fix TEXT NOT NULL DEFAULT '', learned INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (call_id, n)
);
-- status: waiting (seen, not tested), suggested (won its test, the owner decides), live, rejected, off (the owner's choice)
CREATE TABLE IF NOT EXISTS lessons (
  id TEXT PRIMARY KEY, user TEXT NOT NULL, mix TEXT NOT NULL, kind TEXT NOT NULL, before TEXT NOT NULL, after TEXT NOT NULL,
  source TEXT NOT NULL, status TEXT NOT NULL, seen INTEGER NOT NULL DEFAULT 1,
  wins INTEGER NOT NULL DEFAULT 0, losses INTEGER NOT NULL DEFAULT 0, changed INTEGER NOT NULL,
  UNIQUE (user, mix, kind, before, after)
);
CREATE TABLE IF NOT EXISTS answers (
  user TEXT NOT NULL, mix TEXT NOT NULL, moment TEXT NOT NULL, text TEXT NOT NULL, changed INTEGER NOT NULL, PRIMARY KEY (user, mix, moment)
);
CREATE TABLE IF NOT EXISTS changes (
  id INTEGER PRIMARY KEY, user TEXT NOT NULL, kind TEXT NOT NULL, text TEXT NOT NULL, call_id TEXT NOT NULL DEFAULT '', at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS changes_user ON changes (user, at DESC);
CREATE TABLE IF NOT EXISTS ratings (
  user TEXT NOT NULL, mix TEXT NOT NULL, rater TEXT NOT NULL, maya REAL NOT NULL, own REAL NOT NULL, at INTEGER NOT NULL, PRIMARY KEY (user, mix, rater)
);
CREATE TABLE IF NOT EXISTS releases (
  code INTEGER PRIMARY KEY, name TEXT NOT NULL, notes TEXT NOT NULL, size INTEGER NOT NULL, sha256 TEXT NOT NULL, at INTEGER NOT NULL
);
