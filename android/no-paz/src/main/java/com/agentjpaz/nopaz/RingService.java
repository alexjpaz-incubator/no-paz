package com.agentjpaz.nopaz;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Random;

/**
 * The nudge that was ignored, now as an alarm. It goes through the steps of the settings page: each vibrates in its
 * way, and may play a sound that pauses music and gets louder. It ends on "I moved", "Stop", or some time after the last step.
 */
public final class RingService extends Service {
    static final long LONGEST = 30 * 60_000; // "until I move" ends too, for the battery's sake
    private static final long LOUDER_EVERY = 1_000;
    private static final float QUIETEST = 0.4f; // of the loudest
    private static final float LOUDER_BY = 0.04f; // of the loudest: there after 15 seconds
    private static final long[] STRONG = {0, 700, 150, 700, 150, 250, 100, 250, 400};
    private static final int[] STRONG_FORCE = {0, 255, 0, 255, 0, 255, 0, 255, 0};
    private static final long[] GENTLE = {0, 250, 1750};
    private static final int[] GENTLE_FORCE = {0, 110, 0};

    private static final long TRIAL = 6_000; // of each step, for "Try it now"

    static volatile boolean on; // true while it is at it

    // As an alarm, it is heard with the ringer off, and may vibrate and play from the background.
    private static final AudioAttributes ALARM = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock awake;
    private AudioFocusRequest focus;
    private MediaPlayer player;
    private final Runnable louder = this::louder;
    private float volume;
    private float loudest;
    private JSONArray steps;
    private boolean trial;
    private long nudged;
    private long end; // how long the last step goes on

    static volatile boolean timer; // true while it rings for a timer that is done, not for a nudge

    static void start(Context context) {
        context.startForegroundService(new Intent(context, RingService.class));
    }

    /** Ends the ringing for a nudge. A timer that rings goes on. */
    static void stop(Context context) {
        if (!timer) {
            context.stopService(new Intent(context, RingService.class));
        }
    }

    /** Rings for a timer that is done: the sound of the settings and a strong vibration, at once. */
    static void startTimer(Context context, int id) {
        context.startForegroundService(new Intent(context, RingService.class).putExtra("timer", id));
    }

    static void stopTimer(Context context) {
        if (timer) {
            context.stopService(new Intent(context, RingService.class));
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        int done = intent == null ? -1 : intent.getIntExtra("timer", -1);
        if (awake != null) {
            // It is at it already, and goes on as it was. Android still wants to be shown something.
            if (done >= 0 && timer) {
                startForeground(Timers.DONE + done, Timers.done(this, done, label(done)));
            } else {
                startForeground(Nudges.RINGING, Nudges.ringing(this));
            }
            return START_NOT_STICKY;
        }
        if (done >= 0) {
            startForeground(Timers.DONE + done, Timers.done(this, done, label(done)));
            timer = true;
            steps = new JSONArray().put(Store.step(0, "strong", true));
        } else {
            startForeground(Nudges.RINGING, Nudges.ringing(this));
            steps = Store.steps(this);
        }
        if (steps.length() == 0) {
            stopSelf();
            return START_NOT_STICKY;
        }
        trial = !timer && Store.prefs(this).getBoolean("trial", false);
        long now = Nudges.clock.millis();
        nudged = timer ? now : Store.prefs(this).getLong("nudged", now);
        end = trial ? TRIAL : lasts(this);
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "no-paz:ring");
        awake.acquire(Math.max(0, starts(steps.length() - 1) - now) + end + 5_000);
        on = true;
        int step = 0; // the one that is due, if this starts late
        while (step + 1 < steps.length() && starts(step + 1) <= now) {
            step++;
        }
        begin(step);
        return START_NOT_STICKY;
    }

    private String label(int id) {
        JSONArray timers = Timers.all(this);
        for (int i = 0; i < timers.length(); i++) {
            if (timers.optJSONObject(i).optInt("id", -1) == id) {
                return timers.optJSONObject(i).optString("label");
            }
        }
        return "";
    }

    /** When a step begins. A trial has a few seconds of each. */
    private long starts(int step) {
        return trial ? nudged + step * TRIAL : nudged + steps.optJSONObject(step).optInt("after") * 1000L;
    }

