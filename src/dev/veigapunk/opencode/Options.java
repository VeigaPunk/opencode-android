package dev.veigapunk.opencode;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.preference.EditTextPreference;
import android.preference.Preference;
import android.preference.PreferenceFragment;
import android.preference.PreferenceManager;
import android.provider.Settings;
import android.text.InputType;
import android.text.SpannableString;
import android.text.style.TypefaceSpan;
import android.widget.Toast;

import java.util.Map;
import java.util.Set;

/** The app's own settings. What OpenCode can set itself stays in OpenCode. */
public final class Options extends Activity {
    static final String THEME = "theme", PALETTE = "palette", ZOOM = "zoom";
    static final String FONT_INTERFACE = "fontInterface", FONT_CODE = "fontCode", FONT_TERMINAL = "fontTerminal";
    static final String FULL = "full", ROTATION = "rotation", AWAKE = "awake", KNOB = "knob";
    static final String MAY_EDIT = "mayEdit", MAY_RUN = "mayRun", MAY_FETCH = "mayFetch", MAY_LEAVE = "mayLeave";
    static final String SEARCH = "search", COMPACT = "compact", CLAUDE = "claude", TIMEOUT = "timeout";
    static final String GIT_NAME = "gitName", GIT_EMAIL = "gitEmail", ENV = "env";

    /** What the page reads when it loads. */
    static final Set<String> PAGE = Set.of(THEME, PALETTE, FONT_INTERFACE, FONT_CODE, FONT_TERMINAL);
    /** What the agent reads when it starts. */
    private static final String[] START = {MAY_EDIT, MAY_RUN, MAY_FETCH, MAY_LEAVE, SEARCH, COMPACT, CLAUDE, TIMEOUT,
            GIT_NAME, GIT_EMAIL, ENV};

    private static boolean prepared;

    static synchronized SharedPreferences of(Context context) {
        SharedPreferences options = context.getSharedPreferences(context.getPackageName() + "_preferences", MODE_PRIVATE);
        if (!prepared) {
            prepared = true;
            upgrade(options);
            // Every setting has a value from here on, so the defaults are written down in options.xml alone.
            PreferenceManager.setDefaultValues(context, R.xml.options, true);
        }
        return options;
    }

    /** Version 1190604 split two settings of 1190603 into finer ones. */
    private static void upgrade(SharedPreferences options) {
        SharedPreferences.Editor edit = options.edit();
        // "code" was the default, so only the other two values were somebody's choice.
        if (options.getString("font", "code").equals("system")) {
            edit.putBoolean(FONT_INTERFACE, false).putBoolean(FONT_CODE, false).putBoolean(FONT_TERMINAL, false);
        }
        if (options.getBoolean("screen", false)) edit.putString(AWAKE, "always");
        edit.remove("font").remove("screen").apply();
    }

    static boolean on(Context context, String key) {
        return of(context).getBoolean(key, false);
    }

    static String text(Context context, String key) {
        return of(context).getString(key, "");
    }

    /** Everything the agent was, or would be, started with. */
    static String start(Context context) {
        Map<String, ?> all = of(context).getAll();
        StringBuilder values = new StringBuilder();
        for (String key : START) values.append(all.get(key)).append('\0');
        return values.toString();
    }

    static boolean dark(Context context) {
        String theme = text(context, THEME);
        if (!theme.equals("system")) return !theme.equals("light");
        int night = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES;
    }

    /** For the app's own words on its start screen, whatever the interface uses. */
    static Typeface font(Context context) {
        return context.getResources().getFont(R.font.mono);
    }

    @Override
    protected void onCreate(Bundle state) {
        setTheme(dark(this) ? R.style.Options : R.style.Options_Light);
        if (on(this, FONT_INTERFACE)) getTheme().applyStyle(R.style.Mono, true);
        super.onCreate(state);
        getActionBar().setDisplayHomeAsUpEnabled(true);
        if (on(this, FONT_INTERFACE)) {
            // The bar's title has a font of its own, which the theme does not reach.
            SpannableString title = new SpannableString(getTitle());
            title.setSpan(new TypefaceSpan(font(this)), 0, title.length(), 0);
            getActionBar().setTitle(title);
        }
        if (state == null) getFragmentManager().beginTransaction().replace(android.R.id.content, new List()).commit();
    }

    @Override
    public boolean onNavigateUp() {
        finish();
        return true;
    }

