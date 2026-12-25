package com.dipanshu.neet2027;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Base64;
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
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.Toast;

import android.graphics.Color;
import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Hybrid Online + Offline WebView wrapper for MedSutra.
 * - Loads GitHub Pages (https://drdipanshujaiswal-cloud.github.io/MBBS1/) when online.
 * - Instantly falls back to bundled assets (https://appassets.androidplatform.net/assets/index.html)
 *   on 404, network error, or airplane mode / offline state.
 * - Supports Android DownloadManager for external file/ZIP/HTML downloads, built-in ZIP HTML
 *   extraction for IndexedDB imports, Save-As export, offline PdfRenderer viewer, file picker,
 *   localStorage, IndexedDB, Cache Storage, and hi-IN / en-IN speechSynthesis via Android TTS.
 */
public class MainActivity extends AppCompatActivity {

    private static final String LOCAL_ASSET_HOST = "appassets.androidplatform.net";
    private static final String LOCAL_FALLBACK_URL = "https://" + LOCAL_ASSET_HOST + "/assets/index.html";
    private static final long REMOTE_LOAD_TIMEOUT_MS = 6000L;
    private static final int MAX_ZIP_HTML_ENTRIES = 60;
    private static final int MAX_ZIP_ENTRY_BYTES = 12 * 1024 * 1024;
    private static final Pattern TITLE_PATTERN = Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private WebView webView;
    private ProgressBar progressBar;
    private WebViewAssetLoader assetLoader;
    private TtsBridge ttsBridge;
    private final Handler timeoutHandler = new Handler(Looper.getMainLooper());

    private ValueCallback<Uri[]> filePathCallback;
    private ActivityResultLauncher<Intent> fileChooserLauncher;
    private ActivityResultLauncher<Intent> saveFileLauncher;

    private String pendingSaveContent = null;
    private String remoteUrl = "";
    private String remoteHost = "";
    private String remoteOrigin = "";
    private boolean isRemoteConfigured = false;
    private boolean showingFallback = false;
    private boolean remoteLoadFinished = false;
    private String fallbackReason = "none";

    private final Runnable timeoutRunnable = () -> {
        if (!remoteLoadFinished && !showingFallback && webView != null) {
            webView.stopLoading();
            loadLocalFallback("timeout");
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this,
                SystemBarStyle.dark(Color.parseColor("#0B1120")),
                SystemBarStyle.dark(Color.parseColor("#0B1120")));
        setContentView(R.layout.activity_main);

        View rootContainer = findViewById(R.id.root_container);
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer, (view, windowInsets) -> {
            Insets insets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        webView = findViewById(R.id.web_view);
        progressBar = findViewById(R.id.progress_bar);

        resolveRemoteUrl();
        setupActivityLaunchers();
        setupAssetLoader();
        setupWebView();
        setupBackNavigation();

        loadInitialPage();
    }

    private void resolveRemoteUrl() {
        String overrideUrl = BuildConfig.WEB_APP_URL_OVERRIDE != null
                ? BuildConfig.WEB_APP_URL_OVERRIDE.trim()
                : "";
        remoteUrl = !overrideUrl.isEmpty()
                ? overrideUrl
                : getString(R.string.web_app_url).trim();

        Uri uri = Uri.parse(remoteUrl);
        String scheme = uri.getScheme();
        String host = uri.getHost();
        isRemoteConfigured = ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
                && !TextUtils.isEmpty(host);
        if (isRemoteConfigured) {
            remoteHost = host.toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            remoteOrigin = scheme.toLowerCase(Locale.ROOT) + "://" + remoteHost + (port != -1 ? ":" + port : "");
        } else {
            remoteHost = "";
            remoteOrigin = "";
        }
    }

    private void setupActivityLaunchers() {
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

        saveFileLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    String content = pendingSaveContent;
                    pendingSaveContent = null;
                    if (result.getResultCode() != Activity.RESULT_OK
                            || result.getData() == null
                            || result.getData().getData() == null
                            || content == null) {
                        return;
                    }
                    Uri targetUri = result.getData().getData();
                    try (OutputStream out = getContentResolver().openOutputStream(targetUri)) {
                        if (out == null) {
                            Toast.makeText(this, R.string.file_save_failed, Toast.LENGTH_SHORT).show();
                            return;
                        }
                        out.write(content.getBytes(StandardCharsets.UTF_8));
                        out.flush();
                        Toast.makeText(this, R.string.file_saved, Toast.LENGTH_SHORT).show();
                    } catch (Throwable t) {
                        Toast.makeText(this, R.string.file_save_failed, Toast.LENGTH_SHORT).show();
                    }
                }
        );
    }

    private void setupAssetLoader() {
        assetLoader = new WebViewAssetLoader.Builder()
                .setDomain(LOCAL_ASSET_HOST)
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);      // localStorage & sessionStorage
        settings.setDatabaseEnabled(true);        // IndexedDB & Web storage
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setAllowContentAccess(true);     // content:// URIs from file picker
        settings.setAllowFileAccess(true);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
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

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            Set<String> allowedOrigins = new HashSet<>(Arrays.asList("https://" + LOCAL_ASSET_HOST));
            if (!remoteOrigin.isEmpty()) {
                allowedOrigins.add(remoteOrigin);
            }
            WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    TtsBridge.getPolyfillJs(),
                    allowedOrigins
            );
        }

        webView.setWebViewClient(new HybridWebViewClient());
        webView.setWebChromeClient(new HybridWebChromeClient());

        // External file/ZIP/HTML/PDF downloads via Android DownloadManager only for external non-appassets URLs
        webView.setDownloadListener((url, userAgent, contentDisposition, mimetype, contentLength) -> {
            if (TextUtils.isEmpty(url)) {
                return;
            }
            if (url.startsWith("data:")) {
                int commaIdx = url.indexOf(',');
                if (commaIdx != -1) {
                    String header = url.substring(5, commaIdx);
                    String body = url.substring(commaIdx + 1);
                    String mime = !TextUtils.isEmpty(mimetype) ? mimetype : "text/html";
                    String ext = mime.contains("json") ? ".json" : (mime.contains("plain") ? ".txt" : ".html");
                    String decoded = header.contains(";base64")
                            ? new String(Base64.decode(body, Base64.DEFAULT), StandardCharsets.UTF_8)
                            : Uri.decode(body);
                    launchSaveDocument("medsutra-export" + ext, mime, decoded);
                }
                return;
            }
            Uri parsed = Uri.parse(url);
            String host = parsed.getHost() != null ? parsed.getHost().toLowerCase(Locale.ROOT) : "";
            String path = parsed.getPath() != null ? parsed.getPath().toLowerCase(Locale.ROOT) : "";
            if (LOCAL_ASSET_HOST.equals(host) || (isInternalHost(host) && (path.endsWith(".html") || path.endsWith(".htm")))) {
                return;
            }
            enqueueDownload(url, userAgent, contentDisposition, mimetype);
        });
    }

    private void setupBackNavigation() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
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

    private void loadInitialPage() {
        if (isRemoteConfigured && isNetworkAvailable()) {
            loadRemote();
        } else {
            loadLocalFallback(isRemoteConfigured ? "offline" : "unconfigured");
        }
    }

    private void loadRemote() {
        showingFallback = false;
        remoteLoadFinished = false;
        fallbackReason = "none";
        timeoutHandler.removeCallbacks(timeoutRunnable);
        timeoutHandler.postDelayed(timeoutRunnable, REMOTE_LOAD_TIMEOUT_MS);
        webView.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
        webView.loadUrl(remoteUrl);
    }

    private void loadLocalFallback(String reason) {
        timeoutHandler.removeCallbacks(timeoutRunnable);
        if (showingFallback && LOCAL_FALLBACK_URL.equals(webView.getUrl())) {
            return;
        }
        showingFallback = true;
        remoteLoadFinished = true;
        fallbackReason = reason;
        webView.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
        webView.loadUrl(LOCAL_FALLBACK_URL);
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

    private boolean enqueueDownload(
            String url,
            @Nullable String userAgent,
            @Nullable String contentDisposition,
            @Nullable String mimeType
    ) {
        try {
            Uri uri = Uri.parse(url);
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                Toast.makeText(this, R.string.download_failed, Toast.LENGTH_SHORT).show();
                return false;
            }
            DownloadManager.Request req = new DownloadManager.Request(uri);
            String guessedName = URLUtil.guessFileName(url, contentDisposition, mimeType);
            if (!TextUtils.isEmpty(mimeType)) {
                req.setMimeType(mimeType);
            }
            String cookies = CookieManager.getInstance().getCookie(url);
            if (!TextUtils.isEmpty(cookies)) {
                req.addRequestHeader("cookie", cookies);
            }
            if (!TextUtils.isEmpty(userAgent)) {
                req.addRequestHeader("User-Agent", userAgent);
            }
            req.setTitle(guessedName);
            req.setDescription("MedSutra download");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, guessedName);

            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) {
                Toast.makeText(this, R.string.download_failed, Toast.LENGTH_SHORT).show();
                return false;
            }
            dm.enqueue(req);
            Toast.makeText(this, getString(R.string.download_started) + " (" + guessedName + ")", Toast.LENGTH_SHORT).show();
            return true;
        } catch (Throwable t) {
            Toast.makeText(this, R.string.download_failed, Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private void launchSaveDocument(String filename, String mimeType, String content) {
        pendingSaveContent = content != null ? content : "";
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(!TextUtils.isEmpty(mimeType) ? mimeType : "application/octet-stream");
        intent.putExtra(Intent.EXTRA_TITLE, !TextUtils.isEmpty(filename) ? filename : "medsutra-export.html");
        try {
            saveFileLauncher.launch(intent);
        } catch (ActivityNotFoundException e) {
            pendingSaveContent = null;
            Toast.makeText(this, R.string.file_save_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private boolean isInternalHost(@Nullable String host) {
        if (TextUtils.isEmpty(host)) {
            return false;
        }
        String lower = host.toLowerCase(Locale.ROOT);
        return LOCAL_ASSET_HOST.equals(lower) || (!remoteHost.isEmpty() && remoteHost.equals(lower));
    }

    private void openExternalUrl(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.no_app_for_link, Toast.LENGTH_SHORT).show();
        }
    }

    private void injectTtsPolyfill(WebView view) {
        view.evaluateJavascript(TtsBridge.getPolyfillJs(), null);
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
        timeoutHandler.removeCallbacks(timeoutRunnable);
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
     * Hybrid helper bridge exposed as window.AndroidApp.
     */
    private final class AppBridge {
        @JavascriptInterface
        public boolean isOfflineOnly() {
            return false;
        }

        @JavascriptInterface
        public boolean isOfflineFallback() {
            return showingFallback;
        }

        @JavascriptInterface
        public String getFallbackReason() {
            return fallbackReason;
        }

        @JavascriptInterface
        public String getRemoteUrl() {
            return remoteUrl;
        }

        @JavascriptInterface
        public boolean isRemoteConfigured() {
            return isRemoteConfigured;
        }

        @JavascriptInterface
        public boolean isNetworkAvailable() {
            return MainActivity.this.isNetworkAvailable();
        }

        @JavascriptInterface
        public String getAppVersion() {
            return BuildConfig.VERSION_NAME;
        }

        @JavascriptInterface
        public void retryOnline() {
            runOnUiThread(() -> {
                if (!MainActivity.this.isNetworkAvailable()) {
                    Toast.makeText(MainActivity.this, R.string.still_offline, Toast.LENGTH_SHORT).show();
                    return;
                }
                loadRemote();
            });
        }

        @JavascriptInterface
        public void openBundledHub() {
            runOnUiThread(() -> loadLocalFallback("manual"));
        }

        @JavascriptInterface
        public void saveFile(String filename, String mimeType, String content) {
            runOnUiThread(() -> launchSaveDocument(filename, mimeType, content));
        }

        @JavascriptInterface
        public boolean downloadExternal(String url, String suggestedMime) {
            final boolean[] ok = new boolean[]{false};
            if (!MainActivity.this.isNetworkAvailable()) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, R.string.still_offline, Toast.LENGTH_SHORT).show());
                return false;
            }
            runOnUiThread(() -> ok[0] = enqueueDownload(url, null, null, suggestedMime));
            return true;
        }

        @JavascriptInterface
        public String extractZipEntriesJson(String base64Zip) {
            JSONArray out = new JSONArray();
            if (TextUtils.isEmpty(base64Zip)) {
                return out.toString();
            }
            try {
                String clean = base64Zip;
                int commaIdx = clean.indexOf(',');
                if (clean.startsWith("data:") && commaIdx != -1) {
                    clean = clean.substring(commaIdx + 1);
                }
                byte[] zipBytes = Base64.decode(clean, Base64.DEFAULT);
                try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
                    ZipEntry entry;
                    int count = 0;
                    byte[] buf = new byte[8192];
                    while ((entry = zis.getNextEntry()) != null && count < MAX_ZIP_HTML_ENTRIES) {
                        if (entry.isDirectory()) {
                            zis.closeEntry();
                            continue;
                        }
                        String rawName = entry.getName();
                        if (rawName == null || rawName.contains("..") || rawName.contains("__MACOSX")) {
                            zis.closeEntry();
                            continue;
                        }
                        String baseName = rawName.substring(rawName.lastIndexOf('/') + 1)
                                .replace("\u200b", "")
                                .replace("\ufeff", "")
                                .trim();
                        String lower = baseName.toLowerCase(Locale.ROOT);
                        if (baseName.startsWith(".") || !(lower.endsWith(".html") || lower.endsWith(".htm"))) {
                            zis.closeEntry();
                            continue;
                        }
                        ByteArrayOutputStream baos = new ByteArrayOutputStream();
                        int read;
                        int total = 0;
                        boolean overflow = false;
                        while ((read = zis.read(buf)) != -1) {
                            total += read;
                            if (total > MAX_ZIP_ENTRY_BYTES) {
                                overflow = true;
                                break;
                            }
                            baos.write(buf, 0, read);
                        }
                        zis.closeEntry();
                        if (overflow) {
                            continue;
                        }
                        String html = baos.toString(StandardCharsets.UTF_8.name());
                        Matcher m = TITLE_PATTERN.matcher(html.length() > 20000 ? html.substring(0, 20000) : html);
                        String title = m.find()
                                ? m.group(1).replaceAll("\\s+", " ").trim()
                                : baseName;
                        JSONObject item = new JSONObject();
                        item.put("file", baseName);
                        item.put("title", title.isEmpty() ? baseName : title);
                        item.put("html", html);
                        item.put("size", total);
                        out.put(item);
                        count++;
                    }
                }
            } catch (Throwable ignored) {
                return new JSONArray().toString();
            }
            return out.toString();
        }

        @JavascriptInterface
        public boolean openLocalPdf(String filename, String base64Data) {
            return openLocalPdfWithKey(filename, base64Data, filename);
        }

        @JavascriptInterface
        public boolean openLocalPdfWithKey(String filename, String base64Data, String docKey) {
            if (TextUtils.isEmpty(base64Data)) {
                return false;
            }
            try {
                String cleanBase64 = base64Data;
                int commaIdx = cleanBase64.indexOf(',');
                if (cleanBase64.startsWith("data:") && commaIdx != -1) {
                    cleanBase64 = cleanBase64.substring(commaIdx + 1);
                }
                byte[] bytes = Base64.decode(cleanBase64, Base64.DEFAULT);
                File pdfDir = new File(getCacheDir(), "pdfs");
                if (!pdfDir.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    pdfDir.mkdirs();
                }
                String safeName = (TextUtils.isEmpty(filename) ? "book.pdf" : filename)
                        .replaceAll("[^a-zA-Z0-9._-]", "_");
                if (!safeName.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
                    safeName = safeName + ".pdf";
                }
                File outFile = new File(pdfDir, safeName);
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    fos.write(bytes);
                    fos.flush();
                }
                final String resolvedDocKey = TextUtils.isEmpty(docKey) ? safeName : docKey;
                runOnUiThread(() -> {
                    Intent intent = new Intent(MainActivity.this, PdfViewerActivity.class);
                    intent.putExtra(PdfViewerActivity.EXTRA_PDF_PATH, outFile.getAbsolutePath());
                    intent.putExtra(PdfViewerActivity.EXTRA_PDF_TITLE,
                            TextUtils.isEmpty(filename) ? "Local PDF" : filename);
                    intent.putExtra(PdfViewerActivity.EXTRA_DOC_KEY, resolvedDocKey);
                    startActivity(intent);
                });
                return true;
            } catch (Throwable t) {
                runOnUiThread(() ->
                        Toast.makeText(MainActivity.this, R.string.pdf_open_failed, Toast.LENGTH_SHORT).show());
                return false;
            }
        }
    }

    private final class HybridWebViewClient extends WebViewClient {
        @Nullable
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
            if (LOCAL_ASSET_HOST.equals(host)) {
                return assetLoader.shouldInterceptRequest(uri);
            }
            return null;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";

            if ("data".equals(scheme) || "blob".equals(scheme) || "about".equals(scheme)) {
                return false;
            }
            if ("http".equals(scheme) || "https".equals(scheme)) {
                if (isInternalHost(uri.getHost())) {
                    return false;
                }
                // Let embedded subframes (BOOK Drive / LECTURE YouTube previews) stay in iframe when online
                if (!request.isForMainFrame()) {
                    return false;
                }
                String path = uri.getPath() != null ? uri.getPath().toLowerCase(Locale.ROOT) : "";
                if (path.endsWith(".zip") || path.endsWith(".pdf")) {
                    enqueueDownload(uri.toString(), null, null, path.endsWith(".zip") ? "application/zip" : "application/pdf");
                    return true;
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
            injectTtsPolyfill(view);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            injectTtsPolyfill(view);
            if (!showingFallback && url != null && isRemoteConfigured) {
                Uri uri = Uri.parse(url);
                if (remoteHost.equalsIgnoreCase(uri.getHost())) {
                    remoteLoadFinished = true;
                    timeoutHandler.removeCallbacks(timeoutRunnable);
                }
            }
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            super.onReceivedError(view, request, error);
            if (request.isForMainFrame() && !LOCAL_ASSET_HOST.equalsIgnoreCase(request.getUrl().getHost())) {
                loadLocalFallback("network_error");
            }
        }

        @Override
        public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
            super.onReceivedHttpError(view, request, errorResponse);
            if (request.isForMainFrame()
                    && !LOCAL_ASSET_HOST.equalsIgnoreCase(request.getUrl().getHost())
                    && errorResponse.getStatusCode() >= 400) {
                loadLocalFallback("http_" + errorResponse.getStatusCode());
            }
        }
    }

    private final class HybridWebChromeClient extends WebChromeClient {
        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            if (newProgress >= 100) {
                progressBar.setVisibility(View.GONE);
            } else {
                progressBar.setVisibility(View.VISIBLE);
                progressBar.setProgress(newProgress);
            }
        }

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

            Intent contentIntent = buildFilePickerIntent(fileChooserParams);
            Intent chooserIntent = Intent.createChooser(contentIntent, getString(R.string.choose_file));
            try {
                fileChooserLauncher.launch(chooserIntent);
                return true;
            } catch (ActivityNotFoundException e) {
                filePathCallback = null;
                Toast.makeText(MainActivity.this, R.string.no_file_picker, Toast.LENGTH_SHORT).show();
                return false;
            }
        }

        private Intent buildFilePickerIntent(FileChooserParams params) {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            boolean allowMultiple = params != null
                    && params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE;
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, allowMultiple);

            Set<String> mimeTypes = normalizeAcceptTypes(params != null ? params.getAcceptTypes() : null);
            if (mimeTypes.isEmpty()) {
                intent.setType("*/*");
            } else if (mimeTypes.size() == 1) {
                intent.setType(mimeTypes.iterator().next());
            } else {
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toArray(new String[0]));
            }
            return intent;
        }

        private Set<String> normalizeAcceptTypes(@Nullable String[] acceptTypes) {
            Set<String> resolved = new LinkedHashSet<>();
            if (acceptTypes == null) {
                return resolved;
            }
            MimeTypeMap mimeMap = MimeTypeMap.getSingleton();
            for (String raw : acceptTypes) {
                if (raw == null) {
                    continue;
                }
                for (String token : raw.split(",")) {
                    String t = token.trim().toLowerCase(Locale.ROOT);
                    if (t.isEmpty()) {
                        continue;
                    }
                    if (t.contains("/")) {
                        resolved.add(t);
                    } else if (t.startsWith(".")) {
                        String mapped = mimeMap.getMimeTypeFromExtension(t.substring(1));
                        if (mapped != null) {
                            resolved.add(mapped);
                        } else {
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
