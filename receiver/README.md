# Build the FrameDrop Android receiver

From the repository root, run:

```bash
cd receiver
./gradlew :app:assembleDebug
```

The debug APK is written to `receiver/app/build/outputs/apk/debug/app-debug.apk`. The project includes a Gradle 9.6.0 wrapper. The first build needs internet access to download Gradle and the app dependencies.

## Set up the Android SDK on Linux

Install JDK 17 and download the Linux command-line tools ZIP from [Android Developers](https://developer.android.com/studio#command-line-tools-only). Save the ZIP in `~/Downloads`. The example below uses the Arch Linux JDK path and `~/android_sdk` as the SDK root. Adjust those paths for your installation.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk
export ANDROID_HOME="$HOME/android_sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
```

For a fresh SDK, extract the command-line tools directly into their package directory using `bsdtar`. Keep the export lines in your shell configuration to reuse them in future terminals.

```bash
mkdir -p "$ANDROID_HOME/cmdline-tools/latest"
bsdtar -xf ~/Downloads/commandlinetools-linux-*_latest.zip \
  -C "$ANDROID_HOME/cmdline-tools/latest" --strip-components 1
sdkmanager --sdk_root="$ANDROID_HOME" --licenses
```

Review and accept the licenses when prompted. The Android Gradle Plugin can then download Android SDK Platform 37 and Build Tools 36.0.0 into `ANDROID_HOME` during the build.

## Install on a phone

Enable USB debugging on a phone running Android 7.0 (API 24) or newer, connect it over USB, and accept the authorization prompt on the phone. From `receiver/`, run:

```bash
./gradlew :app:installDebug
```
