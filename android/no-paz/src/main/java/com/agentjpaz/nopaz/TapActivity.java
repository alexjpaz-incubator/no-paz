package com.agentjpaz.nopaz;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import org.json.JSONObject;

/** A tap on the widget. An activity, not a receiver: Android doesn't let a receiver open the clock app. */
public final class TapActivity extends Activity {
    static final String TIMER = "com.agentjpaz.nopaz.TIMER";
    static final String TOGGLE = "com.agentjpaz.nopaz.TOGGLE";

    static Intent timer(Context context, int index) {
        return new Intent(context, TapActivity.class).setAction(TIMER).setData(Uri.parse("no-paz:timer/" + index))
                .putExtra("index", index).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    static Intent toggle(Context context) {
        return new Intent(context, TapActivity.class).setAction(TOGGLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (TIMER.equals(getIntent().getAction())) {
            JSONObject preset = Store.presets(this).optJSONObject(getIntent().getIntExtra("index", -1));
            if (preset != null) {
                ClockApp.start(this, preset.optString("label"), preset.optInt("seconds"));
            }
        } else if (Nudges.running(this)) {
            Nudges.stop(this);
            say(getString(R.string.stopped));
        } else if (Nudges.allowed(this)) {
            Nudges.start(this);
            say(getString(R.string.nudging, Store.minutes(this)));
        } else {
            startActivity(new Intent(this, MainActivity.class).setAction(MainActivity.START)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); // it can ask to show notifications
        }
        finish();
    }

    private void say(String text) {
        Toast.makeText(getApplicationContext(), text, Toast.LENGTH_SHORT).show();
    }
}
