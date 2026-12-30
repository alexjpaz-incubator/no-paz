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
            case ROUTINE -> Routines.due(context);
            default -> {
                Nudges.restore(context);
                Routines.arm(context); // a restart drops alarms, and the clock may have changed
            }
        }
    }
}
