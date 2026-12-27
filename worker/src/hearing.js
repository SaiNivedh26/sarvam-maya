/**
 * Live hearing on a call. Sarvam writes each turn twice: live, in the language's own script, and once more at the end
 * with English words in English letters. That second pass sometimes invents the English: "என்ன சாப்பிட்டா" became
 * "என்ன software?". So an English word is believed only when it sounds like what was heard live.
 */
import { CODES } from './words.js';
import { openEar } from './sarvam.js';
import { rms } from './sound.js';
import { tokens } from './style.js';
import { alike, isAscii, language, words } from './talk.js';

// consonants by their place in a script's block, which is the same in every Indian script: ka to sa
const INDIC = 'kkkkn' + 'ccccn' + 'ttttn' + 'ttttnn' + 'ppppm' + 'yrrlllv' + 'sss';
const LATIN = { b: 'p', f: 'p', g: 'k', q: 'k', j: 'c', z: 's', d: 't', w: 'v', x: 'ks' };

/** The consonants of a word, roughly, whatever script it is in: company and கம்பெனி are both "kmpn". */
export function bones(word) {
  word = word.toLowerCase();
  let out = '';
  if (isAscii(word)) {
    word = word.replaceAll('ph', 'f').replaceAll('sh', 's').replaceAll('ch', 'j').replaceAll('ck', 'k').replaceAll('th', 't').replace(/c(?=[eiy])/g, 's').replaceAll('c', 'k');
    for (const c of word) if (/[a-z]/.test(c) && !'aeiouh'.includes(c)) out += LATIN[c] ?? c;
  } else {
    word = word.replace(/\u0d31\u0d4d\u0d31/g, '\u0d1f') // Malayalam writes the t of "meeting" as a double r
      .replace(/[\u0902\u0982\u0c02\u0c82\u0d02](?=.)/g, '\u0928'); // the dot that stands for n
    for (const c of word) {
      const n = c.codePointAt(0);
      if (n >= 0x900 && n < 0xd80) out += INDIC[((n - 0x900) % 0x80) - 0x15] ?? '';
    }
  }
  return out.replaceAll('y', '').replaceAll('c', 's').replace(/(.)\1+/g, '$1'); // ச is both, and so is "ch" to a tired ear
}
/** The line to believe: [final], unless one of its English words was never said. */
export function settle(live, final) {
  const heard = tokens(live);
  if (!heard.length || heard.length < 0.6 * words(final).length) return final; // the live line stopped short
  const sounds = [...heard.map(bones), ...heard.slice(1).map((w, i) => bones(heard[i] + w))];
  for (const word of tokens(final.replaceAll('-', ''))) { // with its ending: soft-ஆ was really சாப்பிட்டாச்சா
    const english = /[A-Za-z]{2,}/.exec(word);
    const b = english && word.match(/[A-Za-z]+|[^A-Za-z]+/g).map(bones).join('');
    if (b && !live.toLowerCase().includes(english[0].toLowerCase()) && !sounds.some((s) => alike(b, s) >= 0.86)) {
      const end = final.trimEnd().slice(-1);
      return live.replace(/[ .,!?]+$/, '') + ('.!?।'.includes(end) ? end : '');
    }
  }
  return final;
}

/** Whether the checked line says what the live caption did, so a reply to one answers the other. English may be spelled either way. */
export function sameWords(live, final) {
  const a = tokens(live), b = tokens(final);
  return a.length > 0 && a.length === b.length && a.every((w, i) => {
    const x = w.toLowerCase(), y = b[i].toLowerCase();
    return x === y || (/[a-z]/.test(x) !== /[a-z]/.test(y) && alike(bones(x), bones(y)) >= 0.75);
  });
}

