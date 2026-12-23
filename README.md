# OpenCode for Android

[OpenCode](https://github.com/anomalyco/opencode) 1.19.6 in one APK. The whole agent runs on the phone: no Termux, no computer to connect to, no account with us, and no server in between. The only network traffic is what OpenCode itself does, such as talking to the model provider you choose.

This is an unofficial build. It is not made or endorsed by the OpenCode team.

<img src="screenshot.png" width="280" alt="OpenCode open on a new session on Android"> <img src="settings.png" width="280" alt="The app's settings: theme, font, text size and more">

## Install

1. Download [`opencode-1.19.6-arm64-v8a.apk`](opencode-1.19.6-arm64-v8a.apk) on the phone and open it. Allow your browser to install apps if Android asks.
2. Open OpenCode, go to Settings, then Providers, and sign in or paste a key.
3. Type what you want built. A first project is already open.

It opens in dark mode, with JetBrains Mono for code and the terminal. The gear button at the top right opens the app's [settings](#settings).

Needs a 64-bit ARM phone with Android 9 or newer and about 300 MB of space. Play Protect may warn that the app was built for an older version of Android; [this is why](#why-it-targets-an-older-android).

## What is inside

| Part | What it is | Origin |
|---|---|---|
| Agent | OpenCode, compiled for Android on the official Android build of Bun | upstream source, two small changes |
| Interface | OpenCode's own web interface, shown in Android's WebView | upstream source, unchanged |
| `git` | git 2.98.0, without curl, OpenSSL, Perl or Python | upstream source, unchanged |
| `rg` | ripgrep 15.1.0, which OpenCode uses for search | upstream source, unchanged |
| Font | JetBrainsMonoNL Nerd Font Mono 3.5.1: JetBrains Mono without ligatures, with the Nerd Fonts icons | [Nerd Fonts release](https://github.com/ryanoasis/nerd-fonts/releases/tag/v3.5.1), unchanged |
| The app | [`Main.java`](src/dev/veigapunk/opencode/Main.java), [`Agent.java`](src/dev/veigapunk/opencode/Agent.java) and [`Options.java`](src/dev/veigapunk/opencode/Options.java) | this repository |
| HTTPS for git | [`git-remote-https.js`](assets/bin/git-remote-https.js), on the Bun runtime that is already there | this repository |

The app uses no AndroidX, no Kotlin, no Gradle and no other library. It has no analytics, ads or updater.

The two changes to OpenCode replace native libraries that are missing on Android:

- The terminal uses the support built into Bun ([`pty.android.ts`](agent/pty.android.ts)).
- File name search reads the project again when its list is old, because there is no file watcher ([`search.patch`](agent/search.patch)).

## Settings

The gear button opens them. So do the Settings action on the notification and a long press on the app icon. Drag the button if it is in the way, or turn it off.

| Setting | Choices |
|---|---|
| Theme | Dark, light, or the same as the phone. Dark at first. |
| Font | JetBrains Mono for code and the terminal, JetBrains Mono for everything, or OpenCode's own fonts |
| Text size | 85% to 150% |
| Keep the screen on | While OpenCode is open |
| Environment variables | One `NAME=value` per line, given to the agent when it starts. For keys, proxies and OpenCode's own switches. |
| Shared storage | Lets the agent work in `/sdcard` |
| Restart or stop the agent | |

Theme and font are written into OpenCode's own settings when you change them here. You can still fine-tune them there, where the other themes are too. The app hands them over in a small script, [`prelude.js`](assets/web/prelude.js), that it adds to the top of OpenCode's page as the page loads. Providers, models and keyboard shortcuts are in OpenCode's settings only.

## Good to know

- `git`, `rg`, `node` and `bun` work in the agent's shell and in the terminal panel, next to Android's own commands. There is no compiler, Python or package manager for system packages.
- Projects live in the app's private storage, and uninstalling the app deletes them. Push them somewhere with git.
- To let the agent work in shared storage (`/sdcard`), turn on Shared storage in the settings.
- Environment variables are saved unencrypted in the app's private storage, like OpenCode's own keys.
- The agent keeps running while you use other apps, and a notification shows that it is on. It keeps the processor awake only while a session is working. Press Stop in the notification to end it.
- The local server listens only on the phone itself and needs a password that changes on every start, so other apps cannot use it.
- OpenCode normally downloads its plugin toolkit from npm on first start, about 55 MB. This app skips that. If you write your own TypeScript plugins, delete `~/.config/opencode/package-lock.json` in the terminal panel and restart to get it.
- git saves HTTPS passwords unencrypted in the app's private storage.

### Why it targets an older Android

Apps that target Android 10 or newer cannot run programs from their own storage. That would break ordinary agent work: running a script it just wrote, a project's `./gradlew`, or a tool from an npm package. The app therefore targets Android 9, as Termux does. It still runs on current Android versions.

## Build it

`make.sh` builds every part from source and signs the result with your key. It needs the Android SDK and NDK, a JDK, Rust, and Node with npm.

```sh
export ANDROID_HOME=… KEYSTORE=release.p12 KEYSTORE_PASSWORD_FILE=password
./make.sh          # arm64 phones
./make.sh x64      # emulators
```

## Licences

The code in this repository is MIT. JetBrains Mono and its Nerd Fonts build are under the SIL Open Font License 1.1. OpenCode is MIT, ripgrep is MIT or Unlicense, and git is GPL-2.0. The APK runs git as a separate program, built from the unmodified [v2.98.0 source](https://github.com/git/git/tree/v2.98.0) with [`agent/git.sh`](agent/git.sh). Bun is MIT and includes [other components](https://bun.com/docs/project/licensing). The full texts are in [`licenses/`](licenses).
