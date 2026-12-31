# OpenCode for Android

[OpenCode](https://github.com/anomalyco/opencode) 1.19.6 in one APK. The whole agent runs on the phone: no Termux, no computer to connect to, no account with us, and no server in between. The only network traffic is what OpenCode itself does, such as talking to the model provider you choose.

This is an unofficial build. It is not made or endorsed by the OpenCode team.

<img src="screenshot.png" width="280" alt="OpenCode open on a new session on Android"> <img src="settings.png" width="280" alt="The app's settings: theme, font, text size and more">

## Install

1. Download [`opencode-1.19.6-arm64-v8a.apk`](opencode-1.19.6-arm64-v8a.apk) on the phone and open it. Allow your browser to install apps if Android asks.
2. Open OpenCode, go to Settings, then Providers, and sign in or paste a key.
3. Type what you want built. A first project is already open.

It opens in dark mode, in JetBrains Mono. The gear button at the top right opens the app's [settings](#settings).

## On a phone

OpenCode's interface is made for a browser on a computer. The app fills in what a phone does differently:

- **Notifications.** When a session has finished, asks a question or needs a permission while OpenCode is not on screen, the phone tells you. Tap the notification to open that session. OpenCode's own settings choose which of these you get.
- **Work goes on in the background.** A session keeps working, and the interface keeps up with it, while you use other apps or the screen is off. The notification of the agent says how many sessions are working.
- **Saving files.** Export a session or download an attachment, and Android asks where to save it.
- **OpenCode's settings.** Their window uses the whole width of the phone, with the sections in a row at the top ([`phone.css`](assets/web/phone.css)).
- **Back.** It closes an open dialog or menu first, then goes back a page, then leaves the app with the agent still running.
- **When something goes wrong.** If the agent cannot start, or stops, the app shows what it said last, with buttons to start it again and to copy the log.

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
| Colours | Any of OpenCode's 37 themes, such as AMOLED, Catppuccin or Nord. Each has a dark and a light side. |
| Text size | 80% to 200%, in 14 steps |
| JetBrains Mono | On or off for the interface, for code and for the terminal. On at first. |
| Full screen | Hides the phone's status and navigation bars |
| Rotation | Same as the phone, portrait or landscape |
| Keep the screen on | Never, while a session is working, or always |
| Settings button | Shows or hides the gear |
| What the agent may do | Allow, ask first or never, for each of: changing files, running commands, opening web pages, and working outside the project |
| Web search | Offers search with every provider, through Exa |
| Shorten long sessions | Sums up older messages when the model runs out of room |
| Read CLAUDE.md | Uses instructions written for Claude Code when a project has no `AGENTS.md` |
| Time limit for commands | 1 minute to 1 hour, unless the agent asks for longer |
| Name and email in git commits | Used where a project or `~/.gitconfig` sets no other |
| Environment variables | One `NAME=value` per line. For keys, proxies and OpenCode's other switches. |
| Shared storage | Lets the agent work in `/sdcard` |
| Notifications | Opens the phone's notification settings for the app |
| Battery | Asks the phone to let the agent work in the background without limits |
| Restart or stop the agent | |
| Reset these settings | Keeps the environment variables and the git name and email |

The agent reads its settings, from "What the agent may do" down to the environment variables, when it starts. The Restart row says when a change is waiting for that. An environment variable you set yourself wins over the setting for the same thing.

Theme, colours and fonts are written into OpenCode's own settings when you change them here. You can still fine-tune them there. The app hands them over in a small script, [`prelude.js`](assets/web/prelude.js), that it adds to the top of OpenCode's page as the page loads. Providers, models and keyboard shortcuts are in OpenCode's settings only.

## Good to know

- `git`, `rg`, `node` and `bun` work in the agent's shell and in the terminal panel, next to Android's own commands. There is no compiler, Python or package manager for system packages.
- Projects live in the app's private storage, and uninstalling the app deletes them. Push them somewhere with git.
- To let the agent work in shared storage (`/sdcard`), turn on Shared storage in the settings.
- Environment variables are saved unencrypted in the app's private storage, like OpenCode's own keys.
- The agent keeps running while you use other apps, and a notification shows that it is on. It keeps the processor awake only while a session is working. Press Stop in the notification to end it.
- Some phones stop apps that work for long with the screen off. If long sessions stall, use Battery in the settings.
- Notifications about sessions come from OpenCode's interface. If you swipe the app away from the recent apps, the agent keeps working but only its own notification is left.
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

Add `DEBUGGABLE=1` for a test build whose page can be inspected from a computer, at `chrome://inspect`. Do not give such a build to anyone.

## Licences

The code in this repository is MIT. JetBrains Mono and its Nerd Fonts build are under the SIL Open Font License 1.1. OpenCode is MIT, ripgrep is MIT or Unlicense, and git is GPL-2.0. The APK runs git as a separate program, built from the unmodified [v2.98.0 source](https://github.com/git/git/tree/v2.98.0) with [`agent/git.sh`](agent/git.sh). Bun is MIT and includes [other components](https://bun.com/docs/project/licensing). The full texts are in [`licenses/`](licenses).
