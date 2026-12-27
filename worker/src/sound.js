/**
 * Sound for one voice line: mu-law, resampling, the tune of a voice, and changing its tune, speed and loudness.
 * Samples are Float64Array between -1 and 1. The tune is read and changed the way Praat does it (autocorrelation, then
 * pitch-synchronous overlap-add), so the settings people picked by ear keep their meaning.
 */
export const SPEECH = 16000; // what the voice is asked for
export const PEAK = 0.9;

// ----- mu-law -----
const DECODE = new Int16Array(256);
for (let i = 0; i < 256; i++) {
  const u = ~i & 0xff;
  const t = (((u & 0x0f) << 3) + 0x84) << ((u & 0x70) >> 4);
  DECODE[i] = u & 0x80 ? 0x84 - t : t - 0x84;
}
function encode(sample) {
  let s = Math.max(-32635, Math.min(32635, sample | 0));
  const sign = s < 0 ? 0x80 : 0;
  if (sign) s = -s;
  s += 0x84;
  let exp = 7;
  for (let mask = 0x4000; !(s & mask) && exp > 0; mask >>= 1) exp--;
  return ~(sign | (exp << 4) | ((s >> (exp + 3)) & 0x0f)) & 0xff;
}
export const fromUlaw = (bytes) => Float64Array.from(bytes, (b) => DECODE[b] / 32768);
export const toUlaw = (x) => Uint8Array.from(x, (v) => encode(Math.max(-1, Math.min(0.999, v)) * 32767));
export function fromPcm(bytes) {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength & ~1);
  return Float64Array.from({ length: view.byteLength >> 1 }, (_, i) => view.getInt16(i * 2, true) / 32768);
}
/** How loud a frame of mu-law is, 0 to 32767. */
export function rms(bytes) {
  let sum = 0;
  for (const b of bytes) sum += DECODE[b] ** 2;
  return Math.sqrt(sum / (bytes.length || 1));
}
export function mix(a, b) {
  const size = Math.max(a.length, b.length);
  const out = new Uint8Array(size);
  for (let i = 0; i < size; i++) out[i] = encode((i < a.length ? DECODE[a[i]] : 0) + (i < b.length ? DECODE[b[i]] : 0));
  return out;
}

// ----- WAV -----
function header(size, format, rate, bits, extra = 0) {
  const h = new DataView(new ArrayBuffer(44 + extra));
  const word = (at, s) => [...s].forEach((c, i) => h.setUint8(at + i, c.charCodeAt(0)));
  word(0, 'RIFF'); h.setUint32(4, 36 + extra + size, true); word(8, 'WAVEfmt '); h.setUint32(16, 16 + (extra ? 2 : 0), true);
  h.setUint16(20, format, true); h.setUint16(22, 1, true); h.setUint32(24, rate, true); h.setUint32(28, (rate * bits) / 8, true);
  h.setUint16(32, bits / 8, true); h.setUint16(34, bits, true);
  const at = extra ? 38 : 36;
  if (extra) { word(at, 'fact'); h.setUint32(at + 4, 4, true); h.setUint32(at + 8, size, true); }
  const data = extra ? at + 12 : at;
  word(data, 'data'); h.setUint32(data + 4, size, true);
  return new Uint8Array(h.buffer);
}
export function joinBytes(...parts) {
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let at = 0;
  for (const p of parts) { out.set(p, at); at += p.length; }
  return out;
}
/** 8 kHz mu-law in a WAV: half the size of plain PCM, and phones play it. */
export const ulawWav = (bytes) => joinBytes(header(bytes.length, 7, 8000, 8, 14), bytes);
export function pcmWav(x, rate) {
  const data = new Int16Array(x.length);
  for (let i = 0; i < x.length; i++) data[i] = Math.max(-1, Math.min(0.999, x[i])) * 32767;
  const bytes = new Uint8Array(data.buffer);
  return joinBytes(header(bytes.length, 1, rate, 16), bytes);
}
/** A 16-bit WAV as one channel, or null when it is anything else. */
export function readWav(bytes) {
  if (bytes.length < 44) return null;
  const v = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const word = (at) => String.fromCharCode(...bytes.subarray(at, at + 4));
  if (word(0) !== 'RIFF' || word(8) !== 'WAVE') return null;
  let rate = 0, channels = 0, bits = 0, format = 0;
  for (let at = 12; at + 8 <= bytes.length;) {
    const name = word(at), size = v.getUint32(at + 4, true);
    if (name === 'fmt ' && at + 24 <= bytes.length) {
      format = v.getUint16(at + 8, true); channels = v.getUint16(at + 10, true);
      rate = v.getUint32(at + 12, true); bits = v.getUint16(at + 22, true);
    } else if (name === 'data') {
      if (![1, 0xfffe].includes(format) || bits !== 16 || !channels || !rate) return null;
      const all = fromPcm(bytes.subarray(at + 8, Math.min(bytes.length, at + 8 + size)));
      if (channels === 1) return { x: all, rate };
      const x = new Float64Array(Math.floor(all.length / channels));
      for (let i = 0; i < x.length; i++) { for (let c = 0; c < channels; c++) x[i] += all[i * channels + c] / channels; }
      return { x, rate };
    }
    at += 8 + size + (size & 1);
  }
  return null;
}

