package com.agentjpaz.nopaz;

import android.Manifest;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.android.material.slider.Slider;
import com.google.android.material.snackbar.Snackbar;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

/** The one screen: the nudges, with their settings or their countdown, and the timers. */
public final class MainActivity extends AppCompatActivity {
    static final String START = "com.agentjpaz.nopaz.START";
    static final int[] HOURS = {1, 2, 4, 8, 0};
    static final int[] RING = {30, 45, 60, 0};
    private static final int COLUMNS = 3;
    private static final long TICK = 250;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    private Runnable waiting; // what to do once notifications are allowed
    private String drawn; // the timers on the screen, as saved
    private JSONObject icons;

    static PendingIntent open(Context context) {
        return PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    protected void onCreate(Bundle state) {
        // The app is dark by day too, so the system bars always get light icons.
        EdgeToEdge.enable(this, SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT));
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        icons = Store.asset(this, "icons.json");
        View scroll = findViewById(R.id.scroll);
        int bottom = scroll.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, 0);
            scroll.setPadding(scroll.getPaddingLeft(), 0, scroll.getPaddingRight(), bottom + bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.getMenu().findItem(R.id.pin)
                .setVisible(getSystemService(AppWidgetManager.class).isRequestPinAppWidgetSupported());
        toolbar.setOnMenuItemClickListener(this::menu);

        Slider minutes = findViewById(R.id.minutes);
        minutes.addOnChangeListener((slider, value, byUser) -> {
            if (byUser) {
                change("minutes", Math.round(value));
            }
        });
        findViewById(R.id.hours).setOnClickListener(view -> choose(R.string.stop_after, "hours", HOURS, Store.hours(this)));
        findViewById(R.id.ring).setOnClickListener(view -> choose(R.string.ring_after, "ring", RING, Store.ring(this)));
        findViewById(R.id.start).setOnClickListener(view -> startNudges());
        findViewById(R.id.stop).setOnClickListener(view -> {
            Nudges.stop(this);
            draw();
        });
        findViewById(R.id.moved).setOnClickListener(view -> {
            Nudges.moved(this);
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
            say(getString(Nudges.running(this) ? R.string.moved_again : R.string.moved_done));
            draw();
        });
        findViewById(R.id.add).setOnClickListener(view -> TimerSheet.show(this, -1));
        this.<TextView>findViewById(R.id.version).setText(getString(R.string.version, BuildConfig.VERSION_NAME));
        draw();
        if (state == null) {
            handle(getIntent());
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handle(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        tick();
    }

    @Override
    protected void onStop() {
        handler.removeCallbacks(tick);
        super.onStop();
    }

    /** The countdown moves, and a notification or the widget may have changed things. */
    private void tick() {
        draw();
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, TICK);
    }

    private void handle(Intent intent) {
        if (START.equals(intent.getAction())) {
            startNudges();
        }
    }

    /** Shows things as they are now. */
    void draw() {
        boolean running = Nudges.running(this);
        int minutes = Store.minutes(this);
        show(R.id.setup, !running);
        show(R.id.dial, running);
        show(R.id.start, !running);
        show(R.id.stop, running);
        show(R.id.moved, running || Nudges.waiting(this));

        text(R.id.every, getString(R.string.every, minutes));
        this.<Slider>findViewById(R.id.minutes).setValue(minutes);
        text(R.id.hours_value, hours(Store.hours(this)));
        text(R.id.ring_value, seconds(Store.ring(this)));
        if (running) {
            long left = Math.max(0, Nudges.next(this) - Nudges.clock.millis());
            long seconds = (left + 999) / 1000;
            text(R.id.big, String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60));
            this.<CircularProgressIndicator>findViewById(R.id.arc)
                    .setProgressCompat((int) Math.min(1000, left * 1000 / Nudges.interval(this)), false);
        }
        int nudges = Nudges.today(this, "nudges");
        int moved = Nudges.today(this, "moved");
        text(R.id.today, nudges + moved == 0 ? getString(R.string.no_moves)
                : getString(R.string.today, times(nudges), times(moved)));
        drawTimers();
    }

