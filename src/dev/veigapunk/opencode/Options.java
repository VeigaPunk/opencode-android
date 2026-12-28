package dev.veigapunk.opencode;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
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
import android.provider.Settings;
import android.text.InputType;
import android.widget.Toast;

/** The app's own settings. What OpenCode can set itself stays in OpenCode. */
public final class Options extends Activity {
    static final String THEME = "theme", FONT = "font", ZOOM = "zoom", KNOB = "knob", SCREEN = "screen", ENV = "env";

    static SharedPreferences of(Context context) {
        return context.getSharedPreferences(context.getPackageName() + "_preferences", MODE_PRIVATE);
    }

    static boolean dark(Context context) {
        String theme = of(context).getString(THEME, "dark");
        if (!theme.equals("system")) return theme.equals("dark");
        int night = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES;
    }

    private static Typeface font;

    static Typeface font(Context context) {
        if (font == null) {
            font = Typeface.createFromAsset(context.getAssets(), "font/JetBrainsMonoNLNerdFontMono-Regular.ttf");
        }
        return font;
    }

    @Override
    protected void onCreate(Bundle state) {
        setTheme(dark(this) ? R.style.Options : R.style.Options_Light);
        super.onCreate(state);
        getActionBar().setDisplayHomeAsUpEnabled(true);
        if (state == null) getFragmentManager().beginTransaction().replace(android.R.id.content, new List()).commit();
    }

    @Override
    public boolean onNavigateUp() {
        finish();
        return true;
    }

    public static final class List extends PreferenceFragment
            implements SharedPreferences.OnSharedPreferenceChangeListener {
        @Override
        public void onCreate(Bundle state) {
            super.onCreate(state);
            addPreferencesFromResource(R.xml.options);
            Activity app = getActivity();

            EditTextPreference env = (EditTextPreference) findPreference(ENV);
            env.getEditText().setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            env.getEditText().setTypeface(font(app));
            env.getEditText().setHorizontallyScrolling(true);

            Uri self = Uri.fromParts("package", app.getPackageName(), null);
            findPreference("storage").setOnPreferenceClickListener(row -> {
                if (granted()) {
                    show(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, self));
                } else {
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
            findPreference("restart").setOnPreferenceClickListener(row -> {
                app.startForegroundService(new Intent(app, Agent.class).setAction(Agent.RESTART));
                Toast.makeText(app, "Restarting the agent", Toast.LENGTH_SHORT).show();
                return true;
            });
            findPreference("stop").setOnPreferenceClickListener(row -> {
                app.startService(new Intent(app, Agent.class).setAction(Agent.STOP));
                Toast.makeText(app, "The agent is stopped", Toast.LENGTH_SHORT).show();
                return true;
            });
            try {
                PackageInfo info = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
                findPreference("about").setTitle("OpenCode " + info.versionName + ", build " + info.versionCode % 100);
            } catch (PackageManager.NameNotFoundException impossible) {
                throw new IllegalStateException(impossible);
            }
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
        public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
            describe();
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences options, String key) {
            if (THEME.equals(key)) getActivity().recreate();
            else describe();
        }

        /** The values are not shown, because they are often keys. */
        private void describe() {
            int count = 0;
            for (String line : of(getActivity()).getString(ENV, "").split("\n")) if (line.indexOf('=') > 0) count++;
            findPreference(ENV).setSummary(count == 0 ? "None" : count == 1 ? "1 is set" : count + " are set");
            findPreference("storage").setSummary(granted()
                    ? "The agent can work in /sdcard"
                    : "Let the agent work in /sdcard, outside the app's own storage");
            findPreference("alerts").setSummary(
                    getActivity().getSystemService(NotificationManager.class).areNotificationsEnabled()
                            ? "When a session has finished or is waiting for you, and OpenCode is not on screen"
                            : "Turned off for this app in the phone's settings");
            findPreference("battery").setSummary(unrestricted()
                    ? "The phone lets the agent work in the background without limits"
                    : "Some phones stop apps that work for long with the screen off. Tap to let the agent run without limits.");
        }
    }
}
