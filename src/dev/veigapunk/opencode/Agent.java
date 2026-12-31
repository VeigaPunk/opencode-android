package dev.veigapunk.opencode;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.system.Os;
import android.util.Base64;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Runs `opencode serve` as a child process and keeps it alive while the app is in the background. */
public final class Agent extends Service {
    static final String STOP = "stop", RESTART = "restart";
    static final String USER = "opencode";
    private static final String READY = "opencode server listening on ";
    private static final int PORT = 14096;

    /** Set on the main thread. At most one of these is non-null; both are null while starting. */
    static String url, error;
    /** What the agent last printed, when that explains the error. */
    static String log;
    static String password;
    /** The settings the running agent was started with; null while there is none. */
    static String started;
    /** The project a new install opens on; null once the user has been here before. */
    static String firstProject;
    static Runnable listener;

    private static final Pattern STATUS = Pattern.compile(
            "\"type\":\"session\\.status\",\"properties\":\\{\"sessionID\":\"([^\"]+)\",\"status\":\\{\"type\":\"(\\w+)\"");

    private final Handler main = new Handler(Looper.getMainLooper());
    /** How many sessions are working. Set on the main thread, like the rest. */
    static int working;
    /** True between a Stop request and the child's exit. Read on the main thread. */
    static boolean stopping;
    private static Agent service;

