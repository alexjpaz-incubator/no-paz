package com.agentjpaz.nopaz;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Clock;
import java.time.LocalDate;

/** The nudges: start, nudge, moved, stop. A browser has the same rules, in the web app's nudge.js. */
final class Nudges {
    static final String CHANNEL = "nudges";
    static final String CHANNEL_RUNNING = "running";
    static final int NUDGE = 1;
    static final int RUNNING = 2;

    static Clock clock = Clock.systemDefaultZone(); // tests set another

    private Nudges() {}

    static boolean running(Context context) {
        return next(context) > 0;
    }

    /** When the next nudge comes, or 0. */
    static long next(Context context) {
        return Store.prefs(context).getLong("next", 0);
    }

    static synchronized void start(Context context) {
        long now = clock.millis();
        int hours = Store.hours(context);
        Store.prefs(context).edit()
                .putInt("minutes", Store.minutes(context))
                .putLong("ends", hours == 0 ? 0 : now + hours * 3_600_000L)
                .apply();
        again(context, now);
    }

    static synchronized void stop(Context context) {
        Store.prefs(context).edit().remove("next").remove("ends").apply();
        alarms(context).cancel(alarm(context));
        notifications(context).cancel(NUDGE);
        notifications(context).cancel(RUNNING);
        PazWidget.refresh(context);
    }

    static synchronized void moved(Context context) {
        count(context, "moved");
        notifications(context).cancel(NUDGE);
        if (running(context)) {
            again(context, clock.millis());
        }
    }

    /** The alarm went off. */
    static synchronized void nudge(Context context) {
        long now = clock.millis();
        if (!running(context)) {
            return;
        }
        if (now < next(context) - 1000) {
            arm(context); // an old alarm, from before the clock was restarted
            return;
        }
        int number = count(context, "nudges");
        again(context, now);
        show(context, number);
    }

    /** After a restart or an update, which drop alarms, and when the phone's clock was changed. */
    static synchronized void restore(Context context) {
        if (!running(context)) {
            return;
        }
        long now = clock.millis();
        long ends = ends(context);
        long next = next(context);
        if (ends > 0 && now >= ends) {
            stop(context);
        } else if (next <= now || next > now + interval(context)) {
            again(context, now);
        } else {
            arm(context);
        }
    }

    /** What the page shows. */
    static synchronized JSONObject state(Context context) throws JSONException {
        SharedPreferences prefs = Store.prefs(context);
        boolean today = LocalDate.now(clock).toString().equals(prefs.getString("day", ""));
        return new JSONObject()
                .put("config", Store.config(context))
                .put("run", !running(context) ? JSONObject.NULL : new JSONObject()
                        .put("next", next(context))
                        .put("ends", ends(context))
                        .put("minutes", prefs.getInt("minutes", 10)))
                .put("today", new JSONObject()
                        .put("nudges", today ? prefs.getInt("nudges", 0) : 0)
                        .put("moved", today ? prefs.getInt("moved", 0) : 0));
    }

    private static long ends(Context context) {
        return Store.prefs(context).getLong("ends", 0);
    }

    private static long interval(Context context) {
        return Store.prefs(context).getInt("minutes", 10) * 60_000L;
    }

    /** The next nudge counts from now, unless it would come after the end. */
    private static void again(Context context, long now) {
        long next = now + interval(context);
        long ends = ends(context);
        if (ends > 0 && next > ends) {
            stop(context);
            return;
        }
        Store.prefs(context).edit().putLong("next", next).apply();
        arm(context);
    }

    /** As an alarm clock: the others may come only every 9 minutes or so while the phone sleeps. */
    private static void arm(Context context) {
        alarms(context).setAlarmClock(
                new AlarmManager.AlarmClockInfo(next(context), MainActivity.open(context)), alarm(context));
        showRunning(context);
        PazWidget.refresh(context);
    }

    private static int count(Context context, String key) {
        SharedPreferences prefs = Store.prefs(context);
        String day = LocalDate.now(clock).toString();
        SharedPreferences.Editor edit = prefs.edit();
        boolean today = day.equals(prefs.getString("day", ""));
        if (!today) {
            edit.putString("day", day).putInt("nudges", 0).putInt("moved", 0);
        }
        int count = (today ? prefs.getInt(key, 0) : 0) + 1;
        edit.putInt(key, count).apply();
        return count;
    }

    private static void show(Context context, int number) {
        JSONArray moves = Store.defaults(context).optJSONArray("moves");
        String move = moves.optString((number - 1) % moves.length());
        Notification.Builder nudge = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notify)
                .setColor(context.getColor(R.color.green))
                .setContentTitle(context.getString(R.string.time_to_move))
                .setContentText(move)
                .setStyle(new Notification.BigTextStyle().bigText(move))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(MainActivity.open(context))
                .setAutoCancel(true)
                .addAction(action(context, R.string.moved, NudgeReceiver.MOVED));
        if (running(context)) {
            nudge.addAction(action(context, R.string.stop, NudgeReceiver.STOP));
        } else {
            nudge.setSubText(context.getString(R.string.last_one));
        }
        // Taken away first: an update of one that is still there may not pop up again.
        notifications(context).cancel(NUDGE);
        notifications(context).notify(NUDGE, nudge.build());
    }

    private static void showRunning(Context context) {
        notifications(context).notify(RUNNING, new Notification.Builder(context, CHANNEL_RUNNING)
                .setSmallIcon(R.drawable.ic_notify)
                .setColor(context.getColor(R.color.green))
                .setContentTitle(context.getString(R.string.next_move))
                .setWhen(next(context))
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(MainActivity.open(context))
                .addAction(action(context, R.string.moved, NudgeReceiver.MOVED))
                .addAction(action(context, R.string.stop, NudgeReceiver.STOP))
                .build());
    }

    private static Notification.Action action(Context context, int label, String action) {
        return new Notification.Action.Builder(null, context.getString(label), broadcast(context, action)).build();
    }

    private static PendingIntent alarm(Context context) {
        return broadcast(context, NudgeReceiver.NUDGE);
    }

    private static PendingIntent broadcast(Context context, String action) {
        return PendingIntent.getBroadcast(context, 0,
                new Intent(context, NudgeReceiver.class).setAction(action).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static AlarmManager alarms(Context context) {
        return context.getSystemService(AlarmManager.class);
    }

    static NotificationManager notifications(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel nudges = new NotificationChannel(
                CHANNEL, context.getString(R.string.channel_nudges), NotificationManager.IMPORTANCE_HIGH);
        nudges.enableVibration(true);
        nudges.setVibrationPattern(new long[] {0, 250, 150, 250, 150, 400});
        manager.createNotificationChannel(nudges);
        manager.createNotificationChannel(new NotificationChannel(
                CHANNEL_RUNNING, context.getString(R.string.channel_running), NotificationManager.IMPORTANCE_LOW));
        return manager;
    }

    /** False when a nudge would be invisible. */
    static boolean allowed(Context context) {
        return notifications(context).areNotificationsEnabled();
    }
}