// ----- small sums -----
export function percentile(values, p) {
  if (!values.length) return 0;
  const s = Float64Array.from(values).sort();
  const at = ((s.length - 1) * p) / 100, low = Math.floor(at);
  return s[low] + (s[Math.min(low + 1, s.length - 1)] - s[low]) * (at - low);
}
export const median = (values) => percentile(values, 50);
export const mean = (values) => (values.length ? values.reduce((a, b) => a + b, 0) / values.length : 0);

/** Loudness of each stretch of [step] samples. */
export function levels(x, step) {
  const out = new Float64Array(Math.floor(x.length / step));
  for (let i = 0; i < out.length; i++) {
    let sum = 0;
    for (let j = i * step; j < (i + 1) * step; j++) sum += x[j] * x[j];
    out[i] = Math.sqrt(sum / step);
  }
  return out;
}
/** The loudness of each 20 ms with speech in it. */
export function talking(x, rate) {
  const level = levels(x, rate / 50), floor = Math.max(0.004, percentile(level, 95) * 0.12);
  return level.filter((l) => l > floor);
}

/** To another rate, through a windowed sinc. */
export function resample(x, from, to) {
  if (from === to) return x;
  const cut = Math.min(1, to / from) * 0.97, half = Math.ceil(20 / cut);
  const out = new Float64Array(Math.floor((x.length * to) / from));
  // the same few fractions come round again and again, so their filters are kept
  const gcd = (a, b) => (b ? gcd(b, a % b) : a);
  const phases = to / gcd(from, to), kept = new Array(phases);
  for (let i = 0; i < out.length; i++) {
    const at = (i * from) / to, base = Math.floor(at), phase = i % phases;
    let f = kept[phase];
    if (!f) {
      f = kept[phase] = new Float64Array(half * 2);
      let sum = 0;
      for (let k = 0; k < f.length; k++) {
        const d = k - half + 1 - (at - base), a = Math.PI * d * cut;
        f[k] = (a ? Math.sin(a) / a : 1) * (0.5 + 0.5 * Math.cos((Math.PI * d) / (half + 1)));
        sum += f[k];
      }
      for (let k = 0; k < f.length; k++) f[k] /= sum;
    }
    let y = 0;
    for (let k = Math.max(0, half - 1 - base), end = Math.min(f.length, x.length - base + half - 1); k < end; k++) y += f[k] * x[base + k - half + 1];
    out[i] = y;
  }
  return out;
}

// ----- Fourier -----
const tables = new Map();
function table(n) {
  let t = tables.get(n);
  if (!t) {
    t = { cos: new Float64Array(n / 2), sin: new Float64Array(n / 2), flip: new Uint32Array(n) };
    for (let i = 0; i < n / 2; i++) { t.cos[i] = Math.cos((2 * Math.PI * i) / n); t.sin[i] = Math.sin((2 * Math.PI * i) / n); }
    const bits = Math.log2(n);
    for (let i = 0; i < n; i++) { let r = 0; for (let b = 0; b < bits; b++) if (i & (1 << b)) r |= 1 << (bits - 1 - b); t.flip[i] = r >>> 0; }
    if (tables.size > 6) tables.delete(tables.keys().next().value);
    tables.set(n, t);
  }
  return t;
}
export function fft(re, im) {
  const n = re.length, { cos, sin, flip } = table(n);
  for (let i = 0; i < n; i++) {
    const j = flip[i];
    if (j > i) { const a = re[i]; re[i] = re[j]; re[j] = a; const b = im[i]; im[i] = im[j]; im[j] = b; }
  }
  for (let size = 2; size <= n; size *= 2) {
    const h = size / 2, step = n / size;
    for (let i = 0; i < n; i += size) {
      for (let j = i, k = 0; j < i + h; j++, k += step) {
        const l = j + h, a = re[l] * cos[k] + im[l] * sin[k], b = im[l] * cos[k] - re[l] * sin[k];
        re[l] = re[j] - a; im[l] = im[j] - b; re[j] += a; im[j] += b;
      }
    }
  }
}

