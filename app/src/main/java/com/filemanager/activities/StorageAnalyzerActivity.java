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
import java.util.*;
import java.util.concurrent.*;

public class StorageAnalyzerActivity extends AppCompatActivity {

    private LinearLayout root;
    private ProgressBar scanProgress;
    private TextView progressLabel;
    private LinearLayout resultsLayout;
    private ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile boolean scanning = false;

    // Category stats
    private final String[] categories = {"📷 图片", "🎬 视频", "🎵 音频", "📄 文档", "📦 APK",
            "💻 代码", "🗜️ 压缩包", "📃 其他"};
    private final long[] catSizes  = new long[8];
    private final int[]  catCounts = new int[8];
    private long totalSize, freeSize, usedSize;
    private List<File> top10 = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUI();
        startScan(FileUtils.getStorageRoot());
    }

    private void buildUI() {
        Context c = this;
        root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.colorSurface(c));
        setContentView(root);

        // Toolbar
        root.addView(buildToolbar());

        // Progress area
        LinearLayout progRow = new LinearLayout(c);
        progRow.setOrientation(LinearLayout.VERTICAL);
        progRow.setPadding(dp(16), dp(12), dp(16), dp(8));

        progressLabel = new TextView(c);
        progressLabel.setText("正在扫描...");
        progressLabel.setTextColor(ThemeManager.colorOnSurface(c));
        progressLabel.setTextSize(14);
        progRow.addView(progressLabel);

        scanProgress = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        scanProgress.setIndeterminate(true);
        progRow.addView(scanProgress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(8)));
        root.addView(progRow);

        // Scrollable results
        ScrollView sv = new ScrollView(c);
        resultsLayout = new LinearLayout(c);
        resultsLayout.setOrientation(LinearLayout.VERTICAL);
        resultsLayout.setPadding(dp(16), dp(8), dp(16), dp(16));
        sv.addView(resultsLayout);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private View buildToolbar() {
        Context c = this;
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorTopBar(c));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, dp(4), 0);
        bar.setMinimumHeight(dp(56));

        Button back = iconBtn("←");
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(52), dp(52)));

        TextView title = new TextView(c);
        title.setText("📊 存储分析");
        title.setTextSize(18);
        title.setTextColor(ThemeManager.colorOnSurface(c));
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button rescan = new Button(c);
        rescan.setText("重新扫描");
        rescan.setTextSize(13);
        rescan.setTextColor(ThemeManager.colorPrimary(c));
        rescan.setBackgroundColor(Color.TRANSPARENT);
        rescan.setOnClickListener(v -> {
            if (!scanning) { resultsLayout.removeAllViews(); startScan(FileUtils.getStorageRoot()); }
        });
        bar.addView(rescan);

        return bar;
    }

    private void startScan(String rootPath) {
        scanning = true;
        Arrays.fill(catSizes, 0);
        Arrays.fill(catCounts, 0);
        top10.clear();
        scanProgress.setVisibility(View.VISIBLE);
        scanProgress.setIndeterminate(true);

        executor.execute(() -> {
            // Storage info
            android.os.StatFs statFs = new android.os.StatFs(rootPath);
            totalSize = statFs.getTotalBytes();
            freeSize  = statFs.getAvailableBytes();
            usedSize  = totalSize - freeSize;

            // Scan files
            List<File> allFiles = new ArrayList<>();
            scanDir(new File(rootPath), allFiles);

            // Categorize
            for (File f : allFiles) categorize(f);

            // Top 10
            allFiles.sort((a, b) -> Long.compare(b.length(), a.length()));
            top10 = allFiles.subList(0, Math.min(10, allFiles.size()));

            scanning = false;
            runOnUiThread(this::showResults);
        });
    }

    private void scanDir(File dir, List<File> result) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) scanDir(f, result);
            else result.add(f);
            // Progress update every 500 files
            if (result.size() % 500 == 0) {
                final int count = result.size();
                runOnUiThread(() -> progressLabel.setText("正在扫描... " + count + " 个文件"));
            }
        }
    }

    private void categorize(File f) {
        String ext = getExt(f.getName());
        long size = f.length();
        int idx;
        switch (ext) {
            case "jpg": case "jpeg": case "png": case "gif": case "bmp": case "webp": case "heic": idx = 0; break;
            case "mp4": case "mkv": case "avi": case "mov": case "webm": case "3gp": case "flv":   idx = 1; break;
            case "mp3": case "aac": case "flac": case "ogg": case "wav": case "m4a":                idx = 2; break;
            case "txt": case "pdf": case "doc": case "docx": case "xls": case "xlsx": case "ppt":  idx = 3; break;
            case "apk":                                                                             idx = 4; break;
            case "java": case "kt": case "py": case "js": case "ts": case "cpp": case "c": case "gd": idx = 5; break;
            case "zip": case "rar": case "7z": case "tar": case "gz": case "bz2":                   idx = 6; break;
            default:                                                                                 idx = 7; break;
        }
        catSizes[idx]  += size;
        catCounts[idx] += 1;
    }

    private void showResults() {
        scanProgress.setVisibility(View.GONE);
        progressLabel.setText("扫描完成");
        resultsLayout.removeAllViews();

        // Storage overview
        addSectionTitle("💾 存储概览");
        addStorageCard();

        // Category breakdown
        addSectionTitle("📂 文件分类");
        for (int i = 0; i < categories.length; i++) {
            if (catCounts[i] > 0) addCategoryRow(categories[i], catSizes[i], catCounts[i]);
        }

        // Top 10
        addSectionTitle("🔝 最大文件 Top 10");
        for (int i = 0; i < top10.size(); i++) {
            addFileRow(i + 1, top10.get(i));
        }
    }

    private void addSectionTitle(String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(16);
        tv.setTextColor(ThemeManager.colorPrimary(this));
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, dp(16), 0, dp(8));
        resultsLayout.addView(tv);
    }

    private void addStorageCard() {
        LinearLayout card = createCard();
        int pct = totalSize > 0 ? (int)(usedSize * 100 / totalSize) : 0;

        addInfoRow(card, "总容量", formatSize(totalSize));
        addInfoRow(card, "已使用", formatSize(usedSize) + "  (" + pct + "%)");
        addInfoRow(card, "可用空间", formatSize(freeSize));

        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(pct);
        bar.setPadding(0, dp(8), 0, 0);
        card.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(12)));

        resultsLayout.addView(card);
    }

    private void addCategoryRow(String cat, long size, int count) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(6), dp(4), dp(6));

        TextView catLbl = new TextView(this);
        catLbl.setText(cat);
        catLbl.setTextSize(14);
        catLbl.setTextColor(ThemeManager.colorOnSurface(this));
        row.addView(catLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f));

        TextView cntLbl = new TextView(this);
        cntLbl.setText(count + " 个");
        cntLbl.setTextSize(13);
        cntLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        row.addView(cntLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView sizeLbl = new TextView(this);
        sizeLbl.setText(formatSize(size));
        sizeLbl.setTextSize(13);
        sizeLbl.setTextColor(ThemeManager.colorPrimary(this));
        sizeLbl.setGravity(Gravity.END);
        row.addView(sizeLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Mini progress bar
        if (usedSize > 0) {
            ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(100);
            pb.setProgress((int)(size * 100 / usedSize));
            LinearLayout outer = new LinearLayout(this);
            outer.setOrientation(LinearLayout.VERTICAL);
            outer.addView(row);
            outer.addView(pb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));
            outer.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(2), 0, dp(2));
            outer.setLayoutParams(lp);
            resultsLayout.addView(outer);
            return;
        }
        resultsLayout.addView(row);
    }

    private void addFileRow(int rank, File f) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(6), dp(4), dp(6));
        row.setBackgroundColor(rank % 2 == 0 ? ThemeManager.colorSurfaceVariant(this) : ThemeManager.colorSurface(this));

        TextView rankLbl = new TextView(this);
        rankLbl.setText(rank + ". ");
        rankLbl.setTextColor(ThemeManager.colorPrimary(this));
        rankLbl.setTextSize(14);
        row.addView(rankLbl);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(this);
        name.setText(f.getName());
        name.setTextSize(14);
        name.setTextColor(ThemeManager.colorOnSurface(this));
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        textCol.addView(name);

        TextView path = new TextView(this);
        path.setText(f.getParent());
        path.setTextSize(11);
        path.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        path.setSingleLine(true);
        path.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        textCol.addView(path);

        TextView size = new TextView(this);
        size.setText(formatSize(f.length()));
        size.setTextSize(13);
        size.setTextColor(ThemeManager.colorPrimary(this));
        size.setPadding(dp(8), 0, 0, 0);
        row.addView(size);

        resultsLayout.addView(row);
    }

    private void addInfoRow(LinearLayout parent, String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(4), 0, dp(4));
        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextSize(14);
        lbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        row.addView(lbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView val = new TextView(this);
        val.setText(value);
        val.setTextSize(14);
        val.setTextColor(ThemeManager.colorOnSurface(this));
        val.setGravity(Gravity.END);
        row.addView(val, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        parent.addView(row);
    }

    private LinearLayout createCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(8));
        card.setLayoutParams(lp);
        return card;
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format("%.1f MB", bytes / (1024.0 * 1024));
        return String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }

    private String getExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1).toLowerCase() : "";
    }

    private Button iconBtn(String t) {
        Button b = new Button(this);
        b.setText(t); b.setTextSize(18);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setTextColor(ThemeManager.colorOnSurface(this));
        b.setPadding(0,0,0,0); b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onDestroy() { super.onDestroy(); executor.shutdownNow(); }
}
