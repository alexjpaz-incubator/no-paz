import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { again, count, MAX, MIN, ringing, RINGS, start, tick } from '../public/nudge.js';

const MINUTE = 60_000;
const file = (name) => JSON.parse(readFileSync(new URL(`../public/${name}`, import.meta.url)));

test('nudges after the interval, then again after another', () => {
  let run = start(0, { minutes: 10, hours: 0 });
  assert.equal(tick(run, 10 * MINUTE - 1).due, false);
  const step = tick(run, 10 * MINUTE);
  assert.equal(step.due, true);
  assert.equal(step.run.next, 20 * MINUTE);
});

test('a page that slept nudges once, not once for each interval missed', () => {
  const step = tick(start(0, { minutes: 5, hours: 0 }), 60 * MINUTE);
  assert.equal(step.due, true);
  assert.equal(tick(step.run, 60 * MINUTE).due, false);
});

test('moving restarts the clock', () => {
  assert.equal(again(start(0, { minutes: 10, hours: 0 }), 4 * MINUTE).next, 14 * MINUTE);
});

test('stops at the end', () => {
  const run = { ...start(0, { minutes: 15, hours: 1 }), next: 50 * MINUTE };
  assert.deepEqual(tick(run, 50 * MINUTE), { run: null, due: true });
});

test('rings for a minute when a nudge is ignored', () => {
  assert.equal(ringing(1000, 45_999, 45), false);
  assert.equal(ringing(1000, 46_000, 45), true);
  assert.equal(ringing(1000, 46_000 + RINGS, 45), false);
  assert.equal(ringing(1000, 46_000, 0), false, 'never');
  assert.equal(ringing(0, 46_000, 45), false, 'answered');
});

test('counts start again each day', () => {
  const monday = count(count(null, 'mon', 'moved'), 'mon', 'moved');
  assert.equal(monday.moved, 2);
  assert.equal(count(monday, 'tue').moved, 0);
});

test('the defaults are valid', () => {
  const { minutes, presets, moves } = file('defaults.json');
  const icons = file('icons.json');
  assert.ok(minutes >= MIN && minutes <= MAX && moves.length);
  assert.ok(presets.length >= 3);
  for (const preset of presets) {
    assert.ok(icons[preset.icon], preset.icon);
    assert.match(preset.color, /^#[0-9a-f]{6}$/);
    assert.ok(preset.seconds > 0);
  }
});
