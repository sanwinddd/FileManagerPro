package com.filemanager.activities;
import com.filemanager.utils.FileUtils;

import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.utils.*;

import java.io.File;

public class ImageViewerActivity extends AppCompatActivity {

    private String filePath;
    private File file;
    private Bitmap bitmap;
    private ZoomImageView imageView;
    private TextView infoLabel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        filePath = getIntent().getStringExtra("path");
        if (filePath == null) { finish(); return; }
        file = new File(filePath);
        buildUI();
        loadImage();
    }

    private void buildUI() {
        Context c = this;
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);

        // Toolbar
        root.addView(buildToolbar());

        // Image view
        imageView = new ZoomImageView(c);
        root.addView(imageView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Info bar
        infoLabel = new TextView(c);
        infoLabel.setTextSize(12);
        infoLabel.setTextColor(Color.parseColor("#AAAAAA"));
        infoLabel.setBackgroundColor(Color.parseColor("#1A1A1A"));
        infoLabel.setPadding(dp(12), dp(6), dp(12), dp(6));
        infoLabel.setText("加载中...");
        root.addView(infoLabel);
    }

    private View buildToolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Color.parseColor("#1A1A1A"));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, dp(4), 0);
        bar.setMinimumHeight(dp(52));

        Button back = iconBtn("←");
        back.setTextColor(Color.WHITE);
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(52), dp(52)));

        TextView title = new TextView(this);
        title.setText(file.getName());
        title.setTextSize(15);
        title.setTextColor(Color.WHITE);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button fitBtn = new Button(this);
        fitBtn.setText("适应");
        fitBtn.setTextSize(12);
        fitBtn.setTextColor(Color.parseColor("#AAAAAA"));
        fitBtn.setBackgroundColor(Color.TRANSPARENT);
        fitBtn.setOnClickListener(v -> { imageView.resetZoom(); });
        bar.addView(fitBtn);

        Button share = iconBtn("📤");
        share.setTextColor(Color.WHITE);
        share.setOnClickListener(v -> shareImage());
        bar.addView(share, new LinearLayout.LayoutParams(dp(44), dp(44)));

        Button info = iconBtn("ℹ️");
        info.setTextColor(Color.WHITE);
        info.setOnClickListener(v -> showInfo());
        bar.addView(info, new LinearLayout.LayoutParams(dp(44), dp(44)));

        return bar;
    }

    private void loadImage() {
        new Thread(() -> {
            try {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(filePath, opts);
                int origW = opts.outWidth, origH = opts.outHeight;

                // Downsample if very large
                opts.inJustDecodeBounds = false;
                opts.inSampleSize = calcSampleSize(origW, origH, 2048, 2048);
                bitmap = BitmapFactory.decodeFile(filePath, opts);

                if (bitmap == null) throw new Exception("无法解码图片");
                final int bw = bitmap.getWidth(), bh = bitmap.getHeight();
                final long size = file.length();

                runOnUiThread(() -> {
                    imageView.setBitmap(bitmap);
                    infoLabel.setText(String.format("%s  |  原始 %d×%d  |  %s  |  %s",
                        file.getName(), origW, origH,
                        bitmap.getConfig() != null ? bitmap.getConfig().name() : "UNKNOWN",
                        FileUtils.formatDate(file.lastModified())));
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    infoLabel.setText("加载失败: " + e.getMessage());
                    Toast.makeText(this, "无法打开图片: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                });
            }
        }).start();
    }

    private int calcSampleSize(int w, int h, int maxW, int maxH) {
        int sample = 1;
        while (w / sample > maxW || h / sample > maxH) sample *= 2;
        return sample;
    }

    private void showInfo() {
        if (bitmap == null) return;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(filePath, opts);
        String msg = "文件名: " + file.getName()
            + "\n路径: " + filePath
            + "\n分辨率: " + opts.outWidth + " × " + opts.outHeight
            + "\n文件大小: " + FileUtils.formatDate(file.lastModified())
            + "\n最后修改: " + FileUtils.formatDate(file.lastModified())
            + "\n格式: " + opts.outMimeType;
        new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("图片信息")
            .setMessage(msg)
            .setPositiveButton("确定", null).show();
    }

    private void shareImage() {
        try {
            android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(
                    this, getPackageName() + ".provider", file);
            android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_SEND);
            intent.setType("image/*");
            intent.putExtra(android.content.Intent.EXTRA_STREAM, uri);
            intent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(android.content.Intent.createChooser(intent, "分享图片"));
        } catch (Exception e) {
            Toast.makeText(this, "分享失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private Button iconBtn(String t) {
        Button b = new Button(this);
        b.setText(t); b.setTextSize(18);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setTextColor(Color.WHITE);
        b.setPadding(0,0,0,0); b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onDestroy() { super.onDestroy(); if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle(); }

    // ══════════════════════════════════════════════════════════════════════════
    // ZOOM IMAGE VIEW
    // ══════════════════════════════════════════════════════════════════════════
    static class ZoomImageView extends View {
        private Bitmap bmp;
        private Matrix matrix = new Matrix();
        private Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

        // Touch state
        private float lastX, lastY;
        private boolean dragging;
        private float pinchDist0;
        private Matrix matrix0 = new Matrix();
        private float[] matValues = new float[9];

        ZoomImageView(Context ctx) {
            super(ctx);
            setBackgroundColor(Color.BLACK);
        }

        void setBitmap(Bitmap b) {
            this.bmp = b;
            post(this::fitBitmap);
            invalidate();
        }

        void resetZoom() { fitBitmap(); invalidate(); }

        private void fitBitmap() {
            if (bmp == null || getWidth() == 0) return;
            float sx = (float)getWidth()  / bmp.getWidth();
            float sy = (float)getHeight() / bmp.getHeight();
            float scale = Math.min(sx, sy);
            float tx = (getWidth()  - bmp.getWidth()  * scale) / 2f;
            float ty = (getHeight() - bmp.getHeight() * scale) / 2f;
            matrix.reset();
            matrix.postScale(scale, scale);
            matrix.postTranslate(tx, ty);
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            if (bmp != null) canvas.drawBitmap(bmp, matrix, paint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int action = e.getActionMasked();
            if (e.getPointerCount() >= 2) {
                float dx = e.getX(0)-e.getX(1), dy = e.getY(0)-e.getY(1);
                float dist = (float)Math.sqrt(dx*dx+dy*dy);
                float cx = (e.getX(0)+e.getX(1))/2, cy = (e.getY(0)+e.getY(1))/2;
                if (action == MotionEvent.ACTION_POINTER_DOWN) {
                    pinchDist0 = dist; matrix0.set(matrix);
                } else {
                    float scale = dist / Math.max(1f, pinchDist0);
                    matrix.set(matrix0);
                    matrix.postScale(scale, scale, cx, cy);
                    clampMatrix();
                    invalidate();
                }
                dragging = false;
                return true;
            }
            switch (action) {
                case MotionEvent.ACTION_DOWN:
                    lastX = e.getX(); lastY = e.getY(); dragging = true; break;
                case MotionEvent.ACTION_MOVE:
                    if (dragging) {
                        matrix.postTranslate(e.getX()-lastX, e.getY()-lastY);
                        lastX = e.getX(); lastY = e.getY();
                        clampMatrix(); invalidate();
                    } break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false; break;
            }
            return true;
        }

        private void clampMatrix() {
            if (bmp == null) return;
            matrix.getValues(matValues);
            float scale = matValues[Matrix.MSCALE_X];
            float minScale = Math.min((float)getWidth()/bmp.getWidth(), (float)getHeight()/bmp.getHeight()) * 0.5f;
            if (scale < minScale) {
                float s = minScale / scale;
                matrix.postScale(s, s, getWidth()/2f, getHeight()/2f);
            } else if (scale > 20f) {
                float s = 20f / scale;
                matrix.postScale(s, s, getWidth()/2f, getHeight()/2f);
            }
        }
    }
}
