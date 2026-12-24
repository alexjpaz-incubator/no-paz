package com.agentjpaz.nopaz;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.os.Looper;
import android.os.Vibrator;
import android.provider.AlarmClock;
import android.view.View;
import android.widget.Chronometer;
import android.widget.FrameLayout;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.shadows.ShadowAlarmManager;
import org.robolectric.shadows.ShadowAudioManager;
import org.robolectric.shadows.ShadowVibrator;

import java.io.File;
import java.io.FileOutputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36, qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class NoPazTest {
    private static final long MINUTE = 60_000;

    private Application app;
    private NotificationManager notifications;

    @Before
    public void setUp() {
        at(1_798_100_000_000L); // the morning of 24 December 2026
        app = RuntimeEnvironment.getApplication();
        notifications = app.getSystemService(NotificationManager.class);
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
    }

    private long alarm() {
        ShadowAlarmManager.ScheduledAlarm alarm = shadowOf(app.getSystemService(AlarmManager.class)).peekNextScheduledAlarm();
        if (alarm == null) {
            return 0;
        }
        assertNotNull("set as an alarm clock, so sleep doesn't delay it", alarm.getAlarmClockInfo());
        return alarm.getAlarmClockInfo().getTriggerTime();
    }

    private void send(String action) {
        new NudgeReceiver().onReceive(app, new Intent(action));
    }

    private Notification shown(int id) {
        return shadowOf(notifications).getNotification(id);
    }

    private void set(int minutes, int hours) throws Exception {
        JSONObject config = Store.config(app).put("minutes", minutes).put("hours", hours);
        Store.save(app, config.toString());
    }

    @Test
    public void nudgesAgainAndAgainUntilStopped() throws Exception {
        set(5, 0);
        long start = Nudges.clock.millis();
        Nudges.start(app);
        assertEquals(start + 5 * MINUTE, alarm(), 1000);
        assertNull(shown(Nudges.NUDGE));
        assertNotNull(shown(Nudges.RUNNING));

        for (int i = 1; i <= 3; i++) {
            long due = Nudges.next(app);
            at(due);
            send(NudgeReceiver.NUDGE);
            assertEquals("Time to move", String.valueOf(shown(Nudges.NUDGE).extras.getCharSequence(Notification.EXTRA_TITLE)));
            assertEquals(due + 5 * MINUTE, Nudges.next(app), 1000);
        }
        assertEquals(3, Nudges.state(app).getJSONObject("today").getInt("nudges"));

        send(NudgeReceiver.STOP);
        assertEquals(0, alarm());
        assertFalse(Nudges.running(app));
        assertNull(shown(Nudges.NUDGE));
        assertNull(shown(Nudges.RUNNING));
    }

    /** Starts and nudges once. Returns when the nudge came. */
    private long nudged() {
        Nudges.start(app);
        at(alarm());
        send(NudgeReceiver.NUDGE);
        while (shadowOf(app).getNextStoppedService() != null) { } // stopping what doesn't run is harmless
        return Nudges.clock.millis();
    }

    private void ringNow(long nudge) {
        assertEquals("the ring comes before the next nudge", nudge + 45_000, alarm());
        at(nudge + 45_000);
        send(NudgeReceiver.RING);
    }

    @Test
    public void ringsWhenANudgeIsIgnored() throws Exception {
        set(5, 0);
        long nudge = nudged();
        assertNull(shadowOf(app).getNextStartedService());
        ringNow(nudge);
        assertEquals(RingService.class.getName(), shadowOf(app).getNextStartedService().getComponent().getClassName());
        assertTrue(Nudges.state(app).getBoolean("waiting"));

        send(NudgeReceiver.MOVED);
        assertEquals(RingService.class.getName(), shadowOf(app).getNextStoppedService().getComponent().getClassName());
        assertFalse(Nudges.state(app).getBoolean("waiting"));
        assertEquals(nudge + 45_000 + 5 * MINUTE, alarm());
    }

    @Test
    public void aTestNudgeRingsWithoutStartingTheNudges() throws Exception {
        long now = Nudges.clock.millis();
        Nudges.test(app);
        assertEquals("Time to move", String.valueOf(shown(Nudges.NUDGE).extras.getCharSequence(Notification.EXTRA_TITLE)));
        assertFalse(Nudges.running(app));
        assertEquals("not counted", 0, Nudges.state(app).getJSONObject("today").getInt("nudges"));
        while (shadowOf(app).getNextStoppedService() != null) { }
        ringNow(now);
        assertNotNull(shadowOf(app).getNextStartedService());

        send(NudgeReceiver.MOVED);
        assertNotNull(shadowOf(app).getNextStoppedService());
        assertFalse(Nudges.running(app));
        assertEquals(0, alarm());
    }

    @Test
    public void aTestNudgeLeavesRunningNudgesAlone() throws Exception {
        set(10, 0);
        Nudges.start(app);
        long next = Nudges.next(app);
        Nudges.test(app);
        assertEquals(next, Nudges.next(app));
        assertEquals(Nudges.clock.millis() + 45_000, alarm());
    }

    @Test
    public void doesNotRingAfterAnAnswer() throws Exception {
        set(5, 0);
        for (String answer : new String[] {NudgeReceiver.MOVED, NudgeReceiver.STOP}) {
            long nudge = nudged();
            send(answer);
            assertTrue("no ring is set", alarm() == 0 || alarm() == nudge + 5 * MINUTE);
            at(nudge + 45_000);
            send(NudgeReceiver.RING); // it was already on its way
            assertNull(shadowOf(app).getNextStartedService());
        }
    }

    @Test
    public void neverRingsWhenAskedNotTo() throws Exception {
        Store.save(app, Store.config(app).put("ring", 0).toString());
        assertEquals(nudged() + 10 * MINUTE, alarm());
    }

    @Test
    public void theLastNudgeRingsToo() throws Exception {
        set(15, 1);
        Nudges.start(app);
        for (int i = 0; i < 3; i++) {
            at(Nudges.next(app));
            send(NudgeReceiver.NUDGE);
        }
        at(Nudges.next(app));
        send(NudgeReceiver.NUDGE);
        assertFalse(Nudges.running(app));
        ringNow(Nudges.clock.millis());
        assertNotNull(shadowOf(app).getNextStartedService());
    }

    @Test
    public void theRingPausesMusicAndVibratesUntilItEnds() {
        ServiceController<RingService> ring = Robolectric.buildService(RingService.class).create().startCommand(0, 1);
        ShadowAudioManager audio = shadowOf(app.getSystemService(AudioManager.class));
        ShadowAudioManager.AudioFocusRequest focus = audio.getLastAudioFocusRequest();
        assertEquals("others pause, and go on after", AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, focus.durationHint);
        assertEquals(AudioAttributes.USAGE_ALARM, focus.audioFocusRequest.getAudioAttributes().getUsage());
        ShadowVibrator vibrator = shadowOf(app.getSystemService(Vibrator.class));
        assertTrue(vibrator.isVibrating());

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(RingService.LASTS));
        assertTrue("it gives up after a minute", shadowOf(ring.get()).isStoppedBySelf());
        ring.destroy();
        assertTrue(vibrator.isCancelled());
        assertEquals(focus.audioFocusRequest, audio.getLastAbandonedAudioFocusRequest());
    }

    @Test
    public void movingRestartsTheClock() throws Exception {
        set(10, 0);
        Nudges.start(app);
        at(Nudges.clock.millis() + 4 * MINUTE);
        long now = Nudges.clock.millis();
        send(NudgeReceiver.MOVED);
        assertEquals(now + 10 * MINUTE, alarm(), 1000);
        assertEquals(1, Nudges.state(app).getJSONObject("today").getInt("moved"));

        at(now + 6 * MINUTE); // an alarm from before says nothing
        send(NudgeReceiver.NUDGE);
        assertNull(shown(Nudges.NUDGE));
        assertEquals(now + 10 * MINUTE, alarm(), 1000);
    }

    @Test
    public void stopsAfterTheHoursChosen() throws Exception {
        set(15, 1);
        Nudges.start(app);
        for (int i = 0; i < 4; i++) {
            assertTrue(Nudges.running(app));
            at(Nudges.next(app));
            send(NudgeReceiver.NUDGE);
        }
        assertFalse(Nudges.running(app));
        assertNotNull("the last nudge still shows", shown(Nudges.NUDGE));
        assertNull(shown(Nudges.RUNNING));
    }

    @Test
    public void goesOnAfterARestart() throws Exception {
        set(10, 1);
        send(Intent.ACTION_BOOT_COMPLETED);
        assertEquals("nothing was running", 0, alarm());

        Nudges.start(app);
        long due = alarm();
        app.getSystemService(AlarmManager.class).cancelAll();
        send(Intent.ACTION_BOOT_COMPLETED);
        assertEquals("still ahead", due, alarm(), 1000);

        at(due + 3 * MINUTE); // it was off when the nudge was due
        send(Intent.ACTION_BOOT_COMPLETED);
        assertEquals(Nudges.clock.millis() + 10 * MINUTE, alarm(), 1000);

        at(due + 90 * MINUTE);
        send(Intent.ACTION_BOOT_COMPLETED);
        assertFalse("the end passed while it was off", Nudges.running(app));
    }

    @Test
    public void countsStartAgainEachDay() throws Exception {
        send(NudgeReceiver.MOVED);
        at(Nudges.clock.millis() + 24 * 60 * MINUTE);
        assertEquals(0, Nudges.state(app).getJSONObject("today").getInt("moved"));
        send(NudgeReceiver.MOVED);
        assertEquals(1, Nudges.state(app).getJSONObject("today").getInt("moved"));
    }

    @Test
    public void keepsToFiveToFifteenMinutes() throws Exception {
        set(1, 0);
        assertEquals(5, Store.minutes(app));
        set(60, 0);
        assertEquals(15, Store.minutes(app));
    }

    @Test
    public void aWidgetButtonStartsTheClockAppsTimer() {
        Robolectric.buildActivity(TapActivity.class, TapActivity.timer(app, 1)).create();
        Intent timer = shadowOf(app).getNextStartedActivity();
        assertEquals(AlarmClock.ACTION_SET_TIMER, timer.getAction());
        assertEquals("Eat", timer.getStringExtra(AlarmClock.EXTRA_MESSAGE));
        assertEquals(1800, timer.getIntExtra(AlarmClock.EXTRA_LENGTH, 0));
        assertTrue(timer.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false));
    }

    @Test
    public void theWidgetTitleStartsAndStopsTheNudges() {
        Robolectric.buildActivity(TapActivity.class, TapActivity.toggle(app)).create();
        assertTrue(Nudges.running(app));
        Robolectric.buildActivity(TapActivity.class, TapActivity.toggle(app)).create();
        assertFalse(Nudges.running(app));
    }

    @Test
    public void asksInTheAppWhenNotificationsAreOff() {
        shadowOf(notifications).setNotificationsEnabled(false);
        Robolectric.buildActivity(TapActivity.class, TapActivity.toggle(app)).create();
        assertFalse(Nudges.running(app));
        assertEquals(MainActivity.START, shadowOf(app).getNextStartedActivity().getAction());
    }

    @Test
    public void drawsTheWidget() throws Exception {
        View idle = widget("idle");
        assertEquals(View.VISIBLE, idle.findViewById(R.id.title).getVisibility());
        assertEquals("Start Workout, 45 min", idle.findViewById(R.id.button3).getContentDescription());

        Nudges.start(app);
        Chronometer countdown = widget("running").findViewById(R.id.countdown);
        assertEquals(View.VISIBLE, countdown.getVisibility());
        assertTrue(countdown.isCountDown());

        JSONObject config = Store.config(app);
        config.getJSONArray("presets").remove(2);
        while (config.getJSONArray("presets").length() > 2) {
            config.getJSONArray("presets").remove(2);
        }
        Store.save(app, config.toString());
        assertEquals(View.INVISIBLE, widget("two").findViewById(R.id.button3).getVisibility());
    }

    /** At the size it has on the phone. The pictures go to build/widget. */
    private View widget(String name) throws Exception {
        View view = PazWidget.draw(app).apply(app, new FrameLayout(app));
        int width = 572;
        int height = 250;
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        File folder = new File("build/widget");
        folder.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(folder, name + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        return view;
    }

    /** Moves the clock on to this time. */
    private void at(long time) {
        Nudges.clock = Clock.fixed(Instant.ofEpochMilli(time), ZoneOffset.UTC);
    }
}
