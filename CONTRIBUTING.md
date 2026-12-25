# Contributing

Welcome! This gets you from nothing to a first change.

## Get it running

1. Install a JDK from 17 up, such as [Temurin](https://adoptium.net), and [Rust](https://rustup.rs). On a Mac, also run `xcode-select --install`. This is all the computer app needs.
2. For the phone app, install [Android Studio](https://developer.android.com/studio) and open it once, so that it sets up the Android SDK. Then save where the SDK is, and open a new terminal:
   - Windows: `setx ANDROID_HOME "$env:LOCALAPPDATA\Android\Sdk"`
   - Mac: `echo 'export ANDROID_HOME="$HOME/Library/Android/sdk"' >> ~/.zprofile`
3. Clone the repository. You are then on `pre-release`, the branch we work on.

   ```
   git clone https://github.com/Hebleh/Glaud.git
   cd Glaud
   ```

4. Run the tests. The first time takes a while, because Gradle downloads everything it needs.

   ```
   .\gradlew.bat jvmTest :desktopApp:test
   ```

5. Start the desktop app with `.\gradlew.bat :desktopApp:run`. On a Mac, write `./gradlew` instead of `.\gradlew.bat`.

You need no accounts, keys or models for this. The speech model downloads from the app's settings.

## Two things that delete recordings

- **Do not run `connectedDebugAndroidTest` on a phone with real recordings.** It uninstalls the app when it is done. Use an emulator.
- **Every computer signs the phone app with its own key.** If Android refuses to install your build over somebody else's, do not uninstall Glaud to get around it. Install from the computer that installed it first, or use [its key](docs/DEVELOPING.md#the-phones-key).

To try your build next to somebody's real recordings, add `-Ptrial` to the Gradle command. That makes a second app, **Glaud Trial**, which keeps its own.

## How we work

- `pre-release` is the branch we work towards. `main` only gets what has been tried on real devices.
- Make a branch for each change and open a pull request against `pre-release`. Run `scripts/check.sh` first, because GitHub does not do that yet. On Windows, use Git Bash, which comes with Git.
- Write a test for a bug before fixing it, if you can.
- When a decision or the status changes, update [docs/PLAN.md](docs/PLAN.md) in the same pull request.
- [AGENTS.md](AGENTS.md) has the rules of the project. They are written for coding agents such as Antigravity and Claude Code, and hold for people too. The most important one: recording comes first.

## Never commit

- Recordings or transcripts of real people, including your own classes
- Model files
- Keys, pairing codes or the address of your relay

## Good places to start

- **Try it on real devices.** Record a whole class on a phone, or a call on a Mac, and write down what goes wrong. This helps more than any code.
- **Next** in [docs/PLAN.md](docs/PLAN.md) lists what is missing.
- [localModels](localModels/README.md) has its own list for the summary models. That folder is separate from the rest, so nothing you do there can break recording.

[docs/STRUCTURE.md](docs/STRUCTURE.md) shows what goes where, and how to add something without breaking the rest. [docs/DEVELOPING.md](docs/DEVELOPING.md) has all the ways to test.
