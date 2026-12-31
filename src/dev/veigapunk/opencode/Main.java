package dev.veigapunk.opencode;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.service.notification.StatusBarNotification;
import android.util.Base64;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.HttpAuthHandler;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The one screen: OpenCode's own web interface, served by the agent on this phone. */
public final class Main extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static final Pattern RGB = Pattern.compile("rgba?\\((\\d+), (\\d+), (\\d+)");
    private static final String ROUTE = "route", ALERT = "alert", ALERT_ROUTE = "alertRoute", ALERTS = "alerts";
    private static final String DOWNLOAD = "download", EXPORT = "export-", TMP = ".tmp";
    private static final int PICK = 1, SAVE = 2;
    /** The agent's own notification is 1. */
    private static final AtomicInteger alerts = new AtomicInteger(1);

    private SharedPreferences options;
    private FrameLayout root;
    private LinearLayout start;
    private ImageView mark;
    private ProgressBar progress;
    private ScrollView scroll;
    private TextView headline, log, again, copy, knob;
    private boolean dark;
    /** The colour that paint() was last given. */
    private int painted;
    /** Read by the page's thread. */
    private volatile boolean visible, focused;
    private Page web;
    private final AtomicInteger backs = new AtomicInteger();
    private String loaded, route, alertRoute, download;
    private int pendingAlert;
    private boolean pageReady, pageShown;
    private ValueCallback<Uri[]> picker;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        options = Options.of(this);
        if (state != null) {
            route = state.getString(ROUTE);
            pendingAlert = state.getInt(ALERT, 0);
            alertRoute = state.getString(ALERT_ROUTE);
            download = state.getString(DOWNLOAD);
        }
        Intent intent = getIntent();
        if (intent != null && intent.getIntExtra(ALERT, 0) > 0) {
            pendingAlert = intent.getIntExtra(ALERT, 0);
            alertRoute = intent.getStringExtra(ALERT_ROUTE);
            intent.removeExtra(ALERT);
            intent.removeExtra(ALERT_ROUTE);
        }
        prune();
        root = new FrameLayout(this);
        root.addView(start = start());
        root.addView(knob = knob());
        setContentView(root);
        dark = Options.dark(this);
        paint(getColor(dark ? R.color.dark : R.color.light));
        apply();
        options.registerOnSharedPreferenceChangeListener(this);
        Agent.listener = this::render;
        launch();
        render();
    }

    private void launch() {
        if (!Agent.stopping) startForegroundService(new Intent(this, Agent.class));
    }

    /** Leftover exports from a picker that was never answered. Keeps the one this screen may still save. */
    private void prune() {
        File[] files = getCacheDir().listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.getName().startsWith(EXPORT) && file.getName().endsWith(TMP)
                    && (download == null || !file.getPath().equals(download))) file.delete();
        }
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** What shows while there is no page: the mark, what the agent is doing, and its last words if it stopped. */
    private LinearLayout start() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(24), dp(32), dp(24), dp(24));

        mark = new ImageView(this);
        mark.setImageResource(R.drawable.logo);
        view.addView(mark, new LinearLayout.LayoutParams(dp(40), dp(50)));

        headline = new TextView(this);
        headline.setTypeface(Options.font(this));
        headline.setTextSize(15);
        headline.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams below = new LinearLayout.LayoutParams(-2, -2);
        below.topMargin = dp(24);
        view.addView(headline, below);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        below = new LinearLayout.LayoutParams(dp(120), -2);
        below.topMargin = dp(12);
        view.addView(progress, below);

        // The buttons come before the log, so that a long log takes the room that is left and scrolls in it.
        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.CENTER);
        again = button("Start again");
        again.setOnClickListener(button -> launch());
        copy = button("Copy log");
        copy.setOnClickListener(button -> {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("OpenCode log", log.getText()));
            // Android 13 and newer show their own note that something was copied.
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
        });
        buttons.addView(again);
        LinearLayout.LayoutParams beside = new LinearLayout.LayoutParams(-2, -2);
        beside.leftMargin = dp(10);
        buttons.addView(copy, beside);
        below = new LinearLayout.LayoutParams(-2, -2);
        below.topMargin = dp(20);
        view.addView(buttons, below);

        log = new TextView(this);
        log.setTypeface(Options.font(this));
        log.setTextSize(11);
        log.setLineSpacing(0, 1.25f);
        log.setTextIsSelectable(true);
        log.setPadding(dp(14), dp(12), dp(14), dp(12));
        scroll = new ScrollView(this);
        scroll.setClipToOutline(true);
        scroll.addView(log);
        below = new LinearLayout.LayoutParams(-1, -2);
        below.topMargin = dp(24);
        view.addView(scroll, below);
        return view;
    }

    private TextView button(String label) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTypeface(Options.font(this));
        view.setTextSize(13);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(48));
        view.setPadding(dp(18), 0, dp(18), 0);
        view.setFocusable(true);
        return view;
    }

    private void render() {
        boolean running = Agent.url != null, failed = Agent.error != null, detail = failed && Agent.log != null;
        start.setVisibility(running && pageShown ? View.GONE : View.VISIBLE);
        headline.setText(Agent.stopping ? "Stopping OpenCode" : failed ? Agent.error : "Starting OpenCode");
        progress.setVisibility(failed ? View.GONE : View.VISIBLE);
        scroll.setVisibility(detail ? View.VISIBLE : View.GONE);
        log.setText(detail ? Agent.log : "");
        if (detail) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        again.setVisibility(failed ? View.VISIBLE : View.GONE);
        copy.setVisibility(detail ? View.VISIBLE : View.GONE);
        if (!running) {
            close();
        } else if (web == null || !Agent.url.equals(loaded)) {
            open();
        }
        apply();
        // While sessions work, and a moment after, the page keeps up with them behind other apps too.
        root.removeCallbacks(rest);
        if (web != null && Agent.working > 0) web.awake(true);
        else root.postDelayed(rest, 15_000);
    }

    private final Runnable rest = () -> {
        if (web != null && Agent.working == 0) web.awake(false);
    };

    /**
     * Android freezes a page that is not on screen. This one can stay awake, so that it sees a session finish
     * or ask for something, and can say so in a notification.
     */
    private static final class Page extends WebView {
        private boolean awake;

        Page(Context context) {
            super(context);
        }

        void awake(boolean on) {
            if (awake == on) return;
            awake = on;
            super.onWindowVisibilityChanged(on ? VISIBLE : getWindowVisibility());
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(awake ? VISIBLE : visibility);
        }
    }

    /** The settings button, drawn with the gear of the bundled font. It can be dragged out of the way. */
    private TextView knob() {
        TextView view = new TextView(this);
        view.setText("\uf013");
        view.setTypeface(Options.font(this));
        view.setTextSize(16);
        view.setGravity(Gravity.CENTER);
        view.setContentDescription("Settings");
        // For a keyboard, a switch or a screen reader, which do not go through the touches below.
        view.setFocusable(true);
        view.setOnClickListener(button -> startActivity(new Intent(this, Options.class)));
        int size = dp(48), edge = dp(6);
        view.setLayoutParams(new FrameLayout.LayoutParams(size, size));
        int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        float[] start = new float[2];
        boolean[] dragging = new boolean[1];
        view.setOnTouchListener((button, event) -> {
            float x = event.getRawX(), y = event.getRawY();
            int width = root.getWidth() - size - 2 * edge, height = root.getHeight() - size - 2 * edge;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    start[0] = x - button.getX();
                    start[1] = y - button.getY();
                    dragging[0] = false;
                    button.getBackground().setHotspot(event.getX(), event.getY());
                    button.setPressed(true);
                    break;
                case MotionEvent.ACTION_MOVE:
                    float left = edge + Math.max(0, Math.min(width, x - start[0] - edge));
                    float top = edge + Math.max(0, Math.min(height, y - start[1] - edge));
                    if (!dragging[0] && Math.hypot(left - button.getX(), top - button.getY()) < slop) break;
                    dragging[0] = true;
                    button.setPressed(false);
                    button.setX(left);
                    button.setY(top);
                    break;
                case MotionEvent.ACTION_UP:
                    button.setPressed(false);
                    if (!dragging[0]) {
                        button.performClick();
                    } else if (width > 0 && height > 0) {
                        options.edit().putFloat("knobX", (button.getX() - edge) / width)
                                .putFloat("knobY", (button.getY() - edge) / height).apply();
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    button.setPressed(false);
                    break;
            }
            return true;
        });
        // Top right by default, where OpenCode's tab bar is empty.
        root.addOnLayoutChangeListener((layout, l, t, r, b, ol, ot, or, ob) -> {
            view.setX(edge + options.getFloat("knobX", 1) * (r - l - size - 2 * edge));
            view.setY(edge + options.getFloat("knobY", 0) * (b - t - size - 2 * edge));
        });
        return view;
    }

    private static Drawable shape(int color, int ripple, float radius) {
        GradientDrawable fill = new GradientDrawable();
        if (radius < 0) fill.setShape(GradientDrawable.OVAL);
        else fill.setCornerRadius(radius);
        fill.setColor(color);
        return ripple == 0 ? fill : new RippleDrawable(ColorStateList.valueOf(ripple), fill, null);
    }

    /** Colours everything outside the page like the page's own background. */
    private void paint(int background) {
        painted = background;
        boolean light = Color.luminance(background) > 0.5;
        int ink = light ? 0xFF202020 : 0xFFEDEDED, muted = light ? 0xFF6F6F6F : 0xFFA0A0A0;
        int tint = light ? 0x14000000 : 0x1FFFFFFF, ripple = light ? 0x22000000 : 0x33FFFFFF;
        getWindow().setStatusBarColor(background);
        getWindow().setNavigationBarColor(background);
        int bars = light ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0;
        if (options.getBoolean(Options.FULL, false)) {
            bars |= View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        }
        getWindow().getDecorView().setSystemUiVisibility(bars);
        root.setBackgroundColor(background);
        start.setBackgroundColor(background);
        if (web != null) web.setBackgroundColor(background);
        mark.setImageTintList(ColorStateList.valueOf(ink));
        headline.setTextColor(muted);
        progress.setIndeterminateTintList(ColorStateList.valueOf(muted));
        log.setTextColor(muted);
        scroll.setBackground(shape(light ? 0x0A000000 : 0x0FFFFFFF, 0, dp(10)));
        again.setTextColor(background);
        again.setBackground(shape(ink, light ? 0x33FFFFFF : 0x22000000, dp(22)));
        copy.setTextColor(ink);
        copy.setBackground(shape(tint, ripple, dp(22)));
        knob.setTextColor(muted);
        knob.setBackground(shape(tint, ripple, -1));
    }

    /** The settings that need no reload. */
    private void apply() {
        knob.setVisibility(options.getBoolean(Options.KNOB, true) ? View.VISIBLE : View.GONE);
        String awake = options.getString(Options.AWAKE, "never");
        boolean screen = awake.equals("always") || awake.equals("working") && Agent.working > 0;
        if (screen) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        String rotation = options.getString(Options.ROTATION, "phone");
        setRequestedOrientation(rotation.equals("portrait") ? ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
                : rotation.equals("landscape") ? ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        if (web != null) web.getSettings().setTextZoom(Integer.parseInt(options.getString(Options.ZOOM, "100")));
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences changed, String key) {
        apply();
        if (Options.FULL.equals(key)) paint(painted);
        // Since Android 11, clearing all settings at once reports no key.
        if (key == null || Options.PAGE.contains(key)) restyle();
    }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (Options.dark(this) != dark) restyle();
    }

    /** Theme, colours and fonts are read by the page when it loads. Several changes at once make one load. */
    private void restyle() {
        dark = Options.dark(this);
        paint(getColor(dark ? R.color.dark : R.color.light));
        root.removeCallbacks(reload);
        root.post(reload);
    }

    private final Runnable reload = () -> {
        if (web == null) return;
        pageReady = false;
        web.reload();
    };

    /** OpenCode's page, with one script added that runs before everything else in it. */
    private WebResourceResponse page(String url) throws IOException {
        HttpURLConnection server = (HttpURLConnection) new URL(url).openConnection();
        try {
            server.setRequestProperty("Authorization", "Basic " + Agent.token());
            server.setRequestProperty("Accept", "text/html");
            String type = server.getContentType();
            if (server.getResponseCode() != 200 || type == null || !type.startsWith("text/html")) return null;
            String html;
            try (InputStream body = server.getInputStream()) {
                html = new String(read(body), StandardCharsets.UTF_8);
            }
            int head = html.indexOf("<head>") + 6;
            if (head < 6) return null;
            html = html.substring(0, head) + "<script src=\"/android/prelude.js\"></script>" + html.substring(head);
            // The page's own policy stays in force. It allows scripts from the page's own address.
            Map<String, String> headers = new HashMap<>();
            String policy = server.getHeaderField("Content-Security-Policy");
            if (policy != null) headers.put("Content-Security-Policy", policy);
            return new WebResourceResponse("text/html", "utf-8", 200, "OK", headers,
                    new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
        } finally {
            server.disconnect();
        }
    }

    /** That script: the choices from the settings, handed to assets/web/prelude.js. */
    private InputStream prelude() throws IOException {
        String choices;
        try {
            choices = new JSONObject()
                    .put("theme", options.getString(Options.THEME, "dark"))
                    .put("scheme", Options.dark(this) ? "dark" : "light")
                    .put("palette", options.getString(Options.PALETTE, ""))
                    .put("fontInterface", options.getBoolean(Options.FONT_INTERFACE, true))
                    .put("fontCode", options.getBoolean(Options.FONT_CODE, true))
                    .put("fontTerminal", options.getBoolean(Options.FONT_TERMINAL, true)).toString();
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        choices = "(" + choices + ");\n";
        return new SequenceInputStream(getAssets().open("web/prelude.js"),
                new ByteArrayInputStream(choices.getBytes(StandardCharsets.UTF_8)));
    }

    private InputStream font(String name) throws IOException {
        switch (name) {
            case "regular": return getResources().openRawResource(R.font.mono_regular);
            case "bold": return getResources().openRawResource(R.font.mono_bold);
            case "italic": return getResources().openRawResource(R.font.mono_italic);
            case "bold_italic": return getResources().openRawResource(R.font.mono_bold_italic);
            default: throw new IOException(name);
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    /** What the page can ask of the app. The page calls these on a thread of its own. */
    private final class Bridge {
        @JavascriptInterface
        public void background(String css) {
            Matcher rgb = RGB.matcher(css);
            if (!rgb.find()) return;
            int color = Color.rgb(Integer.parseInt(rgb.group(1)), Integer.parseInt(rgb.group(2)),
                    Integer.parseInt(rgb.group(3)));
            runOnUiThread(() -> paint(color));
        }

        /** The page asks before it closes something for Back. False when the app has gone back by itself. */
        @JavascriptInterface
        public boolean back(int asked) {
            return backs.compareAndSet(asked, asked + 1);
        }

        /** Whether the page is the thing in front of the user. */
        @JavascriptInterface
        public boolean visible() {
            return visible && focused;
        }

        /** Whether the phone lets this app show notifications at all. */
        @JavascriptInterface
        public boolean alerts() {
            return alertsEnabled(Main.this);
        }

        /** OpenCode's own notifications, such as a finished session. Returns 0 when there is no need for one. */
        @JavascriptInterface
        public int alert(String title, String text, String target) {
            if (visible && focused) return 0;
            int id = alerts.incrementAndGet();
            NotificationManager manager = getSystemService(NotificationManager.class);
            NotificationChannel channel = new NotificationChannel(ALERTS, "Sessions", NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("When a session has finished or is waiting for you");
            manager.createNotificationChannel(channel);
            Intent open = new Intent(Main.this, Main.class).putExtra(ALERT, id);
            if (target != null && target.startsWith("/") && !target.startsWith("//")) {
                open.putExtra(ALERT_ROUTE, target);
            }
            Notification.Builder alert = new Notification.Builder(Main.this, ALERTS)
                    .setSmallIcon(R.drawable.status)
                    .setContentTitle(title)
                    .setContentIntent(PendingIntent.getActivity(Main.this, id, open,
                            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                    .setAutoCancel(true);
            if (!text.isEmpty()) alert.setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text));
            manager.notify(id, alert.build());
            return id;
        }

        @JavascriptInterface
        public void dismiss(int id) {
            if (id > 1) getSystemService(NotificationManager.class).cancel(id);
        }

        /** A file the page made, such as an exported session. The phone asks where to put it. */
        @JavascriptInterface
        public void save(String name, String type, String base64) {
            byte[] bytes;
            try {
                bytes = Base64.decode(base64, Base64.DEFAULT);
            } catch (IllegalArgumentException e) {
                toast("Could not save the file");
                return;
            }
            File file;
            try {
                file = File.createTempFile(EXPORT, TMP, getCacheDir());
                try (OutputStream out = new FileOutputStream(file)) {
                    out.write(bytes);
                }
            } catch (IOException | RuntimeException e) {
                toast("Could not save the file");
                return;
            }
            String path = file.getPath();
            runOnUiThread(() -> {
                Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(type.isEmpty() ? "application/octet-stream" : type)
                        .putExtra(Intent.EXTRA_TITLE, name);
                download = path;
                try {
                    startActivityForResult(create, SAVE);
                } catch (ActivityNotFoundException e) {
                    download = null;
                    file.delete();
                    Toast.makeText(Main.this, "No app on this phone can save files", Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    /** Whether session notifications can show, both for the app and for their channel. */
    static boolean alertsEnabled(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = manager.getNotificationChannel(ALERTS);
        return manager.areNotificationsEnabled()
                && (channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    private void toast(String message) {
        runOnUiThread(() -> Toast.makeText(Main.this, message, Toast.LENGTH_SHORT).show());
    }

    /** A notification was tapped: the page knows which session it was about while it is still loaded. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getIntExtra(ALERT, 0) > 0) {
            pendingAlert = intent.getIntExtra(ALERT, 0);
            alertRoute = intent.getStringExtra(ALERT_ROUTE);
            intent.removeExtra(ALERT);
            intent.removeExtra(ALERT_ROUTE);
            openAlert();
        }
    }

    /** Runs a pending notification once the page can answer it, and falls back to its saved session address. */
    private void openAlert() {
        if (pendingAlert == 0 || web == null || !pageReady || loaded == null) return;
        int id = pendingAlert;
        String target = alertRoute;
        pendingAlert = 0;
        alertRoute = null;
        WebView page = web;
        String origin = loaded;
        page.evaluateJavascript("!!(window.androidAlert && androidAlert(" + id + "))", handled -> {
            if ("true".equals(handled) || target == null || !target.startsWith("/") || target.startsWith("//")
                    || web != page) return;
            String url = Uri.parse(origin + target).buildUpon()
                    .appendQueryParameter("auth_token", Agent.token()).build().toString();
            page.loadUrl(url);
        });
    }

    private void open() {
        close();
        pageReady = false;
        loaded = Agent.url;
        web = new Page(this);
        web.setBackgroundColor(getColor(dark ? R.color.dark : R.color.light));
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setSupportMultipleWindows(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        // The page has its own dark theme. Without this, the WebView may darken a light page by itself.
        if (Build.VERSION.SDK_INT >= 29) settings.setForceDark(WebSettings.FORCE_DARK_OFF);
        // Only a build made for testing can be inspected from a computer.
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) WebView.setWebContentsDebuggingEnabled(true);
        web.addJavascriptInterface(new Bridge(), "android");
        web.setWebViewClient(new Pages());
        web.setWebChromeClient(new Windows());
        root.addView(web, 0, new ViewGroup.LayoutParams(-1, -1));
        web.requestFocus();
        apply();
        // A new install opens on its first project. After a restart, the page comes back where it was.
        Uri.Builder first = Uri.parse(loaded + (route == null ? "/" : route)).buildUpon();
        if (Agent.firstProject != null) {
            first.path("/" + Base64.encodeToString(Agent.firstProject.getBytes(),
                    Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING) + "/session").clearQuery().fragment(null);
        }
        Agent.firstProject = null;
        route = null;
        web.loadUrl(first.appendQueryParameter("auth_token", Agent.token()).toString());
    }

    /** Where the page is, without the address of the server, which can change, and without the password, which does. */
    private void remember() {
        String url = web == null ? null : web.getUrl();
        if (url == null || !url.startsWith(loaded + "/")) return;
        Uri here = Uri.parse(url);
        Uri.Builder kept = new Uri.Builder().encodedPath(here.getEncodedPath()).encodedFragment(here.getEncodedFragment());
        for (String name : here.getQueryParameterNames()) {
            if (!name.equals("auth_token")) kept.appendQueryParameter(name, here.getQueryParameter(name));
        }
        route = kept.toString();
    }

    private void close() {
        pageReady = pageShown = false;
        if (web == null) return;
        remember();
        root.removeView(web);
        web.destroy();
        web = null;
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        remember();
        state.putString(ROUTE, route);
        state.putInt(ALERT, pendingAlert);
        state.putString(ALERT_ROUTE, alertRoute);
        state.putString(DOWNLOAD, download);
    }

    private void browse(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException ignored) {
            // Nothing on this phone opens the link.
        }
    }

    private final class Pages extends WebViewClient {
        @Override
        public void onPageStarted(WebView view, String url, Bitmap icon) {
            if (view == web) pageReady = false;
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (view == web) {
                pageReady = pageShown = true;
                render();
                openAlert();
            }
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            if (request.getUrl().toString().startsWith(loaded + "/")) return false;
            browse(request.getUrl());
            return true;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            String path = uri.getPath();
            if (path == null || !uri.toString().startsWith(loaded + "/")) return null;
            try {
                if (request.isForMainFrame() && request.getMethod().equals("GET")) return page(uri.toString());
                if (path.equals("/android/prelude.js")) {
                    return new WebResourceResponse("text/javascript", "utf-8", prelude());
                }
                if (path.equals("/android/phone.css")) {
                    return new WebResourceResponse("text/css", "utf-8", getAssets().open("web/phone.css"));
                }
                if (path.startsWith("/android/font/")) {
                    return new WebResourceResponse("font/ttf", null, font(uri.getLastPathSegment()));
                }
            } catch (IOException missing) {
                // The server answers instead.
            }
            return null;
        }

        @Override
        public void onReceivedHttpAuthRequest(WebView view, HttpAuthHandler handler, String host, String realm) {
            // Only the agent's own origin can load here, and a wrong answer must not loop.
            if (host.startsWith("127.0.0.1") && handler.useHttpAuthUsernamePassword()) {
                handler.proceed(Agent.USER, Agent.password);
            } else {
                handler.cancel();
            }
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            close();
            render();
            return true;
        }
    }

    private final class Windows extends WebChromeClient {
        /** Links that open a new window, such as provider sign-in, go to the real browser. */
        @Override
        public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture, Message result) {
            WebView catcher = new WebView(Main.this);
            catcher.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView popup, WebResourceRequest request) {
                    browse(request.getUrl());
                    popup.post(popup::destroy);
                    return true;
                }
            });
            ((WebView.WebViewTransport) result.obj).setWebView(catcher);
            result.sendToTarget();
            return true;
        }

        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (picker != null) picker.onReceiveValue(null);
            picker = callback;
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
            // Show only what the page takes, when it says so in a way Android understands.
            String[] types = params.getAcceptTypes();
            boolean typed = types != null && types.length > 0;
            for (int i = 0; typed && i < types.length; i++) typed = types[i].indexOf('/') > 0;
            if (typed) pick.putExtra(Intent.EXTRA_MIME_TYPES, types);
            try {
                startActivityForResult(pick, PICK);
                return true;
            } catch (ActivityNotFoundException e) {
                picker = null;
                return false;
            }
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == SAVE) {
            String path = download;
            download = null;
            if (result != RESULT_OK || data == null || data.getData() == null) {
                if (path != null) new File(path).delete();
                return;
            }
            Uri uri = data.getData();
            new Thread(() -> {
                boolean saved = true;
                File file = path == null ? null : new File(path);
                try (InputStream in = file != null && file.isFile() ? new FileInputStream(file) : null;
                     OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (in == null || out == null) throw new IOException("Missing export");
                    byte[] buffer = new byte[8192];
                    for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
                } catch (IOException | RuntimeException e) {
                    saved = false;
                } finally {
                    if (file != null) file.delete();
                }
                String note = saved ? "Saved" : "Could not save the file";
                runOnUiThread(() -> Toast.makeText(this, note, Toast.LENGTH_SHORT).show());
            }, "save").start();
            return;
        }
        if (picker == null) return;
        Uri[] files = null;
        if (result == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                files = new Uri[data.getClipData().getItemCount()];
                for (int i = 0; i < files.length; i++) files[i] = data.getClipData().getItemAt(i).getUri();
            } else if (data.getData() != null) {
                files = new Uri[] {data.getData()};
            }
        }
        picker.onReceiveValue(files);
        picker = null;
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        // What the notifications said is on screen now.
        NotificationManager manager = getSystemService(NotificationManager.class);
        for (StatusBarNotification shown : manager.getActiveNotifications()) {
            if (ALERTS.equals(shown.getNotification().getChannelId())) manager.cancel(shown.getId());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        Agent.remind();
    }

    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        focused = has;
    }

    @Override
    protected void onStop() {
        visible = false;
        super.onStop();
    }

    /** Back closes a dialog or a menu of the page first, as it would in any app, then goes back, then leaves. */
    @Override
    public void onBackPressed() {
        if (web == null) {
            moveTaskToBack(true);
            return;
        }
        // The page and the app may both answer one Back, and only the first of them acts on it.
        int asked = backs.incrementAndGet();
        Runnable back = () -> {
            if (!backs.compareAndSet(asked, asked + 1)) return;
            if (web != null && web.canGoBack()) web.goBack();
            else moveTaskToBack(true);
        };
        // A page that is too busy to answer must not hold the user here.
        root.postDelayed(back, 1500);
        web.evaluateJavascript("!!(window.androidBack && androidBack(" + asked + "))", closed -> {
            root.removeCallbacks(back);
            if (!"true".equals(closed)) back.run();
        });
    }

    @Override
    protected void onDestroy() {
        Agent.listener = null;
        options.unregisterOnSharedPreferenceChangeListener(this);
        close();
        super.onDestroy();
    }
}
