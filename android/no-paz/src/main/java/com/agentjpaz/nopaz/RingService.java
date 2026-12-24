package com.agentjpaz.nopaz;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;

/**
 * The nudge that was ignored, now as an alarm: it pauses music, plays a sound that gets louder and vibrates hard,
 * until "I moved", "Stop" or a minute has passed.
 */
public final class RingService extends Service {
    static final long LASTS = 60_000;
    private static final long LOUDER_EVERY = 1_000;
    private static final float QUIETEST = 0.4f;
    private static final float LOUDER_BY = 0.04f; // full volume after 15 seconds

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
        awake.acquire(LASTS + 5_000);
        getSystemService(Vibrator.class).vibrate(VibrationEffect.createWaveform(
                new long[] {0, 700, 150, 700, 150, 250, 100, 250, 400},
                new int[] {0, 255, 0, 255, 0, 255, 0, 255, 0}, 0), ALARM);
        playOverMusic();
        handler.postDelayed(this::giveUp, LASTS);
        return START_NOT_STICKY;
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
        player = MediaPlayer.create(this, R.raw.ring, ALARM, audio.generateAudioSessionId());
        if (player == null) {
            return;
        }
        player.setLooping(true);
        volume = QUIETEST;
        player.setVolume(volume, volume);
        player.start();
        handler.postDelayed(this::louder, LOUDER_EVERY);
    }

    private void louder() {
        if (player != null && volume < 1) {
            volume = Math.min(1, volume + LOUDER_BY);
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