    private Process process, retiring;
    private boolean restarting;

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        service = this;
        if (intent != null && STOP.equals(intent.getAction())) {
            stop();
            return START_NOT_STICKY;
        }
        // A startForegroundService call (such as Restart from settings) must call startForeground
        // even when a stop is still in progress, or the phone kills the app for not doing so.
        startForeground(1, notification());
        if (stopping) return START_NOT_STICKY;
        if (restarting) return START_NOT_STICKY;
        if (process == null) {
            launch();
        } else if (intent != null && RESTART.equals(intent.getAction())) {
            // The old server must let go of the port first: the port is part of what the saved settings belong to.
            Process previous = process;
            process = null;
            started = null;
            retiring = previous;
            restarting = true;
            update(null, null, null);
            new Thread(() -> {
                terminate(previous);
                main.post(() -> {
                    if (retiring == previous) retiring = null;
                    if (restarting && !stopping) launch();
                    restarting = false;
                });
            }, "restart").start();
        }
        return START_NOT_STICKY;
    }

    /** Keeps the service in front until the child is really gone, so the port is free before Start again. */
    private void stop() {
        if (stopping) return;
        stopping = true;
        restarting = false;
        working = 0;
        Process child = process != null ? process : retiring;
        process = null;
        started = null;
        retiring = null;
        if (child == null) {
            stopped();
            return;
        }
        update(null, null, null);
        getSystemService(NotificationManager.class).notify(1, notification());
        new Thread(() -> {
            terminate(child);
            main.post(this::stopped);
        }, "stop").start();
    }

    private void stopped() {
        if (!stopping) return;
        stopping = false;
        update(null, "OpenCode is stopped", null);
        stopForeground(true);
        stopSelf();
    }

    private static void terminate(Process child) {
        child.destroy();
        try {
            if (!child.waitFor(5, TimeUnit.SECONDS)) child.destroyForcibly().waitFor();
        } catch (InterruptedException interrupted) {
            child.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    private void launch() {
        working = 0;
        update(null, null, null);
        try {
            process = start();
        } catch (Exception e) {
            update(null, "OpenCode could not start", e.toString());
            stopForeground(true);
            stopSelf();
            return;
        }
        Process running = process;
        new Thread(() -> watch(running), "agent").start();
    }

    private Process start() throws Exception {
        File bin = new File(getFilesDir(), "bin"), home = new File(getFilesDir(), "home");
        File tmp = new File(getCacheDir(), "tmp");
        bin.mkdirs();
        home.mkdirs();
        tmp.mkdirs();
        // OpenCode installs its plugin toolkit from npm on first start: 55 MB and minutes of processor time
        // that only authors of plugins need. A lock file that already lists it, and a folder, skip that.
        File config = new File(home, ".config/opencode");
        if (new File(config, "node_modules").mkdirs()) {
            unpack("config/package-lock.json", new File(config, "package-lock.json"));
        }

        // The executables ship as native libraries, so Android itself unpacks and verifies them.
        // Their folder changes with every update, so the links are renewed on every start.
        String lib = getApplicationInfo().nativeLibraryDir;
        for (String name : new String[] {"opencode", "git", "rg"}) {
            File link = new File(bin, name);
            link.delete();
            Os.symlink(lib + "/lib" + name + ".so", link.getPath());
        }
        for (String name : getAssets().list("bin")) {
            File file = new File(bin, name);
            unpack("bin/" + name, file);
            file.setExecutable(true);
        }

        identify(bin);
        started = Options.start(this);

        byte[] secret = new byte[24];
        new SecureRandom().nextBytes(secret);
        password = Base64.encodeToString(secret, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);

        ProcessBuilder builder = new ProcessBuilder(
                bin + "/opencode", "serve", "--hostname", "127.0.0.1", "--port", String.valueOf(port()));
        Map<String, String> env = builder.environment();
        for (String line : Options.text(this, Options.ENV).split("\n")) {
            String name = envName(line);
            if (name != null) env.put(name, line.substring(line.indexOf('=') + 1).trim());
        }
        // Android 9-13 has no vi; let git use prepared commit messages unless an editor was chosen.
        if (blank(env.get("EDITOR")) && blank(env.get("VISUAL")) && blank(env.get("GIT_EDITOR"))) {
            env.put("GIT_EDITOR", "true");
        }
        configure(env);
        env.put("HOME", home.getPath());
        env.put("TMPDIR", tmp.getPath());
        env.put("PATH", bin + ":" + env.get("PATH"));
        env.put("SHELL", "/system/bin/sh");
        env.put("LANG", "C.UTF-8");
        env.put("GIT_EXEC_PATH", bin.getPath());
        env.put("GIT_TEMPLATE_DIR", "");
        env.put("GIT_CONFIG_SYSTEM", bin + "/gitconfig");
        env.put("OPENCODE_DISABLE_AUTOUPDATE", "1");
        env.put("OPENCODE_SERVER_USERNAME", USER);
        env.put("OPENCODE_SERVER_PASSWORD", password);
        builder.directory(home).redirectErrorStream(true);

        // With git from the start, OpenCode can undo its changes in the first project too.
        File project = new File(home, "project");
        firstProject = null;
        if (project.mkdir()) {
            firstProject = project.getPath();
            ProcessBuilder init = new ProcessBuilder(bin + "/git", "init", "-q", firstProject);
            init.environment().putAll(env);
            init.start().waitFor();
        }
        return builder.start();
    }

    /** Turns the settings into OpenCode's own switches. A variable the user has set by name wins. */
    private void configure(Map<String, String> env) throws JSONException {
        JSONObject may = new JSONObject();
        String[][] tools = {{"edit", Options.MAY_EDIT}, {"bash", Options.MAY_RUN}, {"webfetch", Options.MAY_FETCH},
                {"external_directory", Options.MAY_LEAVE}};
        for (String[] tool : tools) {
            String choice = Options.text(this, tool[1]);
            if (!choice.isEmpty()) may.put(tool[0], choice);
        }
        if (may.length() > 0) env.putIfAbsent("OPENCODE_PERMISSION", may.toString());
        if (Options.on(this, Options.SEARCH)) env.putIfAbsent("OPENCODE_ENABLE_EXA", "1");
        if (!Options.on(this, Options.COMPACT)) env.putIfAbsent("OPENCODE_DISABLE_AUTOCOMPACT", "1");
        if (!Options.on(this, Options.CLAUDE)) env.putIfAbsent("OPENCODE_DISABLE_CLAUDE_CODE_PROMPT", "1");
        env.putIfAbsent("OPENCODE_EXPERIMENTAL_BASH_DEFAULT_TIMEOUT_MS",
                String.valueOf(Integer.parseInt(Options.text(this, Options.TIMEOUT)) * 60_000));
    }

    /** Writes the name and email into git's system file, so that a project's own or ~/.gitconfig still win. */
    private void identify(File bin) throws IOException, InterruptedException {
        String[][] entries = {{"user.name", Options.GIT_NAME}, {"user.email", Options.GIT_EMAIL}};
        for (String[] entry : entries) {
            String value = Options.text(this, entry[1]).trim();
            if (value.isEmpty()) continue;
            new ProcessBuilder(bin + "/git", "config", "--file", bin + "/gitconfig", entry[0], value).start().waitFor();
        }
    }

    static String envName(String line) {
        int equals = line.indexOf('=');
        if (equals <= 0) return null;
        String name = line.substring(0, equals).trim();
        if (name.length() > 6 && name.startsWith("export") && Character.isWhitespace(name.charAt(6))) {
            name = name.substring(7).trim();
        }
        return validKey(name) ? name : null;
    }

    private static boolean validKey(String name) {
        if (name.isEmpty()) return false;
        for (int i = 0; i < name.length(); i++) if (Character.isWhitespace(name.charAt(i))) return false;
        return true;
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private void unpack(String asset, File file) throws IOException {
        try (InputStream in = getAssets().open(asset)) {
            Files.copy(in, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** The port is part of the web origin, which owns the saved settings, so prefer the same one. */
    private static int port() throws IOException {
        InetAddress local = InetAddress.getByName("127.0.0.1");
        try (ServerSocket socket = new ServerSocket(PORT, 1, local)) {
            return socket.getLocalPort();
        } catch (IOException taken) {
            try (ServerSocket socket = new ServerSocket(0, 1, local)) {
                return socket.getLocalPort();
            }
        }
    }

    private void watch(Process running) {
        StringBuilder tail = new StringBuilder();
        try (BufferedReader out = new BufferedReader(new InputStreamReader(running.getInputStream()))) {
            for (String line; (line = out.readLine()) != null; ) {
                Log.i("opencode", line);
                tail.append(line).append('\n');
                if (tail.length() > 4000) tail.delete(0, tail.length() - 4000);
                if (line.startsWith(READY)) {
                    String ready = line.substring(READY.length()).trim();
                    main.post(() -> {
                        if (process == running) update(ready, null, null);
                    });
                    new Thread(() -> follow(running, ready), "events").start();
                }
            }
        } catch (IOException ignored) {
            // The stream closes when the process is destroyed.
        }
        int code = -1;
        try {
            code = running.waitFor();
        } catch (InterruptedException ignored) {
            // The code is only there to be shown.
        }
        String said = (tail + "\nExit code " + code).trim();
        main.post(() -> {
            if (process != running) return;
            update(null, "OpenCode stopped", said);
            stopForeground(true);
            stopSelf();
        });
    }

    /** Keeps the processor awake while a session is working, and only then, so an idle agent costs no battery. */
    private void follow(Process running, String base) {
        PowerManager.WakeLock awake = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "opencode:agent");
        awake.setReferenceCounted(false);
        while (running.isAlive()) {
            Set<String> busy = new HashSet<>();
            try {
                HttpURLConnection events = (HttpURLConnection) new URL(base + "/global/event").openConnection();
                events.setRequestProperty("Authorization", "Basic " + token());
                try (BufferedReader in = new BufferedReader(new InputStreamReader(events.getInputStream()))) {
                    for (String line; (line = in.readLine()) != null; ) {
                        Matcher status = STATUS.matcher(line);
                        if (!status.find()) continue;
                        if (status.group(2).equals("idle")) busy.remove(status.group(1));
                        else busy.add(status.group(1));
                        // A moment more after the last session ends, so the page can still say that it has.
                        if (busy.isEmpty()) awake.acquire(10_000);
                        else awake.acquire();
                        int count = busy.size();
                        main.post(() -> {
                            if (process == running) work(count);
                        });
                    }
                }
            } catch (IOException lost) {
                // The server closed the stream, or it is shutting down.
            }
            awake.release();
            main.post(() -> {
                if (process == running) work(0);
            });
            SystemClock.sleep(1000);
        }
    }

    static String token() {
        return Base64.encodeToString((USER + ":" + password).getBytes(), Base64.NO_WRAP);
    }

    /** The notification says whether sessions are working, and the page stays awake for them. */
    private void work(int count) {
        if (working == count) return;
        working = count;
        getSystemService(NotificationManager.class).notify(1, notification());
        if (listener != null) listener.run();
    }

    static boolean running() {
        return service != null && service.process != null && service.process.isAlive() && !stopping;
    }

    /** Shows the notification again. The phone drops it if it was posted before the user allowed notifications. */
    static void remind() {
        if (service != null && service.process != null) {
            service.getSystemService(NotificationManager.class).notify(1, service.notification());
        }
    }

    private static void update(String newUrl, String newError, String newLog) {
        url = newUrl;
        error = newError;
        log = newLog;
        if (listener != null) listener.run();
    }

    private Notification notification() {
        NotificationChannel channel =
                new NotificationChannel("agent", "Agent running", NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        int flags = PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, Main.class), flags);
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, Agent.class).setAction(STOP), flags);
        PendingIntent options = PendingIntent.getActivity(this, 0, new Intent(this, Options.class), flags);
        return new Notification.Builder(this, "agent")
                .setSmallIcon(R.drawable.status)
                .setContentTitle(stopping ? "OpenCode is stopping" : working == 0 ? "OpenCode is running" : "OpenCode is working")
                .setContentText(stopping || working == 0 ? null : working == 1 ? "1 session" : working + " sessions")
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Settings", options).build())
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build())
                .build();
    }

    @Override
    public void onDestroy() {
        Process child = process != null ? process : retiring;
        process = null;
        started = null;
        retiring = null;
        stopping = false;
        restarting = false;
        working = 0;
        service = null;
        if (child != null) new Thread(() -> terminate(child), "stop").start();
        if (error == null) update(null, "OpenCode is stopped", null);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
