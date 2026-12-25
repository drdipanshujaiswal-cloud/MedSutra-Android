# MedSutra — Android App (Locked Dark Mode Spec)

Android WebView wrapper (`com.dipanshu.neet2027`) for **MedSutra** (CCH, NEET, MBBS) with 29 permanently bundled offline HTML study modules, locked Dark Mode UI, Antigravity-only chapter add/delete purge lock (`medsutra-locked-v4`), online-first loading with 6-second timeout fallback, in-app IndexedDB + Cache Storage downloads, built-in offline PDF viewer, file picker, and `hi-IN` / `en-IN` `speechSynthesis`.

## Prebuilt APK (`apk-downloads` branch)
- `MedSutra-debug.apk` (`4,290,549` bytes) — SHA-256: `4b79ebf8fc6e7cda1b51f8ad31c53eb7d6a7cd3528c9b216cf712fd477b329a6`
- `MedSutra-debug-apk.zip` (`4,290,683` bytes) — SHA-256: `8d273a353c09112cd84deb5eff7ed3618bf174fb954d3a3e82e6f5a335d30424`

## Build
```bash
cd android
./gradlew assembleDebug --no-daemon
```
