package com.dipanshu.neet2027;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.MimeTypeMap;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.SystemBarStyle;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * MedSutra Core — Strict Live Online-Only Android WebView Wrapper.
 * - Zero bundled offline assets, zero WebViewAssetLoader / appassets offline fallback.
 * - WebSettings.LOAD_NO_CACHE + startup cache clear + Service Worker / Cache Storage purge.
 * - Native live-connection error overlay on offline or HTTP >= 400 errors.
 * - Blocks ALL PDF auto-saving/downloading; permits explicit user-clicked .html downloads only.
 * - Preserves hi-IN / en-IN speechSynthesis via TtsBridge.
 */
public class MainActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "medsutra_online_only";
    private static final String KEY_HARD_PURGE_V2 = "hard_purge_done_v2";

    private WebView webView;
    private ProgressBar loadingSpinner;
    private FrameLayout errorContainer;
    private TextView errorTitle;
    private TextView errorMessage;
    private TtsBridge ttsBridge;

    private String liveHomeUrl;
    private String allowedOrigin;
    private String allowedHost;
    private boolean mainFrameFailed = false;

    private ValueCallback<Uri[]> filePathCallback;
    private ActivityResultLauncher<Intent> fileChooserLauncher;

    /**
     * Injected into the live hub origin to enforce strict online-only rules:
     * 1) Block & unregister all Service Workers.
     * 2) Delete all Cache Storage buckets, block future caches.open(), & delete legacy offline IndexedDB.
     * 3) Remove legacy offline/pre-seeded localStorage keys.
     * 4) Keep Home minimal: existing Midnight Indigo layout/theme showing ONLY subject names.
     * 5) Attach an explicit on-demand HTML-only Download button onto TOOL (.html) items
     *    (zero pre-saved/offline-ready state, zero PDF download or auto-caching).
     */
    private static final String ONLINE_ONLY_GUARD_JS =
            "(function(){" +
            "  if (window.__medsutraOnlineOnlyGuard) return;" +
            "  window.__medsutraOnlineOnlyGuard = true;" +
            "  try {" +
            "    if (!document.getElementById('ms-online-only-home-css')) {" +
            "      var st = document.createElement('style');" +
            "      st.id = 'ms-online-only-home-css';" +
            "      st.textContent = '.ms-view:has(.ms-tracks-grid) .ms-marks-card,.ms-view:has(.ms-tracks-grid) .ms-section-head,.ms-tracks-grid .ms-track-sub{display:none!important;}';" +
            "      (document.head || document.documentElement).appendChild(st);" +
            "    }" +
            "  } catch(e) {}" +
            "  try {" +
            "    if (navigator.serviceWorker) {" +
            "      navigator.serviceWorker.register = function() {" +
            "        return Promise.reject(new Error('Service Workers disabled in online-only mode'));" +
            "      };" +
            "      navigator.serviceWorker.getRegistrations().then(function(regs) {" +
            "        regs.forEach(function(r) { r.unregister().catch(function(){}); });" +
            "      }).catch(function(){});" +
            "    }" +
            "  } catch(e) {}" +
            "  try {" +
            "    if (window.caches) {" +
            "      if (caches.keys) {" +
            "        caches.keys().then(function(keys) {" +
            "          keys.forEach(function(k) { caches.delete(k).catch(function(){}); });" +
            "        }).catch(function(){});" +
            "      }" +
            "      caches.open = function() {" +
            "        return Promise.reject(new Error('Cache Storage disabled in online-only mode'));" +
            "      };" +
            "    }" +
            "  } catch(e) {}" +
            "  try {" +
            "    if (window.indexedDB && indexedDB.databases) {" +
            "      indexedDB.databases().then(function(dbs) {" +
            "        dbs.forEach(function(db) {" +
            "          if (db && db.name && /medsutra|neet|offline|chapter|pdf|study|cache|sw/i.test(db.name)) {" +
            "            indexedDB.deleteDatabase(db.name);" +
            "          }" +
            "        });" +
            "      }).catch(function(){});" +
            "    }" +
            "  } catch(e) {}" +
            "  try {" +
            "    var legacyRe = /^(neet_study_hub_v1|medsutra_offline|medsutra_saved|medsutra_cached|medsutra_catalog|medsutra_pdf|medsutra_html|medsutra_ready)/i;" +
            "    var drop = [];" +
            "    for (var i = 0; i < localStorage.length; i++) {" +
            "      var k = localStorage.key(i);" +
            "      if (k && legacyRe.test(k)) drop.push(k);" +
            "    }" +
            "    drop.forEach(function(k) { localStorage.removeItem(k); });" +
            "  } catch(e) {}" +
            "  try {" +
            "    function simplifyHomeView() {" +
            "      var grid = document.querySelector('.ms-tracks-grid');" +
            "      if (!grid) return;" +
            "      var view = grid.closest('.ms-view') || document;" +
            "      view.querySelectorAll('.ms-marks-card,.ms-section-head').forEach(function(el) {" +
            "        el.style.display = 'none';" +
            "      });" +
            "      grid.querySelectorAll('.ms-track-sub').forEach(function(el) {" +
            "        el.style.display = 'none';" +
            "      });" +
            "    }" +
            "    var htmlMap = null;" +
            "    var mapPromise = null;" +
            "    function loadLiveHtmlMap() {" +
            "      if (htmlMap) return Promise.resolve(htmlMap);" +
            "      if (mapPromise) return mapPromise;" +
            "      mapPromise = fetch('./catalog.json?t=' + Date.now(), { cache: 'no-store' })" +
            "        .then(function(r) { return r.ok ? r.json() : null; })" +
            "        .then(function(cat) {" +
            "          var m = {};" +
            "          if (cat && cat.tracks) {" +
            "            Object.keys(cat.tracks).forEach(function(tk) {" +
            "              var chs = (cat.tracks[tk] && cat.tracks[tk].chapters) || [];" +
            "              chs.forEach(function(ch) {" +
            "                (ch.items || []).forEach(function(it) {" +
            "                  if (it && it.type === 'tool' && typeof it.url === 'string' && /\\.html?(\\?|#|$)/i.test(it.url)) {" +
            "                    var key = (ch.code || '') + '::' + (it.title || '');" +
            "                    m[key] = { url: it.url, title: it.title || 'module' };" +
            "                  }" +
            "                });" +
            "              });" +
            "            });" +
            "          }" +
            "          htmlMap = m;" +
            "          return m;" +
            "        }).catch(function() { mapPromise = null; return null; });" +
            "      return mapPromise;" +
            "    }" +
            "    function decorateHtmlButtons() {" +
            "      var body = document.getElementById('folderBody');" +
            "      if (!body) return;" +
            "      var banner = document.querySelector('.ms-chapter-banner h2');" +
            "      var code = banner ? (banner.textContent || '').split('·')[0].trim() : '';" +
            "      var rows = body.querySelectorAll('.ms-item-row');" +
            "      if (!rows.length) return;" +
            "      loadLiveHtmlMap().then(function(m) {" +
            "        if (!m) return;" +
            "        rows.forEach(function(row) {" +
            "          if (row.querySelector('[data-ms-html-dl]')) return;" +
            "          var pill = row.querySelector('.ms-type-pill');" +
            "          if (!pill || (pill.textContent || '').trim().toUpperCase() !== 'TOOL') return;" +
            "          var titleEl = row.querySelector('.ms-item-title');" +
            "          if (!titleEl) return;" +
            "          var clone = titleEl.cloneNode(true);" +
            "          var cp = clone.querySelector('.ms-type-pill');" +
            "          if (cp) cp.remove();" +
            "          var title = (clone.textContent || '').trim();" +
            "          var entry = m[code + '::' + title];" +
            "          if (!entry) return;" +
            "          var right = row.querySelector('.ms-item-right') || row;" +
            "          var dl = document.createElement('span');" +
            "          dl.setAttribute('role', 'button');" +
            "          dl.setAttribute('tabindex', '0');" +
            "          dl.setAttribute('data-ms-html-dl', '1');" +
            "          dl.textContent = '↓ Download';" +
            "          dl.style.cssText = 'display:inline-flex;align-items:center;padding:4px 8px;margin-top:4px;border-radius:8px;font-size:11px;font-weight:800;color:#67e8f9;background:rgba(6,182,212,0.16);border:1px solid rgba(34,211,238,0.4);cursor:pointer;white-space:nowrap;';" +
            "          function triggerDl(ev) {" +
            "            ev.stopPropagation();" +
            "            ev.preventDefault();" +
            "            dl.textContent = '...';" +
            "            var absUrl = new URL(entry.url, location.href).href;" +
            "            fetch(absUrl, { cache: 'no-store' })" +
            "              .then(function(r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.text(); })" +
            "              .then(function(html) {" +
            "                var parts = absUrl.split('?')[0].split('#')[0].split('/');" +
            "                var fname = parts[parts.length - 1] || (entry.title.replace(/[^a-zA-Z0-9_-]+/g, '_') + '.html');" +
            "                if (!/\\.html?$/i.test(fname)) fname += '.html';" +
            "                if (window.AndroidApp && window.AndroidApp.saveHtmlFile) {" +
            "                  window.AndroidApp.saveHtmlFile(fname, html);" +
            "                }" +
            "              })" +
            "              .catch(function() { if (window.AndroidApp && window.AndroidApp.toast) window.AndroidApp.toast('Download failed — check connection'); })" +
            "              .finally(function() { dl.textContent = '↓ Download'; });" +
            "          }" +
            "          dl.addEventListener('click', triggerDl);" +
            "          dl.addEventListener('keydown', function(ev) {" +
            "            if (ev.key === 'Enter' || ev.key === ' ') triggerDl(ev);" +
            "          });" +
            "          right.appendChild(dl);" +
            "        });" +
            "      });" +
            "    }" +
            "    function decorateView() {" +
            "      simplifyHomeView();" +
            "      decorateHtmlButtons();" +
            "    }" +
            "    var obsTimer = null;" +
            "    var mo = new MutationObserver(function() {" +
            "      if (obsTimer) clearTimeout(obsTimer);" +
            "      obsTimer = setTimeout(decorateView, 40);" +
            "    });" +
            "    function startObserver() {" +
            "      var root = document.getElementById('appView') || document.body;" +
            "      if (root) mo.observe(root, { childList: true, subtree: true });" +
            "      decorateView();" +
            "    }" +
            "    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', startObserver);" +
            "    else startObserver();" +
            "  } catch(e) {}" +
            "})();";

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        int bgColor = Color.parseColor("#06060D");
        EdgeToEdge.enable(this, SystemBarStyle.dark(bgColor), SystemBarStyle.dark(bgColor));
        setContentView(R.layout.activity_main);

        View rootContainer = findViewById(R.id.root_container);
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer, (view, windowInsets) -> {
            Insets insets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        liveHomeUrl = resolveLiveHomeUrl();
        Uri parsedHome = Uri.parse(liveHomeUrl);
        allowedHost = parsedHome.getHost() != null ? parsedHome.getHost().toLowerCase(Locale.ROOT) : "";
        allowedOrigin = (parsedHome.getScheme() != null ? parsedHome.getScheme() : "https")
                + "://" + allowedHost;

        webView = findViewById(R.id.web_view);
        loadingSpinner = findViewById(R.id.loading_spinner);
        errorContainer = findViewById(R.id.error_container);
        errorTitle = findViewById(R.id.error_title);
        errorMessage = findViewById(R.id.error_message);
        Button btnRetry = findViewById(R.id.btn_retry);
        Button btnClearRetry = findViewById(R.id.btn_clear_retry);

        btnRetry.setOnClickListener(v -> {
            webView.clearCache(true);
            loadLiveHome();
        });

        btnClearRetry.setOnClickListener(v -> {
            performFullReset();
            Toast.makeText(this, R.string.cache_cleared, Toast.LENGTH_SHORT).show();
            loadLiveHome();
        });

        purgeLegacyLocalFiles();
        setupFileChooserLauncher();
        setupWebView();
        runOneTimeUpgradePurgeIfNeeded();
        setupBackNavigation();

        loadLiveHome();
    }

    private String resolveLiveHomeUrl() {
        String override = BuildConfig.WEB_APP_URL_OVERRIDE;
        if (!TextUtils.isEmpty(override) && override.startsWith("https://")) {
            return override;
        }
        return getString(R.string.web_app_url);
    }

    /**
     * Deletes any leftover internal offline PDF/annotation directories from earlier builds.
     */
    private void purgeLegacyLocalFiles() {
        deleteRecursive(new File(getCacheDir(), "pdfs"));
        deleteRecursive(new File(getFilesDir(), "pdf_annotations"));
    }

    private void deleteRecursive(@Nullable File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private void runOneTimeUpgradePurgeIfNeeded() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (!prefs.getBoolean(KEY_HARD_PURGE_V2, false)) {
            performFullReset();
            prefs.edit().putBoolean(KEY_HARD_PURGE_V2, true).apply();
        } else {
            // Always clear HTTP cache on startup in strict online-only mode
            webView.clearCache(true);
        }
    }

    private void performFullReset() {
        purgeLegacyLocalFiles();
        deleteRecursive(getCacheDir());
        if (webView != null) {
            webView.stopLoading();
            webView.clearCache(true);
            webView.clearHistory();
            webView.clearFormData();
        }
        WebStorage.getInstance().deleteAllData();
        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.removeAllCookies(null);
        cookieManager.flush();
    }

    private void loadLiveHome() {
        if (!isNetworkAvailable()) {
            showErrorOverlay(getString(R.string.offline_title), getString(R.string.offline_message));
            return;
        }
        mainFrameFailed = false;
        errorContainer.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        loadingSpinner.setVisibility(View.VISIBLE);
        webView.clearCache(true);
        webView.loadUrl(liveHomeUrl);
    }

    private void showErrorOverlay(String title, String message) {
        runOnUiThread(() -> {
            loadingSpinner.setVisibility(View.GONE);
            webView.setVisibility(View.GONE);
            errorTitle.setText(title);
            errorMessage.setText(message);
            errorContainer.setVisibility(View.VISIBLE);
        });
    }

    private void setupFileChooserLauncher() {
        fileChooserLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (filePathCallback == null) {
                        return;
                    }
                    Uri[] results = null;
                    if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                        Intent data = result.getData();
                        ClipData clipData = data.getClipData();
                        if (clipData != null && clipData.getItemCount() > 0) {
                            List<Uri> uris = new ArrayList<>();
                            for (int i = 0; i < clipData.getItemCount(); i++) {
                                Uri itemUri = clipData.getItemAt(i).getUri();
                                if (itemUri != null) {
                                    uris.add(itemUri);
                                }
                            }
                            results = uris.toArray(new Uri[0]);
                        } else if (data.getData() != null) {
                            results = new Uri[]{data.getData()};
                        } else {
                            results = WebChromeClient.FileChooserParams.parseResult(
                                    result.getResultCode(), data
                            );
                        }
                    }
                    filePathCallback.onReceiveValue(results);
                    filePathCallback = null;
                }
        );
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(false);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setTextZoom(100);

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);

        ttsBridge = new TtsBridge(this, webView);
        webView.addJavascriptInterface(ttsBridge, "AndroidTTS");
        webView.addJavascriptInterface(new AppBridge(), "AndroidApp");

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
                && !TextUtils.isEmpty(allowedOrigin)) {
            Set<String> allowedOrigins = Collections.singleton(allowedOrigin);
            WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    TtsBridge.getPolyfillJs(),
                    allowedOrigins
            );
            WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    ONLINE_ONLY_GUARD_JS,
                    allowedOrigins
            );
        }

        webView.setWebViewClient(new OnlineOnlyWebViewClient());
        webView.setWebChromeClient(new OnlineOnlyChromeClient());

        // Strict HTML-only download listener: block ALL PDFs and non-HTML files
        webView.setDownloadListener((url, userAgent, contentDisposition, mimetype, contentLength) -> {
            if (isPdfDownload(url, contentDisposition, mimetype)) {
                Toast.makeText(this, R.string.pdf_download_blocked, Toast.LENGTH_SHORT).show();
                return;
            }
            if (!isHtmlDownload(url, contentDisposition, mimetype)) {
                Toast.makeText(this, R.string.non_html_download_blocked, Toast.LENGTH_SHORT).show();
                return;
            }
            enqueueExplicitHtmlDownload(url, userAgent, contentDisposition, mimetype);
        });
    }

    private boolean isPdfDownload(String url, String contentDisposition, String mimetype) {
        String lowerUrl = url != null ? url.toLowerCase(Locale.ROOT) : "";
        String lowerMime = mimetype != null ? mimetype.toLowerCase(Locale.ROOT) : "";
        String lowerDisp = contentDisposition != null ? contentDisposition.toLowerCase(Locale.ROOT) : "";
        if (lowerMime.contains("application/pdf") || lowerMime.contains("/pdf")) {
            return true;
        }
        String path = lowerUrl.split("\\?")[0].split("#")[0];
        if (path.endsWith(".pdf") || lowerDisp.contains(".pdf")) {
            return true;
        }
        return lowerUrl.contains("drive.google.com") && lowerUrl.contains("export=download");
    }

    private boolean isHtmlDownload(String url, String contentDisposition, String mimetype) {
        String lowerUrl = url != null ? url.toLowerCase(Locale.ROOT) : "";
        String lowerMime = mimetype != null ? mimetype.toLowerCase(Locale.ROOT) : "";
        String lowerDisp = contentDisposition != null ? contentDisposition.toLowerCase(Locale.ROOT) : "";
        if (!lowerUrl.startsWith("https://")) {
            return false;
        }
        String path = lowerUrl.split("\\?")[0].split("#")[0];
        if (path.endsWith(".html") || path.endsWith(".htm")) {
            return true;
        }
        if (lowerDisp.contains(".html") || lowerDisp.contains(".htm")) {
            return true;
        }
        return lowerMime.startsWith("text/html");
    }

    private void enqueueExplicitHtmlDownload(
            String url,
            String userAgent,
            String contentDisposition,
            String mimetype
    ) {
        try {
            String fileName = sanitizeHtmlFileName(
                    URLUtil.guessFileName(url, contentDisposition, "text/html")
            );
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            request.setMimeType("text/html");
            request.setTitle(fileName);
            request.setDescription("MedSutra HTML module");
            if (!TextUtils.isEmpty(userAgent)) {
                request.addRequestHeader("User-Agent", userAgent);
            }
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);

            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm != null) {
                dm.enqueue(request);
                Toast.makeText(this, getString(R.string.html_saved_template, fileName), Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, R.string.html_save_failed, Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, R.string.html_save_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private String sanitizeHtmlFileName(@Nullable String raw) {
        String base = TextUtils.isEmpty(raw) ? "module.html" : raw;
        base = base.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (base.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            base = base.substring(0, base.length() - 4);
        }
        if (!base.toLowerCase(Locale.ROOT).endsWith(".html")
                && !base.toLowerCase(Locale.ROOT).endsWith(".htm")) {
            base = base + ".html";
        }
        return base;
    }

    private boolean saveHtmlToPublicDownloads(String rawFileName, String htmlContent) {
        if (TextUtils.isEmpty(htmlContent)) {
            return false;
        }
        if (rawFileName != null && rawFileName.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            runOnUiThread(() -> Toast.makeText(this, R.string.pdf_download_blocked, Toast.LENGTH_SHORT).show());
            return false;
        }
        String fileName = sanitizeHtmlFileName(rawFileName);
        byte[] bytes = htmlContent.getBytes(StandardCharsets.UTF_8);

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver resolver = getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                values.put(MediaStore.Downloads.MIME_TYPE, "text/html");
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    throw new IllegalStateException("MediaStore insert returned null");
                }
                try (OutputStream out = resolver.openOutputStream(uri)) {
                    if (out == null) {
                        throw new IllegalStateException("OutputStream is null");
                    }
                    out.write(bytes);
                    out.flush();
                }
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                if (!dir.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                }
                File outFile = new File(dir, fileName);
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    fos.write(bytes);
                    fos.flush();
                }
            }
            runOnUiThread(() ->
                    Toast.makeText(this, getString(R.string.html_saved_template, fileName), Toast.LENGTH_SHORT).show());
            return true;
        } catch (Throwable t) {
            runOnUiThread(() -> Toast.makeText(this, R.string.html_save_failed, Toast.LENGTH_SHORT).show());
            return false;
        }
    }

    private void setupBackNavigation() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (errorContainer.getVisibility() == View.VISIBLE) {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                    return;
                }
                if (webView != null) {
                    webView.evaluateJavascript(
                            "(function(){ return window.__medsutraHandleBack ? window.__medsutraHandleBack() : false; })()",
                            result -> {
                                if ("true".equals(result)) {
                                    return;
                                }
                                if (webView != null && webView.canGoBack()) {
                                    webView.goBack();
                                } else {
                                    setEnabled(false);
                                    getOnBackPressedDispatcher().onBackPressed();
                                }
                            }
                    );
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });
    }

    private boolean isNetworkAvailable() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            return false;
        }
        Network active = cm.getActiveNetwork();
        if (active == null) {
            return false;
        }
        NetworkCapabilities caps = cm.getNetworkCapabilities(active);
        return caps != null
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private void openExternalUrl(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.no_app_for_link, Toast.LENGTH_SHORT).show();
        }
    }

    private void injectGuards(WebView view, @Nullable String url) {
        if (url != null && url.startsWith(allowedOrigin)) {
            view.evaluateJavascript(TtsBridge.getPolyfillJs(), null);
            view.evaluateJavascript(ONLINE_ONLY_GUARD_JS, null);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
        }
    }

    @Override
    protected void onPause() {
        if (webView != null) {
            webView.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (filePathCallback != null) {
            filePathCallback.onReceiveValue(null);
            filePathCallback = null;
        }
        if (ttsBridge != null) {
            ttsBridge.shutdown();
            ttsBridge = null;
        }
        if (webView != null) {
            webView.stopLoading();
            webView.removeJavascriptInterface("AndroidTTS");
            webView.removeJavascriptInterface("AndroidApp");
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    /**
     * Minimal online-only JS bridge exposed as window.AndroidApp.
     * Zero PDF saving, zero IndexedDB/Cache Storage persistence.
     */
    private final class AppBridge {
        @JavascriptInterface
        public boolean isNetworkAvailable() {
            return MainActivity.this.isNetworkAvailable();
        }

        @JavascriptInterface
        public String getAppVersion() {
            return BuildConfig.VERSION_NAME;
        }

        @JavascriptInterface
        public void resetAndReload() {
            runOnUiThread(() -> {
                performFullReset();
                loadLiveHome();
            });
        }

        @JavascriptInterface
        public boolean saveHtmlFile(String filename, String htmlContent) {
            return saveHtmlToPublicDownloads(filename, htmlContent);
        }

        @JavascriptInterface
        public void toast(String message) {
            if (!TextUtils.isEmpty(message)) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show());
            }
        }
    }

    private final class OnlineOnlyWebViewClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
            String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";

            if ("data".equals(scheme) || "blob".equals(scheme) || "about".equals(scheme)) {
                return false;
            }
            if ("http".equals(scheme) || "https".equals(scheme)) {
                if (request.isForMainFrame() && !isNetworkAvailable()) {
                    mainFrameFailed = true;
                    showErrorOverlay(
                            getString(R.string.offline_title),
                            getString(R.string.offline_message)
                    );
                    return true;
                }
                if (!request.isForMainFrame() || host.equals(allowedHost)) {
                    return false;
                }
                openExternalUrl(uri);
                return true;
            }
            openExternalUrl(uri);
            return true;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            super.onPageStarted(view, url, favicon);
            if (url != null && url.startsWith("https://") && !isNetworkAvailable()) {
                mainFrameFailed = true;
                view.stopLoading();
                showErrorOverlay(
                        getString(R.string.offline_title),
                        getString(R.string.offline_message)
                );
                return;
            }
            mainFrameFailed = false;
            if (url != null && url.startsWith(allowedOrigin)) {
                loadingSpinner.setVisibility(View.VISIBLE);
            }
            injectGuards(view, url);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            loadingSpinner.setVisibility(View.GONE);
            if (!mainFrameFailed && errorContainer.getVisibility() != View.VISIBLE) {
                webView.setVisibility(View.VISIBLE);
            }
            injectGuards(view, url);
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            super.onReceivedError(view, request, error);
            if (request.isForMainFrame()) {
                mainFrameFailed = true;
                String desc = error != null && error.getDescription() != null
                        ? error.getDescription().toString()
                        : "Network unavailable";
                showErrorOverlay(
                        getString(R.string.offline_title),
                        getString(R.string.error_generic_template, desc)
                );
            }
        }

        @Override
        public void onReceivedHttpError(
                WebView view,
                WebResourceRequest request,
                WebResourceResponse errorResponse
        ) {
            super.onReceivedHttpError(view, request, errorResponse);
            if (request.isForMainFrame() && errorResponse != null && errorResponse.getStatusCode() >= 400) {
                mainFrameFailed = true;
                int code = errorResponse.getStatusCode();
                showErrorOverlay(
                        getString(R.string.offline_title),
                        getString(R.string.error_http_template, code)
                );
            }
        }
    }

    private final class OnlineOnlyChromeClient extends WebChromeClient {
        @Override
        public boolean onShowFileChooser(
                WebView webView,
                ValueCallback<Uri[]> callback,
                FileChooserParams fileChooserParams
        ) {
            if (filePathCallback != null) {
                filePathCallback.onReceiveValue(null);
            }
            filePathCallback = callback;

            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            Set<String> mimeTypes = normalizeAcceptTypes(fileChooserParams != null ? fileChooserParams.getAcceptTypes() : null);
            if (mimeTypes.isEmpty()) {
                intent.setType("*/*");
            } else if (mimeTypes.size() == 1) {
                intent.setType(mimeTypes.iterator().next());
            } else {
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toArray(new String[0]));
            }
            try {
                fileChooserLauncher.launch(Intent.createChooser(intent, getString(R.string.choose_file)));
                return true;
            } catch (ActivityNotFoundException e) {
                filePathCallback = null;
                Toast.makeText(MainActivity.this, R.string.no_file_picker, Toast.LENGTH_SHORT).show();
                return false;
            }
        }

        private Set<String> normalizeAcceptTypes(@Nullable String[] acceptTypes) {
            Set<String> resolved = new LinkedHashSet<>();
            if (acceptTypes == null) {
                return resolved;
            }
            MimeTypeMap mimeMap = MimeTypeMap.getSingleton();
            for (String raw : acceptTypes) {
                if (raw == null) continue;
                for (String token : raw.split(",")) {
                    String t = token.trim().toLowerCase(Locale.ROOT);
                    if (t.isEmpty()) continue;
                    if (t.contains("/")) {
                        resolved.add(t);
                    } else if (t.startsWith(".")) {
                        String mapped = mimeMap.getMimeTypeFromExtension(t.substring(1));
                        if (mapped != null) resolved.add(mapped);
                        else {
                            resolved.clear();
                            return resolved;
                        }
                    }
                }
            }
            return resolved;
        }

        @Override
        public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
            new AlertDialog.Builder(MainActivity.this)
                    .setTitle(R.string.app_name)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> result.confirm())
                    .setOnCancelListener(dialog -> result.cancel())
                    .show();
            return true;
        }

        @Override
        public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
            new AlertDialog.Builder(MainActivity.this)
                    .setTitle(R.string.app_name)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> result.confirm())
                    .setNegativeButton(android.R.string.cancel, (dialog, which) -> result.cancel())
                    .setOnCancelListener(dialog -> result.cancel())
                    .show();
            return true;
        }

        @Override
        public boolean onJsPrompt(
                WebView view,
                String url,
                String message,
                String defaultValue,
                JsPromptResult result
        ) {
            EditText input = new EditText(MainActivity.this);
            input.setText(defaultValue);
            new AlertDialog.Builder(MainActivity.this)
                    .setTitle(R.string.app_name)
                    .setMessage(message)
                    .setView(input)
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> result.confirm(input.getText().toString()))
                    .setNegativeButton(android.R.string.cancel, (dialog, which) -> result.cancel())
                    .setOnCancelListener(dialog -> result.cancel())
                    .show();
            return true;
        }
    }
}
