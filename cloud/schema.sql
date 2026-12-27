CREATE TABLE IF NOT EXISTS calls (
  id TEXT PRIMARY KEY, started INTEGER NOT NULL, seconds INTEGER NOT NULL DEFAULT 0,
  name TEXT NOT NULL DEFAULT '', relationship TEXT NOT NULL DEFAULT '', mix TEXT NOT NULL DEFAULT '',
  receipt TEXT NOT NULL DEFAULT '{}', audio INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS calls_started ON calls (started DESC);
-- score: 1 (bookish) to 5 (how friends talk), from the grader. verdict and fix: from the owner.
CREATE TABLE IF NOT EXISTS lines (
  call_id TEXT NOT NULL, n INTEGER NOT NULL, who TEXT NOT NULL, text TEXT NOT NULL, at INTEGER NOT NULL DEFAULT 0,
  feeling TEXT NOT NULL DEFAULT '', score INTEGER, better TEXT NOT NULL DEFAULT '',
  verdict TEXT NOT NULL DEFAULT '', fix TEXT NOT NULL DEFAULT '', learned INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (call_id, n)
);
CREATE INDEX IF NOT EXISTS lines_unlearned ON lines (learned, verdict);
-- status: waiting (seen, not tested), suggested (won its test, the owner decides), live, rejected, off (the owner's choice)
CREATE TABLE IF NOT EXISTS lessons (
  id TEXT PRIMARY KEY, mix TEXT NOT NULL, kind TEXT NOT NULL, before TEXT NOT NULL, after TEXT NOT NULL,
  source TEXT NOT NULL, status TEXT NOT NULL, seen INTEGER NOT NULL DEFAULT 1,
  wins INTEGER NOT NULL DEFAULT 0, losses INTEGER NOT NULL DEFAULT 0, changed INTEGER NOT NULL,
  UNIQUE (mix, kind, before, after)
);
CREATE TABLE IF NOT EXISTS answers (
  mix TEXT NOT NULL, moment TEXT NOT NULL, text TEXT NOT NULL, changed INTEGER NOT NULL, PRIMARY KEY (mix, moment)
);
-- what Maya changed about herself, in words for the owner
CREATE TABLE IF NOT EXISTS changes (
  id INTEGER PRIMARY KEY, kind TEXT NOT NULL, text TEXT NOT NULL, call_id TEXT NOT NULL DEFAULT '', at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS ratings (
  mix TEXT NOT NULL, rater TEXT NOT NULL, maya REAL NOT NULL, own REAL NOT NULL, at INTEGER NOT NULL, PRIMARY KEY (mix, rater)
);
CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS releases (
  code INTEGER PRIMARY KEY, name TEXT NOT NULL, notes TEXT NOT NULL, size INTEGER NOT NULL, sha256 TEXT NOT NULL, at INTEGER NOT NULL
);
