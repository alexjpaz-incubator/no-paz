package com.agentjpaz.nopaz;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** The alarm, the buttons on the notifications, and the phone starting up. */
public final class NudgeReceiver extends BroadcastReceiver {
    static final String NUDGE = "com.agentjpaz.nopaz.NUDGE";
    static final String RING = "com.agentjpaz.nopaz.RING";
    static final String MOVED = "com.agentjpaz.nopaz.MOVED";
    static final String SNOOZE = "com.agentjpaz.nopaz.SNOOZE";
    static final String STOP = "com.agentjpaz.nopaz.STOP";
    static final String TIMER_DONE = "com.agentjpaz.nopaz.TIMER_DONE";
    static final String TIMER_MORE = "com.agentjpaz.nopaz.TIMER_MORE";
    static final String TIMER_STOP = "com.agentjpaz.nopaz.TIMER_STOP";
    static final String ROUTINE = "com.agentjpaz.nopaz.ROUTINE";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction() == null ? "" : intent.getAction();
        switch (action) {
            case NUDGE -> Nudges.nudge(context);
            case RING -> Nudges.ring(context);
            case MOVED -> Nudges.moved(context);
            case SNOOZE -> Nudges.snooze(context);
            case STOP -> Nudges.stop(context);
            case TIMER_DONE -> Timers.done(context, Timers.id(intent));
            case TIMER_MORE -> Timers.more(context, Timers.id(intent), Timers.MORE);
            case TIMER_STOP -> Timers.stop(context, Timers.id(intent));
            case ROUTINE -> Routines.due(context);
            default -> {
                Nudges.restore(context);
                Timers.restore(context);
                Routines.arm(context); // a restart drops alarms, and the clock may have changed
            }
        }
    }
}
