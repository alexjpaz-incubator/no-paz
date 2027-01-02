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

import com.agentjpaz.updater.UpdateNow;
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
    private static final String[] VIBRATIONS = {"erratic", "strong", "gentle", "off"};
    private static final String[] MUSIC = {"pause", "lower", "mix"};
    static final int[] WAITS = {15, 30, 45, 60, 120, 180, 300, 600, 900};
    private static final int MOST_STEPS = 6;

    private final MainActivity activity;
    private final ViewGroup list;
    /** What the update row says in place of the version, or 0. */
    private int update;
    private final List<Runnable> drawn = new ArrayList<>();
    private final ActivityResultLauncher<Intent> sounds;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ViewGroup rows;
    private android.widget.LinearLayout steps;
    private String stepsDrawn;
    private android.widget.LinearLayout routines;
    private String routinesDrawn;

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

        group(R.string.group_routines);
        hint(R.string.routines_hint);
        routines = new android.widget.LinearLayout(activity);
        routines.setOrientation(android.widget.LinearLayout.VERTICAL);
        routines.setId(R.id.routine_list);
        rows.addView(routines);
        drawn.add(this::drawRoutines);
        Button routine = button(com.google.android.material.R.attr.materialButtonOutlinedStyle);
        routine.setId(R.id.routine_add);
        routine.setText(R.string.routine_add);
        routine.setOnClickListener(view -> RoutineDialog.show(activity, -1));

        group(R.string.group_quiet);
        toggle(R.string.quiet, "quiet", () -> Store.quiet(activity));
        row(R.string.quiet_from, () -> time(Store.quietFrom(activity)), () -> pickTime("quietFrom", Store.quietFrom(activity)));
        row(R.string.quiet_to, () -> time(Store.quietTo(activity)), () -> pickTime("quietTo", Store.quietTo(activity)));

        group(R.string.group_ring);
        hint(R.string.steps_hint);
        steps = new android.widget.LinearLayout(activity);
        steps.setOrientation(android.widget.LinearLayout.VERTICAL);
        steps.setId(R.id.steps);
        rows.addView(steps);
        drawn.add(this::drawSteps);
        Button add = button(com.google.android.material.R.attr.materialButtonOutlinedStyle);
        add.setId(R.id.step_add);
        add.setText(R.string.step_add);
        add.setOnClickListener(view -> editStep(-1));
        drawn.add(() -> add.setEnabled(Store.steps(activity).length() < MOST_STEPS));
        row(R.string.ring_for, () -> activity.ringFor(Store.ringFor(activity)),
                () -> activity.choose(R.string.ring_for, "ringFor", RING_FOR, Store.ringFor(activity)));
        row(R.string.ring_sound, this::soundName, this::chooseSound);
        row(R.string.music, () -> musics()[Math.max(0, indexOf(MUSIC, Store.music(activity)))],
                () -> activity.choose(R.string.music, musics(), indexOf(MUSIC, Store.music(activity)),
                        which -> activity.change("music", MUSIC[which])));
        loudness();
        toggle(R.string.rising, "rising", () -> Store.rising(activity));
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

        group(R.string.group_answers);
        hint(R.string.answers_hint);
        row(R.string.ack_says, () -> Answers.ack(activity), this::ackWords);
        row(R.string.snooze_for, () -> activity.seconds(Answers.snooze(activity)),
                () -> activity.choose(R.string.snooze_for, "snooze", Answers.SNOOZES, Answers.snooze(activity)));
        int[] hows = {R.string.how_ack, R.string.how_snooze, R.string.how_stop};
        for (int i = 0; i < Answers.ALL.length; i++) {
            String answer = Answers.ALL[i];
            int title = hows[i];
            row(title, () -> gestures()[indexOf(Answers.GESTURES, Answers.gesture(activity, answer))],
                    () -> activity.choose(title, gestures(), indexOf(Answers.GESTURES, Answers.gesture(activity, answer)),
                            which -> within("gestures", answer, Answers.GESTURES[which])));
        }
        for (boolean up : new boolean[] {true, false}) {
            int title = up ? R.string.key_up : R.string.key_down;
            row(title, () -> Answers.label(activity, Answers.key(activity, up)), () -> {
                String[] names = new String[Answers.KEYS.length];
                for (int i = 0; i < names.length; i++) {
                    names[i] = Answers.label(activity, Answers.KEYS[i]);
                }
                activity.choose(title, names, indexOf(Answers.KEYS, Answers.key(activity, up)),
                        which -> within("keys", up ? "up" : "down", Answers.KEYS[which]));
            });
        }
        toggle(R.string.button_snooze, checked -> within("buttons", Answers.SNOOZE, checked),
                () -> Answers.onNotification(activity, Answers.SNOOZE));
        toggle(R.string.button_stop, checked -> within("buttons", Answers.STOP, checked),
                () -> Answers.onNotification(activity, Answers.STOP));

        group(R.string.group_timers);
        hint(R.string.timers_where_hint);
        row(R.string.timers_where, () -> wheres()[indexOf(Timers.WHERE, Timers.where(activity))],
                () -> activity.choose(R.string.timers_where, wheres(), indexOf(Timers.WHERE, Timers.where(activity)),
                        which -> activity.change("timers", Timers.WHERE[which])));
        row(R.string.timers_chip, () -> activity.getString(Timers.chip(activity) ? R.string.chip_on
                : android.os.Build.VERSION.SDK_INT >= 36 ? R.string.chip_off : R.string.chip_never), () -> {
            try { // where the phone lets an app keep a notification in view
                activity.startActivity(new Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS")
                        .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName()));
            } catch (ActivityNotFoundException | SecurityException e) {
                activity.say(activity.getString(R.string.chip_no_setting));
            }
        });

        group(R.string.group_app);
        row(R.string.update_now, () -> update != 0 ? activity.getString(update)
                : activity.getString(R.string.version, BuildConfig.VERSION_NAME), this::update);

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

    private void hint(int text) {
        TextView hint = new TextView(activity);
        hint.setText(text);
        hint.setTextColor(com.google.android.material.color.MaterialColors.getColor(
                hint, com.google.android.material.R.attr.colorOnSurfaceVariant));
        hint.setPadding(dp(20), 0, dp(20), dp(4));
        rows.addView(hint);
    }

    /** The routines, one row each, with when they start. */
    private void drawRoutines() {
        JSONArray now = Routines.all(activity);
        if (now.toString().equals(routinesDrawn)) {
            return;
        }
        routinesDrawn = now.toString();
        routines.removeAllViews();
        for (int i = 0; i < now.length(); i++) {
            JSONObject routine = now.optJSONObject(i);
            View row = activity.getLayoutInflater().inflate(R.layout.row_setting, routines, false);
            row.<TextView>findViewById(R.id.label).setText(routine.optString("name"));
            row.<TextView>findViewById(R.id.value).setText(RoutineDialog.when(activity, routine));
            int index = i;
            row.setOnClickListener(view -> RoutineDialog.show(activity, index));
            routines.addView(row);
        }
    }

    private int dp(int size) {
        return Math.round(size * activity.getResources().getDisplayMetrics().density);
    }

    /** The steps, one row each. Only when they changed: new rows under a finger would lose its tap. */
    private void drawSteps() {
        JSONArray now = Store.steps(activity);
        if (now.toString().equals(stepsDrawn)) {
            return;
        }
        stepsDrawn = now.toString();
        steps.removeAllViews();
        for (int i = 0; i < now.length(); i++) {
            JSONObject step = now.optJSONObject(i);
            View row = activity.getLayoutInflater().inflate(R.layout.row_setting, steps, false);
            row.<TextView>findViewById(R.id.label)
                    .setText(activity.getString(R.string.step_after, activity.seconds(step.optInt("after"))));
            TextView does = row.findViewById(R.id.value);
            does.setMaxWidth(dp(230));
            does.setText(does(step));
            int index = i;
            row.setOnClickListener(view -> editStep(index));
            steps.addView(row);
        }
    }

    /** "Erratic vibration, sound". */
    String does(JSONObject step) {
        int vibrates;
        switch (step.optString("vibrate")) {
            case "erratic":
                vibrates = R.string.does_erratic;
                break;
            case "strong":
                vibrates = R.string.does_strong;
                break;
            case "gentle":
                vibrates = R.string.does_gentle;
                break;
            default:
                return activity.getString(step.optBoolean("sound") ? R.string.does_sound : R.string.nothing);
        }
        return step.optBoolean("sound") ? activity.getString(R.string.does_both, activity.getString(vibrates))
                : activity.getString(vibrates);
    }

    /** A dialog for one step, or for a new one at -1. */
    private void editStep(int index) {
        JSONArray all = Store.steps(activity);
        JSONObject old = all.optJSONObject(index);
        int[] after = {old == null ? Math.min(900, Store.ring(activity) == 0 ? 45 : lastAfter(all) * 2) : old.optInt("after")};
        String[] vibrate = {old == null ? "strong" : old.optString("vibrate", "off")};
        android.widget.LinearLayout form = new android.widget.LinearLayout(activity);
        form.setOrientation(android.widget.LinearLayout.VERTICAL);
        form.setPadding(0, dp(8), 0, 0);

        View wait = activity.getLayoutInflater().inflate(R.layout.row_setting, form, false);
        wait.setId(R.id.step_wait);
        wait.<TextView>findViewById(R.id.label).setText(R.string.step_wait);
        TextView waitValue = wait.findViewById(R.id.value);
        waitValue.setText(activity.seconds(after[0]));
        wait.setOnClickListener(view -> {
            String[] names = new String[WAITS.length];
            int checked = -1;
            for (int i = 0; i < WAITS.length; i++) {
                names[i] = activity.seconds(WAITS[i]);
                checked = WAITS[i] == after[0] ? i : checked;
            }
            activity.choose(R.string.step_wait, names, checked, which -> {
                after[0] = WAITS[which];
                waitValue.setText(names[which]);
            });
        });
        form.addView(wait);

        View shake = activity.getLayoutInflater().inflate(R.layout.row_setting, form, false);
        shake.setId(R.id.step_vibrate);
        shake.<TextView>findViewById(R.id.label).setText(R.string.vibration);
        TextView shakeValue = shake.findViewById(R.id.value);
        shakeValue.setText(vibrations()[Math.max(0, indexOf(VIBRATIONS, vibrate[0]))]);
        shake.setOnClickListener(view -> activity.choose(R.string.vibration, vibrations(),
                indexOf(VIBRATIONS, vibrate[0]), which -> {
                    vibrate[0] = VIBRATIONS[which];
                    shakeValue.setText(vibrations()[which]);
                }));
        form.addView(shake);

        MaterialSwitch sound = (MaterialSwitch) activity.getLayoutInflater().inflate(R.layout.row_switch, form, false);
        sound.setId(R.id.step_sound);
        sound.setText(R.string.step_sound);
        sound.setChecked(old != null && old.optBoolean("sound"));
        form.addView(sound);

        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(old == null ? R.string.step_new : R.string.step_change)
                .setView(form)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.save, (view, which) ->
                        saveSteps(all, index, Store.step(after[0], vibrate[0], sound.isChecked())));
        if (old != null) {
            dialog.setNeutralButton(R.string.delete, (view, which) -> {
                JSONObject before = Store.config(activity);
                saveSteps(all, index, null);
                activity.say(activity.getString(R.string.step_deleted)).setAction(R.string.undo, undo -> {
                    Store.save(activity, before);
                    activity.draw();
                });
            });
        }
        dialog.show();
    }

    private static int lastAfter(JSONArray steps) {
        return steps.optJSONObject(steps.length() - 1).optInt("after");
    }

    /** Puts the step in place of the one at the index, or adds it at -1. Without a step, that one goes. */
    private void saveSteps(JSONArray all, int index, JSONObject step) {
        JSONArray steps = new JSONArray();
        for (int i = 0; i < all.length(); i++) {
            if (i != index) {
                steps.put(all.optJSONObject(i));
            }
        }
        if (step != null) {
            steps.put(step);
        }
        activity.change("steps", steps);
    }

    /** Looks for a newer version now. The updater does so by itself only while the app is closed. */
    private void update() {
        if (update == R.string.update_looking) {
            return;
        }
        update = R.string.update_looking;
        UpdateNow.check(activity, state -> {
            update = state == UpdateNow.INSTALLING ? R.string.update_installing : 0;
            if (state == UpdateNow.INSTALLING) {
                return; // Android closes the app, or asks in a notification
            }
            activity.say(activity.getString(state == UpdateNow.NEWEST ? R.string.update_newest
                    : state == UpdateNow.OFF ? R.string.update_off : R.string.update_failed));
        });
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
        toggle(label, checked -> activity.change(key, checked), value);
    }

    /** Changes one thing in a group of the settings, such as the gesture of one answer. */
    private void within(String group, String key, Object value) {
        JSONObject all = Store.config(activity).optJSONObject(group);
        try {
            activity.change(group, (all == null ? new JSONObject() : all).put(key, value));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private String[] wheres() {
        return activity.getResources().getStringArray(R.array.timers_where);
    }

    private String[] gestures() {
        return activity.getResources().getStringArray(R.array.gestures);
    }

    /** What the acknowledging button says, when the routine doesn't say. */
    private void ackWords() {
        TextInputEditText edit = new TextInputEditText(activity);
        edit.setId(R.id.ack);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        edit.setHint(R.string.moved);
        edit.setText(Store.config(activity).optString("ack"));
        FrameLayout frame = new FrameLayout(activity);
        int padding = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        frame.setPadding(padding, 0, padding, 0);
        frame.addView(edit);
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.ack_says)
                .setMessage(R.string.ack_says_hint)
                .setView(frame)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.save, (dialog, which) ->
                        activity.change("ack", String.valueOf(edit.getText()).trim()))
                .show();
    }

    private void toggle(int label, java.util.function.Consumer<Boolean> change, Supplier<Boolean> value) {
        MaterialSwitch toggle = (MaterialSwitch) activity.getLayoutInflater().inflate(R.layout.row_switch, rows, false);
        toggle.setText(label);
        toggle.setTag(activity.getString(label));
        toggle.setOnCheckedChangeListener((view, checked) -> {
            if (checked != value.get()) {
                change.accept(checked);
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
        int margin = rows == list ? 0 : dp(16);
        params.setMargins(margin, margin / 2, margin, 0);
        rows.addView(button, new android.widget.LinearLayout.LayoutParams(params));
        return button;
    }

    private String time(int minutes) {
        return time(activity, minutes);
    }

    static String time(android.content.Context activity, int minutes) {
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

    private String[] musics() {
        return new String[] {activity.getString(R.string.music_pause), activity.getString(R.string.music_lower),
            activity.getString(R.string.music_mix)};
    }

    private String[] vibrations() {
        return new String[] {activity.getString(R.string.vibrate_erratic), activity.getString(R.string.vibrate_strong), activity.getString(R.string.vibrate_gentle),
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