// ----- the tune -----
const STEP = 0.01, FLOOR = 75, RATE = 8000;
const SILENT = 0.03, VOICED = 0.45, OCTAVE = 0.01, JUMP = 0.35, SWITCH = 0.14, MOST = 8;

/** The pitch every 10 ms, 0 where there is none: {f, start, step}. */
export function tune(sound, rate, ceiling = 500) {
  const x = resample(sound, rate, RATE), win = Math.round((3 / FLOOR) * RATE), n = 1024;
  const count = Math.floor((x.length - win) / (STEP * RATE)) + 1;
  if (count < 1) return { f: new Float64Array(0), start: 0, step: STEP };
  const lead = (x.length - win - (count - 1) * STEP * RATE) / 2; // centred, as Praat does
  const w = new Float64Array(win), re = new Float64Array(n), im = new Float64Array(n);
  for (let i = 0; i < win; i++) w[i] = 0.5 - 0.5 * Math.cos((2 * Math.PI * (i + 0.5)) / win);
  re.set(w); fft(re, im);
  for (let i = 0; i < n; i++) { re[i] = re[i] ** 2 + im[i] ** 2; im[i] = 0; }
  fft(re, im);
  const shape = Float64Array.from(re, (v) => v / re[0]);
  const longest = Math.min(Math.ceil(RATE / FLOOR) + 1, win / 2), shortest = Math.max(2, Math.floor(RATE / ceiling));
  let whole = 0, average = 0;
  for (const v of x) average += v / x.length;
  for (const v of x) whole = Math.max(whole, Math.abs(v - average));
  const frames = [];
  for (let k = 0; k < count; k++) {
    const from = Math.round(lead + k * STEP * RATE);
    let m = 0, top = 0;
    for (let i = 0; i < win; i++) m += x[from + i] / win;
    re.fill(0); im.fill(0);
    for (let i = 0; i < win; i++) {
      const v = x[from + i] - m;
      if (Math.abs(i - win / 2) <= RATE / FLOOR / 2) top = Math.max(top, Math.abs(v));
      re[i] = v * w[i];
    }
    fft(re, im);
    for (let i = 0; i < n; i++) { re[i] = re[i] ** 2 + im[i] ** 2; im[i] = 0; }
    fft(re, im);
    const found = [{ f: 0, s: VOICED + Math.max(0, 2 - (whole ? top / whole : 0) / (SILENT / (1 + VOICED))) }];
    if (re[0] > 0 && whole) {
      const r = (l) => re[l] / re[0] / shape[l];
      for (let l = shortest; l < longest; l++) {
        const a = r(l - 1), b = r(l), c = r(l + 1);
        if (b <= VOICED / 2 || b < a || b <= c) continue;
        const bend = a - 2 * b + c, off = bend ? (0.5 * (a - c)) / bend : 0;
        const f = RATE / (l + off);
        let high = b - 0.25 * (a - c) * off;
        if (high > 1) high = 1 / high;
        if (f >= FLOOR && f <= ceiling) found.push({ f, s: high - OCTAVE * Math.log2(FLOOR / f) });
      }
      if (found.length > MOST) found.splice(1, found.length, ...found.slice(1).sort((a, b) => b.s - a.s).slice(0, MOST - 1));
    }
    frames.push(found);
  }
  // the smoothest way through the candidates
  let best = frames[0].map((c) => c.s);
  const back = [];
  for (let k = 1; k < count; k++) {
    const from = [];
    best = frames[k].map((c) => {
      let top = -Infinity, pick = 0;
      frames[k - 1].forEach((p, i) => {
        const cost = !c.f && !p.f ? 0 : !c.f || !p.f ? SWITCH : JUMP * Math.abs(Math.log2(c.f / p.f));
        if (best[i] - cost > top) { top = best[i] - cost; pick = i; }
      });
      from.push(pick);
      return top + c.s;
    });
    back.push(from);
  }
  const f = new Float64Array(count);
  let at = best.indexOf(Math.max(...best));
  for (let k = count - 1; k >= 0; k--) { f[k] = frames[k][at].f; if (k) at = back[k - 1][at]; }
  return { f, start: (lead + win / 2) / RATE, step: STEP };
}

