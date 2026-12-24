package com.agentjpaz.nopaz;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.webkit.WebViewAssetLoader;

import org.json.JSONException;

/** The web app's page, from the app's own files, with the phone behind it (window.NoPaz). */
public final class MainActivity extends ComponentActivity {
    static final String START = "com.agentjpaz.nopaz.START";
    // Android keeps this name for apps' own files. A real https address lets the page load modules.
    private static final String PAGE = "https://appassets.androidplatform.net/index.html";

    private WebView web;
    private Runnable waiting; // what to do once notifications are allowed
    private final OnBackPressedCallback closeDialog = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            web.evaluateJavascript("document.querySelector('dialog[open]')?.close()", null);
        }
    };

    static PendingIntent open(Context context) {
        return PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    @SuppressLint("SetJavaScriptEnabled")
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        web.setBackgroundColor(getColor(R.color.background));
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.addJavascriptInterface(new Phone(), "NoPaz");
        WebViewAssetLoader files = new WebViewAssetLoader.Builder()
                .addPathHandler("/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return files.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true; // there is only the one page
            }
        });
        setContentView(web);
        // Android draws the app behind the system bars, so keep the page out from under them.
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content), (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        getOnBackPressedDispatcher().addCallback(this, closeDialog);
        web.loadUrl(PAGE);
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
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }

    private void handle(Intent intent) {
        if (START.equals(intent.getAction())) {
            startNudges();
        }
    }

    private void startNudges() {
        whenAllowed(() -> Nudges.start(this));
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

    /** What the page can ask for. Called on a thread of the web view. */
    private final class Phone {
        @JavascriptInterface
        public String load() throws JSONException {
            return Nudges.state(MainActivity.this).toString();
        }

        @JavascriptInterface
        public void save(String config) throws JSONException {
            Store.save(MainActivity.this, config);
            PazWidget.refresh(MainActivity.this);
        }

        @JavascriptInterface
        public void start() {
            runOnUiThread(MainActivity.this::startNudges);
        }

        @JavascriptInterface
        public void stop() {
            Nudges.stop(MainActivity.this);
        }

        @JavascriptInterface
        public void moved() {
            Nudges.moved(MainActivity.this);
        }

        @JavascriptInterface
        public void test() {
            runOnUiThread(() -> whenAllowed(() -> Nudges.test(MainActivity.this)));
        }

        @JavascriptInterface
        public void timer(String label, int seconds) {
            runOnUiThread(() -> ClockApp.start(MainActivity.this, label, seconds));
        }

        @JavascriptInterface
        public void dialog(boolean open) {
            runOnUiThread(() -> closeDialog.setEnabled(open));
        }

        @JavascriptInterface
        public boolean canPin() {
            return getSystemService(AppWidgetManager.class).isRequestPinAppWidgetSupported();
        }

        @JavascriptInterface
        public void pin() {
            getSystemService(AppWidgetManager.class).requestPinAppWidget(PazWidget.name(MainActivity.this), null, null);
        }

        @JavascriptInterface
        public String version() {
            return BuildConfig.VERSION_NAME;
        }

        @JavascriptInterface
        public void sound() {
            Nudges.notifications(MainActivity.this); // the channel must exist
            startActivity(new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                    .putExtra(Settings.EXTRA_CHANNEL_ID, Nudges.CHANNEL));
        }
    }
}