    private void begin(int number) {
        JSONObject step = steps.optJSONObject(number);
        Vibrator vibrator = getSystemService(Vibrator.class);
        vibrator.cancel();
        VibrationEffect effect = vibration(step.optString("vibrate", "off"));
        if (effect != null) {
            vibrator.vibrate(effect, ALARM);
        }
        if (step.optBoolean("sound") && !Store.sound(this).equals("none")) {
            if (player == null) {
                playOverMusic();
            }
        } else {
            quiet();
        }
        if (number + 1 < steps.length()) {
            handler.postDelayed(() -> begin(number + 1), Math.max(0, starts(number + 1) - Nudges.clock.millis()));
        } else {
            handler.postDelayed(this::giveUp, end);
        }
    }

    static VibrationEffect vibration(String kind) {
        switch (kind) {
            case "strong":
                return VibrationEffect.createWaveform(STRONG, STRONG_FORCE, 0);
            case "gentle":
                return VibrationEffect.createWaveform(GENTLE, GENTLE_FORCE, 0);
            case "erratic":
                // Never the same twice, so it can't be tuned out: bursts and gaps of any length and strength.
                Random random = new Random();
                long[] times = new long[80];
                int[] forces = new int[80];
                for (int i = 0; i < times.length; i += 2) {
                    times[i] = 40 + random.nextInt(random.nextInt(4) == 0 ? 900 : 250);
                    times[i + 1] = 30 + random.nextInt(random.nextInt(3) == 0 ? 700 : 200);
                    forces[i + 1] = 70 + random.nextInt(186);
                }
                return VibrationEffect.createWaveform(times, forces, 0);
            default:
                return null;
        }
    }

    static long lasts(Context context) {
        int seconds = Store.ringFor(context);
        return seconds == 0 ? LONGEST : Math.min(LONGEST, seconds * 1000L);
    }

    /** The sound that is set. If it can't be played, the app's own. */
    private MediaPlayer sound(int session) {
        String sound = Store.sound(this);
        if (!sound.equals("tone")) {
            Uri uri = sound.equals("alarm") ? RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
                    : Uri.parse(sound);
            MediaPlayer chosen = new MediaPlayer();
            try {
                chosen.setAudioAttributes(ALARM);
                chosen.setAudioSessionId(session);
                chosen.setDataSource(this, uri);
                chosen.prepare();
                return chosen;
            } catch (IOException | RuntimeException e) { // deleted, or there is no alarm sound
                chosen.release();
            }
        }
        return MediaPlayer.create(this, R.raw.ring, ALARM, session);
    }

    /**
     * Other apps pause while this has the sound, and go on after it, or only get quieter, as the settings say. During
     * a call it isn't given, so it only vibrates. To play along with music it asks for nothing, and keeps out of calls itself.
     */
    private void playOverMusic() {
        AudioManager audio = getSystemService(AudioManager.class);
        String music = Store.music(this);
        if (music.equals("mix")) {
            if (audio.getMode() != AudioManager.MODE_NORMAL) {
                return;
            }
        } else {
            focus = new AudioFocusRequest.Builder(music.equals("lower")
                            ? AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK : AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(ALARM)
                    .setOnAudioFocusChangeListener(change -> {
                        if (change < 0) {
                            silence(); // a call came in, or something else took over
                        }
                    }, handler)
                    .build();
            if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                return;
            }
        }
        player = sound(audio.generateAudioSessionId());
        if (player == null) {
            return;
        }
        player.setLooping(true);
        loudest = Store.volume(this) / 100f;
        volume = Store.rising(this) ? QUIETEST * loudest : loudest;
        player.setVolume(volume, volume);
        player.start();
        handler.postDelayed(louder, LOUDER_EVERY);
    }

    private void louder() {
        if (player != null && volume < loudest) {
            volume = Math.min(loudest, volume + LOUDER_BY * loudest);
            player.setVolume(volume, volume);
            handler.postDelayed(louder, LOUDER_EVERY);
        }
    }

    /** No sound, and other apps may play again. */
    private void quiet() {
        silence();
        handler.removeCallbacks(louder);
        if (focus != null) {
            getSystemService(AudioManager.class).abandonAudioFocusRequest(focus);
            focus = null;
        }
    }

    private void silence() {
        if (player != null) {
            player.release();
            player = null;
        }
    }

    /** Quiet until the next nudge. The notification stays, to say "I moved" later. */
    private void giveUp() {
        stopForeground(STOP_FOREGROUND_DETACH);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        on = false;
        timer = false;
        handler.removeCallbacksAndMessages(null);
        silence();
        getSystemService(Vibrator.class).cancel();
        if (focus != null) {
            getSystemService(AudioManager.class).abandonAudioFocusRequest(focus);
        }
        if (awake != null && awake.isHeld()) {
            awake.release();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
