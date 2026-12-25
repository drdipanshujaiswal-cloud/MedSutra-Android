package com.dipanshu.neet2027;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.File;
import java.io.IOException;

/**
 * Built-in offline PDF viewer powered by Android's native PdfRenderer (API 21+).
 * Zero network calls, zero third-party PDF SDKs.
 */
public class PdfViewerActivity extends AppCompatActivity {

    public static final String EXTRA_PDF_PATH = "pdf_path";
    public static final String EXTRA_PDF_TITLE = "pdf_title";

    private ParcelFileDescriptor fileDescriptor;
    private PdfRenderer pdfRenderer;
    private PdfRenderer.Page currentPage;
    private Bitmap currentBitmap;

    private ImageView pageImage;
    private TextView pageInfo;
    private Button prevBtn;
    private Button nextBtn;
    private int pageIndex = 0;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0F172A"));

        ViewCompat.setOnApplyWindowInsetsListener(root, (view, windowInsets) -> {
            Insets insets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        // Top toolbar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#0F766E"));
        int padH = dp(12);
        int padV = dp(8);
        topBar.setPadding(padH, padV, padH, padV);

        Button backBtn = new Button(this);
        backBtn.setText(R.string.pdf_back);
        backBtn.setTextColor(Color.WHITE);
        backBtn.setBackgroundColor(Color.TRANSPARENT);
        backBtn.setOnClickListener(v -> finish());
        topBar.addView(backBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView titleView = new TextView(this);
        String title = getIntent().getStringExtra(EXTRA_PDF_TITLE);
        titleView.setText(title != null && !title.isEmpty() ? title : "Local PDF");
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(16f);
        titleView.setSingleLine(true);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.leftMargin = dp(8);
        topBar.addView(titleView, titleLp);

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Scrollable page area
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        pageImage = new ImageView(this);
        pageImage.setAdjustViewBounds(true);
        pageImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        pageImage.setBackgroundColor(Color.WHITE);
        scroll.addView(pageImage, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom pager bar
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setBackgroundColor(Color.parseColor("#1E293B"));
        bottomBar.setPadding(padH, padV, padH, padV);

        prevBtn = new Button(this);
        prevBtn.setText(R.string.pdf_prev);
        prevBtn.setTextColor(Color.WHITE);
        prevBtn.setBackgroundColor(Color.parseColor("#0F766E"));
        prevBtn.setOnClickListener(v -> showPage(pageIndex - 1));
        bottomBar.addView(prevBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        pageInfo = new TextView(this);
        pageInfo.setTextColor(Color.WHITE);
        pageInfo.setGravity(Gravity.CENTER);
        pageInfo.setTextSize(14f);
        bottomBar.addView(pageInfo, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        nextBtn = new Button(this);
        nextBtn.setText(R.string.pdf_next);
        nextBtn.setTextColor(Color.WHITE);
        nextBtn.setBackgroundColor(Color.parseColor("#0F766E"));
        nextBtn.setOnClickListener(v -> showPage(pageIndex + 1));
        bottomBar.addView(nextBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);

        String pdfPath = getIntent().getStringExtra(EXTRA_PDF_PATH);
        if (pdfPath == null || !openRenderer(new File(pdfPath))) {
            Toast.makeText(this, R.string.pdf_open_failed, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        showPage(0);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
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
            pageInfo.setText((pageIndex + 1) + " / " + count);
            prevBtn.setEnabled(pageIndex > 0);
            nextBtn.setEnabled(pageIndex < count - 1);
            prevBtn.setAlpha(pageIndex > 0 ? 1f : 0.45f);
            nextBtn.setAlpha(pageIndex < count - 1 ? 1f : 0.45f);
        } catch (Throwable t) {
            Toast.makeText(this, R.string.pdf_open_failed, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onDestroy() {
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
        super.onDestroy();
    }
}
