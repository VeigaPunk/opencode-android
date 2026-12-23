package dev.veigapunk.opencode;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.util.Base64;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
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
import android.widget.TextView;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The one screen: OpenCode's own web interface, served by the agent on this phone. */
public final class Main extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static final Pattern RGB = Pattern.compile("rgba?\\((\\d+), (\\d+), (\\d+)");

    private SharedPreferences options;
    private FrameLayout root;
    private TextView status, knob;
    private boolean dark;
    private WebView web;
    private String loaded;
    private ValueCallback<Uri[]> picker;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        options = Options.of(this);
        root = new FrameLayout(this);
        status = new TextView(this);
        status.setGravity(Gravity.CENTER);
        status.setTypeface(Options.font(this));
        status.setPadding(48, 48, 48, 48);
        root.addView(status);
        root.addView(knob = knob());
        setContentView(root);
        dark = Options.dark(this);
        paint(getColor(dark ? R.color.dark : R.color.light));
        apply();
        options.registerOnSharedPreferenceChangeListener(this);
        Agent.listener = this::render;
        startForegroundService(new Intent(this, Agent.class));
        render();
    }

    private void render() {
        boolean ready = Agent.url != null;
        status.setVisibility(ready ? View.GONE : View.VISIBLE);
        status.setText(Agent.error == null ? "Starting OpenCode…" : Agent.error + "\n\nTap to start again");
        status.setOnClickListener(Agent.error == null ? null
                : view -> startForegroundService(new Intent(this, Agent.class)));
        if (!ready) {
            close();
        } else if (web == null || !Agent.url.equals(loaded)) {
            open();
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
        float density = getResources().getDisplayMetrics().density;
        int size = Math.round(36 * density), edge = Math.round(6 * density);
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
                    break;
                case MotionEvent.ACTION_MOVE:
                    float left = edge + Math.max(0, Math.min(width, x - start[0] - edge));
                    float top = edge + Math.max(0, Math.min(height, y - start[1] - edge));
                    if (!dragging[0] && Math.hypot(left - button.getX(), top - button.getY()) < slop) break;
                    dragging[0] = true;
                    button.setX(left);
                    button.setY(top);
                    break;
                case MotionEvent.ACTION_UP:
                    if (!dragging[0]) {
                        startActivity(new Intent(this, Options.class));
                    } else if (width > 0 && height > 0) {
                        options.edit().putFloat("knobX", (button.getX() - edge) / width)
                                .putFloat("knobY", (button.getY() - edge) / height).apply();
                    }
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

    /** Colours everything outside the page like the page's own background. */
    private void paint(int background) {
        boolean light = Color.luminance(background) > 0.5;
        int text = light ? 0xFF6F6F6F : 0xFFA0A0A0;
        getWindow().setStatusBarColor(background);
        getWindow().setNavigationBarColor(background);
        getWindow().getDecorView().setSystemUiVisibility(light
                ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        root.setBackgroundColor(background);
        if (web != null) web.setBackgroundColor(background);
        status.setTextColor(text);
        knob.setTextColor(text);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(light ? 0x14000000 : 0x1FFFFFFF);
        knob.setBackground(circle);
    }

    /** The settings that need no reload. */
    private void apply() {
        knob.setVisibility(options.getBoolean(Options.KNOB, true) ? View.VISIBLE : View.GONE);
        if (options.getBoolean(Options.SCREEN, false)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (web != null) web.getSettings().setTextZoom(Integer.parseInt(options.getString(Options.ZOOM, "100")));
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences changed, String key) {
        apply();
        if (Options.THEME.equals(key) || Options.FONT.equals(key)) restyle();
    }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (Options.dark(this) != dark) restyle();
    }

    /** Theme and font are read by the page when it loads. */
    private void restyle() {
        dark = Options.dark(this);
        paint(getColor(dark ? R.color.dark : R.color.light));
        if (web != null) web.reload();
    }

    /** OpenCode's page, with one script added that runs before everything else in it. */
    private WebResourceResponse page(String url) throws IOException {
        HttpURLConnection server = (HttpURLConnection) new URL(url).openConnection();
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
    }

    /** That script: the choices from the settings, handed to assets/web/prelude.js. */
    private InputStream prelude() throws IOException {
        String choices = "({theme:'" + options.getString(Options.THEME, "dark") + "',scheme:'"
                + (Options.dark(this) ? "dark" : "light") + "',font:'" + options.getString(Options.FONT, "code") + "'});\n";
        return new SequenceInputStream(getAssets().open("web/prelude.js"),
                new ByteArrayInputStream(choices.getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    private final class Bridge {
        @JavascriptInterface
        public void background(String css) {
            Matcher rgb = RGB.matcher(css);
            if (!rgb.find()) return;
            int color = Color.rgb(Integer.parseInt(rgb.group(1)), Integer.parseInt(rgb.group(2)),
                    Integer.parseInt(rgb.group(3)));
            runOnUiThread(() -> paint(color));
        }
    }

    private void open() {
        close();
        loaded = Agent.url;
        web = new WebView(this);
        web.setBackgroundColor(getColor(dark ? R.color.dark : R.color.light));
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setSupportMultipleWindows(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        // The page has its own dark theme. Without this, the WebView may darken a light page by itself.
        if (Build.VERSION.SDK_INT >= 29) settings.setForceDark(WebSettings.FORCE_DARK_OFF);
        web.addJavascriptInterface(new Bridge(), "android");
        web.setWebViewClient(new Pages());
        web.setWebChromeClient(new Windows());
        root.addView(web, 0);
        apply();
        String path = Agent.firstProject == null ? "/" : "/" + Base64.encodeToString(Agent.firstProject.getBytes(),
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING) + "/session";
        Agent.firstProject = null;
        web.loadUrl(loaded + path + "?auth_token=" + Uri.encode(Agent.token()));
    }

    private void close() {
        if (web == null) return;
        root.removeView(web);
        web.destroy();
        web = null;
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
                if (path.startsWith("/android/font/")) {
                    return new WebResourceResponse("font/ttf", null, getAssets().open("font/" + uri.getLastPathSegment()));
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
            try {
                startActivityForResult(pick, 1);
                return true;
            } catch (ActivityNotFoundException e) {
                picker = null;
                return false;
            }
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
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
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else moveTaskToBack(true);
    }

    @Override
    protected void onDestroy() {
        Agent.listener = null;
        options.unregisterOnSharedPreferenceChangeListener(this);
        close();
        super.onDestroy();
    }
}