const TURN = 300; // ms of silence that ends a turn. Less splits long words in two
export const QUICK = 160; // for the listener that only gives her a head start. It has the words 0.2 seconds sooner
const CHUNK = 800; // 100 ms of 8 kHz mu-law
/** Sends the sound of a call to Sarvam and gives back what was said. */
export class Hearing {
  /** [tell] gets {text, final} for every line, [failed] is told once if the line to Sarvam is lost. */
  constructor(me, mix, tell, failed, silence = TURN) {
    Object.assign(this, { me, tell, failed, live: '', held: [], size: 0, socket: null, over: false, silence });
    this.language = CODES[language(mix)] ?? (mix === 'English' ? 'en-IN' : 'auto');
    this.finished = new Promise((r) => { this.finish = r; });
    this.open();
  }
  async open() {
    try {
      const ws = await openEar(this.me, this.language, this.silence);
      ws.addEventListener('message', (e) => { try { this.on(JSON.parse(e.data)); } catch (x) { this.me.log('hearing', x); } });
      ws.addEventListener('close', () => this.lost(ws));
      ws.addEventListener('error', () => this.lost(ws));
      this.socket = ws;
      if (this.over) this.end();
    } catch (e) {
      this.me.log('hearing did not open', e);
      this.lost(null);
    }
  }
  lost(ws) {
    if (ws !== this.socket && ws) return;
    const early = !this.over;
    this.socket = null; this.over = true;
    this.finish();
    if (early) this.failed();
  }
  on(msg) {
    if (msg.event === 'transcript.partial' || msg.event === 'transcript.final') {
      let text = msg.text ?? '';
      if (!text.trim()) return;
      const final = msg.event === 'transcript.final';
      if (final) { text = settle(this.live, text); this.live = ''; } else this.live = text;
      this.tell({ text, final });
    } else if (msg.event === 'error') {
      this.me.log(`hearing: ${msg.code}`);
    } else if (msg.event === 'session.end') {
      this.over = true;
      this.socket?.close(1000);
      this.finish();
    }
  }
  hear(bytes) {
    if (this.over) return;
    this.held.push(bytes); this.size += bytes.length;
    if (this.size < (this.silence < TURN ? CHUNK * 0.4 : CHUNK) || !this.socket) return;
    let all = '';
    for (const b of this.held) all += String.fromCharCode(...b);
    this.held = []; this.size = 0;
    // what waited for the connection goes out in pieces it accepts
    for (let i = 0; i < all.length; i += CHUNK * 4) this.socket.send(JSON.stringify({ event: 'audio_input', audio: btoa(all.slice(i, i + CHUNK * 4)) }));
  }
  /** No more sound. Resolves once the last words are in, or after a few seconds without them. */
  end() {
    this.over = true;
    try { this.socket?.send(JSON.stringify({ event: 'end' })); } catch { this.finish(); }
    return Promise.race([this.finished, new Promise((r) => setTimeout(r, 6000))]);
  }
  drop() { this.over = true; try { this.socket?.close(1000); } catch { /* gone */ } this.finish(); }
}

const FRAME = 160; // 20 ms of 8 kHz mu-law
const GAP = 0.25; // a shorter silence than this is inside a word or between two
/** Hears whether the other person is talking right now, from the sound itself. Captions come too late to take turns by. */
export class Ear {
  loud = 0; // how loud they usually are
  quiet = 999; // seconds since they last made a sound
  burst = 0; // seconds they have been talking without a real gap
  #on = 0; // loud frames in a row, so a click is not a word
  #rest = new Uint8Array(0);

  /** [overHer]: Maya is talking, so faint sound may be her own voice coming back from their phone. */
  feed(sound, overHer = false) {
    if (this.#rest.length) { const all = new Uint8Array(this.#rest.length + sound.length); all.set(this.#rest); all.set(sound, this.#rest.length); sound = all; }
    let at = 0;
    for (; at + FRAME <= sound.length; at += FRAME) {
      const level = rms(sound.subarray(at, at + FRAME));
      if (level > (overHer ? Math.max(500, this.loud * 0.3) : Math.max(200, this.loud * 0.07))) {
        if (++this.#on >= 3) { this.burst += this.#on === 3 ? 0.06 : 0.02; this.quiet = 0; }
        if (!overHer) this.loud += (level - this.loud) * (level > this.loud ? 0.2 : 0.005);
      } else {
        this.#on = 0;
        this.quiet += 0.02;
        if (this.quiet > GAP) this.burst = 0;
      }
    }
    this.#rest = sound.slice(at);
  }
}
