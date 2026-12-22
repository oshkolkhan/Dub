# Darkdub

Live AI dubbing for videos and calls: streams your device audio (or microphone) to Gemini Live and plays the translation back in real time.

## Build

Run the **Build Darkdub APK** GitHub Actions workflow, or locally (JDK 17 + Android SDK 35):

```bash
./gradlew assembleDebug
```

Paste your own Gemini API key in the app; it is stored encrypted on-device.
