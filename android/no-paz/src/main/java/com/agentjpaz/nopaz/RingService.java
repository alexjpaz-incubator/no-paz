package com.agentjpaz.nopaz;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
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
    private MediaSession keys;
    private BroadcastReceiver volumes;
    private android.media.AudioTrack silence;
    private static final AudioAttributes MEDIA = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    private long keyAt;

    static void start(Context context) {
        context.startForegroundService(new Intent(context, RingService.class));
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, RingService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        startForeground(Nudges.RINGING, Nudges.ringing(this));
        if (awake != null) {
            return START_NOT_STICKY; // it is at it already
        }
        steps = Store.steps(this);
        if (steps.length() == 0) {
            stopSelf();
            return START_NOT_STICKY;
        }
        trial = Store.prefs(this).getBoolean("trial", false);
        long now = Nudges.clock.millis();
        nudged = Store.prefs(this).getLong("nudged", now);
        end = trial ? TRIAL : lasts(this);
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "no-paz:ring");
        awake.acquire(Math.max(0, starts(steps.length() - 1) - now) + end + 5_000);
        on = true;
        listenToKeys();
        int step = 0; // the one that is due, if this starts late
        while (step + 1 < steps.length() && starts(step + 1) <= now) {
            step++;
        }
        begin(step);
        return START_NOT_STICKY;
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

    /**
     * The volume buttons answer while this is at it, with the screen off too. With the screen off Android only heeds
     * them while media plays, so this plays silence as media, and has a media session that says so. The button then
     * changes the media volume: that change is the sign, and it is put back.
     */
    private void listenToKeys() {
        if (Answers.key(this, true).equals(Answers.NONE) && Answers.key(this, false).equals(Answers.NONE)) {
            return;
        }
        try {
            keys = new MediaSession(this, "no-paz");
            keys.setPlaybackState(new PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1).build());
            keys.setPlaybackToLocal(MEDIA);
            keys.setActive(true);
            int frames = 8_000;
            silence = new android.media.AudioTrack.Builder()
                    .setAudioAttributes(MEDIA)
                    .setAudioFormat(new android.media.AudioFormat.Builder()
                            .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setSampleRate(frames)
                            .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(android.media.AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(frames * 2)
                    .build();
            silence.write(new short[frames], 0, frames);
            silence.setLoopPoints(0, frames, -1);
            silence.play();
        } catch (RuntimeException e) {
            // some phones don't allow it: the buttons on the screen still answer
            if (keys == null) {
                return;
            }
        }
        volumes = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                int stream = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1);
                int now = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", 0);
                int before = intent.getIntExtra("android.media.EXTRA_PREV_VOLUME_STREAM_VALUE", now);
                long time = android.os.SystemClock.elapsedRealtime();
                if (stream < 0 || now == before || time - keyAt < 1_000) {
                    return; // nothing changed, or it is the same press, or the volume going back
                }
                keyAt = time;
                try {
                    getSystemService(AudioManager.class).setStreamVolume(stream, before, 0);
                } catch (RuntimeException e) {
                    // do not disturb may forbid it: the volume stays where the button put it
                }
                android.util.Log.i("NoPaz", "A volume button answers: " + (now > before ? "up" : "down"));
                Answers.run(context, Answers.key(context, now > before));
            }
        };
        IntentFilter changes = new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(volumes, changes, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(volumes, changes);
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
        if (volumes != null) {
            unregisterReceiver(volumes);
        }
        if (silence != null) {
            silence.release();
        }
        if (keys != null) {
            keys.setActive(false);
            keys.release();
        }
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
