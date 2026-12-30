package com.filemanager.activities;
import com.filemanager.utils.FileUtils;

import android.content.Context;
import android.graphics.Color;
import android.os.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.utils.*;

import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.ZipEntry;

public class ZipToolActivity extends AppCompatActivity {

    private String zipPath;
    private File zipFile;
    private LinearLayout listLayout;
    private TextView infoLbl;
    private ProgressBar progress;
    private ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        zipPath = getIntent().getStringExtra("path");
        if (zipPath == null) { finish(); return; }
        zipFile = new File(zipPath);
        buildUI();
        loadZip();
    }

    private void buildUI() {
        Context c = this;
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.colorSurface(c));
        setContentView(root);

        root.addView(buildToolbar());

        infoLbl = new TextView(c);
        infoLbl.setTextSize(13);
        infoLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(c));
        infoLbl.setPadding(dp(12), dp(8), dp(12), dp(8));
        infoLbl.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        root.addView(infoLbl);

        progress = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6)));

        ScrollView sv = new ScrollView(c);
        listLayout = new LinearLayout(c);
        listLayout.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listLayout);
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
        title.setText("🗜️ " + zipFile.getName());
        title.setTextSize(15);
        title.setTextColor(ThemeManager.colorOnSurface(c));
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button extractAll = new Button(c);
        extractAll.setText("全部解压");
        extractAll.setTextSize(13);
        extractAll.setTextColor(ThemeManager.colorPrimary(c));
        extractAll.setBackgroundColor(Color.TRANSPARENT);
        extractAll.setOnClickListener(v -> confirmExtract());
        bar.addView(extractAll);

        return bar;
    }

    private void loadZip() {
        progress.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                List<ZipEntry> entries = FileUtils.listZip(zipFile);
                long totalUncompressed = 0;
                for (ZipEntry e : entries) totalUncompressed += e.getSize();

                final long total = totalUncompressed;
                final int count = entries.size();

                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    infoLbl.setText(count + " 个条目  解压后约 " + formatSize(total));
                    renderEntries(entries);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    infoLbl.setText("读取失败: " + e.getMessage());
                });
            }
        });
    }

    private void renderEntries(List<ZipEntry> entries) {
        listLayout.removeAllViews();
        // Sort: dirs first
        entries.sort((a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            return a.getName().compareTo(b.getName());
        });
        for (int i = 0; i < entries.size(); i++) {
            ZipEntry entry = entries.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(8), dp(12), dp(8));
            row.setBackgroundColor(i % 2 == 0 ? ThemeManager.colorSurface(this) : ThemeManager.colorSurfaceVariant(this));

            String icon = entry.isDirectory() ? "📁" : getIconForName(entry.getName());
            TextView icn = new TextView(this);
            icn.setText(icon);
            icn.setTextSize(18);
            icn.setPadding(0, 0, dp(8), 0);
            row.addView(icn);

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView name = new TextView(this);
            name.setText(entry.getName());
            name.setTextSize(13);
            name.setTextColor(ThemeManager.colorOnSurface(this));
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            textCol.addView(name);

            if (!entry.isDirectory() && entry.getSize() >= 0) {
                TextView size = new TextView(this);
                size.setText(formatSize(entry.getCompressedSize()) + " → " + formatSize(entry.getSize()));
                size.setTextSize(11);
                size.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
                textCol.addView(size);
            }
            listLayout.addView(row);
        }
    }

    private void confirmExtract() {
        File parent = zipFile.getParentFile();
        File dest = new File(parent, zipFile.getName().replace(".zip", "").replace(".ZIP", ""));
        new AlertDialog.Builder(this)
            .setTitle("解压全部")
            .setMessage("解压到:\n" + dest.getAbsolutePath())
            .setPositiveButton("解压", (d, w) -> extractAll(dest))
            .setNegativeButton("取消", null).show();
    }

    private void extractAll(File destDir) {
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(true);
        infoLbl.setText("正在解压...");
        executor.execute(() -> {
            try {
                FileUtils.extractZip(zipFile, destDir);
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    infoLbl.setText("解压完成: " + destDir.getAbsolutePath());
                    Toast.makeText(this, "解压完成", Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    infoLbl.setText("解压失败: " + e.getMessage());
                    Toast.makeText(this, "解压失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private String getIconForName(String name) {
        String ext = name.toLowerCase();
        if (ext.matches(".*\\.(jpg|jpeg|png|gif|bmp|webp)")) return "🖼️";
        if (ext.matches(".*\\.(mp4|mkv|avi|mov)")) return "🎬";
        if (ext.matches(".*\\.(mp3|aac|flac|ogg|wav)")) return "🎵";
        if (ext.matches(".*\\.(apk)")) return "📦";
        if (ext.matches(".*\\.(java|kt|py|js|cpp|c|gd|rs|go)")) return "💻";
        if (ext.matches(".*\\.(pdf)")) return "📕";
        if (ext.matches(".*\\.(zip|rar|7z|tar|gz)")) return "🗜️";
        if (ext.matches(".*\\.(txt|md|json|xml|html|css)")) return "📄";
        return "📃";
    }

    private String formatSize(long bytes) {
        if (bytes <= 0) return "0 B";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format("%.1f MB", bytes / (1024.0 * 1024));
        return String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024));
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
