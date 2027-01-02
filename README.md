# No Paz

Say it like "no pause". It nudges you to move every 5 to 15 minutes, and starts your usual timers in one tap.

- **Keep moving**: pick the minutes and start. Each nudge suggests something small to do. **I moved** starts the
  clock again, and it counts your moves for the day. Nudges stop after 8 hours unless you choose otherwise.
- **It insists**: a nudge you don't answer with **I moved** goes through steps that you build in the Android app's
  settings. At first: after 45 seconds the phone vibrates erratically, and after 5 minutes an alarm sound joins in, for
  a minute. Each step has a wait, a vibration (erratic, strong, gentle, none) and the sound or not. **Test a nudge**
  in the drawer sends one right away, and **Try it now** in the settings plays a few seconds of each step. In a
  browser it rings after 45 seconds (or 30, or 60, or never).
- **Routines**, in the Android app: named sets of timings, such as Morning wakeup, Gym and Leisure. Each has its
  minutes, how long it runs, and its own steps and sound. A tap starts one, and one with days and a time starts by
  itself (`Routines`, `RoutineDialog`).
- **Timers**: name, length, icon and color. On the phone, a tap starts the timer in the phone's own clock app, and a
  long press and a drag moves it.

## The Android app

`android/no-paz`, for Android 10 and later. Its screen is Android's own (Material 3 controls): four pages to swipe
between, **Keep moving**, **Timers**, **Score** and **Settings**, and a drawer that lists them (`MainActivity`,
`TimerSheet`, `ScorePage`, `SettingsPage`). It reads `defaults.json` and `icons.json` from `public/`, and adds:

- **Its own timers** (`Timers`): a tap on a timer starts it in the app, with the countdown in a notification that asks
  Android to keep it in view. From Android 16 that is a chip at the top of the screen (a Live Update). When it is done
  it rings until stopped. Where the chip can't show, the tap starts the timer in the phone's clock app instead; a
  setting chooses. The notification has **+5 min** and **Stop**, and a Quick Settings tile (`TimerTile`) starts or
  stops the first timer of the list.
- **Three answers to a nudge** (`Answers`): acknowledge it, snooze it for a while, or stop. The acknowledging button
  says "I moved", or what the running routine calls it ("I'm awake"). On the screen each answer has a gesture of your
  choice (`AnswerButton`): a tap, a slide, a hold or three taps. The volume buttons answer too, while the app is open.
  The settings say which buttons the
  notification has.
- **A score** (`Score`): each day's good and bad. Moving before a nudge or right at it is good; moving only once a
  step of "If I don't move" had begun is bad, counted by step; a nudge that gets no move at all, or is stopped, is a
  potato, with a badge.
- **A widget** that looks like PazTimer's: the first three timers, one tap each. Tap its title
  to start or stop the nudges; while they run, it counts down to the next one.
- **Nudges as notifications**, with the screen off too, with **I moved** and **Stop** on them. They are set as alarm
  clocks, because Android delays other alarms to about every 9 minutes while the phone sleeps. So the phone
  shows its alarm icon while nudges run.
- **Ringing over music**: `RingService` rings as an alarm. Music pauses and goes on afterwards, the phone vibrates hard,
  and a sound gets louder, at the phone's alarm volume, with the ringer off too. During a call it only vibrates. It is
  tried on emulators by `.github/workflows/ring.yml`.
- **Settings**, in the Android app only: nudges every 1 to 60 minutes, your own nudge messages, quiet hours with no
  nudges, the steps above and how long the last one goes on (up to "until I move", which ends after 30 minutes),
  the sound (the app's tone, the phone's alarm sound, any sound on the phone, or none), its loudness, whether
  it gets louder, and whether it pauses music, turns it down, or plays along with it. **Back to the usual settings** can be undone.

Timers and settings stay on the phone. The app uses the internet only to update itself, from this repo's
[releases](https://github.com/alexjpaz-incubator/no-paz/releases). Allow it once, when it asks. From Android 12 updates
install by themselves while the app isn't open, and running nudges go on after one. **Update now** in Settings looks
right away. The code is `android/updater`, shared by our Android apps.

A merge to `main` builds and signs it (`.github/workflows/app.yml`) and the web app serves it at `/android/no-paz.apk`,
for the first install.
To try a change first, build `./gradlew :no-paz:assembleDebug` in `android/`: it installs next to the real one, as
"No Paz preview".

## In a browser

The same page, but nudges and timers only work while it is open, and settings are kept apart from the phone's.

## Files

`public/defaults.json` has the first timers, the settings and the suggested moves, and `public/icons.json` the icons. The
page and the Android app both read them. The rules of the nudges are in `public/nudge.js` for the browser and in
`Nudges.java` for Android: change both.

```sh
npm install && npm test
python3 -m http.server 8000 -d public
```
