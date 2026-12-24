/* What the page runs on: the Android app (window.NoPaz), or this browser, which does the same as
   long as the page stays open. Both give load() -> { config, run, today } and the same actions. */

import * as nudge from './nudge.js';

const native = window.NoPaz;
export const IN_APP = Boolean(native);

const app = native && {
  load: () => JSON.parse(native.load()),
  save: (config) => native.save(JSON.stringify(config)),
  start: () => native.start(),
  stop: () => native.stop(),
  moved: () => native.moved(),
  timer: (preset) => native.timer(preset.label, preset.seconds),
  tick() {},
};

function browser(defaults, tell) {
  const read = (key, other) => {
    try { return JSON.parse(localStorage.getItem(`no-paz.${key}`)) ?? other; } catch { return other; }
  };
  const write = (key, value) => localStorage.setItem(`no-paz.${key}`, JSON.stringify(value));
  const day = () => new Date().toDateString();
  const ring = (title, body) => {
    beep();
    if (window.Notification?.permission === 'granted') {
      // Android browsers only allow notifications from a service worker, and throw here.
      try { new Notification(title, { body, icon: 'icon.svg', tag: title }); } catch { /* the beep and the message are enough */ }
    }
    tell(`${title}. ${body}`);
  };
  const { moves, ...config } = defaults;
  return {
    load: () => ({
      config: read('config', config), run: read('run', null),
      today: nudge.count(read('today', null), day()), timers: read('timers', []), waiting: Boolean(read('since', 0)),
    }),
    save: (value) => write('config', value),
    start() {
      window.Notification?.requestPermission?.();
      write('run', nudge.start(Date.now(), this.load().config));
    },
    stop() { write('run', null); write('since', 0); },
    moved() {
      write('since', 0);
      const { run, today } = this.load();
      write('today', nudge.count(today, day(), 'moved'));
      if (run) write('run', nudge.again(run, Date.now()));
    },
    timer(preset) {
      window.Notification?.requestPermission?.();
      write('timers', [...this.load().timers, { label: preset.label, ends: Date.now() + preset.seconds * 1000 }]);
    },
    cancel: (index) => write('timers', read('timers', []).filter((_, i) => i !== index)),
    tick() {
      const now = Date.now();
      const { config: { ring: wait = config.ring }, run, today, timers } = this.load();
      const step = nudge.tick(run, now);
      if (step.due) {
        write('run', step.run);
        write('today', nudge.count(today, day(), 'nudges'));
        write('since', wait ? now : 0);
        ring('Time to move', moves[today.nudges % moves.length]);
      } else if (nudge.ringing(read('since', 0), now, wait)) {
        // A page can't pause other apps' music. It can only add its own noise.
        beep(0.5);
        navigator.vibrate?.([400, 100, 400]);
      }
      const done = timers.filter((timer) => timer.ends <= now);
      if (done.length) {
        write('timers', timers.filter((timer) => timer.ends > now));
        for (const timer of done) ring(timer.label, 'Time is up.');
      }
    },
  };
}

let audio;
function beep(loud = 0.2) {
  try {
    audio ??= new AudioContext();
    for (const [at, pitch] of [[0, 660], [0.18, 880], [0.36, 1100]]) {
      const tone = audio.createOscillator();
      const volume = audio.createGain();
      tone.frequency.value = pitch;
      volume.gain.setValueAtTime(loud, audio.currentTime + at);
      volume.gain.exponentialRampToValueAtTime(0.001, audio.currentTime + at + 0.17);
      tone.connect(volume).connect(audio.destination);
      tone.start(audio.currentTime + at);
      tone.stop(audio.currentTime + at + 0.18);
    }
  } catch { /* no sound here */ }
}

export const connect = (defaults, tell) => app || browser(defaults, tell);
