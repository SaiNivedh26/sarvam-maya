// The acted call. Nothing here leaves the page: the lines are in calls.json and the voices are recordings in voice/.
const $ = (id) => document.getElementById(id);
const stage = $('stage'), clip = new Audio();
const calls = fetch('calls.json').then((r) => r.json());
let run = 0; // goes up whenever a call starts or ends, so an older call stops by itself
let sound = true, choose, last;

const make = (tag, props = {}, ...inside) => { const e = Object.assign(document.createElement(tag), props); e.append(...inside); return e; };
const wait = (ms) => new Promise((done) => setTimeout(done, ms));
/** Moves something, and goes on in time even where the browser is not drawing, such as a hidden tab. */
const move = (what, steps, duration, easing = 'linear') => {
  if (matchMedia('(prefers-reduced-motion: reduce)').matches) return;
  what.animate(steps, { duration, easing });
  return wait(duration);
};
const line = (tag, { text, english }, props) => make(tag, props, text, make('small', { textContent: english }));

function show(at) {
  stage.dataset.at = at;
  for (const view of ['home', 'call', 'receipt']) $(view).hidden = view !== at;
}

/** Plays a line, or waits about as long as it would take if there is no sound. */
async function speak(name, text, who) {
  stage.dataset.talking = who; // her voice comes along the wire, yours goes back
  clip.src = `voice/${name}.mp3`;
  clip.muted = !sound;
  await new Promise((done) => {
    clip.onended = clip.onpause = done;
    clip.onerror = () => setTimeout(done, 900 + text.length * 55);
    clip.play().catch(clip.onerror);
    // a clip that never arrives must not hold up the call
    setTimeout(() => { if (!clip.currentTime) done(); }, 4000);
  });
  delete stage.dataset.talking;
}

function add(said, mine) {
  $('lines').append(line('li', said, { className: mine ? 'mine' : '' }));
  $('lines').scrollTop = $('lines').scrollHeight;
}

/** Resolves to the reply that was tapped, or to Maya's own pick when she answers by herself. */
function pickReply(turn) {
  $('asks').textContent = 'What should Maya say?';
  $('waiting').hidden = true;
  return new Promise((done) => {
    choose = (i) => { choose = null; $('replies').replaceChildren(); $('waiting').hidden = false; done(i); };
    $('replies').replaceChildren(...turn.replies.map((r, i) => line('button', r, { className: 'reply', onclick: () => choose?.(i) })));
    if ($('auto').checked) setTimeout(() => $('auto').checked && choose?.(turn.pick), 1400);
    $('auto').onchange = () => $('auto').checked && choose?.(turn.pick);
  });
}

async function call(who) {
  const mine = ++run, them = (await calls)[who], heard = [];
  const over = () => mine !== run;
  if (over()) return;
  last = { who, them, heard, said: [] };
  $('who').textContent = them.name;
  $('mix').textContent = `Ringing, in ${them.mix}`;
  $('asks').textContent = 'Maya is listening';
  $('waiting').textContent = `Three replies appear when ${them.name} stops talking.`;
  $('waiting').hidden = false;
  $('lines').replaceChildren(); $('replies').replaceChildren();
  stage.dataset.who = who;
  show('call');
  $('call').focus({ preventScroll: true });
  stage.scrollIntoView();
  ring();
  await wait(2300);
  if (over()) return;
  $('mix').textContent = `On the call, in ${them.mix}`;
  for (const [i, turn] of them.turns.entries()) {
    $('asks').textContent = `${them.name} is talking`;
    add(turn, false); heard.push(turn);
    await speak(`${who}-${i}`, turn.text, 'them');
    if (over()) return;
    if (!turn.replies) break;
    const j = await pickReply(turn);
    if (over()) return;
    $('asks').textContent = 'Maya is talking';
    add(turn.replies[j], true); last.said.push(turn.replies[j]);
    await speak(`${who}-${i}-${j}`, turn.replies[j].text, 'you');
    await wait(350);
    if (over()) return;
  }
  await wait(500);
  if (!over()) hangUp();
}

function hangUp() {
  run++; choose = null; clip.pause(); delete stage.dataset.talking;
  const { them, heard, said, who } = last;
  if (!heard.length) return show('home');
  const todo = said.map((r) => r.todo).filter(Boolean), paper = $('paper');
  paper.replaceChildren(
    make('h2', {}, make('small', { textContent: 'Sarvam Maya' }), them.name),
    make('div', {}, make('p', { textContent: heard.map((t) => t.noted).filter(Boolean).join(' ') }),
      ...(heard.length > 1 ? [make('p', { className: 'mood', textContent: them.mood })] : [])));
  if (todo.length) paper.append(make('div', {}, make('h3', { textContent: 'To do' }),
    ...todo.map((t) => make('label', {}, make('input', { type: 'checkbox' }), t))));
  if (heard.length === them.turns.length) paper.append(make('div', {}, make('h3', { textContent: 'Ask next time' }), make('p', { textContent: them.next })));
  const other = who === 'amma' ? ['nani', 'Call Nani', 'in Hinglish'] : ['amma', 'Call Amma', 'in Tanglish'];
  $('again').dataset.call = other[0];
  $('again').replaceChildren(other[1], make('small', { textContent: other[2] }));
  show('receipt');
  $('receipt').focus({ preventScroll: true });
  stage.scrollIntoView();
}

