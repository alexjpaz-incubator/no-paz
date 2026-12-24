package com.agentjpaz.nopaz;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.provider.AlarmClock;
import android.widget.Toast;

/** Starts a timer in the phone's own clock app: it rings with the screen locked and stops from the notification. */
final class ClockApp {
    private ClockApp() {}

    static void start(Activity activity, String label, int seconds) {
        String text;
        try {
            activity.startActivity(new Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, Math.max(1, Math.min(86_400, seconds)))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            text = activity.getString(R.string.started, label, length(seconds));
        } catch (ActivityNotFoundException | SecurityException e) {
            text = activity.getString(R.string.no_clock_app);
        }
        Toast.makeText(activity.getApplicationContext(), text, Toast.LENGTH_SHORT).show();
    }

    static String length(int seconds) {
        if (seconds < 60) {
            return seconds + " sec";
        }
        return seconds % 60 == 0 ? seconds / 60 + " min" : seconds / 60 + " min " + seconds % 60 + " sec";
    }
}
