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
 * MedSutra Core Midnight Indigo PDF Reader powered by Android PdfRenderer.
 * Single-line bar: Back + Title | Annotate | Reload | Full Screen (no Next/Prev steppers).
 * Continuous vertical page scroll with aligned Annotate overlay:
 * DRAW toggle, 5 color dots, Pen, Hi, ~2.2s non-saved Laser trail, Erase, Undo, Clear.
 */
public class PdfViewerActivity extends AppCompatActivity {

    public static final String EXTRA_PDF_PATH = "pdf_path";
    public static final String EXTRA_PDF_TITLE = "pdf_title";
    public static final String EXTRA_DOC_KEY = "doc_key";

    private static final long LASER_FADE_MS = 2200L;
    private static final int[] PALETTE = new int[]{
            Color.parseColor("#F59E0B"), // amber
            Color.parseColor("#06B6D4"), // cyan
            Color.parseColor("#8B5CF6"), // violet
            Color.parseColor("#EF4444"), // red
            Color.parseColor("#F8FAFC")  // white
    };
    private static final String[] PALETTE_HEX = new String[]{
            "#F59E0B", "#06B6D4", "#8B5CF6", "#EF4444", "#F8FAFC"
    };

    private static final String TOOL_PEN = "pen";
    private static final String TOOL_HI = "hi";
    private static final String TOOL_LASER = "laser";
    private static final String TOOL_ERASE = "erase";

    private ParcelFileDescriptor fileDescriptor;
    private PdfRenderer pdfRenderer;
    private final List<Bitmap> renderedBitmaps = new ArrayList<>();

    private String pdfPath = "";
    private String docKey = "default";

    private LinearLayout pagesContainer;
    private LinearLayout annotateBar;
    private AnnotationOverlayView overlayView;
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

    private final List<Stroke> strokes = new ArrayList<>();

    private static final class Stroke {
        final String tool;
        final String colorHex;
        final int colorInt;
        final float widthNorm;
        final List<float[]> points = new ArrayList<>();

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
            Stroke s = new Stroke(o.optString("tool", TOOL_PEN), o.optString("color", "#F59E0B"));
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
        int bgDark = Color.parseColor("#06060D");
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

        // Single-line header: Back + Title | Annotate | Reload | Full Screen
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#0D0F1D"));
        topBar.setPadding(dp(8), dp(8), dp(8), dp(8));

        Button backBtn = makeChipButton("←", Color.parseColor("#14182D"), Color.WHITE);
        backBtn.setOnClickListener(v -> finish());
        topBar.addView(backBtn, wrapLp(0, 0, dp(6), 0));

        TextView titleView = new TextView(this);
        titleView.setText(!TextUtils.isEmpty(rawTitle) ? rawTitle : "Document");
        titleView.setTextColor(Color.parseColor("#F1F5F9"));
        titleView.setTextSize(14f);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.rightMargin = dp(6);
        topBar.addView(titleView, titleLp);

        annotateToggleBtn = makeChipButton("Annotate", Color.parseColor("#14182D"), Color.WHITE);
        annotateToggleBtn.setOnClickListener(v -> {
            annotateBarVisible = !annotateBarVisible;
            annotateBar.setVisibility(annotateBarVisible ? View.VISIBLE : View.GONE);
            updateToolbarStyles();
        });
        topBar.addView(annotateToggleBtn, wrapLp(0, 0, dp(4), 0));

        Button reloadBtn = makeChipButton("Reload", Color.parseColor("#14182D"), Color.WHITE);
        reloadBtn.setOnClickListener(v -> {
            renderAllPages();
            Toast.makeText(this, "Reloaded", Toast.LENGTH_SHORT).show();
        });
        topBar.addView(reloadBtn, wrapLp(0, 0, dp(4), 0));

        fullScreenBtn = makeChipButton("Full", Color.parseColor("#14182D"), Color.WHITE);
        fullScreenBtn.setOnClickListener(v -> toggleFullScreen());
        topBar.addView(fullScreenBtn, wrapLp(0, 0, 0, 0));

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Inline Toggleable Annotate Toolbar: DRAW | 5 dots | Pen | Hi | Laser | Erase | Undo | Clear
        annotateBar = new LinearLayout(this);
        annotateBar.setOrientation(LinearLayout.HORIZONTAL);
        annotateBar.setGravity(Gravity.CENTER_VERTICAL);
        annotateBar.setBackgroundColor(Color.parseColor("#14182D"));
        annotateBar.setPadding(dp(8), dp(6), dp(8), dp(6));
        annotateBar.setVisibility(View.GONE);

