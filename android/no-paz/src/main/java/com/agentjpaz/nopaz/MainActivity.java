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
import androidx.core.view.GravityCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.navigation.NavigationView;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.android.material.slider.Slider;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The app: four pages to swipe between (the nudges, the timers, the score, the settings), and a drawer that lists
 * them. This class has the first two pages; ScorePage and SettingsPage have the others.
 */
public final class MainActivity extends AppCompatActivity {
    static final String START = "com.agentjpaz.nopaz.START";
    static final int[] HOURS = {1, 2, 4, 8, 12, 0};
    private static final int[] PAGES = {R.layout.page_nudges, R.layout.page_timers, R.layout.page_score, R.layout.page_settings};
    private static final int[] PAGE_ITEMS = {R.id.page_nudges, R.id.page_timers, R.id.page_score, R.id.page_settings};
    private static final int[] PAGE_NAMES = {R.string.keep_moving, R.string.timers, R.string.score, R.string.settings};
    static final int SCORE = 2;
    static final int SETTINGS = 3;
    private static final int COLUMNS = 3;
    private static final long TICK = 250;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    private Runnable waiting; // what to do once notifications are allowed
    private String drawn; // the timers on the screen, as saved
    private JSONObject icons;
    private final View[] pages = new View[PAGES.length];
    private SettingsPage settings;
    private ScorePage score;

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
        ViewPager2 pager = findViewById(R.id.pager);
        for (int i = 0; i < PAGES.length; i++) {
            pages[i] = getLayoutInflater().inflate(PAGES[i], pager, false);
        }
        int bottom = pages[0].getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, 0);
            for (View page : pages) {
                page.setPadding(page.getPaddingLeft(), page.getPaddingTop(), page.getPaddingRight(), bottom + bars.bottom);
            }
            return WindowInsetsCompat.CONSUMED;
        });

        // The pages are made here, not by the pager, so that they are all there from the start.
        pager.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int page) {
                return new RecyclerView.ViewHolder(pages[page]) {};
            }

            @Override
            public void onBindViewHolder(RecyclerView.ViewHolder holder, int page) {}

            @Override
            public int getItemViewType(int page) {
                return page;
            }

            @Override
            public int getItemCount() {
                return pages.length;
            }
        });
        pager.setOffscreenPageLimit(pages.length - 1);
        new TabLayoutMediator(this.<TabLayout>findViewById(R.id.tabs), pager,
                (tab, page) -> tab.setText(PAGE_NAMES[page])).attach();

        DrawerLayout drawer = findViewById(R.id.drawer);
        NavigationView menu = findViewById(R.id.drawer_menu);
        this.<MaterialToolbar>findViewById(R.id.toolbar)
                .setNavigationOnClickListener(view -> drawer.openDrawer(GravityCompat.START));
        menu.getMenu().findItem(R.id.pin)
                .setVisible(getSystemService(AppWidgetManager.class).isRequestPinAppWidgetSupported());
        menu.setCheckedItem(PAGE_ITEMS[0]);
        menu.setNavigationItemSelectedListener(item -> {
            drawer.closeDrawer(GravityCompat.START);
            return menu(item);
        });
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int page) {
                menu.setCheckedItem(PAGE_ITEMS[page]);
            }
        });
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (drawer.isDrawerOpen(GravityCompat.START)) {
                    drawer.closeDrawer(GravityCompat.START);
                } else if (pager.getCurrentItem() > 0) {
                    pager.setCurrentItem(0);
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });
        RecyclerView grid = find(R.id.presets);
        grid.setLayoutManager(new GridLayoutManager(this, COLUMNS));
        grid.setAdapter(tiles);
        new ItemTouchHelper(drag).attachToRecyclerView(grid);
        Routines.arm(this);
        settings = new SettingsPage(this, find(R.id.settings));
        score = new ScorePage(this, find(R.id.score));

        Slider minutes = find(R.id.minutes);
        minutes.addOnChangeListener((slider, value, byUser) -> {
            if (byUser) {
                change("minutes", Math.round(value));
                Nudges.retime(this);
                draw();
            }
        });
        find(R.id.hours).setOnClickListener(view -> choose(R.string.stop_after, "hours", HOURS, Store.hours(this)));
        find(R.id.ring).setOnClickListener(view -> pager.setCurrentItem(SETTINGS)); // the steps are in the settings
        find(R.id.start).setOnClickListener(view -> startNudges());
        this.<AnswerButton>find(R.id.moved).onDone(() -> answer(Answers.ACK));
        this.<AnswerButton>find(R.id.snooze).onDone(() -> answer(Answers.SNOOZE));
        this.<AnswerButton>find(R.id.stop).onDone(() -> answer(Answers.STOP));
        this.<AnswerButton>find(R.id.snooze).colors(getColor(R.color.blue), getColor(R.color.background));
        this.<AnswerButton>find(R.id.stop).colors(getColor(R.color.muted), getColor(R.color.background));
        find(R.id.add).setOnClickListener(view -> TimerSheet.show(this, -1));
        this.<TextView>find(R.id.version).setText(getString(R.string.version, BuildConfig.VERSION_NAME));
        draw();
        if (state == null) {
            handle(getIntent());
        }
    }

    /** An answer from a button on the screen or a volume button. */
    void answer(String answer) {
        boolean snoozes = answer.equals(Answers.SNOOZE) && Nudges.waiting(this) && !Nudges.snoozed(this);
        Answers.run(this, answer);
        if (answer.equals(Answers.ACK)) {
            say(getString(Nudges.running(this) ? R.string.moved_again : R.string.moved_done));
        } else if (snoozes && Nudges.snoozed(this)) {
            say(getString(R.string.snoozed, seconds(Answers.snooze(this))));
        }
        draw();
    }

    /** While a nudge waits, the volume buttons answer it, as the settings say. */
    @Override
    public boolean onKeyDown(int code, android.view.KeyEvent event) {
        boolean up = code == android.view.KeyEvent.KEYCODE_VOLUME_UP;
        if ((up || code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) && Nudges.waiting(this)
                && !Answers.key(this, up).equals(Answers.NONE)) {
            if (event.getRepeatCount() == 0) {
                answer(Answers.key(this, up));
            }
            return true;
        }
        return super.onKeyDown(code, event);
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
        show(R.id.dial, running);
        show(R.id.start, !running);
        show(R.id.stop, running);
        boolean waiting = Nudges.waiting(this);
        show(R.id.moved, running || waiting);
        show(R.id.snooze, waiting);
        this.<AnswerButton>find(R.id.moved).set(Answers.ack(this), Answers.gesture(this, Answers.ACK));
        this.<AnswerButton>find(R.id.snooze).set(Nudges.snoozed(this) ? getString(R.string.snooze_more)
                : getString(R.string.snooze), Answers.gesture(this, Answers.SNOOZE));
        this.<AnswerButton>find(R.id.stop).set(getString(R.string.stop), Answers.gesture(this, Answers.STOP));

        text(R.id.every, getString(R.string.every, minutes));
        this.<Slider>find(R.id.minutes).setValue(minutes);
        text(R.id.hours_value, hours(Store.hours(this)));
        int steps = Store.steps(this).length();
        text(R.id.ring_value, steps == 0 ? getString(R.string.nothing)
                : getResources().getQuantityString(R.plurals.steps, steps, steps));
        if (running) {
            long left = Math.max(0, Nudges.next(this) - Nudges.clock.millis());
            long seconds = (left + 999) / 1000;
            text(R.id.big, seconds < 3600 ? String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
                    : String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60));
            boolean held = Nudges.held(this);
            show(R.id.badge, held);
            show(R.id.ghost, held);
            find(R.id.arc).setVisibility(held ? View.INVISIBLE : View.VISIBLE);
            this.<TextView>find(R.id.big).setTextColor(getColor(held ? R.color.blue_light : R.color.text));
            text(R.id.until, !held ? getString(R.string.until_you_move) : getString(R.string.quiet_until,
                    android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date(Nudges.next(this)))));
            this.<CircularProgressIndicator>find(R.id.arc)
                    .setProgressCompat((int) Math.min(1000, left * 1000 / Nudges.interval(this)), false);
        }
        int nudges = Nudges.today(this, "nudges");
        int moved = Nudges.today(this, "moved");
        text(R.id.today, nudges + moved == 0 ? getString(R.string.no_moves)
                : getString(R.string.today, times(nudges), times(moved)));
        String routine = Routines.running(this);
        text(R.id.title, routine == null ? getString(R.string.keep_moving) : routine);
        drawRoutines();
        drawTimers();
        settings.draw();
        score.draw();
        drawRunning();
    }

    /** The app's own timers that run or ring, above the tiles. A tap stops one. */
    private void drawRunning() {
        text(R.id.hint, getString(Timers.own(this) ? R.string.timers_hint_own : R.string.timers_hint));
        JSONArray timers = Timers.all(this);
        android.widget.LinearLayout list = find(R.id.running);
        StringBuilder which = new StringBuilder();
        for (int i = 0; i < timers.length(); i++) {
            which.append(timers.optJSONObject(i).optInt("id")).append(',');
        }
        if (!which.toString().equals(list.getTag())) {
            list.setTag(which.toString());
            list.removeAllViews();
            for (int i = 0; i < timers.length(); i++) {
                JSONObject timer = timers.optJSONObject(i);
                View row = getLayoutInflater().inflate(R.layout.row_setting, list, false);
                row.<TextView>findViewById(R.id.label).setText(timer.optString("label"));
                row.setContentDescription(getString(R.string.timer_stop, timer.optString("label")));
                row.setOnClickListener(view -> {
                    Timers.stop(this, timer.optInt("id"));
                    say(getString(R.string.timer_stopped, timer.optString("label")));
                    draw();
                });
                list.addView(row);
            }
            find(R.id.running_card).setVisibility(timers.length() == 0 ? View.GONE : View.VISIBLE);
        }
        for (int i = 0; i < timers.length() && i < list.getChildCount(); i++) {
            JSONObject timer = timers.optJSONObject(i);
            TextView value = list.getChildAt(i).findViewById(R.id.value);
            String text = timer.optBoolean("done") || timer.optLong("ends") <= Nudges.clock.millis()
                    ? getString(R.string.timer_rings) : Timers.left(timer.optLong("ends") - Nudges.clock.millis());
            if (!text.contentEquals(value.getText())) {
                value.setText(text);
            }
        }
    }

    /** The timers on the screen, in their order. */
    private final List<JSONObject> timers = new ArrayList<>();

    private final RecyclerView.Adapter<RecyclerView.ViewHolder> tiles = new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
            return new RecyclerView.ViewHolder(getLayoutInflater().inflate(R.layout.item_timer, parent, false)) {};
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            JSONObject preset = timers.get(position);
            View tile = holder.itemView;
            String label = preset.optString("label");
            int seconds = preset.optInt("seconds");
            tile.<ImageView>findViewById(R.id.icon).setImageBitmap(PazWidget.icon(MainActivity.this, icons,
                    preset.optString("icon"), 28, TimerSheet.color(preset.optString("color"))));
            tile.<TextView>findViewById(R.id.label).setText(label);
            tile.<TextView>findViewById(R.id.length).setText(ClockApp.length(seconds));
            tile.setContentDescription(getString(R.string.start_timer, label, ClockApp.length(seconds)));
            tile.setOnClickListener(view -> {
                Timers.start(MainActivity.this, label, seconds);
                draw();
            });
        }

        @Override
        public int getItemCount() {
            return timers.size();
        }
    };

    /** A long press picks a tile up. Let go where it was, and its sheet opens; drag it, and it moves there. */
    private final ItemTouchHelper.Callback drag = new ItemTouchHelper.Callback() {
        private int from = -1;

        @Override
        public int getMovementFlags(RecyclerView list, RecyclerView.ViewHolder tile) {
            return makeMovementFlags(
                    ItemTouchHelper.UP | ItemTouchHelper.DOWN | ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT, 0);
        }

        @Override
        public void onSelectedChanged(RecyclerView.ViewHolder tile, int state) {
            if (state == ItemTouchHelper.ACTION_STATE_DRAG && tile != null) {
                from = tile.getBindingAdapterPosition();
                tile.itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                tile.itemView.setAlpha(0.85f);
            }
        }

        @Override
        public boolean onMove(RecyclerView list, RecyclerView.ViewHolder tile, RecyclerView.ViewHolder target) {
            int to = target.getBindingAdapterPosition();
            timers.add(to, timers.remove(tile.getBindingAdapterPosition()));
            tiles.notifyItemMoved(tile.getBindingAdapterPosition(), to);
            return true;
        }

        @Override
        public void clearView(RecyclerView list, RecyclerView.ViewHolder tile) {
            super.clearView(list, tile);
            tile.itemView.setAlpha(1);
            int to = tile.getBindingAdapterPosition();
            int was = from;
            from = -1;
            if (was < 0 || to < 0) {
                return;
            }
            dropped(was, to);
        }

        @Override
        public void onSwiped(RecyclerView.ViewHolder tile, int direction) {}
    };

    /** A tile was let go: at its own place its sheet opens, elsewhere the new order is saved. */
    void dropped(int from, int to) {
        if (from == to) {
            TimerSheet.show(this, to);
            return;
        }
        try {
            Store.save(this, Store.config(this).put("presets", new JSONArray(timers)));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        drawn = Store.presets(this).toString(); // the tiles are in this order already
        say(getString(to < 3 ? R.string.now_number_widget : R.string.now_number, to + 1));
    }

    /** As a drag does: the tile at one place goes to another. */
    void moveTimer(int from, int to) {
        timers.add(to, timers.remove(from));
        tiles.notifyItemMoved(from, to);
        dropped(from, to);
    }

    private void drawTimers() {
        JSONArray presets = Store.presets(this);
        if (presets.toString().equals(drawn)) {
            return; // new views under a finger would lose its tap
        }
        drawn = presets.toString();
        timers.clear();
        for (int i = 0; i < presets.length(); i++) {
            timers.add(presets.optJSONObject(i));
        }
        tiles.notifyDataSetChanged();
        show(R.id.hint, presets.length() > 0);
    }

    /** A view on any of the pages, or around them. */
    <T extends View> T find(int id) {
        for (View page : pages) {
            T view = page == null ? null : page.findViewById(id);
            if (view != null) {
                return view;
            }
        }
        return findViewById(id);
    }

    private boolean menu(MenuItem item) {
        for (int page = 0; page < PAGE_ITEMS.length; page++) {
            if (item.getItemId() == PAGE_ITEMS[page]) {
                this.<ViewPager2>findViewById(R.id.pager).setCurrentItem(page);
                return true;
            }
        }
        if (item.getItemId() == R.id.test) {
            whenAllowed(() -> {
                Nudges.test(this);
                int seconds = Store.ring(this);
                say(seconds > 0 ? getString(R.string.test_sent, seconds(seconds)) : getString(R.string.test_sent_silent));
            });
        } else if (item.getItemId() == R.id.tile) {
            addTile();
        } else {
            getSystemService(AppWidgetManager.class).requestPinAppWidget(PazWidget.name(this), null, null);
        }
        return false; // not a page, so it isn't checked
    }

    /** Asks Android to put the timer tile in Quick Settings. Before Android 13 only the person can, so it says how. */
    private void addTile() {
        if (android.os.Build.VERSION.SDK_INT < 33) {
            say(getString(R.string.tile_by_hand));
            return;
        }
        try {
            getSystemService(android.app.StatusBarManager.class).requestAddTileService(
                    new android.content.ComponentName(this, TimerTile.class), getString(R.string.tile),
                    android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_timer), getMainExecutor(),
                    result -> {
                        if (result == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED
                                || result == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                            say(getString(R.string.tile_added));
                        }
                    });
        } catch (RuntimeException e) {
            say(getString(R.string.tile_by_hand));
        }
    }

    /** One of a few values for a setting, in a dialog. */
    void choose(int title, String key, int[] values, int now) {
        String[] names = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            names[i] = key.equals("hours") ? hours(values[i]) : key.equals("ringFor") ? ringFor(values[i]) : seconds(values[i]);
        }
        choose(title, names, indexOf(values, now), which -> change(key, values[which]));
    }

    void choose(int title, String[] names, int checked, java.util.function.IntConsumer chosen) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setSingleChoiceItems(names, checked, (dialog, which) -> {
                    dialog.dismiss();
                    chosen.accept(which);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static int indexOf(int[] values, int value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == value) {
                return i;
            }
        }
        return -1;
    }

    void change(String key, Object value) {
        try {
            Store.save(this, Store.config(this).put(key, value));
        } catch (JSONException e) {
            throw new IllegalStateException(e); // these can always be put
        }
        draw();
    }

    String hours(int hours) {
        return hours == 0 ? getString(R.string.no_end) : getResources().getQuantityString(R.plurals.hours, hours, hours);
    }

    /** "45 seconds", "2 minutes", or "Never" for none. */
    String seconds(int seconds) {
        if (seconds == 0) {
            return getString(R.string.never);
        }
        return seconds % 60 == 0 ? getResources().getQuantityString(R.plurals.some_minutes, seconds / 60, seconds / 60)
                : getString(R.string.seconds, seconds);
    }

    String ringFor(int seconds) {
        return seconds == 0 ? getString(R.string.until_moved) : seconds(seconds);
    }

    private String times(int count) {
        return getResources().getQuantityString(R.plurals.times, count, count);
    }

    private void show(int id, boolean visible) {
        find(id).setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void text(int id, String text) {
        TextView view = find(id);
        if (!text.contentEquals(view.getText())) {
            view.setText(text);
        }
    }

    Snackbar say(String text) {
        Snackbar bar = Snackbar.make(findViewById(R.id.root), text, Snackbar.LENGTH_LONG);
        bar.show();
        return bar;
    }

    /** Starts the routine, and says so. */
    void startRoutine(int index) {
        whenAllowed(() -> {
            Routines.start(this, index);
            JSONObject routine = Routines.all(this).optJSONObject(index);
            int hours = Store.hours(this);
            say(getString(R.string.routine_on, routine.optString("name"), Store.minutes(this),
                    hours == 0 ? getString(R.string.until_stopped) : getString(R.string.for_hours, hours(hours))));
            draw();
        });
    }

    private String routinesDrawn;

    /** The routines as chips: the one that runs is checked. */
    private void drawRoutines() {
        JSONArray routines = Routines.all(this);
        String running = Routines.running(this);
        String now = routines + " " + running;
        if (now.equals(routinesDrawn)) {
            return;
        }
        routinesDrawn = now;
        ViewGroup chips = find(R.id.routines);
        chips.removeAllViews();
        for (int i = 0; i < routines.length(); i++) {
            String name = routines.optJSONObject(i).optString("name");
            Chip chip = (Chip) getLayoutInflater().inflate(R.layout.item_routine, chips, false);
            chip.setText(name);
            chip.setChecked(name.equals(running));
            int index = i;
            chip.setOnClickListener(view -> {
                routinesDrawn = null; // a tap checks it, also when notifications must be allowed first
                startRoutine(index);
                draw();
            });
            chip.setOnLongClickListener(view -> {
                RoutineDialog.show(this, index);
                return true;
            });
            chips.addView(chip);
        }
        ((View) chips.getParent()).setVisibility(routines.length() == 0 ? View.GONE : View.VISIBLE);
    }

    private void startNudges() {
        whenAllowed(() -> {
            Nudges.start(this);
            Store.prefs(this).edit().remove("routine").apply(); // as the settings are now, not a routine
            draw();
        });
    }

    /** Does it once nudges can be seen, asking for that first if need be. */
    void whenAllowed(Runnable action) {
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
