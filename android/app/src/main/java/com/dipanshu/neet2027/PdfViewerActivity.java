package com.dipanshu.neet2027;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * MedSutra Dark Mode offline PDF Reader powered by Android's native PdfRenderer.
 * Top bar: < BACK | Title | Annotate | Reload | Full Screen.
 * Inline Annotate toolbar: DRAW toggle, 5 color dots, Pen, Hi (highlighter),
 * Laser (temporary pointer, never persisted), and Erase.
 * Strokes persist per docKey (e.g. bio-ch01:NcertVault) + page index as JSON.
 */
public class PdfViewerActivity extends AppCompatActivity {

    public static final String EXTRA_PDF_PATH = "pdf_path";
    public static final String EXTRA_PDF_TITLE = "pdf_title";
    public static final String EXTRA_DOC_KEY = "doc_key";

    private static final int[] PALETTE = new int[]{
            Color.parseColor("#F59E0B"), // yellow/amber
            Color.parseColor("#14B8A6"), // teal
            Color.parseColor("#EF4444"), // red
            Color.parseColor("#3B82F6"), // blue
            Color.parseColor("#FFFFFF")  // white
    };
    private static final String[] PALETTE_HEX = new String[]{
            "#F59E0B", "#14B8A6", "#EF4444", "#3B82F6", "#FFFFFF"
    };

    private static final String TOOL_PEN = "pen";
    private static final String TOOL_HI = "hi";
    private static final String TOOL_LASER = "laser";
    private static final String TOOL_ERASE = "erase";

    private ParcelFileDescriptor fileDescriptor;
    private PdfRenderer pdfRenderer;
    private PdfRenderer.Page currentPage;
    private Bitmap currentBitmap;

    private String pdfPath = "";
    private String docKey = "default";
    private int pageIndex = 0;

    private LinearLayout topBar;
    private LinearLayout annotateBar;
    private LinearLayout bottomBar;
    private ImageView pageImage;
    private AnnotationOverlayView overlayView;
    private TextView pageInfo;
    private Button prevBtn;
    private Button nextBtn;
    private Button annotateToggleBtn;
    private Button fullScreenBtn;
    private Button drawToggleBtn;
    private final Map<String, Button> toolButtons = new HashMap<>();
    private final List<View> colorDots = new ArrayList<>();

    private boolean annotateBarVisible = false;
    private boolean fullScreen = false;
    private boolean drawEnabled = false;
    private String activeTool = TOOL_PEN;
    private int activeColorIndex = 0;

    private final Map<Integer, List<Stroke>> strokesByPage = new HashMap<>();

    private static final class Stroke {
        final String tool;
        final String colorHex;
        final int colorInt;
        final float widthNorm;
        final List<float[]> points = new ArrayList<>(); // normalized [0..1, 0..1]

        Stroke(String tool, String colorHex) {
            this.tool = tool;
            this.colorHex = colorHex;
            this.colorInt = Color.parseColor(colorHex);
            this.widthNorm = TOOL_HI.equals(tool) ? 0.028f : 0.0045f;
        }

        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("tool", tool);
            o.put("color", colorHex);
            o.put("widthNorm", widthNorm);
            JSONArray pts = new JSONArray();
            for (float[] p : points) {
                JSONArray pair = new JSONArray();
                pair.put(Math.round(p[0] * 10000f) / 10000f);
                pair.put(Math.round(p[1] * 10000f) / 10000f);
                pts.put(pair);
            }
            o.put("points", pts);
            return o;
        }

        static Stroke fromJson(JSONObject o) throws Exception {
            String tool = o.optString("tool", TOOL_PEN);
            String color = o.optString("color", "#F59E0B");
            Stroke s = new Stroke(tool, color);
            JSONArray pts = o.optJSONArray("points");
            if (pts != null) {
                for (int i = 0; i < pts.length(); i++) {
                    JSONArray p = pts.getJSONArray(i);
                    s.points.add(new float[]{(float) p.getDouble(0), (float) p.getDouble(1)});
                }
            }
            return s;
        }
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        int bgDark = Color.parseColor("#0B1120");
        EdgeToEdge.enable(this, SystemBarStyle.dark(bgDark), SystemBarStyle.dark(bgDark));

        pdfPath = getIntent().getStringExtra(EXTRA_PDF_PATH);
        String rawTitle = getIntent().getStringExtra(EXTRA_PDF_TITLE);
        String rawKey = getIntent().getStringExtra(EXTRA_DOC_KEY);
        docKey = !TextUtils.isEmpty(rawKey) ? rawKey : (!TextUtils.isEmpty(rawTitle) ? rawTitle : "local_pdf");