        HorizontalScrollView toolScroll = new HorizontalScrollView(this);
        toolScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout toolRow = new LinearLayout(this);
        toolRow.setOrientation(LinearLayout.HORIZONTAL);
        toolRow.setGravity(Gravity.CENTER_VERTICAL);

        drawToggleBtn = makeChipButton("DRAW", Color.parseColor("#222847"), Color.WHITE);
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
                if (TOOL_ERASE.equals(activeTool)) activeTool = TOOL_PEN;
                updateToolbarStyles();
            });
            colorDots.add(dot);
            toolRow.addView(dot, dlp);
        }

        addToolButton(toolRow, TOOL_PEN, "Pen");
        addToolButton(toolRow, TOOL_HI, "Hi");
        addToolButton(toolRow, TOOL_LASER, "Laser");
        addToolButton(toolRow, TOOL_ERASE, "Erase");

        Button undoBtn = makeChipButton("Undo", Color.parseColor("#222847"), Color.WHITE);
        undoBtn.setOnClickListener(v -> {
            if (!strokes.isEmpty()) {
                strokes.remove(strokes.size() - 1);
                saveAnnotationsToDisk();
                overlayView.invalidate();
            }
        });
        toolRow.addView(undoBtn, wrapLp(dp(2), 0, dp(4), 0));

        Button clearBtn = makeChipButton("Clear", Color.parseColor("#3B1219"), Color.parseColor("#FCA5A5"));
        clearBtn.setOnClickListener(v -> {
            strokes.clear();
            saveAnnotationsToDisk();
            overlayView.invalidate();
        });
        toolRow.addView(clearBtn, wrapLp(0, 0, 0, 0));

        toolScroll.addView(toolRow);
        annotateBar.addView(toolScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(annotateBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Continuous vertical scroll (no Next/Prev steppers) + vector annotation canvas
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        FrameLayout docFrame = new FrameLayout(this);

        pagesContainer = new LinearLayout(this);
        pagesContainer.setOrientation(LinearLayout.VERTICAL);
        pagesContainer.setBackgroundColor(Color.parseColor("#06060D"));
        docFrame.addView(pagesContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        overlayView = new AnnotationOverlayView(this);
        docFrame.addView(overlayView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        scroll.addView(docFrame, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        updateToolbarStyles();

        if (!renderAllPages()) {
            Toast.makeText(this, R.string.pdf_open_failed, Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private void addToolButton(LinearLayout parent, String key, String label) {
        Button b = makeChipButton(label, Color.parseColor("#222847"), Color.WHITE);
        b.setOnClickListener(v -> {
            activeTool = key;
            if (!drawEnabled) drawEnabled = true;
            updateToolbarStyles();
        });
        toolButtons.put(key, b);
        parent.addView(b, wrapLp(0, 0, dp(4), 0));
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
        b.setPadding(dp(9), dp(6), dp(9), dp(6));
        setRoundedBg(b, bg, dp(8), Color.TRANSPARENT, 0);
        return b;
    }

    private void setRoundedBg(View v, int fill, int radiusPx, int strokeColor, int strokePx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        if (strokePx > 0) gd.setStroke(strokePx, strokeColor);
        v.setBackground(gd);
    }

    private LinearLayout.LayoutParams wrapLp(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private void updateToolbarStyles() {
        int violet = Color.parseColor("#7C3AED");
        int idle = Color.parseColor("#222847");
        int topIdle = Color.parseColor("#14182D");
        setRoundedBg(annotateToggleBtn, annotateBarVisible ? violet : topIdle, dp(8), Color.TRANSPARENT, 0);
        setRoundedBg(fullScreenBtn, fullScreen ? violet : topIdle, dp(8), Color.TRANSPARENT, 0);
        fullScreenBtn.setText(fullScreen ? "Exit" : "Full");
        setRoundedBg(drawToggleBtn, drawEnabled ? violet : idle, dp(8), Color.TRANSPARENT, 0);
        drawToggleBtn.setText(drawEnabled ? "DRAW: ON" : "DRAW");

        for (Map.Entry<String, Button> e : toolButtons.entrySet()) {
            setRoundedBg(e.getValue(), e.getKey().equals(activeTool) ? violet : idle, dp(8), Color.TRANSPARENT, 0);
        }
        for (int i = 0; i < colorDots.size(); i++) {
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            gd.setColor(PALETTE[i]);
            gd.setStroke(dp(i == activeColorIndex ? 3 : 1),
                    i == activeColorIndex ? Color.parseColor("#06B6D4") : Color.parseColor("#475569"));
            colorDots.get(i).setBackground(gd);
        }
    }

    private void toggleFullScreen() {
        fullScreen = !fullScreen;
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (fullScreen) {
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsetsCompat.Type.systemBars());
            }
        } else {
            if (controller != null) {
                controller.show(WindowInsetsCompat.Type.systemBars());
            }
        }
        updateToolbarStyles();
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
        return new File(dir, docKey.replaceAll("[^a-zA-Z0-9._-]", "_") + ".json");
    }

    private void loadAnnotationsFromDisk() {
        strokes.clear();
        File f = getAnnotationFile();
        if (!f.exists()) return;
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) baos.write(buf, 0, n);
            JSONObject root = new JSONObject(baos.toString(StandardCharsets.UTF_8.name()));
            JSONArray arr = root.optJSONArray("strokes");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    strokes.add(Stroke.fromJson(arr.getJSONObject(i)));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void saveAnnotationsToDisk() {
        try {
            JSONObject root = new JSONObject();
            root.put("docKey", docKey);
            JSONArray arr = new JSONArray();
            for (Stroke s : strokes) arr.put(s.toJson());
            root.put("strokes", arr);
            try (FileOutputStream fos = new FileOutputStream(getAnnotationFile())) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean renderAllPages() {
        releaseBitmapsAndRenderer();
        pagesContainer.removeAllViews();
        if (pdfPath == null) return false;
        File file = new File(pdfPath);
        if (!file.exists()) return false;
        try {
            fileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
            pdfRenderer = new PdfRenderer(fileDescriptor);
            int count = pdfRenderer.getPageCount();
            if (count <= 0) return false;

            DisplayMetrics dm = getResources().getDisplayMetrics();
            int targetWidth = Math.max(Math.min(dm.widthPixels, 1080), 720);
            int maxPages = Math.min(count, 40);

            for (int i = 0; i < maxPages; i++) {
                PdfRenderer.Page page = pdfRenderer.openPage(i);
                int targetHeight = Math.max(1, Math.round((float) targetWidth * page.getHeight() / page.getWidth()));
                Bitmap bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888);
                bmp.eraseColor(Color.WHITE);
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                page.close();
                renderedBitmaps.add(bmp);

                ImageView iv = new ImageView(this);
                iv.setAdjustViewBounds(true);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setBackgroundColor(Color.WHITE);
                iv.setImageBitmap(bmp);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = dp(8);
                pagesContainer.addView(iv, lp);
            }
            overlayView.invalidate();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private void releaseBitmapsAndRenderer() {
        for (Bitmap b : renderedBitmaps) {
            if (b != null && !b.isRecycled()) b.recycle();
        }
        renderedBitmaps.clear();
        try {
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

    @Override
    protected void onDestroy() {
        releaseBitmapsAndRenderer();
        super.onDestroy();
    }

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
            if (!drawEnabled) return false;
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return false;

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
                    if (laserPoints.size() > 36) laserPoints.remove(0);
                } else {
                    laserHandler.postDelayed(clearLaser, LASER_FADE_MS);
                }
                invalidate();
                return true;
            }

            if (TOOL_ERASE.equals(activeTool)) {
                boolean removed = false;
                for (int i = strokes.size() - 1; i >= 0; i--) {
                    for (float[] p : strokes.get(i).points) {
                        float dx = p[0] - nx;
                        float dy = p[1] - ny;
                        if (dx * dx + dy * dy < 0.0008f) {
                            strokes.remove(i);
                            removed = true;
                            break;
                        }
                    }
                }
                if (removed) {
                    saveAnnotationsToDisk();
                    invalidate();
                }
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
                        strokes.add(activeStroke);
                        activeStroke = null;
                        saveAnnotationsToDisk();
                        invalidate();
                    }
                    return true;
                default:
                    return false;
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            for (Stroke s : strokes) drawStroke(canvas, s, w, h);
            if (activeStroke != null) drawStroke(canvas, activeStroke, w, h);
            if (!laserPoints.isEmpty()) {
                paint.setColor(Color.parseColor("#06B6D4"));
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
                Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
                dot.setColor(Color.parseColor("#22D3EE"));
                dot.setStyle(Paint.Style.FILL);
                canvas.drawCircle(last[0] * w, last[1] * h, Math.max(8f, w * 0.014f), dot);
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
