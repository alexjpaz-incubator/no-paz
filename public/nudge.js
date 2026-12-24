/* The rules of the nudges, for a browser. The Android app has the same rules in Nudges.java.
   Times are milliseconds. `run` is null when nothing is running. */

export const MIN = 5;
export const MAX = 15;

export function start(now, { minutes, hours }) {
  return { next: now + minutes * 60_000, ends: hours ? now + hours * 3_600_000 : 0, minutes };
}

/** The next nudge counts from `now`. Null when it would come after the end. */
export function again(run, now) {
  const next = now + run.minutes * 60_000;
  return run.ends && next > run.ends ? null : { ...run, next };
}

/** One nudge at most, however long the page was asleep. */
export function tick(run, now) {
  return !run || now < run.next ? { run, due: false } : { run: again(run, now), due: true };
}

/** A nudge that nobody answered rings after `seconds`, for a minute. 0 seconds: never. `since` is when it came. */
export const RINGS = 60_000;
export function ringing(since, now, seconds) {
  const late = now - since - seconds * 1000;
  return Boolean(since && seconds) && late >= 0 && late < RINGS;
}

/** How many nudges and moves today; a new day starts at zero. */
export function count(today, day, key) {
  const base = today?.day === day ? today : { day, nudges: 0, moved: 0 };
  return key ? { ...base, [key]: base[key] + 1 } : base;
}
