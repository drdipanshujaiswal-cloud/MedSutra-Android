# NEET 2027 Study Hub — Android WebView Wrapper

Free, open-source Android WebView wrapper (`com.dipanshu.neet2027`) with no Play Store or paid services required.

## Quick Setup

1. **Set your GitHub Pages URL** in [strings.xml](app/src/main/res/values/strings.xml):
   ```xml
   <string name="web_app_url" translatable="false">https://YOUR_GITHUB_USERNAME.github.io/YOUR_REPO/</string>
   ```
   Or override it at build time without editing XML:
   ```bash
   ./gradlew assembleDebug -PwebAppUrl=https://your-username.github.io/your-repo/
   ```

2. **Add offline fallback assets** in `app/src/main/assets/`:
   - Copy your built web app (`index.html`, JS, CSS, images, JSON files) into `android/app/src/main/assets/`.
   - Assets are served via `WebViewAssetLoader` from `https://appassets.androidplatform.net/assets/index.html` so `localStorage`, `IndexedDB`, ES modules, and `fetch()` work over a real HTTPS origin.
   - Until you replace it, the included `index.html` shows a clean offline fallback page with built-in tests for `localStorage`, `IndexedDB`, file picker, and `speechSynthesis`.

3. **Build locally**:
   ```bash
   cd android
   ./gradlew assembleDebug
   ```
   The installable APK is written to:
   `android/app/build/outputs/apk/debug/app-debug.apk`

4. **Build on GitHub Actions (free)**:
   Push the repo with [build-android-apk.yml](../.github/workflows/build-android-apk.yml) to GitHub, open the **Actions** tab, and download the `NEET-2027-Study-Hub-debug-apk` artifact after the run finishes.

## Included Features

- **`localStorage` & `IndexedDB`**: Enabled via `domStorageEnabled`, `databaseEnabled`, cookies, and `WebViewAssetLoader` HTTPS origin.
  - Note: Browser storage is origin-scoped. Data saved on `https://<user>.github.io` is cached separately from `https://appassets.androidplatform.net`. When offline after a previous successful online visit, the wrapper tries the cached GitHub Pages copy first (`LOAD_CACHE_ELSE_NETWORK`) before falling back to local `assets/index.html`.
- **File Picker (`<input type="file">`)**: Implemented with AndroidX `ActivityResultContracts.StartActivityForResult`, multi-select (`ClipData`), and extension-to-MIME normalization (so `.json`, `.csv`, `.pdf`, `.txt`, and images stay selectable).
- **`speechSynthesis` (Web Speech TTS)**: Automatically bridges `window.speechSynthesis` and `SpeechSynthesisUtterance` to Android's native `TextToSpeech` engine (`TtsBridge.java`) whenever stock WebView lacks native voices, with `<queries>` declared for Android 11+ TTS engines.
- **Offline fallback & external links**: Falls back to local assets on offline launch or main-frame network/HTTP errors (`>= 400`), keeps internal navigation in the WebView, and opens external links in the default browser.
- **Android 15 edge-to-edge & back button**: Uses `EdgeToEdge` + `WindowInsetsCompat` padding and `OnBackPressedCallback`.
