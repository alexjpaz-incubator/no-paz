package com.agentjpaz.nopaz;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.format.DateFormat;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.timepicker.MaterialTimePicker;
import com.google.android.material.timepicker.TimeFormat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.function.Supplier;

/** The settings page: what the nudges say and when they keep quiet, and how the phone rings when one is ignored. */
final class SettingsPage {
    static final int[] RING_FOR = {30, 60, 120, 300, 0};
    private static final String[] SOUNDS = {"tone", "alarm", "", "none"}; // "": one that is chosen
    private static final String[] VIBRATIONS = {"strong", "gentle", "off"};

    private final MainActivity activity;
    private final ViewGroup list;
    private final List<Runnable> drawn = new ArrayList<>();
    private final ActivityResultLauncher<Intent> sounds;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ViewGroup rows;

    SettingsPage(MainActivity activity, ViewGroup list) {
        this.activity = activity;
        this.list = list;
        sounds = activity.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            Intent data = result.getData();
            Uri sound = data == null ? null : data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
            if (sound != null) {
                activity.change("sound", sound.toString());
            }
        });

        group(R.string.group_nudges);
        row(R.string.stop_after, () -> activity.hours(Store.hours(activity)),
                () -> activity.choose(R.string.stop_after, "hours", MainActivity.HOURS, Store.hours(activity)));
        row(R.string.nudge_words, () -> {
            int count = Store.moves(activity).length();
            return activity.getResources().getQuantityString(R.plurals.messages, count, count);
        }, this::words);
        row(R.string.nudge_sound, () -> activity.getString(R.string.phone_settings), () -> {
            Nudges.notifications(activity); // the channel must exist
            activity.startActivity(new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName())
                    .putExtra(Settings.EXTRA_CHANNEL_ID, Nudges.CHANNEL));
        });

        group(R.string.group_quiet);
        toggle(R.string.quiet, "quiet", () -> Store.quiet(activity));
        row(R.string.quiet_from, () -> time(Store.quietFrom(activity)), () -> pickTime("quietFrom", Store.quietFrom(activity)));
        row(R.string.quiet_to, () -> time(Store.quietTo(activity)), () -> pickTime("quietTo", Store.quietTo(activity)));

        group(R.string.group_ring);
        row(R.string.ring_wait, () -> activity.seconds(Store.ring(activity)),
                () -> activity.choose(R.string.ring_after, "ring", MainActivity.RING, Store.ring(activity)));
        row(R.string.ring_for, () -> activity.ringFor(Store.ringFor(activity)),
                () -> activity.choose(R.string.ring_for, "ringFor", RING_FOR, Store.ringFor(activity)));
        row(R.string.ring_sound, this::soundName, this::chooseSound);
        loudness();
        toggle(R.string.rising, "rising", () -> Store.rising(activity));
        row(R.string.vibration, () -> vibrations()[Math.max(0, indexOf(VIBRATIONS, Store.vibrate(activity)))],
                () -> activity.choose(R.string.vibration, vibrations(), indexOf(VIBRATIONS, Store.vibrate(activity)),
                        which -> activity.change("vibrate", VIBRATIONS[which])));
        Button ring = button(com.google.android.material.R.attr.materialButtonTonalStyle);
        ring.setId(R.id.ring_now);
        ring.setOnClickListener(view -> {
            if (RingService.on) {
                Nudges.quiet(activity);
            } else {
                Nudges.tryRing(activity);
            }
            handler.postDelayed(activity::draw, 300); // the service starts and stops a moment later
        });
        drawn.add(() -> set(ring, activity.getString(RingService.on ? R.string.ring_stop : R.string.ring_now)));

        rows = list;
        Button reset = button(com.google.android.material.R.attr.materialButtonOutlinedStyle);
        reset.setId(R.id.reset);
        reset.setText(R.string.reset);
        reset.setOnClickListener(view -> reset());
    }

    /** Shows the settings as they are now. */
    void draw() {
        for (Runnable row : drawn) {
            row.run();
        }
    }

    private void group(int title) {
        View group = activity.getLayoutInflater().inflate(R.layout.row_group, list, false);
        group.<TextView>findViewById(R.id.title).setText(title);
        list.addView(group);
        rows = group.findViewById(R.id.rows);
    }

    private void row(int label, Supplier<String> value, Runnable tap) {
        View row = activity.getLayoutInflater().inflate(R.layout.row_setting, rows, false);
        row.<TextView>findViewById(R.id.label).setText(label);
        row.setTag(activity.getString(label)); // for tests to find it by
        row.setOnClickListener(view -> tap.run());
        TextView text = row.findViewById(R.id.value);
        drawn.add(() -> set(text, value.get()));
        rows.addView(row);
    }

    private void toggle(int label, String key, Supplier<Boolean> value) {
        MaterialSwitch toggle = (MaterialSwitch) activity.getLayoutInflater().inflate(R.layout.row_switch, rows, false);
        toggle.setText(label);
        toggle.setTag(activity.getString(label));
        toggle.setOnCheckedChangeListener((view, checked) -> {
            if (checked != value.get()) {
                activity.change(key, checked);
            }
        });
        drawn.add(() -> {
            if (toggle.isChecked() != value.get()) {
                toggle.setChecked(value.get());
            }
        });
        rows.addView(toggle);
    }

    private void loudness() {
        View row = activity.getLayoutInflater().inflate(R.layout.row_slider, rows, false);
        TextView label = row.findViewById(R.id.label);
        Slider slider = row.findViewById(R.id.slider);
        slider.setId(R.id.loudness);
        slider.setValueFrom(10);
        slider.setValueTo(100);
        slider.setStepSize(10);
        slider.addOnChangeListener((view, value, byUser) -> {
            if (byUser) {
                activity.change("volume", Math.round(value));
            }
        });
        drawn.add(() -> {
            float value = Math.round(Store.volume(activity) / 10f) * 10;
            if (slider.getValue() != value) {
                slider.setValue(value);
            }
            set(label, activity.getString(R.string.loudness, Store.volume(activity)));
        });
        rows.addView(row);
    }

    /** Only a new text is set: setting one lays the page out again, and this runs four times a second. */
    private static void set(TextView view, String text) {
        if (!text.contentEquals(view.getText())) {
            view.setText(text);
        }
    }

    private Button button(int style) {
        Button button = new com.google.android.material.button.MaterialButton(activity, null, style);
        ViewGroup.MarginLayoutParams params = new ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(52 * activity.getResources().getDisplayMetrics().density));
        int margin = rows == list ? 0 : Math.round(16 * activity.getResources().getDisplayMetrics().density);
        params.setMargins(margin, margin / 2, margin, 0);
        rows.addView(button, new android.widget.LinearLayout.LayoutParams(params));
        return button;
    }

    private String time(int minutes) {
        Calendar time = Calendar.getInstance();
        time.set(Calendar.HOUR_OF_DAY, minutes / 60);
        time.set(Calendar.MINUTE, minutes % 60);
        return DateFormat.getTimeFormat(activity).format(time.getTime());
    }

    private void pickTime(String key, int minutes) {
        MaterialTimePicker picker = new MaterialTimePicker.Builder()
                .setTimeFormat(DateFormat.is24HourFormat(activity) ? TimeFormat.CLOCK_24H : TimeFormat.CLOCK_12H)
                .setHour(minutes / 60)
                .setMinute(minutes % 60)
                .build();
        picker.addOnPositiveButtonClickListener(view -> activity.change(key, picker.getHour() * 60 + picker.getMinute()));
        picker.show(activity.getSupportFragmentManager(), key);
    }

    private String[] vibrations() {
        return new String[] {activity.getString(R.string.vibrate_strong), activity.getString(R.string.vibrate_gentle),
            activity.getString(R.string.vibrate_off)};
    }

    private String soundName() {
        String sound = Store.sound(activity);
        switch (sound) {
            case "tone":
                return activity.getString(R.string.sound_tone);
            case "alarm":
                return activity.getString(R.string.sound_alarm);
            case "none":
                return activity.getString(R.string.sound_none);
            default:
                Ringtone ringtone = RingtoneManager.getRingtone(activity, Uri.parse(sound));
                String title = ringtone == null ? null : ringtone.getTitle(activity);
                return title == null || title.isEmpty() ? activity.getString(R.string.sound_chosen) : title;
        }
    }

    private void chooseSound() {
        String[] names = {activity.getString(R.string.sound_tone), activity.getString(R.string.sound_alarm),
            activity.getString(R.string.sound_choose), activity.getString(R.string.sound_none)};
        int now = indexOf(SOUNDS, Store.sound(activity));
        activity.choose(R.string.ring_sound, names, now < 0 ? 2 : now, which -> {
            if (!SOUNDS[which].isEmpty()) {
                activity.change("sound", SOUNDS[which]);
                return;
            }
            Intent picker = new Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALL)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, false);
            if (now < 0) {
                picker.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(Store.sound(activity)));
            }
            try {
                sounds.launch(picker);
            } catch (ActivityNotFoundException e) {
                activity.say(activity.getString(R.string.no_sounds));
            }
        });
    }

    /** The messages, one on each line. */
    private void words() {
        TextInputEditText edit = new TextInputEditText(activity);
        edit.setId(R.id.words);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        edit.setMinLines(6);
        edit.setMaxLines(12);
        edit.setGravity(android.view.Gravity.TOP);
        JSONArray moves = Store.moves(activity);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < moves.length(); i++) {
            text.append(moves.optString(i)).append('\n');
        }
        edit.setText(text.toString().trim());
        FrameLayout frame = new FrameLayout(activity);
        int padding = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        frame.setPadding(padding, 0, padding, 0);
        frame.addView(edit);
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.nudge_words)
                .setMessage(R.string.nudge_words_hint)
                .setView(frame)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    JSONArray lines = new JSONArray();
                    for (String line : String.valueOf(edit.getText()).split("\n")) {
                        if (!line.trim().isEmpty()) {
                            lines.put(line.trim());
                        }
                    }
                    activity.change("moves", lines);
                })
                .show();
    }

    private void reset() {
        JSONObject before = Store.config(activity);
        try {
            JSONObject config = new JSONObject(before.toString());
            for (String key : Store.SETTINGS) {
                config.remove(key);
            }
            JSONObject defaults = Store.defaults(activity);
            for (String key : new String[] {"minutes", "hours", "ring"}) {
                config.put(key, defaults.get(key));
            }
            Store.save(activity, config);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        activity.draw();
        activity.say(activity.getString(R.string.reset_done)).setAction(R.string.undo, view -> {
            Store.save(activity, before);
            activity.draw();
        });
    }

    private static int indexOf(String[] values, String value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(value)) {
                return i;
            }
        }
        return -1;
    }
}
