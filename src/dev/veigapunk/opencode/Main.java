package dev.veigapunk.opencode;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.HttpAuthHandler;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

/** The one screen: OpenCode's own web interface, served by the agent on this phone. */
public final class Main extends Activity {
    private FrameLayout root;
    private TextView status;
    private WebView web;
    private String loaded;
    private ValueCallback<Uri[]> picker;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        root = new FrameLayout(this);
        root.setOnApplyWindowInsetsListener((view, insets) -> pad(insets));
        status = new TextView(this);
        status.setGravity(Gravity.CENTER);
        status.setTypeface(Typeface.MONOSPACE);
        status.setTextColor(getColor(R.color.text));
        status.setPadding(48, 48, 48, 48);
        root.addView(status);
        setContentView(root);
        Agent.listener = this::render;
        startForegroundService(new Intent(this, Agent.class));
        render();
    }

    private WindowInsets pad(WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets edge = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            root.setPadding(edge.left, edge.top, edge.right, edge.bottom);
        } else {
            root.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
        }
        return insets.consumeSystemWindowInsets();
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

    private void open() {
        close();
        loaded = Agent.url;
        web = new WebView(this);
        web.setBackgroundColor(getColor(R.color.background));
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setSupportMultipleWindows(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setTextZoom(100);
        web.setWebViewClient(new Pages());
        web.setWebChromeClient(new Windows());
        root.addView(web, 0);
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
        close();
        super.onDestroy();
    }
}