    private void drawTimers() {
        JSONArray presets = Store.presets(this);
        if (presets.toString().equals(drawn)) {
            return; // new views under a finger would lose its tap
        }
        drawn = presets.toString();
        ViewGroup rows = findViewById(R.id.presets);
        rows.removeAllViews();
        LayoutInflater inflater = getLayoutInflater();
        ViewGroup row = null;
        for (int i = 0; i < presets.length(); i++) {
            JSONObject preset = presets.optJSONObject(i);
            if (i % COLUMNS == 0) {
                row = (ViewGroup) inflater.inflate(R.layout.row_timers, rows, false);
                rows.addView(row);
            }
            View tile = inflater.inflate(R.layout.item_timer, row, false);
            String label = preset.optString("label");
            int seconds = preset.optInt("seconds");
            tile.<ImageView>findViewById(R.id.icon).setImageBitmap(PazWidget.icon(this, icons,
                    preset.optString("icon"), 28, TimerSheet.color(preset.optString("color"))));
            tile.<TextView>findViewById(R.id.label).setText(label);
            tile.<TextView>findViewById(R.id.length).setText(ClockApp.length(seconds));
            tile.setContentDescription(getString(R.string.start_timer, label, ClockApp.length(seconds)));
            int index = i;
            tile.setOnClickListener(view -> ClockApp.start(this, label, seconds));
            tile.setOnLongClickListener(view -> {
                TimerSheet.show(this, index);
                return true;
            });
            row.addView(tile);
        }
        show(R.id.hint, presets.length() > 0);
    }

    private boolean menu(MenuItem item) {
        if (item.getItemId() == R.id.test) {
            whenAllowed(() -> {
                Nudges.test(this);
                int seconds = Store.ring(this);
                say(seconds > 0 ? getString(R.string.test_sent, seconds) : getString(R.string.test_sent_silent));
            });
        } else if (item.getItemId() == R.id.pin) {
            getSystemService(AppWidgetManager.class).requestPinAppWidget(PazWidget.name(this), null, null);
        } else {
            Nudges.notifications(this); // the channel must exist
            startActivity(new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                    .putExtra(Settings.EXTRA_CHANNEL_ID, Nudges.CHANNEL));
        }
        return true;
    }

    /** One of a few values for a setting, in a dialog. */
    private void choose(int title, String key, int[] values, int now) {
        String[] names = new String[values.length];
        int checked = -1;
        for (int i = 0; i < values.length; i++) {
            names[i] = key.equals("hours") ? hours(values[i]) : seconds(values[i]);
            if (values[i] == now) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setSingleChoiceItems(names, checked, (dialog, which) -> {
                    change(key, values[which]);
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void change(String key, int value) {
        try {
            Store.save(this, Store.config(this).put(key, value));
        } catch (JSONException e) {
            throw new IllegalStateException(e); // an int can always be put
        }
        draw();
    }

    private String hours(int hours) {
        return hours == 0 ? getString(R.string.no_end) : getResources().getQuantityString(R.plurals.hours, hours, hours);
    }

    private String seconds(int seconds) {
        if (seconds == 0) {
            return getString(R.string.never);
        }
        return seconds == 60 ? getString(R.string.one_minute) : getString(R.string.seconds, seconds);
    }

    private String times(int count) {
        return getResources().getQuantityString(R.plurals.times, count, count);
    }

    private void show(int id, boolean visible) {
        findViewById(id).setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void text(int id, String text) {
        TextView view = findViewById(id);
        if (!text.contentEquals(view.getText())) {
            view.setText(text);
        }
    }

    Snackbar say(String text) {
        Snackbar bar = Snackbar.make(findViewById(R.id.root), text, Snackbar.LENGTH_LONG);
        bar.show();
        return bar;
    }

    private void startNudges() {
        whenAllowed(() -> {
            Nudges.start(this);
            draw();
        });
    }

    /** Does it once nudges can be seen, asking for that first if need be. */
    private void whenAllowed(Runnable action) {
        if (Nudges.allowed(this)) {
            action.run();
            return;
        }
        waiting = action;
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else {
            askInSettings();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (Nudges.allowed(this)) {
            if (waiting != null) {
                waiting.run();
            }
        } else if (results.length > 0 && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            askInSettings(); // Android won't ask again
        } else {
            Toast.makeText(this, R.string.need_notifications, Toast.LENGTH_LONG).show();
        }
    }

    private void askInSettings() {
        Toast.makeText(this, R.string.need_notifications, Toast.LENGTH_LONG).show();
        startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
    }
}