/** How far the melody travels, in semitones, leaving out the odd stray note. */
export function moves(x, rate, t = tune(x, rate)) {
  const f = t.f.filter((v) => v > 0);
  if (f.length < 20) return 0;
  const middle = median(f);
  const notes = f.map((v) => 12 * Math.log2(v / middle)).filter((v) => Math.abs(v) < 12); // an octave off is a mistake
  return percentile(notes, 95) - percentile(notes, 5);
}

/** The moment of every beat of the voice, and every 10 ms where there is none: {at, voiced}. */
function beats(x, rate, t) {
  const pitchAt = (s) => {
    const k = (s - t.start) / t.step, i = Math.floor(k);
    const a = t.f[i] || 0, b = t.f[i + 1] || 0;
    return a && b ? a + (b - a) * (k - i) : k - i < 0.5 ? a : b;
  };
  const like = (p, q, size) => { // how alike the sound is around two samples
    let xy = 0, xx = 0, yy = 0;
    for (let i = -size; i <= size; i++) {
      const a = x[p + i] || 0, b = x[q + i] || 0;
      xy += a * b; xx += a * a; yy += b * b;
    }
    return xx && yy ? xy / Math.sqrt(xx * yy) : 0;
  };
  const found = [], quiet = rate / 100;
  let last = 0;
  const silence = (to) => {
    const gap = to - last, n = Math.round(gap / quiet);
    for (let i = 1; i < n; i++) found.push({ at: Math.round(last + (gap * i) / n), voiced: false });
  };
  for (let i = 0; i < t.f.length; i++) {
    if (!t.f[i]) continue;
    let j = i;
    while (j + 1 < t.f.length && t.f[j + 1]) j++;
    const from = Math.max(0, (t.start + (i - 0.5) * t.step) * rate), to = Math.min(x.length - 1, (t.start + (j + 0.5) * t.step) * rate);
    const middle = (from + to) / 2, period = rate / (pitchAt(middle / rate) || t.f[(i + j) >> 1]);
    let first = Math.round(middle), top = -1;
    for (let p = Math.max(0, Math.round(middle - period / 2)); p <= middle + period / 2 && p < x.length; p++) {
      if (Math.abs(x[p]) > top) { top = Math.abs(x[p]); first = p; }
    }
    const walk = (way) => {
      const marks = [];
      for (let p = first; ;) {
        const T = rate / (pitchAt(p / rate) || rate / period);
        let pick = 0, score = -2;
        for (let d = Math.floor(T * 0.8); d <= T * 1.25; d++) {
          const s = like(p, p + way * d, Math.round(T / 2));
          if (s > score) { score = s; pick = d; }
        }
        if (score < 0.3) pick = Math.round(T);
        p += way * pick;
        if (p <= from || p >= to) return marks;
        marks.push(p);
      }
    };
    const run = [...walk(-1).reverse(), first, ...walk(1)].filter((p) => p > last);
    if (run.length) {
      silence(run[0]);
      for (const p of run) found.push({ at: p, voiced: true });
      last = run.at(-1);
    }
    i = j;
  }
  silence(x.length);
  return { marks: found, pitchAt };
}

/**
 * The same words by the same person, with the tune changed by [bend] (Hz in, Hz out) and [slow] times as long.
 * Every beat of the voice is lifted out and set down again closer together or further apart.
 */
export function retune(x, rate, t, bend, slow = 1) {
  const { marks, pitchAt } = beats(x, rate, t);
  if (marks.length < 3 || !marks.some((m) => m.voiced)) return x;
  const out = new Float64Array(Math.round(x.length * slow));
  const near = (i) => ({ // how far this beat reaches either way in the recording
    left: marks[i].at - (i ? marks[i - 1].at : 0), right: (i + 1 < marks.length ? marks[i + 1].at : x.length) - marks[i].at,
  });
  const set = [];
  for (let at = marks[0].at * slow, i = 0; at < out.length;) {
    while (i + 1 < marks.length && Math.abs(marks[i + 1].at - at / slow) <= Math.abs(marks[i].at - at / slow)) i++;
    set.push({ at, i });
    const m = marks[i], reach = near(i);
    if (m.voiced) {
      const f = pitchAt(at / slow / rate) || pitchAt(m.at / rate);
      at += f ? rate / bend(f) : reach.right;
    } else {
      at += Math.max(8, Math.min(reach.right, rate / 50));
    }
  }
  set.forEach(({ at, i }, k) => {
    const reach = near(i), centre = Math.round(at);
    const left = Math.max(1, Math.min(reach.left, k ? centre - Math.round(set[k - 1].at) : centre || 1));
    const right = Math.max(1, Math.min(reach.right, (k + 1 < set.length ? Math.round(set[k + 1].at) : out.length) - centre));
    for (let d = -left; d < right; d++) {
      const p = centre + d, q = marks[i].at + d;
      if (p < 0 || p >= out.length || q < 0 || q >= x.length) continue;
      out[p] += x[q] * (0.5 + 0.5 * Math.cos((Math.PI * d) / (d < 0 ? left : right)));
    }
  });
  return out;
}

