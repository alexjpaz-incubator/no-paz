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
import android.app.Dialog;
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
import android.view.ViewGroup;
import android.widget.Chronometer;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.slider.Slider;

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
import org.robolectric.shadows.ShadowDialog;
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
        Store.save(app, config);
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
        assertEquals(3, Nudges.today(app, "nudges"));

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
        assertTrue(Nudges.waiting(app));

        send(NudgeReceiver.MOVED);
        assertEquals(RingService.class.getName(), shadowOf(app).getNextStoppedService().getComponent().getClassName());
        assertFalse(Nudges.waiting(app));
        assertEquals(nudge + 45_000 + 5 * MINUTE, alarm());
    }

    @Test
    public void aTestNudgeRingsWithoutStartingTheNudges() throws Exception {
        long now = Nudges.clock.millis();
        Nudges.test(app);
        assertEquals("Time to move", String.valueOf(shown(Nudges.NUDGE).extras.getCharSequence(Notification.EXTRA_TITLE)));
        assertFalse(Nudges.running(app));
        assertEquals("not counted", 0, Nudges.today(app, "nudges"));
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
        Store.save(app, Store.config(app).put("ring", 0));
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
        assertEquals(1, Nudges.today(app, "moved"));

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
        assertEquals(0, Nudges.today(app, "moved"));
        send(NudgeReceiver.MOVED);
        assertEquals(1, Nudges.today(app, "moved"));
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
        Store.save(app, config);
        assertEquals(View.INVISIBLE, widget("two").findViewById(R.id.button3).getVisibility());
    }

    private MainActivity screen() {
        return Robolectric.buildActivity(MainActivity.class).setup().get();
    }

    private static String text(View root, int id) {
        return root.<TextView>findViewById(id).getText().toString();
    }

    @Test
    public void theScreenStartsCountsDownAndStops() throws Exception {
        MainActivity screen = screen();
        assertEquals("Nudge me every 10 min", text(screen.findViewById(R.id.root), R.id.every));
        assertEquals("No moves yet today.", text(screen.findViewById(R.id.root), R.id.today));
        assertEquals(View.GONE, screen.findViewById(R.id.moved).getVisibility());
        picture(screen, "start");

        screen.findViewById(R.id.start).performClick();
        assertTrue(Nudges.running(app));
        assertEquals(View.GONE, screen.findViewById(R.id.setup).getVisibility());
        assertEquals("10:00", text(screen.findViewById(R.id.root), R.id.big));
        at(Nudges.clock.millis() + 150_000);
        screen.draw();
        assertEquals("7:30", text(screen.findViewById(R.id.root), R.id.big));
        assertEquals(750, screen.<ProgressBar>findViewById(R.id.arc).getProgress());
        picture(screen, "running");

        screen.findViewById(R.id.moved).performClick();
        assertEquals("10:00", text(screen.findViewById(R.id.root), R.id.big));
        assertEquals("Today: nudged 0 times, moved once.", text(screen.findViewById(R.id.root), R.id.today));

        screen.findViewById(R.id.stop).performClick();
        assertFalse(Nudges.running(app));
        assertEquals(View.VISIBLE, screen.findViewById(R.id.setup).getVisibility());
    }

    @Test
    public void theScreenFollowsANotification() {
        MainActivity screen = screen();
        Nudges.start(app);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        assertEquals(View.VISIBLE, screen.findViewById(R.id.dial).getVisibility());
    }

    @Test
    public void theScreenChangesTheSettings() {
        MainActivity screen = screen();
        Slider minutes = screen.findViewById(R.id.minutes);
        minutes.setValue(7); // not by a finger
        assertEquals(10, Store.minutes(app));

        screen.findViewById(R.id.ring).performClick();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertEquals("the one that is set is checked", 1, dialog.getListView().getCheckedItemPosition());
        assertEquals("1 minute", dialog.getListView().getAdapter().getItem(2).toString());
        shadowOf(dialog.getListView()).performItemClick(2);
        assertEquals(60, Store.ring(app));
        assertEquals("1 minute", text(screen.findViewById(R.id.root), R.id.ring_value));

        screen.findViewById(R.id.hours).performClick();
        dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        shadowOf(dialog.getListView()).performItemClick(4);
        assertEquals(0, Store.hours(app));
        assertEquals("When I say so", text(screen.findViewById(R.id.root), R.id.hours_value));
    }

    private View tile(MainActivity screen, int index) {
        ViewGroup rows = screen.findViewById(R.id.presets);
        return ((ViewGroup) rows.getChildAt(index / 3)).getChildAt(index % 3);
    }

    @Test
    public void aTileStartsItsTimer() {
        MainActivity screen = screen();
        assertEquals("Break", text(tile(screen, 4), R.id.label));
        tile(screen, 4).performClick();
        Intent timer = shadowOf(app).getNextStartedActivity();
        assertEquals(AlarmClock.ACTION_SET_TIMER, timer.getAction());
        assertEquals(300, timer.getIntExtra(AlarmClock.EXTRA_LENGTH, 0));
    }

    @Test
    public void theSheetChangesMovesAndDeletesATimer() throws Exception {
        MainActivity screen = screen();
        tile(screen, 3).performLongClick();
        Dialog sheet = ShadowDialog.getLatestDialog();
        assertEquals("Focus", text(sheet.findViewById(R.id.icons).getRootView(), R.id.label));
        assertEquals("25", text(sheet.findViewById(R.id.icons).getRootView(), R.id.length));
        picture(sheet.findViewById(R.id.icons).getRootView(), "sheet");
        sheet.<TextView>findViewById(R.id.label).setText("Deep work");
        sheet.<TextView>findViewById(R.id.length).setText("");
        sheet.findViewById(R.id.save).performClick();
        assertTrue("it wants a length", sheet.isShowing());
        sheet.<TextView>findViewById(R.id.length).setText("1.5");
        sheet.findViewById(R.id.earlier).performClick();
        assertFalse(sheet.isShowing());
        JSONObject moved = Store.presets(app).getJSONObject(2);
        assertEquals("Deep work 90 spark #6b7cff", moved.getString("label") + " " + moved.getInt("seconds") + " "
                + moved.getString("icon") + " " + moved.getString("color"));
        assertEquals("Workout", Store.presets(app).getJSONObject(3).getString("label"));
        assertEquals(6, Store.presets(app).length());
        assertEquals("Deep work", text(tile(screen, 2), R.id.label));

        tile(screen, 0).performLongClick();
        ShadowDialog.getLatestDialog().findViewById(R.id.delete).performClick();
        assertEquals("Eat", Store.presets(app).getJSONObject(0).getString("label"));
        assertEquals(5, Store.presets(app).length());
        shadowOf(Looper.getMainLooper()).idle();
        screen.findViewById(com.google.android.material.R.id.snackbar_action).performClick();
        assertEquals("undone", "Nap", Store.presets(app).getJSONObject(0).getString("label"));
        assertEquals("Nap", text(tile(screen, 0), R.id.label));
    }

    @Test
    public void theSheetMakesATimer() throws Exception {
        MainActivity screen = screen();
        screen.findViewById(R.id.add).performClick();
        Dialog sheet = ShadowDialog.getLatestDialog();
        assertEquals(View.GONE, sheet.findViewById(R.id.places).getVisibility());
        sheet.<TextView>findViewById(R.id.length).setText("3");
        ChipGroup icons = sheet.findViewById(R.id.icons);
        icons.findViewWithTag("coffee").performClick();
        sheet.findViewById(R.id.save).performClick();
        JSONObject made = Store.presets(app).getJSONObject(6);
        assertEquals("Timer 180 coffee", made.getString("label") + " " + made.getInt("seconds") + " " + made.getString("icon"));
        assertEquals("Timer", text(tile(screen, 6), R.id.label));
    }

    @Test
    public void theMenuSendsATestNudge() {
        MainActivity screen = screen();
        MaterialToolbar toolbar = screen.findViewById(R.id.toolbar);
        toolbar.getMenu().performIdentifierAction(R.id.test, 0);
        assertNotNull(shown(Nudges.NUDGE));
        assertTrue(Nudges.waiting(app));
        screen.draw();
        assertEquals("to answer it", View.VISIBLE, screen.findViewById(R.id.moved).getVisibility());
    }

    /** The whole window as a picture, in build/screens. */
    private void picture(MainActivity screen, String name) throws Exception {
        shadowOf(Looper.getMainLooper()).idle();
        picture(screen.getWindow().getDecorView(), name);
    }

    private void picture(View view, String name) throws Exception {
        shadowOf(Looper.getMainLooper()).idle();
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        File folder = new File("build/screens");
        folder.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(folder, name + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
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