    public static final class List extends PreferenceFragment
            implements SharedPreferences.OnSharedPreferenceChangeListener {
        private boolean storageAsked;

        @Override
        public void onCreate(Bundle state) {
            super.onCreate(state);
            if (state != null) storageAsked = state.getBoolean("storageAsked");
            addPreferencesFromResource(R.xml.options);
            Activity app = getActivity();

            EditTextPreference env = (EditTextPreference) findPreference(ENV);
            env.getEditText().setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            env.getEditText().setTypeface(font(app));
            env.getEditText().setHorizontallyScrolling(true);

            Uri self = Uri.fromParts("package", app.getPackageName(), null);
            findPreference("storage").setOnPreferenceClickListener(row -> {
                Activity host = getActivity();
                if (granted()) {
                    show(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, self));
                } else if (storageAsked && host != null
                        && !host.shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                    Toast.makeText(host, "Storage permission is off. Allow it for this app in system settings.",
                            Toast.LENGTH_LONG).show();
                    show(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, self));
                } else {
                    storageAsked = true;
                    requestPermissions(new String[] {Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
                }
                return true;
            });
            findPreference("alerts").setOnPreferenceClickListener(row -> {
                show(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, app.getPackageName()));
                return true;
            });
            findPreference("battery").setOnPreferenceClickListener(row -> {
                show(unrestricted()
                        ? new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        : new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, self));
                return true;
            });
            findPreference("reset").setOnPreferenceClickListener(row -> {
                new AlertDialog.Builder(app)
                        .setTitle("Reset these settings?")
                        .setMessage("OpenCode's own settings, your projects and your sessions stay as they are.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Reset", (dialog, button) -> reset())
                        .show();
                return true;
            });
            findPreference("restart").setOnPreferenceClickListener(row -> {
                app.startForegroundService(new Intent(app, Agent.class).setAction(Agent.RESTART));
                Toast.makeText(app, "Restarting the agent", Toast.LENGTH_SHORT).show();
                return true;
            });
            findPreference("stop").setOnPreferenceClickListener(row -> {
                if (Agent.running()) {
                    app.startService(new Intent(app, Agent.class).setAction(Agent.STOP));
                    Toast.makeText(app, "Stopping the agent", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(app, "The agent is not running", Toast.LENGTH_SHORT).show();
                }
                return true;
            });
            try {
                PackageInfo info = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
                findPreference("about").setTitle("OpenCode " + info.versionName + ", build " + info.versionCode % 100);
            } catch (PackageManager.NameNotFoundException impossible) {
                throw new IllegalStateException(impossible);
            }
        }

        private void reset() {
            Activity app = getActivity();
            SharedPreferences options = of(app);
            options.edit().clear().putString(ENV, options.getString(ENV, ""))
                    .putString(GIT_NAME, options.getString(GIT_NAME, ""))
                    .putString(GIT_EMAIL, options.getString(GIT_EMAIL, "")).commit();
            PreferenceManager.setDefaultValues(app, R.xml.options, true);
            app.recreate();
        }

        /** These screens belong to the phone, and not every phone has every one. */
        private void show(Intent screen) {
            try {
                startActivity(screen);
            } catch (ActivityNotFoundException missing) {
                Toast.makeText(getActivity(), "This phone has no such setting", Toast.LENGTH_SHORT).show();
            }
        }

        private boolean granted() {
            return getActivity().checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
        }

        private boolean unrestricted() {
            Activity app = getActivity();
            return app.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(app.getPackageName());
        }

        @Override
        public void onResume() {
            super.onResume();
            getPreferenceManager().getSharedPreferences().registerOnSharedPreferenceChangeListener(this);
            describe();
        }

        @Override
        public void onPause() {
            getPreferenceManager().getSharedPreferences().unregisterOnSharedPreferenceChangeListener(this);
            super.onPause();
        }

        @Override
        public void onSaveInstanceState(Bundle state) {
            super.onSaveInstanceState(state);
            state.putBoolean("storageAsked", storageAsked);
        }

        @Override
        public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
            super.onRequestPermissionsResult(request, permissions, results);
            describe();
            if (request == 1 && (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED)) {
                boolean again = getActivity() != null
                        && getActivity().shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE);
                Toast.makeText(getActivity(), again
                        ? "Storage permission was denied. Without it the agent cannot write in /sdcard."
                        : "Storage permission is off. Allow it for this app in system settings to use /sdcard.",
                        Toast.LENGTH_LONG).show();
            }
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences options, String key) {
            if (THEME.equals(key) || FONT_INTERFACE.equals(key)) getActivity().recreate();
            else describe();
        }

        /** The values are not shown, because they are often keys. */
        private void describe() {
            int count = 0;
            for (String line : text(getActivity(), ENV).split("\n")) {
                if (Agent.envName(line) != null) count++;
            }
            findPreference(ENV).setSummary(count == 0 ? "None" : count == 1 ? "1 is set" : count + " are set");
            String name = text(getActivity(), GIT_NAME), email = text(getActivity(), GIT_EMAIL);
            findPreference(GIT_NAME).setSummary(name.isEmpty() ? "OpenCode" : name);
            findPreference(GIT_EMAIL).setSummary(email.isEmpty() ? "opencode@localhost" : email);
            boolean waiting = Agent.started != null && !Agent.started.equals(start(getActivity()));
            findPreference("restart").setSummary(waiting
                    ? "Restart to use your changes. Sessions that are working stop."
                    : "Sessions that are working stop");
            findPreference("storage").setSummary(granted()
                    ? "The agent can work in /sdcard"
                    : "Let the agent work in /sdcard, outside the app's own storage");
            findPreference("alerts").setSummary(Main.alertsEnabled(getActivity())
                    ? "When a session has finished or is waiting for you, and OpenCode is not on screen"
                    : "Turned off for this app or its session notifications in the phone's settings");
            findPreference("battery").setSummary(unrestricted()
                    ? "The phone lets the agent work in the background without limits"
                    : "Some phones stop apps that work for long with the screen off. Tap to let the agent run without limits.");
        }
    }
}
