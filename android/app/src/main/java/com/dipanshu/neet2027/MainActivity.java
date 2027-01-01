package com.dipanshu.neet2027;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Base64;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.MimeTypeMap;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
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
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * MedSutra Core WebView wrapper (Antigravity-only locked single source of truth).
 * - Loads bundled local assets from https://appassets.androidplatform.net/assets/index.html.
 * - Zero DownloadManager triggers, zero external import/export UI, zero legacy auto-sync.
 * - Preserves localStorage (medsutra_auto_tracker_v1), IndexedDB, Cache Storage,
 *   read-only Google Drive /preview PDFs & YouTube /embed/ lectures when online,
 *   built-in Midnight Indigo offline PdfRenderer viewer, and hi-IN / en-IN speechSynthesis.
 */
public class MainActivity extends AppCompatActivity {

    private static final String LOCAL_ASSET_HOST = "appassets.androidplatform.net";
    private static final String LOCAL_HOME_URL = "https://" + LOCAL_ASSET_HOST + "/assets/index.html";

    private WebView webView;
    private WebViewAssetLoader assetLoader;
    private TtsBridge ttsBridge;

    private ValueCallback<Uri[]> filePathCallback;
    private ActivityResultLauncher<Intent> fileChooserLauncher;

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

        webView = findViewById(R.id.web_view);
        setupFileChooserLauncher();
        setupAssetLoader();
        setupWebView();
        setupBackNavigation();

        android.content.SharedPreferences prefs = getSharedPreferences("medsutra_prefs", Context.MODE_PRIVATE);
        if (!prefs.getBoolean("bio12_only_cache_reset_v6", false)) {
            webView.clearCache(true);
            prefs.edit().putBoolean("bio12_only_cache_reset_v6", true).apply();
        }
        webView.loadUrl(LOCAL_HOME_URL);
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
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setAllowContentAccess(true);
        settings.setAllowFileAccess(true);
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

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            Set<String> allowedOrigins = Collections.singleton("https://" + LOCAL_ASSET_HOST);
            WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    TtsBridge.getPolyfillJs(),
                    allowedOrigins
            );
        }

        webView.setWebViewClient(new CoreWebViewClient());
        webView.setWebChromeClient(new CoreWebChromeClient());

        // DownloadManager disabled per MedSutra Core locked spec
        webView.setDownloadListener((url, userAgent, contentDisposition, mimetype, contentLength) -> {
            // Intentionally no-op: no external DownloadManager or Files app triggers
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
     * Minimal helper bridge exposed as window.AndroidApp.
     * No external DownloadManager or JSON/HTML/ZIP export/import hooks.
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

    private final class CoreWebViewClient extends WebViewClient {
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
            String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";

            if ("data".equals(scheme) || "blob".equals(scheme) || "about".equals(scheme)) {
                return false;
            }
            if ("http".equals(scheme) || "https".equals(scheme)) {
                if (LOCAL_ASSET_HOST.equals(host) || !request.isForMainFrame()) {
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
            injectTtsPolyfill(view);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            injectTtsPolyfill(view);
        }
    }

    private final class CoreWebChromeClient extends WebChromeClient {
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