        loadAnnotationsFromDisk();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bgDark);

        ViewCompat.setOnApplyWindowInsetsListener(root, (view, windowInsets) -> {
            Insets insets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        // Top Bar: < BACK | Title | Annotate | Reload | Full Screen
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#131C31"));
        topBar.setPadding(dp(8), dp(8), dp(8), dp(8));

        Button backBtn = makeChipButton("< BACK", Color.parseColor("#1A2640"), Color.WHITE);
        backBtn.setOnClickListener(v -> finish());
        topBar.addView(backBtn, wrapLp(0, 0, dp(6), 0));

        TextView titleView = new TextView(this);
        titleView.setText(!TextUtils.isEmpty(rawTitle) ? rawTitle : "NcertVault");
        titleView.setTextColor(Color.parseColor("#F8FAFC"));
        titleView.setTextSize(14f);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.rightMargin = dp(6);
        topBar.addView(titleView, titleLp);

        annotateToggleBtn = makeChipButton("Annotate", Color.parseColor("#1A2640"), Color.WHITE);
        annotateToggleBtn.setOnClickListener(v -> {
            annotateBarVisible = !annotateBarVisible;
            annotateBar.setVisibility(annotateBarVisible ? View.VISIBLE : View.GONE);
            updateToolbarStyles();
        });
        topBar.addView(annotateToggleBtn, wrapLp(0, 0, dp(4), 0));

        Button reloadBtn = makeChipButton("Reload", Color.parseColor("#1A2640"), Color.WHITE);
        reloadBtn.setOnClickListener(v -> {
            reloadPdf();
            Toast.makeText(this, "Reloaded", Toast.LENGTH_SHORT).show();
        });
        topBar.addView(reloadBtn, wrapLp(0, 0, dp(4), 0));

        fullScreenBtn = makeChipButton("Full", Color.parseColor("#1A2640"), Color.WHITE);
        fullScreenBtn.setOnClickListener(v -> toggleFullScreen());
        topBar.addView(fullScreenBtn, wrapLp(0, 0, 0, 0));

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Inline Toggleable Annotate Toolbar
        annotateBar = new LinearLayout(this);
        annotateBar.setOrientation(LinearLayout.HORIZONTAL);
        annotateBar.setGravity(Gravity.CENTER_VERTICAL);
        annotateBar.setBackgroundColor(Color.parseColor("#1A2640"));
        annotateBar.setPadding(dp(8), dp(6), dp(8), dp(6));
        annotateBar.setVisibility(View.GONE);

        HorizontalScrollView toolScroll = new HorizontalScrollView(this);
        toolScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout toolRow = new LinearLayout(this);
        toolRow.setOrientation(LinearLayout.HORIZONTAL);
        toolRow.setGravity(Gravity.CENTER_VERTICAL);

        drawToggleBtn = makeChipButton("DRAW", Color.parseColor("#253352"), Color.WHITE);
        drawToggleBtn.setOnClickListener(v -> {
            drawEnabled = !drawEnabled;
            updateToolbarStyles();
        });
        toolRow.addView(drawToggleBtn, wrapLp(0, 0, dp(8), 0));

        for (int i = 0; i < PALETTE.length; i++) {
            final int idx = i;
            View dot = new View(this);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(24), dp(24));
            dlp.rightMargin = dp(6);
            dot.setOnClickListener(v -> {
                activeColorIndex = idx;
                if (TOOL_ERASE.equals(activeTool)) {
                    activeTool = TOOL_PEN;
                }
                updateToolbarStyles();
            });
            colorDots.add(dot);
            toolRow.addView(dot, dlp);
        }

        addToolButton(toolRow, TOOL_PEN, "Pen");
        addToolButton(toolRow, TOOL_HI, "Hi");
        addToolButton(toolRow, TOOL_LASER, "Laser");
        addToolButton(toolRow, TOOL_ERASE, "Erase");

        Button clearPageBtn = makeChipButton("Reset", Color.parseColor("#361217"), Color.parseColor("#EF4444"));
        clearPageBtn.setOnClickListener(v -> {
            strokesByPage.remove(pageIndex);
            saveAnnotationsToDisk();
            overlayView.invalidate();
            Toast.makeText(this, "Page strokes cleared", Toast.LENGTH_SHORT).show();
        });
        toolRow.addView(clearPageBtn, wrapLp(dp(4), 0, 0, 0));

        toolScroll.addView(toolRow);
        annotateBar.addView(toolScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(annotateBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Scrollable PDF page + aligned annotation canvas
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        FrameLayout pageContainer = new FrameLayout(this);
        pageImage = new ImageView(this);
        pageImage.setAdjustViewBounds(true);
        pageImage.setScaleType(ImageView.ScaleType.FIT_START);
        pageImage.setBackgroundColor(Color.WHITE);
        pageContainer.addView(pageImage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        overlayView = new AnnotationOverlayView(this);
        pageContainer.addView(overlayView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        scroll.addView(pageContainer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom pager bar: Prev | Page X / Y | Next
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setBackgroundColor(Color.parseColor("#131C31"));
        bottomBar.setPadding(dp(10), dp(8), dp(10), dp(8));

        prevBtn = makeChipButton("Prev", Color.parseColor("#0F766E"), Color.WHITE);
        prevBtn.setOnClickListener(v -> showPage(pageIndex - 1));
        bottomBar.addView(prevBtn, wrapLp(0, 0, 0, 0));

        pageInfo = new TextView(this);
        pageInfo.setTextColor(Color.parseColor("#F8FAFC"));
        pageInfo.setGravity(Gravity.CENTER);
        pageInfo.setTextSize(13.5f);
        bottomBar.addView(pageInfo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        nextBtn = makeChipButton("Next", Color.parseColor("#0F766E"), Color.WHITE);
        nextBtn.setOnClickListener(v -> showPage(pageIndex + 1));
        bottomBar.addView(nextBtn, wrapLp(0, 0, 0, 0));

        root.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
        updateToolbarStyles();

        if (pdfPath == null || !openRenderer(new File(pdfPath))) {
            Toast.makeText(this, R.string.pdf_open_failed, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        showPage(0);
    }

    private void addToolButton(LinearLayout parent, String key, String label) {
        Button b = makeChipButton(label, Color.parseColor("#253352"), Color.WHITE);
        b.setOnClickListener(v -> {
            activeTool = key;
            if (!drawEnabled) {
                drawEnabled = true;
            }
            updateToolbarStyles();
        });
        toolButtons.put(key, b);
        parent.addView(b, wrapLp(0, 0, dp(5), 0));
    }

    private Button makeChipButton(String text, int bg, int fg) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(fg);
        b.setTextSize(12f);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        setRoundedBg(b, bg, dp(8), Color.TRANSPARENT, 0);
        return b;
    }

    private void setRoundedBg(View v, int fill, int radiusPx, int strokeColor, int strokePx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        if (strokePx > 0) {
            gd.setStroke(strokePx, strokeColor);
        }
        v.setBackground(gd);
    }

    private LinearLayout.LayoutParams wrapLp(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private void updateToolbarStyles() {
        int teal = Color.parseColor("#0F766E");
        int idle = Color.parseColor("#253352");
        int topIdle = Color.parseColor("#1A2640");
        setRoundedBg(annotateToggleBtn, annotateBarVisible ? teal : topIdle, dp(8), Color.TRANSPARENT, 0);
        setRoundedBg(fullScreenBtn, fullScreen ? teal : topIdle, dp(8), Color.TRANSPARENT, 0);
        fullScreenBtn.setText(fullScreen ? "Exit" : "Full");
        setRoundedBg(drawToggleBtn, drawEnabled ? teal : idle, dp(8), Color.TRANSPARENT, 0);
        drawToggleBtn.setText(drawEnabled ? "DRAW: ON" : "DRAW");

        for (Map.Entry<String, Button> e : toolButtons.entrySet()) {
            boolean active = e.getKey().equals(activeTool);
            setRoundedBg(e.getValue(), active ? teal : idle, dp(8), Color.TRANSPARENT, 0);
        }
        for (int i = 0; i < colorDots.size(); i++) {
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            gd.setColor(PALETTE[i]);
            gd.setStroke(dp(i == activeColorIndex ? 3 : 1),
                    i == activeColorIndex ? Color.parseColor("#14B8A6") : Color.parseColor("#475569"));
            colorDots.get(i).setBackground(gd);
        }
    }

    private void toggleFullScreen() {
        fullScreen = !fullScreen;
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (fullScreen) {
            bottomBar.setVisibility(View.GONE);
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsetsCompat.Type.systemBars());
            }
        } else {
            bottomBar.setVisibility(View.VISIBLE);
            if (controller != null) {
                controller.show(WindowInsetsCompat.Type.systemBars());
            }
        }
        updateToolbarStyles();
    }

    private void reloadPdf() {
        int savedPage = pageIndex;
        closeRenderer();
        if (pdfPath != null && openRenderer(new File(pdfPath))) {
            int max = pdfRenderer.getPageCount() - 1;
            showPage(Math.min(savedPage, Math.max(0, max)));
        } else {
            Toast.makeText(this, R.string.pdf_open_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private File getAnnotationFile() {
        File dir = new File(getFilesDir(), "pdf_annotations");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        String safe = docKey.replaceAll("[^a-zA-Z0-9._-]", "_");
        return new File(dir, safe + ".json");
    }

    private void loadAnnotationsFromDisk() {
        strokesByPage.clear();
        File f = getAnnotationFile();
        if (!f.exists()) {
            return;
        }
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            JSONObject root = new JSONObject(baos.toString(StandardCharsets.UTF_8.name()));
            JSONObject pages = root.optJSONObject("pages");
            if (pages == null) {
                return;
            }
            JSONArray names = pages.names();
            if (names == null) {
                return;
            }
            for (int i = 0; i < names.length(); i++) {
                String k = names.getString(i);
                int pIdx = Integer.parseInt(k);
                JSONArray arr = pages.optJSONArray(k);
                if (arr == null) continue;
                List<Stroke> list = new ArrayList<>();
                for (int j = 0; j < arr.length(); j++) {
                    list.add(Stroke.fromJson(arr.getJSONObject(j)));
                }
                strokesByPage.put(pIdx, list);
            }
        } catch (Throwable ignored) {
        }
    }

    private void saveAnnotationsToDisk() {
        try {
            JSONObject root = new JSONObject();
            root.put("docKey", docKey);
            JSONObject pages = new JSONObject();
            for (Map.Entry<Integer, List<Stroke>> e : strokesByPage.entrySet()) {
                if (e.getValue() == null || e.getValue().isEmpty()) continue;
                JSONArray arr = new JSONArray();
                for (Stroke s : e.getValue()) {
                    arr.put(s.toJson());
                }
                pages.put(String.valueOf(e.getKey()), arr);
            }
            root.put("pages", pages);
            try (FileOutputStream fos = new FileOutputStream(getAnnotationFile())) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean openRenderer(File file) {
        if (!file.exists()) {
            return false;
        }
        try {
            fileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
            pdfRenderer = new PdfRenderer(fileDescriptor);
            return pdfRenderer.getPageCount() > 0;
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    private void closeRenderer() {
        try {
            if (currentPage != null) {
                currentPage.close();
                currentPage = null;
            }
            if (currentBitmap != null && !currentBitmap.isRecycled()) {
                currentBitmap.recycle();
                currentBitmap = null;
            }
            if (pdfRenderer != null) {
                pdfRenderer.close();
                pdfRenderer = null;
            }
            if (fileDescriptor != null) {
                fileDescriptor.close();
                fileDescriptor = null;
            }
        } catch (IOException ignored) {
        }
    }

    private void showPage(int index) {
        if (pdfRenderer == null) {
            return;
        }
        int count = pdfRenderer.getPageCount();
        if (index < 0 || index >= count) {
            return;
        }
        try {
            if (currentPage != null) {
                currentPage.close();
                currentPage = null;
            }
            currentPage = pdfRenderer.openPage(index);
            DisplayMetrics dm = getResources().getDisplayMetrics();
            int targetWidth = Math.max(dm.widthPixels, 720);
            int targetHeight = Math.max(1, Math.round(
                    (float) targetWidth * currentPage.getHeight() / currentPage.getWidth()));

            if (currentBitmap != null && !currentBitmap.isRecycled()) {
                currentBitmap.recycle();
            }
            currentBitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888);
            currentBitmap.eraseColor(Color.WHITE);
            currentPage.render(currentBitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            pageImage.setImageBitmap(currentBitmap);

            pageIndex = index;
            pageInfo.setText("Page " + (pageIndex + 1) + " / " + count);
            prevBtn.setEnabled(pageIndex > 0);
            nextBtn.setEnabled(pageIndex < count - 1);
            prevBtn.setAlpha(pageIndex > 0 ? 1f : 0.45f);
            nextBtn.setAlpha(pageIndex < count - 1 ? 1f : 0.45f);
            overlayView.invalidate();
        } catch (Throwable t) {
            Toast.makeText(this, R.string.pdf_open_failed, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onDestroy() {
        closeRenderer();
        super.onDestroy();
    }

    /**
     * Transparent vector annotation canvas aligned over the PDF page.
     * Supports Pen, Highlighter (Hi), temporary Laser (never saved), and point Erase.
     */
    private final class AnnotationOverlayView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final Handler laserHandler = new Handler(Looper.getMainLooper());
        private final List<float[]> laserPoints = new ArrayList<>();
        private Stroke activeStroke = null;
        private final Runnable clearLaser = () -> {
            laserPoints.clear();
            invalidate();
        };

        AnnotationOverlayView(Context context) {
            super(context);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (!drawEnabled) {
                return false;
            }
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                return false;
            }
            float nx = Math.max(0f, Math.min(1f, event.getX() / w));
            float ny = Math.max(0f, Math.min(1f, event.getY() / h));

            getParent().requestDisallowInterceptTouchEvent(true);

            if (TOOL_LASER.equals(activeTool)) {
                if (event.getAction() == MotionEvent.ACTION_DOWN) {
                    laserHandler.removeCallbacks(clearLaser);
                    laserPoints.clear();
                    laserPoints.add(new float[]{nx, ny});
                } else if (event.getAction() == MotionEvent.ACTION_MOVE) {
                    laserPoints.add(new float[]{nx, ny});
                    if (laserPoints.size() > 24) {
                        laserPoints.remove(0);
                    }
                } else {
                    laserHandler.postDelayed(clearLaser, 650L);
                }
                invalidate();
                return true;
            }

            if (TOOL_ERASE.equals(activeTool)) {
                eraseNear(nx, ny);
                return true;
            }

            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    activeStroke = new Stroke(activeTool, PALETTE_HEX[activeColorIndex]);
                    activeStroke.points.add(new float[]{nx, ny});
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (activeStroke != null) {
                        activeStroke.points.add(new float[]{nx, ny});
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (activeStroke != null) {
                        List<Stroke> list = strokesByPage.get(pageIndex);
                        if (list == null) {
                            list = new ArrayList<>();
                            strokesByPage.put(pageIndex, list);
                        }
                        list.add(activeStroke);
                        activeStroke = null;
                        saveAnnotationsToDisk();
                        invalidate();
                    }
                    return true;
                default:
                    return false;
            }
        }

        private void eraseNear(float nx, float ny) {
            List<Stroke> list = strokesByPage.get(pageIndex);
            if (list == null || list.isEmpty()) return;
            boolean removed = false;
            for (int i = list.size() - 1; i >= 0; i--) {
                Stroke s = list.get(i);
                for (float[] p : s.points) {
                    float dx = p[0] - nx;
                    float dy = p[1] - ny;
                    if (dx * dx + dy * dy < 0.0018f) {
                        list.remove(i);
                        removed = true;
                        break;
                    }
                }
            }
            if (removed) {
                saveAnnotationsToDisk();
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            List<Stroke> saved = strokesByPage.get(pageIndex);
            if (saved != null) {
                for (Stroke s : saved) {
                    drawStroke(canvas, s, w, h);
                }
            }
            if (activeStroke != null) {
                drawStroke(canvas, activeStroke, w, h);
            }
            if (!laserPoints.isEmpty()) {
                paint.setColor(Color.parseColor("#FF2D55"));
                paint.setAlpha(210);
                paint.setStrokeWidth(Math.max(4f, w * 0.008f));
                path.reset();
                float[] first = laserPoints.get(0);
                path.moveTo(first[0] * w, first[1] * h);
                for (int i = 1; i < laserPoints.size(); i++) {
                    float[] pt = laserPoints.get(i);
                    path.lineTo(pt[0] * w, pt[1] * h);
                }
                canvas.drawPath(path, paint);
                float[] last = laserPoints.get(laserPoints.size() - 1);
                Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                dotPaint.setColor(Color.parseColor("#FF2D55"));
                dotPaint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(last[0] * w, last[1] * h, Math.max(8f, w * 0.014f), dotPaint);
            }
        }

        private void drawStroke(Canvas canvas, Stroke s, int w, int h) {
            if (s.points.isEmpty()) return;
            paint.setColor(s.colorInt);
            paint.setAlpha(TOOL_HI.equals(s.tool) ? 95 : 245);
            paint.setStrokeWidth(Math.max(2f, s.widthNorm * w));
            path.reset();
            float[] first = s.points.get(0);
            path.moveTo(first[0] * w, first[1] * h);
            if (s.points.size() == 1) {
                path.lineTo(first[0] * w + 0.5f, first[1] * h + 0.5f);
            } else {
                for (int i = 1; i < s.points.size(); i++) {
                    float[] pt = s.points.get(i);
                    path.lineTo(pt[0] * w, pt[1] * h);
                }
            }
            canvas.drawPath(path, paint);
        }
    }
}
