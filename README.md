# MedSutra — Android App

Android WebView wrapper (`com.dipanshu.neet2027`) for **MedSutra** (CCH, NEET, MBBS) with 29 permanently bundled offline HTML study modules, online-first loading with 6-second timeout fallback, in-app IndexedDB + Cache Storage downloads, built-in offline PDF viewer, file picker, and `hi-IN` / `en-IN` `speechSynthesis`.

## Prebuilt APK
Download `MedSutra-debug.apk` or `MedSutra-debug-apk.zip` directly from the [Releases](../../releases) page.

- `MedSutra-debug.apk` SHA-256: `8cbd69baf80a00a5a932bb557ad3c80d3517d2c2b0379df8a8befec1ff45585b`
- `MedSutra-debug-apk.zip` SHA-256: `dcfd84c4d700d5f858d6aabe9445f06b635191c9efc0949fc513cc6d960e07f9`

## Build
```bash
cd android
./gradlew assembleDebug --no-daemon
```
