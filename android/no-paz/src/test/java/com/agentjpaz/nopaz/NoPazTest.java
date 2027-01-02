package com.agentjpaz.nopaz;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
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
import android.media.RingtoneManager;
import android.os.Vibrator;
import android.widget.CompoundButton;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;
import com.google.android.material.tabs.TabLayout;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Chronometer;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.navigation.NavigationView;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.slider.Slider;

import org.json.JSONArray;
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
    public void theRingPausesMusicAndVibratesUntilItEnds() throws Exception {
        Store.save(app, Store.config(app).put("steps", new JSONArray().put(Store.step(45, "strong", true))));
        ServiceController<RingService> ring = Robolectric.buildService(RingService.class).create().startCommand(0, 1);
        ShadowAudioManager audio = shadowOf(app.getSystemService(AudioManager.class));
        ShadowAudioManager.AudioFocusRequest focus = audio.getLastAudioFocusRequest();
        assertEquals("others pause, and go on after", AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, focus.durationHint);
        assertEquals(AudioAttributes.USAGE_ALARM, focus.audioFocusRequest.getAudioAttributes().getUsage());
        ShadowVibrator vibrator = shadowOf(app.getSystemService(Vibrator.class));
        assertTrue(vibrator.isVibrating());

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(RingService.lasts(app)));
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
    public void keepsToOneToSixtyMinutes() throws Exception {
        set(0, 0);
        assertEquals(1, Store.minutes(app));
        set(90, 0);
        assertEquals(60, Store.minutes(app));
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

    private static String text(MainActivity screen, int id) {
        return screen.<TextView>find(id).getText().toString();
    }

    private static String text(View root, int id) {
        return root.<TextView>findViewById(id).getText().toString();
    }

    @Test
    public void theScreenStartsCountsDownAndStops() throws Exception {
        MainActivity screen = screen();
        assertEquals("Nudge me every 10 min", text(screen, R.id.every));
        assertEquals("No moves yet today.", text(screen, R.id.today));
        assertEquals(View.GONE, screen.find(R.id.moved).getVisibility());
        picture(screen, "start");
        screen.<ViewPager2>find(R.id.pager).setCurrentItem(1, false);
        picture(screen, "timers");
        screen.<ViewPager2>find(R.id.pager).setCurrentItem(0, false);
        screen.<androidx.drawerlayout.widget.DrawerLayout>find(R.id.drawer).openDrawer(androidx.core.view.GravityCompat.START, false);
        picture(screen, "drawer");
        screen.<androidx.drawerlayout.widget.DrawerLayout>find(R.id.drawer).closeDrawer(androidx.core.view.GravityCompat.START, false);

        screen.find(R.id.start).performClick();
        assertTrue(Nudges.running(app));
        assertEquals("the minutes can still be set", View.VISIBLE, screen.find(R.id.setup).getVisibility());
        assertEquals("until you move", text(screen, R.id.until));
        assertEquals(View.GONE, screen.find(R.id.badge).getVisibility());
        assertEquals(View.GONE, screen.find(R.id.ghost).getVisibility());
        assertEquals("10:00", text(screen, R.id.big));
        at(Nudges.clock.millis() + 150_000);
        screen.draw();
        assertEquals("7:30", text(screen, R.id.big));
        assertEquals(750, screen.<ProgressBar>find(R.id.arc).getProgress());
        picture(screen, "running");

        screen.find(R.id.moved).performClick();
        assertEquals("10:00", text(screen, R.id.big));
        assertEquals("Today: nudged 0 times, moved once.", text(screen, R.id.today));

        screen.find(R.id.stop).performClick();
        assertFalse(Nudges.running(app));
        assertEquals(View.GONE, screen.find(R.id.dial).getVisibility());
    }

    @Test
    public void theScreenFollowsANotification() {
        MainActivity screen = screen();
        Nudges.start(app);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        assertEquals(View.VISIBLE, screen.find(R.id.dial).getVisibility());
    }

    @Test
    public void theScreenChangesTheSettings() {
        MainActivity screen = screen();
        Slider minutes = screen.find(R.id.minutes);
        minutes.setValue(7); // not by a finger
        assertEquals(10, Store.minutes(app));

        assertEquals("2 steps", text(screen, R.id.ring_value));
        screen.find(R.id.ring).performClick();
        assertEquals("the steps are in the settings", MainActivity.SETTINGS, screen.<ViewPager2>find(R.id.pager).getCurrentItem());

        screen.find(R.id.hours).performClick();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertEquals("the one that is set is checked", 3, dialog.getListView().getCheckedItemPosition());
        shadowOf(dialog.getListView()).performItemClick(5);
        assertEquals(0, Store.hours(app));
        assertEquals("When I say so", text(screen, R.id.hours_value));
    }

    private View tile(MainActivity screen, int index) {
        shadowOf(Looper.getMainLooper()).idle();
        RecyclerView tiles = screen.find(R.id.presets);
        return tiles.findViewHolderForAdapterPosition(index).itemView;
    }

    @Test
    public void aDraggedTimerStaysWhereItIsDropped() throws Exception {
        MainActivity screen = screen();
        screen.moveTimer(4, 0);
        assertEquals("Break", Store.presets(app).getJSONObject(0).getString("label"));
        assertEquals("Nap", Store.presets(app).getJSONObject(1).getString("label"));
        assertEquals("Walk", Store.presets(app).getJSONObject(5).getString("label"));
        assertEquals(6, Store.presets(app).length());
        assertEquals("Break", text(tile(screen, 0), R.id.label));
        assertEquals("Focus", text(tile(screen, 4), R.id.label));

        screen.dropped(2, 2); // held and let go
        assertEquals("Eat", text(ShadowDialog.getLatestDialog().findViewById(R.id.icons).getRootView(), R.id.label));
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
        screen.dropped(3, 3); // held and let go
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

        screen.dropped(0, 0);
        ShadowDialog.getLatestDialog().findViewById(R.id.delete).performClick();
        assertEquals("Eat", Store.presets(app).getJSONObject(0).getString("label"));
        assertEquals(5, Store.presets(app).length());
        shadowOf(Looper.getMainLooper()).idle();
        screen.find(com.google.android.material.R.id.snackbar_action).performClick();
        assertEquals("undone", "Nap", Store.presets(app).getJSONObject(0).getString("label"));
        assertEquals("Nap", text(tile(screen, 0), R.id.label));
    }

    @Test
    public void theSheetMakesATimer() throws Exception {
        MainActivity screen = screen();
        screen.find(R.id.add).performClick();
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
        NavigationView drawer = screen.find(R.id.drawer_menu);
        drawer.getMenu().performIdentifierAction(R.id.test, 0);
        assertNotNull(shown(Nudges.NUDGE));
        assertTrue(Nudges.waiting(app));
        screen.draw();
        assertEquals("to answer it", View.VISIBLE, screen.find(R.id.moved).getVisibility());
    }

    @Test
    public void theDrawerAndSwipingChangeThePage() {
        MainActivity screen = screen();
        ViewPager2 pager = screen.find(R.id.pager);
        NavigationView drawer = screen.find(R.id.drawer_menu);
        assertEquals(4, pager.getAdapter().getItemCount());
        assertTrue(drawer.getMenu().findItem(R.id.page_nudges).isChecked());
        drawer.getMenu().performIdentifierAction(R.id.page_settings, 0);
        assertEquals(MainActivity.SETTINGS, pager.getCurrentItem());
        drawer.getMenu().performIdentifierAction(R.id.page_score, 0);
        assertEquals(MainActivity.SCORE, pager.getCurrentItem());
        pager.setCurrentItem(1, false); // as a swipe does
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(drawer.getMenu().findItem(R.id.page_timers).isChecked());
        TabLayout tabs = screen.find(R.id.tabs);
        assertEquals("Timers", tabs.getTabAt(tabs.getSelectedTabPosition()).getText().toString());
    }

    private View setting(MainActivity screen, String label) {
        return screen.find(R.id.settings).findViewWithTag(label);
    }

    private void pick(int item) {
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        shadowOf(dialog.getListView()).performItemClick(item);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void theSettingsPageChangesHowItRings() throws Exception {
        MainActivity screen = screen();
        assertEquals("1 minute", text(setting(screen, "After the last step, go on for"), R.id.value));
        setting(screen, "After the last step, go on for").performClick();
        pick(4);
        assertEquals(0, Store.ringFor(app));
        assertEquals("Until I move", text(setting(screen, "After the last step, go on for"), R.id.value));
        assertEquals(RingService.LONGEST, RingService.lasts(app));

        assertEquals("No Paz tone", text(setting(screen, "Sound"), R.id.value));
        setting(screen, "Sound").performClick();
        pick(3);
        assertEquals("none", Store.sound(app));
        setting(screen, "Sound").performClick();
        pick(2);
        assertEquals(RingtoneManager.ACTION_RINGTONE_PICKER, shadowOf(app).getNextStartedActivity().getAction());

        ((CompoundButton) setting(screen, "Start quiet and get louder")).setChecked(false);
        assertFalse(Store.rising(app));
        assertEquals("Loudness: 100% of the alarm volume",
                text((View) screen.find(R.id.loudness).getParent(), R.id.label));
        screen.<ViewPager2>find(R.id.pager).setCurrentItem(MainActivity.SETTINGS, false);
        picture(screen, "settings");

        screen.find(R.id.reset).performClick();
        assertEquals("tone", Store.sound(app));
        assertEquals(60, Store.ringFor(app));
        assertEquals("the timers stay", 6, Store.presets(app).length());
        shadowOf(Looper.getMainLooper()).idle();
        screen.findViewById(com.google.android.material.R.id.snackbar_action).performClick();
        assertEquals("undone", "none", Store.sound(app));
    }

    @Test
    public void atFirstItVibratesErraticallyAndTheSoundComesAfterFiveMinutes() throws Exception {
        assertEquals("[{\"after\":45,\"vibrate\":\"erratic\",\"sound\":false},"
                + "{\"after\":300,\"vibrate\":\"erratic\",\"sound\":true}]", Store.steps(app).toString());
        assertEquals(45, Store.ring(app));
        Store.save(app, Store.config(app).put("ring", 30)); // set before there were steps
        assertEquals(30, Store.ring(app));
        Store.save(app, Store.config(app).put("ring", 0));
        assertEquals("never is still never", 0, Store.steps(app).length());
        assertNotNull(RingService.vibration("erratic"));
        assertNull(RingService.vibration("off"));
    }

    @Test
    public void theStepsComeOneAfterTheOther() throws Exception {
        long nudge = nudged();
        ShadowAudioManager audio = shadowOf(app.getSystemService(AudioManager.class));
        ShadowVibrator vibrator = shadowOf(app.getSystemService(Vibrator.class));
        ringNow(nudge);
        ServiceController<RingService> ring = Robolectric.buildService(RingService.class).create().startCommand(0, 1);
        assertTrue(vibrator.isVibrating());
        assertNull("no sound yet", audio.getLastAudioFocusRequest());

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(254));
        assertNull(audio.getLastAudioFocusRequest());
        at(nudge + 300_000);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        assertNotNull("five minutes after the nudge", audio.getLastAudioFocusRequest());
        assertFalse(shadowOf(ring.get()).isStoppedBySelf());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(RingService.lasts(app)));
        assertTrue(shadowOf(ring.get()).isStoppedBySelf());
        ring.destroy();
    }

    @Test
    public void newMinutesCountAtOnceWhileNudgesRun() throws Exception {
        long start = nudged() - 10 * MINUTE;
        at(start + 12 * MINUTE);
        set(5, 0);
        Nudges.retime(app);
        assertEquals(start + 17 * MINUTE, Nudges.next(app));
        assertEquals(5 * MINUTE, Nudges.interval(app));
        assertFalse(Nudges.held(app));
    }

    @Test
    public void theScreenSaysWhenQuietHoursHoldANudgeBack() throws Exception {
        ZoneId zone = ZoneId.of("UTC");
        long early = ZonedDateTime.of(2026, 12, 26, 6, 25, 28, 0, zone).toInstant().toEpochMilli();
        Nudges.clock = Clock.fixed(Instant.ofEpochMilli(early), zone);
        Store.save(app, Store.config(app).put("quiet", true).put("minutes", 5));
        MainActivity screen = screen();
        screen.find(R.id.start).performClick();
        assertEquals("34:32", text(screen, R.id.big));
        assertTrue(Nudges.held(app));
        assertTrue(text(screen, R.id.until), text(screen, R.id.until).startsWith("next nudge at 7:00"));
        assertEquals("Quiet hours", text(screen, R.id.badge));
        assertEquals(View.VISIBLE, screen.find(R.id.badge).getVisibility());
        assertEquals("a dashed ring instead", View.VISIBLE, screen.find(R.id.ghost).getVisibility());
        assertEquals(View.INVISIBLE, screen.find(R.id.arc).getVisibility());
        picture(screen, "held");
    }

    @Test
    public void theSoundCanLeaveMusicAlone() throws Exception {
        ShadowAudioManager audio = shadowOf(app.getSystemService(AudioManager.class));
        Store.save(app, Store.config(app).put("steps", new JSONArray().put(Store.step(45, "off", true))).put("music", "lower"));
        ServiceController<RingService> ring = Robolectric.buildService(RingService.class).create().startCommand(0, 1);
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, audio.getLastAudioFocusRequest().durationHint);
        ring.destroy();

        Store.save(app, Store.config(app).put("music", "mix"));
        MainActivity screen = screen();
        assertEquals("Play along with it", text(setting(screen, "While music plays"), R.id.value));
        ShadowAudioManager.AudioFocusRequest before = audio.getLastAudioFocusRequest();
        ring = Robolectric.buildService(RingService.class).create().startCommand(0, 1);
        assertSame("it asks for nothing", before, audio.getLastAudioFocusRequest());
        ring.destroy();
    }

    @Test
    public void aRoutineStartsWithItsOwnTimings() throws Exception {
        at(1_000_000);
        assertEquals("Morning wakeup", Routines.all(app).getJSONObject(0).getString("name"));
        Routines.start(app, 1);
        assertEquals("Gym", Routines.running(app));
        assertEquals(3, Store.minutes(app));
        assertEquals(2, Store.hours(app));
        assertEquals(1_000_000 + 3 * MINUTE, Nudges.next(app));
        assertEquals("its own steps", "[{\"after\":60,\"vibrate\":\"strong\",\"sound\":false}]", Store.steps(app).toString());
        Nudges.stop(app);
        assertNull(Routines.running(app));
    }

    @Test
    public void aRoutineStartsByItselfOnItsDays() throws Exception {
        ZoneId zone = ZoneId.of("UTC");
        // Saturday 26 December 2026
        long saturday = ZonedDateTime.of(2026, 12, 26, 6, 0, 0, 0, zone).toInstant().toEpochMilli();
        Nudges.clock = Clock.fixed(Instant.ofEpochMilli(saturday), zone);
        JSONObject gym = Routines.routine("Gym", 3, 1).put("at", 18 * 60)
                .put("days", new JSONArray("[true,false,true,false,true,false,false]"));
        JSONObject morning = Routines.routine("Morning", 5, 1).put("at", 7 * 60);
        assertEquals("By hand", RoutineDialog.when(app, Routines.routine("Leisure", 20, 4)));
        assertTrue(RoutineDialog.when(app, gym), RoutineDialog.when(app, gym).startsWith("Mon Wed Fri, 6:00"));
        assertTrue(RoutineDialog.when(app, morning).startsWith("Every day, 7:00"));
        long monday = ZonedDateTime.of(2026, 12, 28, 18, 0, 0, 0, zone).toInstant().toEpochMilli();
        assertEquals(monday, Routines.next(gym, saturday));
        assertEquals(saturday + 60 * MINUTE, Routines.next(morning, saturday));
        assertEquals(0, Routines.next(Routines.routine("Leisure", 20, 4), saturday));

        Routines.save(app, new JSONArray().put(gym).put(morning));
        assertEquals("the alarm is set for the one that comes first", saturday + 60 * MINUTE, alarm());
        at(saturday + 60 * MINUTE);
        Nudges.clock = Clock.fixed(Instant.ofEpochMilli(saturday + 60 * MINUTE), zone);
        send(NudgeReceiver.ROUTINE);
        assertEquals("Morning", Routines.running(app));
        assertEquals(5, Store.minutes(app));
        assertEquals("and the next start is set", saturday + 60 * MINUTE + 24 * 60 * MINUTE,
                Store.prefs(app).getLong("routineAt", 0));

        Nudges.stop(app);
        Nudges.clock = Clock.fixed(Instant.ofEpochMilli(saturday + 20 * 60 * MINUTE), zone);
        send(NudgeReceiver.ROUTINE); // the phone was off at the time
        assertFalse("too late to start", Nudges.running(app));
    }

    @Test
    public void theScreenStartsAndChangesRoutines() throws Exception {
        MainActivity screen = screen();
        ViewGroup chips = screen.find(R.id.routines);
        assertEquals(3, chips.getChildCount());
        chips.getChildAt(2).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Leisure", Routines.running(app));
        assertEquals("Leisure", text(screen, R.id.title));
        assertEquals("Nudge me every 20 min", text(screen, R.id.every));
        assertTrue(((CompoundButton) chips.getChildAt(2)).isChecked());
        picture(screen, "routine");
        screen.find(R.id.stop).performClick();
        assertEquals("Keep moving", text(screen, R.id.title));

        ViewGroup list = screen.find(R.id.routine_list);
        assertEquals("Gym", text(list.getChildAt(1), R.id.label));
        assertEquals("By hand", text(list.getChildAt(1), R.id.value));
        list.getChildAt(1).performClick();
        AlertDialog editor = (AlertDialog) ShadowDialog.getLatestDialog();
        editor.<TextView>findViewById(R.id.routine_name).setText("Gym, legs");
        editor.findViewById(R.id.routine_every).performClick();
        pick(1); // 2 min
        assertEquals(View.GONE, editor.findViewById(R.id.routine_at).getVisibility());
        ((CompoundButton) editor.findViewById(R.id.routine_auto)).setChecked(true);
        assertEquals(View.VISIBLE, editor.findViewById(R.id.routine_at).getVisibility());
        ((CompoundButton) ((ViewGroup) editor.findViewById(R.id.routine_days)).getChildAt(6)).setChecked(false);
        editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        JSONObject gym = Routines.all(app).getJSONObject(1);
        assertEquals("Gym, legs 2 420", gym.getString("name") + " " + gym.getInt("minutes") + " " + gym.getInt("at"));
        assertFalse(gym.getJSONArray("days").getBoolean(6));
        assertEquals("Gym, legs", text(list.getChildAt(1), R.id.label));
        assertTrue(Store.prefs(app).getLong("routineAt", 0) > 0);

        screen.find(R.id.routine_add).performClick();
        ((AlertDialog) ShadowDialog.getLatestDialog()).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(4, Routines.all(app).length());
        assertEquals("Routine", Routines.all(app).getJSONObject(3).getString("name"));
        assertEquals(4, chips.getChildCount());

        list.getChildAt(0).performClick();
        ((AlertDialog) ShadowDialog.getLatestDialog()).getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(3, Routines.all(app).length());
        screen.findViewById(com.google.android.material.R.id.snackbar_action).performClick();
        assertEquals("undone", "Morning wakeup", Routines.all(app).getJSONObject(0).getString("name"));
    }

    @Test
    public void aTrialPlaysAFewSecondsOfEachStep() throws Exception {
        at(1_000_000);
        Nudges.tryRing(app);
        ServiceController<RingService> ring = Robolectric.buildService(RingService.class).create().startCommand(0, 1);
        ShadowAudioManager audio = shadowOf(app.getSystemService(AudioManager.class));
        assertTrue(RingService.on);
        assertNull(audio.getLastAudioFocusRequest());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6));
        assertNotNull("the second step", audio.getLastAudioFocusRequest());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6));
        assertTrue(shadowOf(ring.get()).isStoppedBySelf());
        ring.destroy();
        assertFalse(RingService.on);
    }

    @Test
    public void theBuilderChangesAddsAndRemovesSteps() throws Exception {
        MainActivity screen = screen();
        ViewGroup steps = screen.find(R.id.steps);
        assertEquals(2, steps.getChildCount());
        assertEquals("After 45 seconds", text(steps.getChildAt(0), R.id.label));
        assertEquals("Erratic vibration", text(steps.getChildAt(0), R.id.value));
        assertEquals("Erratic vibration, sound", text(steps.getChildAt(1), R.id.value));

        steps.getChildAt(0).performClick();
        AlertDialog editor = (AlertDialog) ShadowDialog.getLatestDialog();
        editor.findViewById(R.id.step_wait).performClick();
        pick(1); // 30 seconds
        editor.findViewById(R.id.step_vibrate).performClick();
        pick(2); // gentle
        editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("{\"after\":30,\"vibrate\":\"gentle\",\"sound\":false}", Store.steps(app).getJSONObject(0).toString());
        assertEquals("After 30 seconds", text(steps.getChildAt(0), R.id.label));

        screen.find(R.id.step_add).performClick();
        editor = (AlertDialog) ShadowDialog.getLatestDialog();
        assertEquals("twice the last wait", "10 minutes", text(editor.findViewById(R.id.step_wait), R.id.value));
        editor.findViewById(R.id.step_wait).performClick();
        pick(3); // 1 minute: it goes between the others
        ((CompoundButton) editor.findViewById(R.id.step_sound)).setChecked(true);
        editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(3, steps.getChildCount());
        assertEquals("After 1 minute", text(steps.getChildAt(1), R.id.label));
        assertEquals("Strong vibration, sound", text(steps.getChildAt(1), R.id.value));
        assertEquals("3 steps", text(screen, R.id.ring_value));
        screen.<ViewPager2>find(R.id.pager).setCurrentItem(MainActivity.SETTINGS, false);
        picture(screen, "steps");

        steps.getChildAt(2).performClick();
        ((AlertDialog) ShadowDialog.getLatestDialog()).getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, Store.steps(app).length());
        screen.findViewById(com.google.android.material.R.id.snackbar_action).performClick();
        assertEquals("undone", 3, Store.steps(app).length());
    }

    @Test
    public void theNudgesSayYourOwnWords() throws Exception {
        MainActivity screen = screen();
        assertEquals("10 messages", text(setting(screen, "What nudges say"), R.id.value));
        setting(screen, "What nudges say").performClick();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        dialog.<TextView>findViewById(R.id.words).setText("Walk the dog.\n\n  Dance.  ");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("[\"Walk the dog.\",\"Dance.\"]", Store.moves(app).toString());
        assertEquals("2 messages", text(setting(screen, "What nudges say"), R.id.value));
        Nudges.test(app);
        assertEquals("Walk the dog.", shown(Nudges.NUDGE).extras.getString(Notification.EXTRA_TEXT));
    }

    @Test
    public void noNudgesComeInQuietHours() throws Exception {
        ZoneId zone = ZoneId.of("UTC");
        long evening = ZonedDateTime.of(2026, 12, 25, 21, 55, 0, 0, zone).toInstant().toEpochMilli();
        Nudges.clock = Clock.fixed(Instant.ofEpochMilli(evening), zone);
        assertEquals("off at first", evening + 600_000, Nudges.afterQuiet(app, evening + 600_000));
        Store.save(app, Store.config(app).put("quiet", true).put("hours", 0));
        long morning = ZonedDateTime.of(2026, 12, 26, 7, 0, 0, 0, zone).toInstant().toEpochMilli();
        assertEquals(evening + 60_000, Nudges.afterQuiet(app, evening + 60_000));
        assertEquals(morning, Nudges.afterQuiet(app, evening + 600_000));
        assertEquals("after midnight too", morning, Nudges.afterQuiet(app, morning - 60_000));
        assertEquals(morning, Nudges.afterQuiet(app, morning));

        Nudges.start(app);
        assertEquals("the first nudge waits for the morning", morning, Nudges.next(app));
        Store.save(app, Store.config(app).put("quietFrom", 13 * 60).put("quietTo", 14 * 60));
        assertEquals("by day", evening, Nudges.afterQuiet(app, evening));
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

    @Test
    public void updateNowAnswers() throws Exception {
        MainActivity screen = screen();
        View row = setting(screen, "Update now");
        assertEquals("Version " + BuildConfig.VERSION_NAME, text(row, R.id.value));
        row.performClick();
        screen.draw();
        assertEquals("Looking for a newer version…", text(row, R.id.value));
        for (int tries = 0; tries < 100 && text(row, R.id.value).startsWith("Looking"); tries++) {
            Thread.sleep(20);
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            screen.draw();
        }
        // A build made by hand has no releases to read, and says so instead of looking forever.
        assertEquals("Version " + BuildConfig.VERSION_NAME, text(row, R.id.value));
    }

    private String score(MainActivity screen, String label) {
        screen.draw();
        return text(screen.<View>find(R.id.score).findViewWithTag(label), R.id.value);
    }

    @Test
    public void scoresHowFarANudgeWent() throws Exception {
        set(5, 0);
        MainActivity screen = screen();
        Nudges.start(app);
        send(NudgeReceiver.MOVED); // before any nudge
        assertEquals("1", score(screen, "Moved before the nudge"));

        long nudge = nudged();
        at(nudge + 10_000);
        send(NudgeReceiver.MOVED); // at the nudge
        assertEquals("1", score(screen, "Moved at the nudge"));

        nudge = nudged();
        at(nudge + 60_000); // the first step began at 45 seconds
        send(NudgeReceiver.MOVED);
        assertEquals("1", score(screen, "Moved at step 1, after 45 seconds"));
        assertEquals("0", score(screen, "Moved at step 2, after 5 minutes"));

        nudge = nudged();
        at(nudge + 301_000);
        send(NudgeReceiver.MOVED);
        assertEquals("1", score(screen, "Moved at step 2, after 5 minutes"));
        assertEquals("2", text(screen, R.id.good));
        assertEquals("2", text(screen, R.id.bad));
        assertEquals("no potato yet", View.GONE, screen.<View>find(R.id.potato).getVisibility());
    }

    @Test
    public void aNudgeWithoutAMoveIsAPotato() throws Exception {
        set(5, 0);
        MainActivity screen = screen();
        nudged();
        at(Nudges.next(app));
        send(NudgeReceiver.NUDGE); // the next one comes, and the first got no move
        assertEquals("1", score(screen, "Never moved"));
        assertEquals("1", text(screen, R.id.bad));
        assertEquals(View.VISIBLE, screen.<View>find(R.id.potato).getVisibility());
        assertEquals("\uD83E\uDD54 Potato", text(screen, R.id.potato));

        send(NudgeReceiver.STOP); // stopped instead of moving
        assertEquals("2", score(screen, "Never moved"));
        assertEquals("\uD83E\uDD54 Potato × 2", text(screen, R.id.potato));

        Nudges.start(app);
        send(NudgeReceiver.STOP); // nothing was waiting
        assertEquals("2", score(screen, "Never moved"));

        screen.<ViewPager2>find(R.id.pager).setCurrentItem(MainActivity.SCORE, false);
        send(NudgeReceiver.MOVED);
        picture(screen, "score");
        at(Nudges.clock.millis() + 86_400_000L);
        assertEquals("a new day starts at nothing", "0", score(screen, "Never moved"));
        String yesterday = java.time.LocalDate.now(Nudges.clock).minusDays(1).getDayOfWeek()
                .getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault());
        assertEquals("0 good · 2 bad · \uD83E\uDD54 × 2", score(screen, yesterday));
        picture(screen, "score-days");
    }

    private String[] buttons(int id) {
        Notification.Action[] actions = shown(id).actions;
        String[] titles = new String[actions.length];
        for (int i = 0; i < actions.length; i++) {
            titles[i] = String.valueOf(actions[i].title);
        }
        return titles;
    }

    @Test
    public void aRoutineHasItsOwnWordsForTheButton() throws Exception {
        MainActivity screen = screen();
        Nudges.start(app);
        screen.draw();
        assertEquals("I moved", String.valueOf(screen.find(R.id.moved).getContentDescription()));
        Routines.start(app, 0); // Morning wakeup
        screen.draw();
        assertEquals("I\u2019m awake", String.valueOf(screen.find(R.id.moved).getContentDescription()));
        at(Nudges.next(app));
        send(NudgeReceiver.NUDGE);
        assertEquals("[I\u2019m awake, Snooze, Stop]", java.util.Arrays.toString(buttons(Nudges.NUDGE)));
        assertEquals("I\u2019m awake", buttons(Nudges.RUNNING)[0]);

        Store.save(app, Store.config(app).put("ack", "Done").put("buttons", new JSONObject().put("stop", false)));
        Nudges.start(app); // by hand: no routine
        at(Nudges.next(app));
        send(NudgeReceiver.NUDGE);
        assertEquals("[Done, Snooze]", java.util.Arrays.toString(buttons(Nudges.NUDGE)));
    }

    @Test
    public void aSnoozeKeepsANudgeQuietForAWhile() throws Exception {
        set(5, 0);
        MainActivity screen = screen();
        long nudge = nudged();
        ringNow(nudge);
        assertNotNull(shadowOf(app).getNextStartedService());

        send(NudgeReceiver.SNOOZE);
        assertEquals(RingService.class.getName(), shadowOf(app).getNextStoppedService().getComponent().getClassName());
        assertTrue("it still waits for its answer", Nudges.waiting(app));
        assertTrue(Nudges.snoozed(app));
        assertEquals("a minute, until set otherwise", nudge + 45_000 + 60_000, alarm());
        assertEquals("1", score(screen, "Snoozed"));
        assertEquals("Snooze again", String.valueOf(screen.find(R.id.snooze).getContentDescription()));

        at(nudge + 105_000);
        send(NudgeReceiver.RING);
        assertNotNull("it goes on", shadowOf(app).getNextStartedService());
        assertFalse(Nudges.snoozed(app));

        send(NudgeReceiver.MOVED);
        assertEquals("snoozing doesn't make it good", "1", score(screen, "Moved at step 1, after 45 seconds"));
        assertEquals("0", text(screen, R.id.good));
        assertEquals("1", text(screen, R.id.bad));
        assertEquals(View.GONE, screen.find(R.id.snooze).getVisibility());
    }

    @Test
    public void aSnoozedNudgeWithoutStepsComesAgain() throws Exception {
        set(5, 0);
        Store.save(app, Store.config(app).put("steps", new JSONArray()).put("snooze", 30));
        long nudge = nudged();
        assertTrue(Nudges.waiting(app));
        send(NudgeReceiver.SNOOZE);
        assertNull(shown(Nudges.NUDGE));
        assertEquals(nudge + 30_000, alarm());
        at(nudge + 30_000);
        send(NudgeReceiver.RING);
        assertNotNull(shown(Nudges.NUDGE));
        assertNull(shadowOf(app).getNextStartedService());
    }

    private void touch(View view, int action, float x, long time) {
        android.view.MotionEvent event = android.view.MotionEvent.obtain(0, time, action, x, view.getHeight() / 2f, 0);
        view.dispatchTouchEvent(event);
        event.recycle();
    }

    @Test
    public void gesturesAnswerInPlaceOfATap() throws Exception {
        set(5, 0);
        Store.save(app, Store.config(app).put("gestures",
                new JSONObject().put("ack", "slide").put("snooze", "taps").put("stop", "hold")));
        MainActivity screen = screen();
        nudged();
        screen.draw();
        shadowOf(Looper.getMainLooper()).idle();
        AnswerButton moved = screen.find(R.id.moved);
        AnswerButton snooze = screen.find(R.id.snooze);
        AnswerButton stop = screen.find(R.id.stop);
        assertEquals("I moved Slide to the right.", String.valueOf(moved.getContentDescription()));
        picture(screen, "answers");

        touch(moved, android.view.MotionEvent.ACTION_DOWN, 20, 0);
        touch(moved, android.view.MotionEvent.ACTION_UP, 20, 50);
        assertEquals("a tap isn't a slide", 0, Nudges.today(app, "moved"));
        touch(moved, android.view.MotionEvent.ACTION_DOWN, 20, 100);
        touch(moved, android.view.MotionEvent.ACTION_MOVE, moved.getWidth() / 2f, 150);
        assertEquals("half way", 0.5, moved.progress(), 0.2);
        touch(moved, android.view.MotionEvent.ACTION_UP, moved.getWidth() / 2f, 200);
        assertEquals("let go half way", 0, Nudges.today(app, "moved"));

        touch(snooze, android.view.MotionEvent.ACTION_DOWN, 20, 300);
        touch(snooze, android.view.MotionEvent.ACTION_UP, 20, 350);
        touch(snooze, android.view.MotionEvent.ACTION_DOWN, 20, 400);
        touch(snooze, android.view.MotionEvent.ACTION_UP, 20, 450);
        assertFalse("two taps of three", Nudges.snoozed(app));
        touch(snooze, android.view.MotionEvent.ACTION_DOWN, 20, 500);
        touch(snooze, android.view.MotionEvent.ACTION_UP, 20, 550);
        assertTrue(Nudges.snoozed(app));

        touch(moved, android.view.MotionEvent.ACTION_DOWN, 20, 600);
        touch(moved, android.view.MotionEvent.ACTION_MOVE, moved.getWidth() - 10, 700);
        touch(moved, android.view.MotionEvent.ACTION_UP, moved.getWidth() - 10, 750);
        assertEquals(1, Nudges.today(app, "moved"));
        assertFalse(Nudges.waiting(app));

        touch(stop, android.view.MotionEvent.ACTION_DOWN, 20, 800);
        touch(stop, android.view.MotionEvent.ACTION_UP, 20, 1_000);
        assertTrue("let go too soon", Nudges.running(app));
        touch(stop, android.view.MotionEvent.ACTION_DOWN, 20, 2_000);
        touch(stop, android.view.MotionEvent.ACTION_UP, 20, 3_100);
        assertFalse(Nudges.running(app));
    }

    @Test
    public void theVolumeButtonsAnswerANudge() throws Exception {
        set(5, 0);
        MainActivity screen = screen();
        android.view.KeyEvent down = new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_VOLUME_DOWN);
        android.view.KeyEvent up = new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_VOLUME_UP);
        Nudges.start(app);
        assertFalse("nothing waits: the volume is the volume", screen.onKeyDown(android.view.KeyEvent.KEYCODE_VOLUME_UP, up));
        nudged();
        assertTrue(screen.onKeyDown(android.view.KeyEvent.KEYCODE_VOLUME_DOWN, down));
        assertTrue(Nudges.snoozed(app));
        assertTrue(screen.onKeyDown(android.view.KeyEvent.KEYCODE_VOLUME_UP, up));
        assertFalse(Nudges.waiting(app));
        assertEquals(1, Nudges.today(app, "moved"));

        Store.save(app, Store.config(app).put("keys", new JSONObject().put("up", "none").put("down", "stop")));
        nudged();
        assertFalse(screen.onKeyDown(android.view.KeyEvent.KEYCODE_VOLUME_UP, up));
        assertTrue(screen.onKeyDown(android.view.KeyEvent.KEYCODE_VOLUME_DOWN, down));
        assertFalse(Nudges.running(app));
    }

    @Test
    public void theSettingsChangeHowANudgeIsAnswered() throws Exception {
        MainActivity screen = screen();
        assertEquals("I moved", text(setting(screen, "The button says"), R.id.value));
        assertEquals("Tap", text(setting(screen, "To acknowledge"), R.id.value));
        setting(screen, "To acknowledge").performClick();
        pick(1);
        assertEquals("Slide to the right", text(setting(screen, "To acknowledge"), R.id.value));
        assertEquals("slide", Answers.gesture(app, "ack"));
        assertEquals("tap", Answers.gesture(app, "stop"));
        assertEquals("Snooze", text(setting(screen, "Volume down"), R.id.value));
        setting(screen, "Volume down").performClick();
        pick(3);
        assertEquals("Nothing", text(setting(screen, "Volume down"), R.id.value));
        assertEquals("1 minute", text(setting(screen, "Snooze for"), R.id.value));
        setting(screen, "Snooze for").performClick();
        pick(0);
        assertEquals(10, Answers.snooze(app));
        ((CompoundButton) setting(screen, "Stop on the notification")).setChecked(false);
        assertFalse(Answers.onNotification(app, "stop"));
        assertTrue(Answers.onNotification(app, "snooze"));
        screen.<ViewPager2>find(R.id.pager).setCurrentItem(MainActivity.SETTINGS, false);
        shadowOf(Looper.getMainLooper()).idle();
        ((androidx.core.widget.NestedScrollView) screen.find(R.id.settings).getParent().getParent())
                .scrollTo(0, ((View) setting(screen, "The button says").getParent().getParent()).getTop());
        picture(screen, "answer-settings");
    }

    private void timer(String action, int id) {
        new NudgeReceiver().onReceive(app, new Intent(action).setData(android.net.Uri.parse("no-paz://timer/" + id)));
    }

    @Test
    public void runsItsOwnTimersWithTheCountdownInView() throws Exception {
        Store.save(app, Store.config(app).put("timers", "own"));
        MainActivity screen = screen();
        long now = Nudges.clock.millis();
        assertEquals(View.GONE, screen.find(R.id.running_card).getVisibility());
        tile(screen, 0).performClick(); // Nap, 20 minutes
        assertNull("not the clock app", shadowOf(app).getNextStartedActivity());
        assertEquals(now + 1_200_000, alarm());
        Notification running = shown(Timers.RUNNING);
        assertEquals("Nap", String.valueOf(running.extras.getCharSequence(Notification.EXTRA_TITLE)));
        assertTrue("asks Android to keep it at the top", running.extras.getBoolean("android.requestPromotedOngoing"));
        assertTrue((running.flags & Notification.FLAG_ONGOING_EVENT) != 0);
        assertTrue("counts down", running.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
                && running.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN));
        assertEquals(now + 1_200_000, running.when);
        assertEquals(View.VISIBLE, screen.find(R.id.running_card).getVisibility());
        ViewGroup list = screen.find(R.id.running);
        assertEquals("20:00", text(list.getChildAt(0), R.id.value));
        at(now + 60_000);
        screen.draw();
        assertEquals("19:00", text(list.getChildAt(0), R.id.value));

        tile(screen, 1).performClick(); // a second one beside it
        assertNotNull(shown(Timers.RUNNING + 1));
        assertEquals(2, list.getChildCount());
        list.getChildAt(1).performClick();
        assertNull("a tap stops it", shown(Timers.RUNNING + 1));
        assertEquals(1, Timers.all(app).length());

        at(now + 1_200_000);
        timer(NudgeReceiver.TIMER_DONE, 0);
        assertNull(shown(Timers.RUNNING));
        assertEquals("Nap is done", String.valueOf(shown(Timers.DONE).extras.getCharSequence(Notification.EXTRA_TITLE)));
        Intent ring = shadowOf(app).getNextStartedService();
        assertEquals(RingService.class.getName(), ring.getComponent().getClassName());
        assertEquals(0, ring.getIntExtra("timer", -1));
        screen.draw();
        assertEquals("Done", text(list.getChildAt(0), R.id.value));
        screen.<ViewPager2>find(R.id.pager).setCurrentItem(1, false);
        picture(screen, "timer-done");

        timer(NudgeReceiver.TIMER_STOP, 0);
        assertNull(shown(Timers.DONE));
        assertEquals(0, Timers.all(app).length());
    }

    @Test
    public void timersComeBackAfterARestart() throws Exception {
        long now = Nudges.clock.millis();
        Timers.begin(app, "Eat", 600);
        Timers.begin(app, "Walk", 60);
        notifications.cancelAll();
        at(now + 120_000); // the phone was off for two minutes
        new NudgeReceiver().onReceive(app, new Intent(Intent.ACTION_BOOT_COMPLETED));
        assertNotNull("Eat still runs", shown(Timers.RUNNING));
        assertEquals("Walk is done", String.valueOf(shown(Timers.DONE + 1).extras.getCharSequence(Notification.EXTRA_TITLE)));
    }

    @Test
    public void withoutTheCountdownAtTheTopTheClockAppKeepsTheTimers() {
        assertFalse(Timers.chip(app));
        assertFalse(Timers.own(app));
        MainActivity screen = screen();
        assertEquals("No Paz, if the countdown shows at the top", text(setting(screen, "Timers run in"), R.id.value));
        setting(screen, "Timers run in").performClick();
        pick(1);
        assertTrue(Timers.own(app));
    }

    @Test
    public void aRunningTimerCanHaveFiveMinutesMore() throws Exception {
        long now = Nudges.clock.millis();
        int id = Timers.begin(app, "Eat", 600);
        assertEquals("[+5 min, Stop]", java.util.Arrays.toString(buttons(Timers.RUNNING + id)));
        timer(NudgeReceiver.TIMER_MORE, id);
        assertEquals(now + 900_000, alarm());
        assertEquals(now + 900_000, shown(Timers.RUNNING + id).when);
        at(now + 600_000);
        timer(NudgeReceiver.TIMER_DONE, id);
        assertNull("an old alarm doesn't end it early", shown(Timers.DONE + id));
        at(now + 900_000);
        timer(NudgeReceiver.TIMER_DONE, id);
        assertNotNull(shown(Timers.DONE + id));
        timer(NudgeReceiver.TIMER_MORE, id);
        assertTrue("done is done", Timers.all(app).optJSONObject(0).optBoolean("done"));
    }

    @Test
    public void theTileStartsAndStopsTheFirstTimer() throws Exception {
        long now = Nudges.clock.millis();
        Timers.toggleFirst(app);
        assertEquals("Nap", Timers.all(app).optJSONObject(0).optString("label"));
        assertEquals(now + 1_200_000, alarm());
        assertNotNull(Timers.running(app, "Nap"));
        Timers.toggleFirst(app);
        assertEquals(0, Timers.all(app).length());
        assertNull(shown(Timers.RUNNING));
        Robolectric.buildService(TimerTile.class).create().get().onStartListening(); // without a tile, nothing breaks
    }
}