document.addEventListener('click', (e) => { const who = e.target.closest('[data-call]')?.dataset.call; if (who) call(who); });
$('end').onclick = hangUp;
$('sound').onclick = () => { sound = !sound; clip.muted = !sound; $('sound').textContent = sound ? 'Sound on' : 'Sound off'; $('sound').setAttribute('aria-pressed', sound); };

// Lift the receiver: push it up, or just click it.
const receiver = $('receiver');
let from = null;
receiver.onpointerdown = (e) => { if (stage.dataset.at === 'call') return; from = e.clientY; receiver.setPointerCapture(e.pointerId); receiver.classList.add('held'); };
receiver.onpointermove = (e) => { if (from !== null) receiver.style.setProperty('--lift', `${Math.max(-120, Math.min(0, e.clientY - from))}px`); };
receiver.onpointerup = receiver.onpointercancel = (e) => {
  if (from === null) return;
  const up = from - e.clientY; from = null;
  receiver.classList.remove('held'); receiver.style.removeProperty('--lift');
  if (e.type === 'pointerup' && (up > 40 || Math.abs(up) < 5)) call('amma');
};

// ----- the phone's own sounds, made here rather than loaded -----
let audio;
function tone(hz, at, long, loud) {
  if (!sound) return;
  audio ??= new AudioContext();
  const o = audio.createOscillator(), g = audio.createGain(), start = audio.currentTime + at;
  o.frequency.value = hz;
  g.gain.setValueAtTime(loud, start); g.gain.setTargetAtTime(0, start + long, .02);
  o.connect(g).connect(audio.destination); o.start(start); o.stop(start + long + .2);
}
const ring = () => { for (const at of [.1, .7]) { tone(400, at, .4, .06); tone(425, at, .4, .06); } }; // two short rings, as phones in India do

// ----- the dial: a hole turns to the finger stop and back. 1 is Amma, 2 is Nani -----
let turning = false;
$('dial').onclick = async (e) => {
  const digit = e.target.closest('.hole')?.dataset.digit;
  if (!digit || turning || stage.dataset.at === 'call') return;
  turning = true;
  const pulses = +digit || 10, turn = 30 + pulses * 30, there = 180 + turn * 1.6, back = pulses * 95 + 120;
  for (let i = 0; i < pulses; i++) tone(1300, (there + 90 + i * 95) / 1000, .004, .12);
  await move($('dial'), [{ transform: 'none', easing: 'ease-in-out' }, { transform: `rotate(${turn}deg)`, offset: there / (there + back) }, { transform: 'none' }], there + back);
  turning = false;
  if (digit === '1') call('amma'); else if (digit === '2') call('nani');
};

// ----- the radio -----
const tapes = fetch('tapes.json').then((r) => r.json()), player = new Audio(), radio = document.querySelector('.radio');
player.onended = player.onpause = player.onerror = () => radio.classList.remove('playing');
document.querySelector('.rack').onclick = async (e) => {
  const tape = e.target.closest('.tape');
  if (!tape) return;
  const line = (await tapes)[tape.dataset.tape], colour = tape.style.getPropertyValue('--tape');
  player.src = `voice/tape-${tape.dataset.tape}.mp3`;
  player.load();
  if (!tape.classList.contains('in')) {
    document.querySelector('.tape.in')?.classList.remove('in');
    const from = tape.getBoundingClientRect(), to = radio.querySelector('.deck').getBoundingClientRect(), flying = tape.cloneNode(true);
    Object.assign(flying.style, { position: 'fixed', left: `${from.left}px`, top: `${from.top}px`, width: `${from.width}px`, zIndex: 9, pointerEvents: 'none' });
    document.body.append(flying); tape.classList.add('in');
    await move(flying, [{ transform: 'none' }, { transform: `translate(${to.left - from.left + (to.width - from.width) / 2}px, ${to.top - from.top + (to.height - from.height) / 2}px) scale(${to.width / from.width})` }], 480, 'ease-in-out');
    flying.remove();
    radio.style.setProperty('--tape', colour);
    $('label').textContent = tape.textContent;
    tone(180, 0, .03, .2);
  }
  $('now').textContent = line.text;
  radio.classList.add('playing');
  player.play().catch(player.onerror);
};

if (window.early) call(window.early); // they tapped while this was still loading
