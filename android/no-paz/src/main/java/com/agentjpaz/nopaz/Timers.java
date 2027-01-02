package com.agentjpaz.nopaz;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The app's own timers. Each counts down in a notification that asks Android to keep it in view: from Android 16 that
 * is a chip with the countdown at the top of the screen. When one is done it rings like an ignored nudge, until "Stop".
 * Where the chip can't be shown, a tap starts the timer in the phone's clock app as before, unless the settings say otherwise.
 */
final class Timers {
    static final String CHANNEL = "timers";
    static final String CHANNEL_DONE = "timers_done";
    /** Notifications: a running timer has 100 and up, a done one 200 and up. */
    static final int RUNNING = 100;
    static final int DONE = 200;
    static final int MOST = 20;
    static final int MORE = 300; // seconds, for "+5 min"
    /** Where timers run: here if the chip shows, always here, or always in the clock app. */
    static final String[] WHERE = {"auto", "own", "clock"};

    private Timers() {}

    static String where(Context context) {
        String where = Store.config(context).optString("timers", "auto");
        return java.util.Arrays.asList(WHERE).contains(where) ? where : "auto";
    }

    /** True if Android shows this app's countdown at the top of the screen: it is new enough, and nobody turned it off. */
    static boolean chip(Context context) {
        if (Build.VERSION.SDK_INT < 36) {
            return false;
        }
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            return manager.areNotificationsEnabled()
                    && (boolean) NotificationManager.class.getMethod("canPostPromotedNotifications").invoke(manager);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    static boolean own(Context context) {
        String where = where(context);
        return where.equals("own") || (where.equals("auto") && chip(context));
    }

    /** A tap on a timer, on the screen or the widget. */
    static void start(Activity activity, String label, int seconds) {
        if (!own(activity)) {
            ClockApp.start(activity, label, seconds);
            return;
        }
        String text = begin(activity, label, seconds) < 0 ? activity.getString(R.string.timers_full)
                : activity.getString(R.string.started, label, ClockApp.length(seconds));
        Toast.makeText(activity.getApplicationContext(), text, Toast.LENGTH_SHORT).show();
    }

    /** The timers that run or ring: "id", "label", "seconds", "ends", and "done" once it rings. */
    static JSONArray all(Context context) {
        try {
            return new JSONArray(Store.prefs(context).getString("timers", "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    private static void save(Context context, JSONArray timers) {
        Store.prefs(context).edit().putString("timers", timers.toString()).apply();
        TimerTile.refresh(context);
    }

    /** The timer of that name that runs and isn't done yet, or null. */
    static JSONObject running(Context context, String label) {
        JSONArray timers = all(context);
        for (int i = 0; i < timers.length(); i++) {
            JSONObject timer = timers.optJSONObject(i);
            if (label.equals(timer.optString("label")) && !timer.optBoolean("done")) {
                return timer;
            }
        }
        return null;
    }

    /** The Quick Settings tile: starts the first timer of the list here in the app, or stops it if it runs. */
    static synchronized void toggleFirst(Context context) {
        JSONObject first = Store.presets(context).optJSONObject(0);
        if (first == null) {
            return;
        }
        JSONObject running = running(context, first.optString("label"));
        if (running != null) {
            stop(context, running.optInt("id"));
        } else {
            begin(context, first.optString("label"), first.optInt("seconds"));
        }
    }

    /** Gives a running timer more time. */
    static synchronized void more(Context context, int id, int seconds) {
        JSONArray timers = all(context);
        JSONObject timer = find(timers, id);
        if (timer == null || timer.optBoolean("done")) {
            return;
        }
        long ends = Math.max(timer.optLong("ends"), Nudges.clock.millis()) + seconds * 1000L;
        try {
            timer.put("ends", ends);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        save(context, timers);
        arm(context, id, timer.optString("label"), ends);
    }

    private static JSONObject find(JSONArray timers, int id) {
        for (int i = 0; i < timers.length(); i++) {
            if (timers.optJSONObject(i).optInt("id", -1) == id) {
                return timers.optJSONObject(i);
            }
        }
        return null;
    }

    private static JSONArray without(JSONArray timers, int id) {
        JSONArray rest = new JSONArray();
        for (int i = 0; i < timers.length(); i++) {
            if (timers.optJSONObject(i).optInt("id", -1) != id) {
                rest.put(timers.optJSONObject(i));
            }
        }
        return rest;
    }

    /** Starts one. Returns its id, or -1 if too many run. */
    static synchronized int begin(Context context, String label, int seconds) {
        JSONArray timers = all(context);
        int id = 0;
        while (find(timers, id) != null) {
            id++;
        }
        if (id >= MOST) {
            return -1;
        }
        long ends = Nudges.clock.millis() + Math.max(1, Math.min(86_400, seconds)) * 1000L;
        try {
            timers.put(new JSONObject().put("id", id).put("label", label).put("seconds", seconds).put("ends", ends));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        save(context, timers);
        arm(context, id, label, ends);
        return id;
    }

    private static void arm(Context context, int id, String label, long ends) {
        // As an alarm clock, like the nudges, so that sleep doesn't delay it.
        context.getSystemService(AlarmManager.class).setAlarmClock(
                new AlarmManager.AlarmClockInfo(ends, MainActivity.open(context)),
                broadcast(context, NudgeReceiver.TIMER_DONE, id));
        manager(context).notify(RUNNING + id, running(context, id, label, ends));
    }

    /** Stops one that runs or rings. */
    static synchronized void stop(Context context, int id) {
        JSONArray timers = all(context);
        JSONObject timer = find(timers, id);
        if (timer == null) {
            return;
        }
        save(context, without(timers, id));
        context.getSystemService(AlarmManager.class).cancel(broadcast(context, NudgeReceiver.TIMER_DONE, id));
        manager(context).cancel(RUNNING + id);
        manager(context).cancel(DONE + id);
        if (timer.optBoolean("done") && !ringing(all(context))) {
            RingService.stopTimer(context);
        }
    }

    private static boolean ringing(JSONArray timers) {
        for (int i = 0; i < timers.length(); i++) {
            if (timers.optJSONObject(i).optBoolean("done")) {
                return true;
            }
        }
        return false;
    }

    /** The alarm went off: it rings until it is stopped. */
    static synchronized void done(Context context, int id) {
        JSONArray timers = all(context);
        JSONObject timer = find(timers, id);
        if (timer == null || timer.optBoolean("done") || Nudges.clock.millis() < timer.optLong("ends") - 1000) {
            return;
        }
        try {
            timer.put("done", true);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        save(context, timers);
        manager(context).cancel(RUNNING + id);
        manager(context).notify(DONE + id, done(context, id, timer.optString("label")));
        RingService.startTimer(context, id);
    }

    /** After a restart or an update, which drop alarms and notifications. */
    static synchronized void restore(Context context) {
        JSONArray timers = all(context);
        for (int i = 0; i < timers.length(); i++) {
            JSONObject timer = timers.optJSONObject(i);
            if (timer.optBoolean("done")) {
                manager(context).notify(DONE + timer.optInt("id"),
                        done(context, timer.optInt("id"), timer.optString("label")));
            } else if (timer.optLong("ends") <= Nudges.clock.millis()) {
                done(context, timer.optInt("id"));
            } else {
                arm(context, timer.optInt("id"), timer.optString("label"), timer.optLong("ends"));
            }
        }
    }

    /** "12:34", or "1:02:03" from an hour. */
    static String left(long millis) {
        long seconds = (Math.max(0, millis) + 999) / 1000;
        return seconds < 3600 ? String.format(java.util.Locale.US, "%d:%02d", seconds / 60, seconds % 60)
                : String.format(java.util.Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
    }

    private static Notification running(Context context, int id, String label, long ends) {
        Bundle promoted = new Bundle();
        promoted.putBoolean("android.requestPromotedOngoing", true); // Notification.EXTRA_REQUEST_PROMOTED_ONGOING
        // What Android asks of a Live Update: ongoing, with a title, in its own style, not colored in.
        return new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_timer)
                .setColor(context.getColor(R.color.green))
                .setContentTitle(label)
                .setContentText(context.getString(R.string.timer_runs))
                .setWhen(ends)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_STOPWATCH)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(MainActivity.open(context))
                .addExtras(promoted)
                .addAction(new Notification.Action.Builder(null, context.getString(R.string.timer_more),
                        broadcast(context, NudgeReceiver.TIMER_MORE, id)).build())
                .addAction(new Notification.Action.Builder(null, context.getString(R.string.stop),
                        broadcast(context, NudgeReceiver.TIMER_STOP, id)).build())
                .build();
    }

    /** What shows while it rings. RingService makes the noise, so this has none. */
    static Notification done(Context context, int id, String label) {
        manager(context);
        return new Notification.Builder(context, CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_timer)
                .setColor(context.getColor(R.color.green))
                .setContentTitle(context.getString(R.string.timer_done, label))
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setContentIntent(MainActivity.open(context))
                .setDeleteIntent(broadcast(context, NudgeReceiver.TIMER_STOP, id))
                .addAction(new Notification.Action.Builder(null, context.getString(R.string.stop),
                        broadcast(context, NudgeReceiver.TIMER_STOP, id)).build())
                .build();
    }

    private static PendingIntent broadcast(Context context, String action, int id) {
        return PendingIntent.getBroadcast(context, 0,
                new Intent(context, NudgeReceiver.class).setAction(action).setData(Uri.parse("no-paz://timer/" + id))
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** The timer an intent of this class is about. */
    static int id(Intent intent) {
        try {
            return Integer.parseInt(intent.getData().getLastPathSegment());
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static NotificationManager manager(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel running = new NotificationChannel(
                CHANNEL, context.getString(R.string.channel_timers), NotificationManager.IMPORTANCE_DEFAULT);
        running.setSound(null, null);
        running.enableVibration(false);
        manager.createNotificationChannel(running);
        NotificationChannel done = new NotificationChannel(
                CHANNEL_DONE, context.getString(R.string.channel_timers_done), NotificationManager.IMPORTANCE_HIGH);
        done.setSound(null, null);
        done.enableVibration(false);
        manager.createNotificationChannel(done);
        return manager;
    }
}
