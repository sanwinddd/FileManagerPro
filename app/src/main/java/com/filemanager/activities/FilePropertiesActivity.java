package com.filemanager.activities;
import com.filemanager.utils.FileUtils;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.os.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.utils.*;

import java.io.*;
import java.security.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/**
 * FilePropertiesActivity — 详细文件属性
 * 对应 Godot FilePanel 属性对话框的增强版
 */
public class FilePropertiesActivity extends AppCompatActivity {

    private String filePath;
    private File file;
    private LinearLayout content;
    private ExecutorService executor = Executors.newSingleThreadExecutor();
    private Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        filePath = getIntent() != null ? getIntent().getStringExtra("path") : null;
        if (filePath == null) { finish(); return; }
        file = new File(filePath);
        buildUI();
        loadProperties();
    }

    private void buildUI() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.colorSurface(this));
        setContentView(root);

        // Toolbar
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorTopBar(this));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0,0,dp(8),0);
        bar.setMinimumHeight(dp(56));

        Button back = iconBtn("←");
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(52),dp(52)));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("ℹ️ 文件属性");
        title.setTextSize(17); title.setTextColor(ThemeManager.colorOnSurface(this));
        titleCol.addView(title);
        TextView sub = new TextView(this);
        sub.setText(file.getName());
        sub.setTextSize(12); sub.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        sub.setSingleLine(true);
        titleCol.addView(sub);
        bar.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button copy = new Button(this);
        copy.setText("📋");
        copy.setTextSize(18); copy.setBackgroundColor(Color.TRANSPARENT);
        copy.setTextColor(ThemeManager.colorOnSurface(this));
        copy.setMinWidth(0); copy.setMinimumWidth(0);
        copy.setOnClickListener(v -> copyAllToClipboard());
        bar.addView(copy, new LinearLayout.LayoutParams(dp(44),dp(44)));

        root.addView(bar);

        // Icon + name header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setBackgroundColor(ThemeManager.colorPrimaryContainer(this));
        header.setPadding(dp(16), dp(16), dp(16), dp(16));
        header.setGravity(Gravity.CENTER_VERTICAL);

        com.filemanager.models.FileItem fi = new com.filemanager.models.FileItem(file);
        TextView icon = new TextView(this);
        icon.setText(fi.getEmoji());
        icon.setTextSize(40);
        icon.setPadding(0, 0, dp(16), 0);
        header.addView(icon);

        LinearLayout nameCol = new LinearLayout(this);
        nameCol.setOrientation(LinearLayout.VERTICAL);
        header.addView(nameCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView nameV = new TextView(this);
        nameV.setText(file.getName());
        nameV.setTextSize(18); nameV.setTextColor(ThemeManager.colorOnSurface(this));
        nameV.setTypeface(null, android.graphics.Typeface.BOLD);
        nameV.setTextIsSelectable(true);
        nameCol.addView(nameV);

        TextView typeV = new TextView(this);
        typeV.setText(file.isDirectory() ? "文件夹" : (fi.getExtension().toUpperCase() + " 文件"));
        typeV.setTextSize(13); typeV.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        nameCol.addView(typeV);

        root.addView(header);

        // Content
        ScrollView sv = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(4), 0, dp(24));
        sv.addView(content);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private void loadProperties() {
        addSection("📍 位置");
        addRow("路径", file.getAbsolutePath());
        addRow("父目录", file.getParent() != null ? file.getParent() : "/");

        addSection("📊 基本信息");
        com.filemanager.models.FileItem fi = new com.filemanager.models.FileItem(file);
        addRow("类型", file.isDirectory() ? "文件夹" : fi.getExtension().isEmpty() ? "未知" : fi.getExtension().toUpperCase());
        addRow("大小", file.isDirectory() ? "计算中..." : fi.getFormattedSize());

        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
        addRow("修改时间", sdf.format(new Date(file.lastModified())));
        addRow("创建时间", "N/A (Android 不提供创建时间)");

        addSection("🔒 权限");
        addRow("可读", file.canRead()    ? "✅ 是" : "❌ 否");
        addRow("可写", file.canWrite()   ? "✅ 是" : "❌ 否");
        addRow("可执行", file.canExecute() ? "✅ 是" : "❌ 否");
        addRow("隐藏文件", file.isHidden() ? "是 (以 . 开头)" : "否");

        if (file.isDirectory()) {
            addSection("📂 目录统计");
            addRow("直接子项", "计算中...");
            addRow("递归大小", "计算中...");
            addRow("直接文件数", "计算中...");
            addRow("子目录数", "计算中...");
            loadDirStats();
        } else {
            addSection("🔐 校验值");
            addRow("MD5", "计算中...");
            addRow("SHA-1", "计算中...");
            loadFileHashes();
        }
    }

    private void loadDirStats() {
        executor.execute(() -> {
            File[] children = file.listFiles();
            int directItems = children != null ? children.length : 0;
            int filesTmp = 0, dirsTmp = 0;
            if (children != null) for (File c : children) { if (c.isDirectory()) dirsTmp++; else filesTmp++; }
            final int files = filesTmp, dirs = dirsTmp;
            long totalSize = FileUtils.dirSize(file);

            mainHandler.post(() -> {
                updateRow("直接子项", directItems + " 个");
                updateRow("直接文件数", files + " 个文件");
                updateRow("子目录数", dirs + " 个子目录");
                updateRow("递归大小", formatSize(totalSize));
            });
        });
    }

    private void loadFileHashes() {
        if (file.length() > 100 * 1024 * 1024) {
            mainHandler.post(() -> {
                updateRow("MD5", "文件过大 (>100MB)，跳过");
                updateRow("SHA-1", "文件过大 (>100MB)，跳过");
            });
            return;
        }
        executor.execute(() -> {
            try {
                byte[] data = FileUtils.readBytes(file, (int) file.length());
                String md5  = digest(data, "MD5");
                String sha1 = digest(data, "SHA-1");
                mainHandler.post(() -> { updateRow("MD5", md5); updateRow("SHA-1", sha1); });
            } catch (Exception e) {
                mainHandler.post(() -> { updateRow("MD5", "计算失败"); updateRow("SHA-1", "计算失败"); });
            }
        });
    }

    private String digest(byte[] data, String algo) throws Exception {
        MessageDigest md = MessageDigest.getInstance(algo);
        byte[] hash = md.digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : hash) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    // ── UI helpers ─────────────────────────────────────────────────────────────
    private final Map<String, TextView> valueViews = new LinkedHashMap<>();

    private void addSection(String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(14); tv.setTextColor(ThemeManager.colorPrimary(this));
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setPadding(dp(16), dp(14), dp(16), dp(4));
        content.addView(tv);
    }

    private void addRow(String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(8), dp(16), dp(8));
        row.setTag("row_" + label);
        int idx = content.getChildCount();
        row.setBackgroundColor(idx % 2 == 0 ? ThemeManager.colorSurface(this) : ThemeManager.colorSurfaceVariant(this));

        TextView labelV = new TextView(this);
        labelV.setText(label);
        labelV.setTextSize(13); labelV.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        row.addView(labelV, new LinearLayout.LayoutParams(dp(100), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView valueV = new TextView(this);
        valueV.setText(value);
        valueV.setTextSize(13); valueV.setTextColor(ThemeManager.colorOnSurface(this));
        valueV.setTypeface(android.graphics.Typeface.MONOSPACE);
        valueV.setTextIsSelectable(true);
        row.addView(valueV, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        valueViews.put(label, valueV);

        // Long click to copy value
        row.setOnLongClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText(label, valueV.getText()));
            Toast.makeText(this, "已复制: " + label, Toast.LENGTH_SHORT).show();
            return true;
        });

        content.addView(row);
    }

    private void updateRow(String label, String newValue) {
        TextView v = valueViews.get(label);
        if (v != null) v.setText(newValue);
    }

    private void copyAllToClipboard() {
        StringBuilder sb = new StringBuilder("文件属性: " + file.getName() + "\n\n");
        for (Map.Entry<String, TextView> e : valueViews.entrySet()) {
            sb.append(e.getKey()).append(": ").append(e.getValue().getText()).append("\n");
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("file_properties", sb.toString()));
        Toast.makeText(this, "所有属性已复制到剪贴板", Toast.LENGTH_SHORT).show();
    }

    private String formatSize(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024*1024) return String.format("%.1f KB", b/1024.0);
        if (b < 1024L*1024*1024) return String.format("%.1f MB", b/(1024.0*1024));
        return String.format("%.2f GB", b/(1024.0*1024*1024));
    }

    private Button iconBtn(String t) {
        Button b = new Button(this); b.setText(t); b.setTextSize(18);
        b.setBackgroundColor(Color.TRANSPARENT); b.setTextColor(ThemeManager.colorOnSurface(this));
        b.setPadding(0,0,0,0); b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onDestroy() { super.onDestroy(); executor.shutdownNow(); }
}
