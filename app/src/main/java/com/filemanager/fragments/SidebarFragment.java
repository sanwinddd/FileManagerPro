package com.filemanager.fragments;
import com.filemanager.utils.FileUtils;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.*;
import android.view.*;
import android.widget.*;

import androidx.annotation.*;
import androidx.fragment.app.Fragment;

import com.filemanager.activities.*;
import com.filemanager.utils.*;

import java.io.File;
import java.util.List;

public class SidebarFragment extends Fragment {

    public interface SidebarCallback {
        void onNavigate(String path);
    }

    private SidebarCallback callback;
    private LinearLayout rootView;
    private String currentPath;
    private ProgressBar storageBar;
    private TextView storageLabel;

    public void setCallback(SidebarCallback cb) { this.callback = cb; }
    public void setCurrentPath(String p)         { this.currentPath = p; }

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inf, @Nullable ViewGroup parent, @Nullable Bundle state) {
        buildUI();
        return rootView;
    }

    private void buildUI() {
        Context c = requireContext();
        rootView = new LinearLayout(c);
        rootView.setOrientation(LinearLayout.VERTICAL);
        rootView.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        rootView.setClickable(true);
        rootView.setFocusable(true);

        // Header
        LinearLayout header = new LinearLayout(c);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(ThemeManager.colorPrimaryContainer(c));
        header.setPadding(dp(16), dp(24), dp(16), dp(16));
        rootView.addView(header);

        TextView title = new TextView(c);
        title.setText("📁 文件管理器 Pro");
        title.setTextSize(20);
        title.setTextColor(ThemeManager.colorPrimary(c));
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(title);

        TextView version = new TextView(c);
        version.setText("v1.0  Android " + Build.VERSION.RELEASE);
        version.setTextSize(12);
        version.setTextColor(ThemeManager.colorOnSurfaceVariant(c));
        header.addView(version);

        // Storage bar
        LinearLayout storRow = new LinearLayout(c);
        storRow.setOrientation(LinearLayout.VERTICAL);
        storRow.setPadding(0, dp(12), 0, 0);
        header.addView(storRow);

        storageLabel = new TextView(c);
        storageLabel.setTextSize(12);
        storageLabel.setTextColor(ThemeManager.colorOnSurfaceVariant(c));
        storRow.addView(storageLabel);

        storageBar = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        storageBar.setMax(100);
        storRow.addView(storageBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6)));

        refreshStorage();

        // Scrollable content
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        scroll.setClickable(true);
        scroll.setFocusable(true);
        scroll.setOnTouchListener((v, event) -> {
            ViewParent parent = v.getParent();
            if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
            return false;
        });
        LinearLayout content = new LinearLayout(c);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClickable(true);
        content.setFocusable(true);
        scroll.addView(content);
        rootView.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Storage roots
        addSection(content, "💾 存储根路径");
        addNavItem(content, "📱 内部存储", FileUtils.getStorageRoot());
        File sdcard = new File("/storage/sdcard1");
        if (sdcard.exists()) addNavItem(content, "💾 SD 卡", sdcard.getAbsolutePath());
        File download = new File(FileUtils.getStorageRoot(), "Download");
        if (download.exists()) addNavItem(content, "⬇️ 下载", download.getAbsolutePath());
        File dcim = new File(FileUtils.getStorageRoot(), "DCIM");
        if (dcim.exists()) addNavItem(content, "📷 相机", dcim.getAbsolutePath());
        File music = new File(FileUtils.getStorageRoot(), "Music");
        if (music.exists()) addNavItem(content, "🎵 音乐", music.getAbsolutePath());

        // Bookmarks
        addSection(content, "🔖 收藏夹");
        refreshBookmarks(content);

        // Recent
        addSection(content, "🕐 最近访问");
        refreshRecents(content);

        // Tools
        addSection(content, "🔧 工具");
        addToolItem(content, "💻 终端", () -> startActivity(new Intent(c, TerminalActivity.class)));
        addToolItem(content, "📊 存储分析", () -> startActivity(new Intent(c, StorageAnalyzerActivity.class)));
        addToolItem(content, "🤖 AI 助手", () -> startActivity(new Intent(c, AIAssistantActivity.class)));
        addToolItem(content, "🎨 像素画编辑器", () -> startActivity(new Intent(c, com.filemanager.activities.PixelEditorActivity.class)));
        addToolItem(content, "🌐 在线平台", () -> startActivity(new Intent(c, com.filemanager.activities.OnlinePlatformActivity.class)));
        addToolItem(content, "🌏 浏览器", () -> startActivity(new Intent(c, com.filemanager.activities.BrowserActivity.class)));
        addToolItem(content, "🎮 游戏编辑器", () -> startActivity(new Intent(c, com.filemanager.activities.GameEditorActivity.class)));
        addToolItem(content, "🔧 运行环境", () -> startActivity(new Intent(c, com.filemanager.activities.EnvManagerActivity.class)));
        addToolItem(content, "🌗 切换主题", () -> {
            ThemeManager.toggle(c);
            requireActivity().recreate();
        });
    }

    private void addSection(LinearLayout parent, String title) {
        Context c = requireContext();
        TextView tv = new TextView(c);
        tv.setText(title);
        tv.setTextSize(13);
        tv.setTextColor(ThemeManager.colorOnSurfaceVariant(c));
        tv.setPadding(dp(16), dp(14), dp(16), dp(4));
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        parent.addView(tv);
    }

    private void addNavItem(LinearLayout parent, String label, String path) {
        Button b = new Button(requireContext());
        b.setText(label);
        b.setTextSize(14);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setTextColor(ThemeManager.colorOnSurface(requireContext()));
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setPadding(dp(24), 0, dp(8), 0);
        b.setOnClickListener(v -> { if (callback != null) callback.onNavigate(path); });
        parent.addView(b, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
    }

    private void addToolItem(LinearLayout parent, String label, Runnable action) {
        Button b = new Button(requireContext());
        b.setText(label);
        b.setTextSize(14);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setTextColor(ThemeManager.colorOnSurface(requireContext()));
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setPadding(dp(24), 0, dp(8), 0);
        b.setOnClickListener(v -> action.run());
        parent.addView(b, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
    }

    private void refreshBookmarks(LinearLayout parent) {
        List<String> bookmarks = Prefs.getBookmarks(requireContext());
        for (String bk : bookmarks) {
            addNavItem(parent, "  📌 " + new File(bk).getName(), bk);
        }
        if (bookmarks.isEmpty()) {
            TextView empty = new TextView(requireContext());
            empty.setText("  (暂无收藏)");
            empty.setTextSize(13);
            empty.setTextColor(ThemeManager.colorOnSurfaceVariant(requireContext()));
            empty.setPadding(dp(24), dp(8), dp(8), dp(8));
            parent.addView(empty);
        }
    }

    private void refreshRecents(LinearLayout parent) {
        List<String> recents = Prefs.getRecentPaths(requireContext());
        int count = Math.min(recents.size(), 10);
        for (int i = 0; i < count; i++) {
            String path = recents.get(i);
            addNavItem(parent, "  🕐 " + new File(path).getName(), path);
        }
        if (recents.isEmpty()) {
            TextView empty = new TextView(requireContext());
            empty.setText("  (暂无记录)");
            empty.setTextSize(13);
            empty.setTextColor(ThemeManager.colorOnSurfaceVariant(requireContext()));
            empty.setPadding(dp(24), dp(8), dp(8), dp(8));
            parent.addView(empty);
        }
    }

    private void refreshStorage() {
        new Thread(() -> {
            try {
                android.os.StatFs statFs = new android.os.StatFs(FileUtils.getStorageRoot());
                long total = statFs.getTotalBytes();
                long free  = statFs.getAvailableBytes();
                long used  = total - free;
                int pct = (total > 0) ? (int)(used * 100 / total) : 0;
                String label = formatBytes(used) + " / " + formatBytes(total) + " 已用";
                new Handler(Looper.getMainLooper()).post(() -> {
                    storageLabel.setText(label);
                    storageBar.setProgress(pct);
                });
            } catch (Exception ignored) {}
        }).start();
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format("%.1f MB", bytes / (1024.0 * 1024));
        return String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }

    private int dp(int val) {
        return Math.round(val * getResources().getDisplayMetrics().density);
    }
}
