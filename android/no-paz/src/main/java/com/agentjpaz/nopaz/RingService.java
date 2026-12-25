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

import java.io.IOException;

/**
 * The nudge that was ignored, now as an alarm: it pauses music, plays a sound that gets louder and vibrates hard,
 * until "I moved", "Stop" or a minute has passed. The settings page changes each of those.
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

    static volatile boolean on; // true while it rings

    // As an alarm, it is heard with the ringer off, and may vibrate and play from the background.
    private static final AudioAttributes ALARM = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock awake;
    private AudioFocusRequest focus;
    private MediaPlayer player;
    private float volume;
    private float loudest;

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
            return START_NOT_STICKY; // it is ringing already
        }
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "no-paz:ring");
        on = true;
        long lasts = lasts(this);
        awake.acquire(lasts + 5_000);
        String vibrate = Store.vibrate(this);
        if (!vibrate.equals("off")) {
            boolean gentle = vibrate.equals("gentle");
            getSystemService(Vibrator.class).vibrate(VibrationEffect.createWaveform(
                    gentle ? GENTLE : STRONG, gentle ? GENTLE_FORCE : STRONG_FORCE, 0), ALARM);
        }
        if (!Store.sound(this).equals("none")) {
            playOverMusic();
        }
        handler.postDelayed(this::giveUp, lasts);
        return START_NOT_STICKY;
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

    /** Other apps pause while this has the sound, and go on after it. During a call it isn't given, so it only vibrates. */
    private void playOverMusic() {
        AudioManager audio = getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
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
        player = sound(audio.generateAudioSessionId());
        if (player == null) {
            return;
        }
        player.setLooping(true);
        loudest = Store.volume(this) / 100f;
        volume = Store.rising(this) ? QUIETEST * loudest : loudest;
        player.setVolume(volume, volume);
        player.start();
        handler.postDelayed(this::louder, LOUDER_EVERY);
    }

    private void louder() {
        if (player != null && volume < loudest) {
            volume = Math.min(loudest, volume + LOUDER_BY * loudest);
            player.setVolume(volume, volume);
            handler.postDelayed(this::louder, LOUDER_EVERY);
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