/** Ups and downs [by] times as big. */
export function widen(x, rate, by) {
  const t = tune(x, rate, 400), middle = median(t.f.filter((v) => v > 0));
  return by === 1 || !middle ? x : retune(x, rate, t, (f) => middle * (f / middle) ** by);
}

/**
 * The same line with its ups and downs brought to about [melody] semitones, and all of it [pitch] semitones higher and
 * [slow] times as long. It follows the tune the voice already chose, so questions still rise in any language.
 * [home] is told where this line's voice sits, in Hz, and says where it should.
 */
export function reshape(x, rate, melody, pitch = 0, slow = 1, home = null) {
  const now = moves(x, rate);
  if (!now && slow === 1) return x;
  const by = now ? Math.min(Math.max(melody / now, 0.6), 2.2) : 1; // too short to have a tune: only its speed changes
  if (Math.abs(by - 1) < 0.05 && !pitch && slow === 1 && !home) return x;
  const t = tune(x, rate, 400), middle = median(t.f.filter((v) => v > 0));
  if (!middle) return x;
  const far = melody * 0.75; // one wrong note, made bigger, would squeak
  const place = now && home ? home(middle) : middle;
  return retune(x, rate, t, (f) => place * 2 ** ((Math.max(-far, Math.min(far, by * 12 * Math.log2(f / middle))) + pitch) / 12), slow);
}

/** The line at [volume] dB on average, with its peaks held down so that nothing cracks. 8 kHz mu-law both ways. */
export function louder(ulaw, volume) {
  let y = fromUlaw(ulaw);
  if (!talking(y, 8000).length) return ulaw;
  // phones barely carry the lowest tones, so spend the loudness where words are understood
  let n = 256;
  while (n < y.length) n *= 2;
  const re = new Float64Array(n), im = new Float64Array(n), clip = (v) => Math.max(0, Math.min(1, v));
  re.set(y); fft(re, im);
  for (let i = 0; i < n; i++) {
    const f = (Math.min(i, n - i) * 8000) / n, g = clip((f - 60) / 120) * (1 + 0.4 * clip((f - 1200) / 800));
    re[i] *= g; im[i] *= -g; // turned over, so that the same way through comes back
  }
  fft(re, im);
  y = re.slice(0, y.length).map((v) => v / n);
  for (let round = 0; round < 3; round++) { // holding peaks down makes it quieter, so come back to the level asked for
    const speech = talking(y, 8000), now = Math.sqrt(mean([...speech].map((v) => v * v)));
    const gain = Math.min(4, 10 ** (volume / 20) / Math.max(now, 1e-4));
    y = y.map((v) => v * gain);
    const hold = new Float64Array(y.length), line = [];
    for (let i = 0, next = 0, head = 0; i < y.length; i++) { // the loudest within 8 ms, in one pass
      for (; next <= Math.min(y.length - 1, i + 64); next++) {
        while (line.length > head && Math.abs(y[line.at(-1)]) <= Math.abs(y[next])) line.pop();
        line.push(next);
      }
      while (line[head] < i - 64) head++;
      hold[i] = Math.min(1, PEAK / Math.max(Math.abs(y[line[head]]), 1e-6));
    }
    const at = (i) => hold[Math.max(0, Math.min(hold.length - 1, i))];
    let sum = 0;
    for (let i = -32; i <= 32; i++) sum += at(i);
    const held = new Float64Array(y.length);
    for (let i = 0; i < y.length; i++) { held[i] = (y[i] * sum) / 65; sum += at(i + 33) - at(i - 32); }
    y = held;
  }
  return toUlaw(y.map((v) => Math.max(-0.98, Math.min(0.98, v))));
}
