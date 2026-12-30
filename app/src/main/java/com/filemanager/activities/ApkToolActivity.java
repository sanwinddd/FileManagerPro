package com.filemanager.activities;
import com.filemanager.utils.FileUtils;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.util.Log;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.utils.*;
import com.filemanager.utils.TermuxCommandBridge;

import java.io.*;
import java.lang.Process;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

public class ApkToolActivity extends AppCompatActivity {
    private static final String TERMUX_BIN = "/data/data/com.termux/files/usr/bin";
    private static final String TERMUX_BIN_ALT = "/data/user/0/com.termux/files/usr/bin";
    private static final String TERMUX_NIGHTLY_BIN = "/data/data/com.termux.nightly/files/usr/bin";
    private static final String TERMUX_NIGHTLY_BIN_ALT = "/data/user/0/com.termux.nightly/files/usr/bin";
    private static final String DEBUG_KEYSTORE_PASSWORD = "android";
    private static final String DEBUG_KEY_ALIAS = "androiddebugkey";
    private static final int REQ_TERMUX_RUN_COMMAND = 4401;

    private String apkPath;
    private File apkFile;
    private LinearLayout fileListLayout;
    private TextView infoLabel;
    private ProgressBar progress;
    private List<ZipEntry> entries = new ArrayList<>();
    private ExecutorService executor = Executors.newSingleThreadExecutor();
    private File workspaceDir;
    private boolean workspaceReady = false;
    private String currentPrefix = "";
    private boolean workspaceFromApktool = false;
    private String lastTermuxCommand = "";
    private String lastTermuxStdout = "";
    private String lastTermuxStderr = "";
    private String lastBuildNote = "";
    private byte[] loadedArscData;
    private AndroidResDecoder.ArscTable loadedArscTable;
    private boolean workspaceRequiresApktoolBuild = false;
    /** How many strings per pool to load from resources.arsc. 0 = no cap. */
    private int arscStringLimit = 400;

    // Tabs
    private LinearLayout tabBar;
    private int currentTab = 0; // 0=files, 1=arsc, 2=manifest, 3=build

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        apkPath = getIntent().getStringExtra("path");
        if (apkPath == null) { finish(); return; }
        apkFile = new File(apkPath);
        File workspaceRoot = new File(apkFile.getParentFile(), ".apktool_workspaces");
        workspaceDir = new File(workspaceRoot, makeWorkspaceName(apkFile));
        buildUI();
        loadApk();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (workspaceReady && currentTab == 0) {
            renderCurrentWorkspace();
        }
    }

    private void buildUI() {
        Context c = this;
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.colorSurface(c));
        setContentView(root);

        root.addView(buildToolbar());
        root.addView(buildTabBar());

        infoLabel = new TextView(c);
        infoLabel.setTextSize(12);
        infoLabel.setTextColor(ThemeManager.colorOnSurfaceVariant(c));
        infoLabel.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        infoLabel.setPadding(dp(12), dp(6), dp(12), dp(6));
        root.addView(infoLabel);

        progress = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));

        ScrollView sv = new ScrollView(c);
        fileListLayout = new LinearLayout(c);
        fileListLayout.setOrientation(LinearLayout.VERTICAL);
        sv.addView(fileListLayout);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private View buildToolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorTopBar(this));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, dp(4), 0);
        bar.setMinimumHeight(dp(56));

        Button back = iconBtn("←");
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(52), dp(52)));

        TextView title = new TextView(this);
        title.setText("📦 " + apkFile.getName());
        title.setTextSize(15);
        title.setTextColor(ThemeManager.colorOnSurface(this));
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button edit = new Button(this);
        edit.setText("编辑");
        edit.setTextSize(12);
        edit.setTextColor(ThemeManager.colorPrimary(this));
        edit.setBackgroundColor(Color.TRANSPARENT);
        edit.setOnClickListener(v -> ensureWorkspace(false));
        bar.addView(edit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));

        Button info = new Button(this);
        info.setText("ℹ️");
        info.setTextSize(18);
        info.setBackgroundColor(Color.TRANSPARENT);
        info.setOnClickListener(v -> showApkInfo());
        bar.addView(info, new LinearLayout.LayoutParams(dp(48), dp(48)));

        return bar;
    }

    private View buildTabBar() {
        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));

        String[] tabs = {"📂 文件", "🗂️ 资源", "📋 清单", "🛠️ 构建"};
        for (int i = 0; i < tabs.length; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setText(tabs[i]);
            b.setTextSize(12);
            b.setBackgroundColor(idx == 0 ? ThemeManager.colorPrimaryContainer(this) : Color.TRANSPARENT);
            b.setTextColor(idx == 0 ? ThemeManager.colorPrimary(this) : ThemeManager.colorOnSurface(this));
            b.setOnClickListener(v -> switchTab(idx));
            b.setTag("tab_" + i);
            tabBar.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        return tabBar;
    }

    private void switchTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < tabBar.getChildCount(); i++) {
            Button b = (Button) tabBar.getChildAt(i);
            b.setBackgroundColor(i == idx ? ThemeManager.colorPrimaryContainer(this) : Color.TRANSPARENT);
            b.setTextColor(i == idx ? ThemeManager.colorPrimary(this) : ThemeManager.colorOnSurface(this));
        }
        fileListLayout.removeAllViews();
        switch (idx) {
            case 0:
                if (workspaceReady) renderCurrentWorkspace();
                else renderFileTree(entries, "");
                break;
            case 1: loadArsc(); break;
            case 2: loadManifest(); break;
            case 3: showBuildTools(); break;
        }
    }

    private void loadApk() {
        progress.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                List<ZipEntry> list = FileUtils.listZip(apkFile);
                long totalSize = 0;
                for (ZipEntry e : list) totalSize += e.getSize();
                final long ts = totalSize;
                entries = list;
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    infoLabel.setText(apkFile.getName() + "  |  " + formatSize(apkFile.length()) +
                            "  |  " + list.size() + " 个文件  |  解压 " + formatSize(ts));
                    if (workspaceDir.exists()) {
                        workspaceReady = true;
                        renderCurrentWorkspace();
                    } else {
                        renderFileTree(list, "");
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    infoLabel.setText("读取失败: " + e.getMessage());
                });
            }
        });
    }

    // ── File tree view ─────────────────────────────────────────────────────────
    private void renderFileTree(List<ZipEntry> all, String prefix) {
        currentPrefix = prefix;
        fileListLayout.removeAllViews();

        // Group into folders and files at current level
        Set<String> seenDirs = new LinkedHashSet<>();
        List<ZipEntry> files = new ArrayList<>();

        for (ZipEntry e : all) {
            String name = e.getName();
            if (!name.startsWith(prefix)) continue;
            String rel = name.substring(prefix.length());
            if (rel.isEmpty()) continue;
            int slash = rel.indexOf('/');
            if (slash >= 0) {
                seenDirs.add(prefix + rel.substring(0, slash + 1));
            } else {
                files.add(e);
            }
        }

        // Back button if not root
        if (!prefix.isEmpty()) {
            String parent = prefix.substring(0, prefix.lastIndexOf('/', prefix.length() - 2) + 1);
            Button back = new Button(this);
            back.setText("↩ ..");
            back.setTextSize(14);
            back.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            back.setTextColor(ThemeManager.colorPrimary(this));
            back.setBackgroundColor(Color.TRANSPARENT);
            back.setOnClickListener(v -> renderFileTree(all, parent));
            fileListLayout.addView(back, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        }

        int rowIdx = 0;
        // Directories
        for (String dir : seenDirs) {
            final String dpath = dir;
            String dname = dir.substring(prefix.length());
            LinearLayout row = buildEntryRow("📁 " + dname, "", rowIdx++,
                    ThemeManager.colorOnSurface(this));
            row.setOnClickListener(v -> renderFileTree(all, dpath));
            fileListLayout.addView(row);
        }

        // Files
        for (ZipEntry entry : files) {
            String fname = entry.getName().substring(prefix.length());
            String sizeStr = formatSize(entry.getCompressedSize()) + " → " + formatSize(entry.getSize());
            LinearLayout row = buildEntryRow(getIconFor(fname) + " " + fname, sizeStr, rowIdx++,
                    ThemeManager.colorOnSurface(this));
            row.setOnClickListener(v -> openEntry(entry));
            fileListLayout.addView(row);
        }

        if (seenDirs.isEmpty() && files.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("(空目录)");
            empty.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            empty.setPadding(dp(16), dp(16), dp(16), dp(16));
            fileListLayout.addView(empty);
        }
    }

    private void renderCurrentWorkspace() {
        renderWorkspaceDir(workspaceDir, currentPrefix);
    }

    private void renderWorkspaceDir(File dir, String prefix) {
        currentPrefix = prefix;
        fileListLayout.removeAllViews();
        if (dir == null || !dir.exists()) {
            showMessage("工作区不存在");
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) children = new File[0];
        Arrays.sort(children, (a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            return a.getName().compareToIgnoreCase(b.getName());
        });

        if (!dir.equals(workspaceDir)) {
            Button back = new Button(this);
            back.setText("↩ ..");
            back.setTextSize(14);
            back.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            back.setTextColor(ThemeManager.colorPrimary(this));
            back.setBackgroundColor(Color.TRANSPARENT);
            File parent = dir.getParentFile();
            String parentPrefix = "";
            if (parent != null && !parent.equals(workspaceDir)) {
                parentPrefix = workspaceDir.toURI().relativize(parent.toURI()).getPath();
            }
            final String targetPrefix = parentPrefix;
            back.setOnClickListener(v -> renderWorkspaceDir(parent != null ? parent : workspaceDir, targetPrefix));
            fileListLayout.addView(back, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        }

        int rowIdx = 0;
        for (File child : children) {
            String sub = child.isDirectory() ? "目录" : formatSize(child.length()) + "  |  " + FileUtils.formatDate(child.lastModified());
            LinearLayout row = buildEntryRow(
                    (child.isDirectory() ? "📁 " : getIconFor(child.getName()) + " ") + child.getName(),
                    sub, rowIdx++, ThemeManager.colorOnSurface(this));
            if (child.isDirectory()) {
                row.setOnClickListener(v -> renderWorkspaceDir(child,
                        workspaceDir.toURI().relativize(child.toURI()).getPath()));
            } else {
                row.setOnClickListener(v -> openWorkspaceFile(child));
                row.setOnLongClickListener(v -> {
                    showWorkspaceFileActions(child);
                    return true;
                });
            }
            fileListLayout.addView(row);
        }

        if (children.length == 0) {
            TextView empty = new TextView(this);
            empty.setText("(空目录)");
            empty.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            empty.setPadding(dp(16), dp(16), dp(16), dp(16));
            fileListLayout.addView(empty);
        }
    }

    private LinearLayout buildEntryRow(String name, String sub, int idx, int color) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(8), dp(12), dp(8));
        row.setBackgroundColor(idx % 2 == 0 ? ThemeManager.colorSurface(this) : ThemeManager.colorSurfaceVariant(this));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView nameLbl = new TextView(this);
        nameLbl.setText(name);
        nameLbl.setTextSize(13);
        nameLbl.setTextColor(color);
        nameLbl.setSingleLine(true);
        nameLbl.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        textCol.addView(nameLbl);

        if (!sub.isEmpty()) {
            TextView subLbl = new TextView(this);
            subLbl.setText(sub);
            subLbl.setTextSize(11);
            subLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            textCol.addView(subLbl);
        }
        row.addView(textCol, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    // ── Entry viewer ───────────────────────────────────────────────────────────
    private void openEntry(ZipEntry entry) {
        if (workspaceReady) {
            File target = new File(workspaceDir, entry.getName());
            if (target.exists()) {
                openWorkspaceFile(target);
                return;
            }
        }
        progress.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try (ZipFile zf = new ZipFile(apkFile)) {
                InputStream is = zf.getInputStream(entry);
                String name = entry.getName().toLowerCase();
                boolean isText = name.endsWith(".txt") || name.endsWith(".xml") ||
                        name.endsWith(".json") || name.endsWith(".smali") ||
                        name.endsWith(".mf") || name.endsWith(".rsa") || name.endsWith(".sf");

                if (name.endsWith(".xml")) {
                    byte[] data = readAll(is);
                    final String content = AndroidResDecoder.isBinaryXml(data)
                            ? AndroidResDecoder.decodeBinaryXml(data)
                            : new String(data, "UTF-8");
                    runOnUiThread(() -> {
                        progress.setVisibility(View.GONE);
                        showTextViewer(entry.getName() + (AndroidResDecoder.isBinaryXml(data) ? " [反编译]" : ""), content, false);
                    });
                } else if (isText) {
                    StringBuilder sb = new StringBuilder();
                    BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line).append('\n');
                    final String content = sb.toString();
                    runOnUiThread(() -> {
                        progress.setVisibility(View.GONE);
                        showTextViewer(entry.getName(), content, true);
                    });
                } else {
                    // Hex view for binary
                    byte[] data = new byte[(int) Math.min(4096, entry.getSize())];
                    int read = is.read(data, 0, data.length);
                    final byte[] bytes = Arrays.copyOf(data, read);
                    runOnUiThread(() -> {
                        progress.setVisibility(View.GONE);
                        showHexViewer(entry.getName(), bytes);
                    });
                }
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    Toast.makeText(this, "打开失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void openWorkspaceFile(File file) {
        if (isArscFile(file)) {
            currentTab = 1;
            updateTabSelection();
            loadArsc();
            return;
        }
        if (isManifestFile(file)) {
            currentTab = 2;
            updateTabSelection();
            loadManifest();
            return;
        }
        Intent intent = new Intent(this, FileUtils.isTextFile(file) ? CodeEditorActivity.class : HexEditorActivity.class);
        intent.putExtra("path", file.getAbsolutePath());
        startActivity(intent);
    }

    private void showWorkspaceFileActions(File file) {
        PopupMenu menu = new PopupMenu(this, fileListLayout);
        if (isManifestFile(file)) {
            menu.getMenu().add(0, 10, 0, "📋 反编译查看");
            menu.getMenu().add(0, 11, 0, "💻 查看原始文件");
            menu.getMenu().add(0, 12, 0, "🔧 Hex 编辑");
            menu.getMenu().add(0, 13, 0, "📄 复制路径");
        } else if (isArscFile(file)) {
            menu.getMenu().add(0, 20, 0, "🗂️ 打开 ARSC 编辑器");
            menu.getMenu().add(0, 21, 0, "📋 导出文本预览");
            menu.getMenu().add(0, 22, 0, "🔧 Hex 编辑");
            menu.getMenu().add(0, 23, 0, "📄 复制路径");
        } else {
            menu.getMenu().add(0, 0, 0, "💻 用代码编辑器打开");
            menu.getMenu().add(0, 1, 0, "🔧 用 Hex 编辑器打开");
            menu.getMenu().add(0, 2, 0, "📄 复制路径");
        }
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 0:
                    startActivity(new Intent(this, CodeEditorActivity.class).putExtra("path", file.getAbsolutePath()));
                    return true;
                case 1:
                    startActivity(new Intent(this, HexEditorActivity.class).putExtra("path", file.getAbsolutePath()));
                    return true;
                case 2:
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("apk_path", file.getAbsolutePath()));
                        Toast.makeText(this, "路径已复制", Toast.LENGTH_SHORT).show();
                    }
                    return true;
                case 10:
                    currentTab = 2;
                    updateTabSelection();
                    loadManifest();
                    return true;
                case 11:
                    startActivity(new Intent(this, CodeEditorActivity.class).putExtra("path", file.getAbsolutePath()));
                    return true;
                case 12:
                    startActivity(new Intent(this, HexEditorActivity.class).putExtra("path", file.getAbsolutePath()));
                    return true;
                case 13:
                    copyText("manifest_path", file.getAbsolutePath(), "路径已复制");
                    return true;
                case 20:
                    currentTab = 1;
                    updateTabSelection();
                    loadArsc();
                    return true;
                case 21:
                    exportArscPreviewToEditor(file);
                    return true;
                case 22:
                    startActivity(new Intent(this, HexEditorActivity.class).putExtra("path", file.getAbsolutePath()));
                    return true;
                case 23:
                    copyText("arsc_path", file.getAbsolutePath(), "路径已复制");
                    return true;
            }
            return false;
        });
        menu.show();
    }

    private void showTextViewer(String title, String content, boolean editable) {
        ScrollView sv = new ScrollView(this);
        EditText et = new EditText(this);
        et.setTypeface(android.graphics.Typeface.MONOSPACE);
        et.setTextSize(12);
        et.setText(content);
        et.setTextColor(ThemeManager.colorOnSurface(this));
        et.setBackgroundColor(ThemeManager.colorSurface(this));
        et.setEnabled(editable);
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setPadding(dp(8), dp(8), dp(8), dp(8));
        sv.addView(et);
        new AlertDialog.Builder(this)
            .setTitle(title)
            .setView(sv)
            .setPositiveButton("关闭", null)
            .show();
    }

    private void showHexViewer(String name, byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (int row = 0; row * 16 < data.length; row++) {
            sb.append(String.format("%04X  ", row * 16));
            for (int col = 0; col < 16; col++) {
                int i = row * 16 + col;
                if (i < data.length) sb.append(String.format("%02X ", data[i]));
                else sb.append("   ");
                if (col == 7) sb.append(" ");
            }
            sb.append(" |");
            for (int col = 0; col < 16 && row * 16 + col < data.length; col++) {
                byte b = data[row * 16 + col];
                sb.append((b >= 0x20 && b <= 0x7E) ? (char) b : '.');
            }
            sb.append("|\n");
        }
        if (data.length == 4096) sb.append("\n... (仅显示前 4KB)");
        showTextViewer(name + " [HEX]", sb.toString(), false);
    }

    // ── ARSC parser ────────────────────────────────────────────────────────────
    private void loadArsc() {
        progress.setVisibility(View.VISIBLE);
        infoLabel.setText("正在解析 resources.arsc ...");
        executor.execute(() -> {
            try {
                byte[] data = loadArscBytes();
                AndroidResDecoder.ArscTable table = AndroidResDecoder.parseArsc(data, arscStringLimit);
                loadedArscData = data;
                loadedArscTable = table;
                final String info = String.format(Locale.getDefault(),
                        "resources.arsc\n大小: %s\n类型: 0x%04X (RES_TABLE_TYPE)\n包数量: %d\n字符串池: %d\n可编辑字符串(当前上限 %s): %d",
                        formatSize(data.length),
                        readLE16(data, 0),
                        table.packageCount,
                        table.pools.size(),
                        arscStringLimit <= 0 ? "全部" : String.valueOf(arscStringLimit),
                        table.strings.size());
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    infoLabel.setText("resources.arsc — " + formatSize(data.length));
                    showArscSummary(info, table);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    showMessage("解析失败: " + e.getMessage());
                });
            }
        });
    }

    private void showArscSummary(String info, AndroidResDecoder.ArscTable table) {
        fileListLayout.removeAllViews();

        // ── Info block ──────────────────────────────────────────────────────
        TextView tv = new TextView(this);
        tv.setText(info);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setTextSize(13);
        tv.setTextColor(ThemeManager.colorOnSurface(this));
        tv.setPadding(dp(16), dp(12), dp(16), dp(12));
        tv.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        fileListLayout.addView(tv);

        // ── Action card ─────────────────────────────────────────────────────
        File arscFile = resolveArscWorkspaceFile();
        if (arscFile != null && arscFile.exists()) {
            addActionCard("ARSC 编辑器",
                    "已定位到工作区中的 resources.arsc。现在支持直接编辑反编译文本，并可回写到二进制字符串池。",
                    "📝 反编译编辑", v -> showArscDecompilerEditor(),
                    "🔧 Hex 编辑", v -> startActivity(new Intent(this, HexEditorActivity.class)
                            .putExtra("path", arscFile.getAbsolutePath())));
        } else {
            addActionCard("ARSC 编辑器",
                    "当前使用应用内解析器读取 resources.arsc。现在支持直接编辑反编译文本，并保存到工作区里的二进制 ARSC。",
                    "📝 反编译编辑", v -> showArscDecompilerEditor(),
                    "📋 查看 Hex 预览", v -> showHexViewer("resources.arsc",
                            Arrays.copyOf(loadedArscData, Math.min(4096, loadedArscData.length))));
        }

        // ── Search + limit control bar ──────────────────────────────────────
        LinearLayout controlBar = new LinearLayout(this);
        controlBar.setOrientation(LinearLayout.HORIZONTAL);
        controlBar.setGravity(Gravity.CENTER_VERTICAL);
        controlBar.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        controlBar.setPadding(dp(8), dp(6), dp(8), dp(6));
        LinearLayout.LayoutParams controlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        controlLp.setMargins(0, dp(8), 0, 0);
        fileListLayout.addView(controlBar, controlLp);

        // Search field
        EditText searchEt = new EditText(this);
        searchEt.setHint("🔍 搜索字符串...");
        searchEt.setTextSize(13);
        searchEt.setTextColor(ThemeManager.colorOnSurface(this));
        searchEt.setHintTextColor(ThemeManager.colorOnSurfaceVariant(this));
        searchEt.setBackgroundColor(ThemeManager.colorSurface(this));
        searchEt.setPadding(dp(10), dp(6), dp(10), dp(6));
        searchEt.setSingleLine(true);
        searchEt.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        controlBar.addView(searchEt, new LinearLayout.LayoutParams(0, dp(40), 1f));

        // Limit label + button
        TextView limitLbl = new TextView(this);
        limitLbl.setText("  上限: " + (arscStringLimit <= 0 ? "全部" : String.valueOf(arscStringLimit)));
        limitLbl.setTextSize(12);
        limitLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        limitLbl.setPadding(dp(6), 0, 0, 0);
        controlBar.addView(limitLbl, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Button limitBtn = new Button(this);
        limitBtn.setText("修改");
        limitBtn.setTextSize(12);
        limitBtn.setTextColor(ThemeManager.colorPrimary(this));
        limitBtn.setBackgroundColor(Color.TRANSPARENT);
        limitBtn.setPadding(dp(4), 0, dp(4), 0);
        limitBtn.setMinWidth(0); limitBtn.setMinimumWidth(0);
        controlBar.addView(limitBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));

        // ── String list container (filled by renderFilteredArscStrings) ─────
        TextView listTitle = new TextView(this);
        listTitle.setTextSize(13);
        listTitle.setTextColor(ThemeManager.colorPrimary(this));
        listTitle.setPadding(dp(16), dp(12), dp(16), dp(4));
        fileListLayout.addView(listTitle);

        LinearLayout stringListContainer = new LinearLayout(this);
        stringListContainer.setOrientation(LinearLayout.VERTICAL);
        fileListLayout.addView(stringListContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Initial render
        renderFilteredArscStrings(stringListContainer, listTitle, table.strings, "");

        // ── Wire up search ──────────────────────────────────────────────────
        searchEt.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                renderFilteredArscStrings(stringListContainer, listTitle, table.strings, s.toString());
            }
        });

        // ── Wire up limit change ────────────────────────────────────────────
        limitBtn.setOnClickListener(v -> showArscLimitDialog(limitLbl));
    }

    /**
     * Render a filtered subset of ARSC string entries into the given container.
     * Filtering is case-insensitive; empty query shows all entries.
     */
    private void renderFilteredArscStrings(LinearLayout container, TextView titleLbl,
            List<AndroidResDecoder.ArscStringEntry> allStrings, String query) {
        container.removeAllViews();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.getDefault());
        List<AndroidResDecoder.ArscStringEntry> filtered = new ArrayList<>();
        for (AndroidResDecoder.ArscStringEntry entry : allStrings) {
            if (q.isEmpty() || entry.value.toLowerCase(Locale.getDefault()).contains(q)) {
                filtered.add(entry);
            }
        }

        if (titleLbl != null) {
            if (q.isEmpty()) {
                titleLbl.setText("可编辑字符串  (" + filtered.size() + " 条)");
            } else {
                titleLbl.setText("搜索结果  (" + filtered.size() + " / " + allStrings.size() + " 条)");
            }
        }

        if (filtered.isEmpty()) {
            addInfoBlockTo(container, q.isEmpty() ? "无可编辑字符串"
                    : "无匹配结果 \"" + query + "\"",
                    q.isEmpty()
                    ? "当前 resources.arsc 没有解析出适合原位修改的字符串。\n你仍然可以解包到工作区后，编辑 res/values/*.xml 或直接打开 Hex 编辑器。"
                    : "请尝试更换关键词，或清空搜索框查看全部条目。");
            return;
        }

        int rowIdx = 0;
        for (AndroidResDecoder.ArscStringEntry entry : filtered) {
            String summary = "字符串池 " + entry.poolIndex + " · 索引 " + entry.stringIndex;
            LinearLayout row = buildEntryRow("📝 " + entry.value, summary, rowIdx++,
                    ThemeManager.colorOnSurface(this));
            row.setOnClickListener(v -> showArscStringEditDialog(entry));
            container.addView(row);
        }
    }

    /** Dialog to change the per-pool string load limit then re-parse. */
    private void showArscLimitDialog(TextView limitLblToUpdate) {
        EditText et = new EditText(this);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setHint("输入数量，0 = 全部加载");
        et.setText(arscStringLimit <= 0 ? "0" : String.valueOf(arscStringLimit));
        et.setTextColor(ThemeManager.colorOnSurface(this));
        et.setBackgroundColor(ThemeManager.colorSurface(this));
        et.setPadding(dp(16), dp(12), dp(16), dp(12));
        et.selectAll();

        TextView hint = new TextView(this);
        hint.setText("当前每个字符串池最多加载 " + (arscStringLimit <= 0 ? "全部" : arscStringLimit + " 条") +
                " 字符串。\n修改后将重新解析 resources.arsc。\n\n" +
                "建议范围: 100 – 2000。设为 0 表示不限制（大文件可能较慢）。");
        hint.setTextSize(12);
        hint.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        hint.setPadding(dp(16), dp(8), dp(16), dp(4));

        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.addView(hint);
        ll.addView(et);

        new AlertDialog.Builder(this)
            .setTitle("修改可编辑字符串数量上限")
            .setView(ll)
            .setPositiveButton("重新加载", (d, w) -> {
                try {
                    int newLimit = Integer.parseInt(et.getText().toString().trim());
                    arscStringLimit = Math.max(0, newLimit);
                    if (limitLblToUpdate != null) {
                        limitLblToUpdate.setText("  上限: " + (arscStringLimit <= 0 ? "全部" : String.valueOf(arscStringLimit)));
                    }
                    loadArsc(); // re-parse with new limit
                } catch (NumberFormatException e) {
                    Toast.makeText(this, "请输入有效数字", Toast.LENGTH_SHORT).show();
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    /** Like addInfoBlock but targets an arbitrary ViewGroup instead of fileListLayout. */
    private void addInfoBlockTo(LinearLayout target, String title, String desc) {
        TextView tv = new TextView(this);
        tv.setText(title + "\n\n" + desc);
        tv.setTextSize(12);
        tv.setTextColor(ThemeManager.colorOnSurface(this));
        tv.setPadding(dp(16), dp(14), dp(16), dp(14));
        tv.setBackgroundColor(ThemeManager.colorSurface(this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(12), dp(12), dp(12), dp(12));
        target.addView(tv, lp);
    }

    // ── Manifest loader ────────────────────────────────────────────────────────
    private void loadManifest() {
        if (workspaceReady) {
            File manifest = new File(workspaceDir, "AndroidManifest.xml");
            fileListLayout.removeAllViews();
            if (manifest.exists()) {
                progress.setVisibility(View.VISIBLE);
                infoLabel.setText("正在解析 AndroidManifest.xml ...");
                executor.execute(() -> {
                    try {
                        byte[] data = readAll(new FileInputStream(manifest));
                        boolean binary = AndroidResDecoder.isBinaryXml(data);
                        String content = binary ? AndroidResDecoder.decodeBinaryXml(data) : new String(data, "UTF-8");
                        runOnUiThread(() -> {
                            progress.setVisibility(View.GONE);
                            showManifestContent(manifest, content, binary);
                        });
                    } catch (Exception e) {
                        runOnUiThread(() -> {
                            progress.setVisibility(View.GONE);
                            showMessage("解析失败: " + e.getMessage());
                        });
                    }
                });
            } else {
                showMessage("工作区中未找到 AndroidManifest.xml");
            }
            return;
        }
        progress.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try (ZipFile zf = new ZipFile(apkFile)) {
                ZipEntry manEntry = zf.getEntry("AndroidManifest.xml");
                if (manEntry == null) {
                    runOnUiThread(() -> {
                        progress.setVisibility(View.GONE);
                        showMessage("未找到 AndroidManifest.xml");
                    });
                    return;
                }
                byte[] data = readAll(zf.getInputStream(manEntry));
                String info = AndroidResDecoder.decodeBinaryXml(data);
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    showManifestContent(null, info, true);
                });
            } catch (Exception e) {
                runOnUiThread(() -> { progress.setVisibility(View.GONE); showMessage("解析失败: " + e.getMessage()); });
            }
        });
    }

    // ── Signing info ───────────────────────────────────────────────────────────
    private void showBuildTools() {
        fileListLayout.removeAllViews();
        boolean termuxInstalled = isPackageInstalled("com.termux", "com.termux.nightly");
        boolean runCommandPermission = hasTermuxRunCommandPermission();
        String apktoolBin = findBinary("apktool");
        String apksignerBin = findBinary("apksigner");
        String jarsignerBin = findBinary("jarsigner");
        String zipalignBin = findBinary("zipalign");

        addActionCard("工作区编辑",
                workspaceReady
                        ? "当前 APK 已解包到工作区。你可以直接编辑条目，然后重新打包导出。"
                        : "先将 APK 解包到工作区，才能进行真正的文件级编辑与重打包。",
                workspaceReady ? "🔄 重新解包" : "📂 解包到工作区",
                v -> ensureWorkspace(true),
                "📦 重新打包", v -> rebuildApk());

        addInfoBlock("外部工具状态",
                "Termux: " + (termuxInstalled ? "已安装" : "未检测到") + "\n" +
                        "RUN_COMMAND 权限: " + (runCommandPermission ? "已授权" : "未授权") + "\n" +
                        "apktool: " + formatToolState(apktoolBin, termuxInstalled) + "\n" +
                        "apksigner: " + formatToolState(apksignerBin, termuxInstalled) + "\n" +
                        "jarsigner: " + formatToolState(jarsignerBin, termuxInstalled) + "\n" +
                        "zipalign: " + formatToolState(zipalignBin, termuxInstalled));

        if (!runCommandPermission) {
            addDualActionCard("权限未授权",
                    "先尝试直接请求 RUN_COMMAND 权限；如果设备不弹权限框，再进入应用详情页手动检查。",
                    "请求权限", v -> requestTermuxRunCommandPermission(),
                    "打开应用权限页", v -> openAppPermissionPage());
        }

        addInfoBlock("说明",
                "当前实现会优先使用外部工具：\n" +
                        "1. 若检测到 apktool，则执行真正的反编译/回编译\n" +
                        "2. 若检测到 apksigner 或 jarsigner，则自动签名导出\n" +
                        "3. 若缺少这些工具，则回退到应用内工作区 ZIP 编辑模式\n" +
                        "4. 若编辑了反编译后的 Manifest 文本，则重新打包必须使用 apktool\n\n" +
                        "建议在 Termux 中安装：apktool, apksigner, zipalign");
    }

    private void showApkInfo() {
        String msg = "文件名: " + apkFile.getName() +
                "\n路径: " + apkFile.getAbsolutePath() +
                "\n文件大小: " + formatSize(apkFile.length()) +
                "\n条目数: " + entries.size() +
                "\n工作区: " + workspaceDir.getAbsolutePath() +
                "\n最后修改: " + FileUtils.formatDate(apkFile.lastModified());
        new AlertDialog.Builder(this)
            .setTitle("APK 信息")
            .setMessage(msg)
            .setPositiveButton("确定", null).show();
    }

    private void showMessage(String msg) {
        fileListLayout.removeAllViews();
        infoLabel.setText(msg);
    }

    private byte[] loadArscBytes() throws Exception {
        File arscFile = resolveArscWorkspaceFile();
        if (arscFile != null && arscFile.exists()) {
            return readAll(new FileInputStream(arscFile));
        }
        try (ZipFile zf = new ZipFile(apkFile)) {
            ZipEntry arscEntry = zf.getEntry("resources.arsc");
            if (arscEntry == null) throw new FileNotFoundException("未找到 resources.arsc");
            return readAll(zf.getInputStream(arscEntry));
        }
    }

    private void showManifestContent(File manifestFile, String content, boolean binarySource) {
        fileListLayout.removeAllViews();
        addActionCard("Manifest 反编译",
                binarySource
                        ? "当前展示的是二进制 AndroidManifest.xml 的反编译结果。"
                        : "当前展示的是工作区中的 AndroidManifest.xml，可直接继续编辑。",
                "📝 编辑并保存", v -> showManifestEditor(manifestFile, content, binarySource),
                manifestFile != null ? "🔧 Hex 编辑" : "📄 复制预览",
                manifestFile != null
                        ? v -> startActivity(new Intent(this, HexEditorActivity.class)
                        .putExtra("path", manifestFile.getAbsolutePath()))
                        : v -> copyText("manifest_xml", content, "反编译 XML 已复制"));

        TextView tv = new TextView(this);
        tv.setText(content);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setTextSize(12);
        tv.setTextColor(ThemeManager.colorOnSurface(this));
        tv.setPadding(dp(12), dp(12), dp(12), dp(12));
        tv.setTextIsSelectable(true);
        tv.setBackgroundColor(ThemeManager.colorSurface(this));

        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lp.setMargins(dp(12), dp(12), dp(12), dp(12));
        fileListLayout.addView(sv, lp);
    }

    private void showManifestEditor(File manifestFile, String content, boolean binarySource) {
        fileListLayout.removeAllViews();

        TextView tip = new TextView(this);
        tip.setText(binarySource
                ? "正在编辑反编译后的 Manifest。保存后会写入工作区中的文本 AndroidManifest.xml，重新打包建议使用 apktool。"
                : "正在编辑工作区中的 Manifest 文本。保存后会直接覆盖工作区文件。");
        tip.setTextSize(12);
        tip.setTextColor(ThemeManager.colorOnSurface(this));
        tip.setPadding(dp(16), dp(12), dp(16), dp(12));
        tip.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tipLp.setMargins(dp(12), dp(12), dp(12), 0);
        fileListLayout.addView(tip, tipLp);

        EditText editor = new EditText(this);
        editor.setText(content);
        editor.setTypeface(android.graphics.Typeface.MONOSPACE);
        editor.setTextSize(12);
        editor.setTextColor(ThemeManager.colorOnSurface(this));
        editor.setBackgroundColor(ThemeManager.colorSurface(this));
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setPadding(dp(12), dp(12), dp(12), dp(12));

        ScrollView sv = new ScrollView(this);
        sv.addView(editor);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        svLp.setMargins(dp(12), dp(12), dp(12), dp(12));
        fileListLayout.addView(sv, svLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(dp(12), 0, dp(12), dp(12));

        Button save = new Button(this);
        save.setText("保存");
        save.setOnClickListener(v -> saveManifestEditorContent(manifestFile, editor.getText().toString(), binarySource));
        actions.addView(save, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button preview = new Button(this);
        preview.setText("返回预览");
        preview.setOnClickListener(v -> showManifestContent(manifestFile, editor.getText().toString(), binarySource));
        actions.addView(preview, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        fileListLayout.addView(actions);
    }

    private void saveManifestEditorContent(File manifestFile, String content, boolean binarySource) {
        progress.setVisibility(View.VISIBLE);
        infoLabel.setText("正在保存 Manifest...");
        executor.execute(() -> {
            try {
                File outFile = manifestFile;
                if (outFile == null) {
                    if (!workspaceDir.exists()) workspaceDir.mkdirs();
                    outFile = new File(workspaceDir, "AndroidManifest.xml");
                }
                FileUtils.writeText(outFile, content);
                final File savedFile = outFile;
                workspaceReady = true;
                if (binarySource) {
                    workspaceRequiresApktoolBuild = true;
                    workspaceFromApktool = true;
                }
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    infoLabel.setText("Manifest 已保存: " + savedFile.getAbsolutePath());
                    Toast.makeText(this,
                            binarySource
                                    ? "Manifest 反编译文本已保存到工作区，重新打包建议使用 apktool"
                                    : "Manifest 已保存",
                            Toast.LENGTH_LONG).show();
                    showManifestContent(savedFile, content, false);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    Toast.makeText(this, "保存失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void showArscDecompilerEditor() {
        if (loadedArscData == null || loadedArscTable == null) {
            Toast.makeText(this, "ARSC 数据尚未加载完成", Toast.LENGTH_SHORT).show();
            return;
        }
        String preview = buildArscPreviewText(loadedArscTable, loadedArscData.length);
        fileListLayout.removeAllViews();

        TextView tip = new TextView(this);
        tip.setText("可直接编辑下面的反编译文本。仅修改 `[pool=*, index=*]` 后面的值，保存时会回写到二进制 resources.arsc。新值不能超过原条目可容纳长度。");
        tip.setTextSize(12);
        tip.setTextColor(ThemeManager.colorOnSurface(this));
        tip.setPadding(dp(16), dp(12), dp(16), dp(12));
        tip.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tipLp.setMargins(dp(12), dp(12), dp(12), 0);
        fileListLayout.addView(tip, tipLp);

        EditText editor = new EditText(this);
        editor.setText(preview);
        editor.setTypeface(android.graphics.Typeface.MONOSPACE);
        editor.setTextSize(12);
        editor.setTextColor(ThemeManager.colorOnSurface(this));
        editor.setBackgroundColor(ThemeManager.colorSurface(this));
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setPadding(dp(12), dp(12), dp(12), dp(12));

        ScrollView sv = new ScrollView(this);
        sv.addView(editor);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        svLp.setMargins(dp(12), dp(12), dp(12), dp(12));
        fileListLayout.addView(sv, svLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(dp(12), 0, dp(12), dp(12));

        Button save = new Button(this);
        save.setText("保存反编译结果");
        save.setOnClickListener(v -> saveArscDecompilerText(editor.getText().toString()));
        actions.addView(save, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button back = new Button(this);
        back.setText("返回摘要");
        back.setOnClickListener(v -> showArscSummary("resources.arsc\n大小: " + formatSize(loadedArscData.length) +
                "\n类型: 0x" + String.format(Locale.getDefault(), "%04X", readLE16(loadedArscData, 0)) +
                " (RES_TABLE_TYPE)\n包数量: " + loadedArscTable.packageCount +
                "\n字符串池: " + loadedArscTable.pools.size() +
                "\n可编辑字符串(当前上限 " + (arscStringLimit <= 0 ? "全部" : arscStringLimit) + "): " +
                loadedArscTable.strings.size(), loadedArscTable));
        actions.addView(back, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        fileListLayout.addView(actions);
    }

    private void exportArscPreviewToEditor(File arscFile) {
        progress.setVisibility(View.VISIBLE);
        infoLabel.setText("正在导出 ARSC 文本预览...");
        executor.execute(() -> {
            try {
                byte[] data = readAll(new FileInputStream(arscFile));
                AndroidResDecoder.ArscTable table = AndroidResDecoder.parseArsc(data);
                String preview = buildArscPreviewText(table, data.length);
                File previewDir = new File(workspaceDir, ".decoded");
                if (!previewDir.exists()) previewDir.mkdirs();
                File previewFile = new File(previewDir, "resources.arsc.txt");
                FileUtils.writeText(previewFile, preview);
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    startActivity(new Intent(this, CodeEditorActivity.class)
                            .putExtra("path", previewFile.getAbsolutePath()));
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    Toast.makeText(this, "导出失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private String buildArscPreviewText(AndroidResDecoder.ArscTable table, int byteSize) {
        StringBuilder sb = new StringBuilder();
        sb.append("resources.arsc 反编译预览\n");
        sb.append("大小: ").append(formatSize(byteSize)).append('\n');
        sb.append("包数量: ").append(table.packageCount).append('\n');
        sb.append("字符串池: ").append(table.pools.size()).append('\n');
        sb.append("字符串条目(预览上限): ").append(table.strings.size()).append("\n\n");
        for (AndroidResDecoder.ArscStringEntry entry : table.strings) {
            sb.append("[pool=").append(entry.poolIndex)
                    .append(", index=").append(entry.stringIndex)
                    .append("] ")
                    .append(entry.value)
                    .append('\n');
        }
        return sb.toString();
    }

    private void saveArscDecompilerText(String text) {
        progress.setVisibility(View.VISIBLE);
        infoLabel.setText("正在回写 ARSC 反编译文本...");
        executor.execute(() -> {
            try {
                byte[] updated = Arrays.copyOf(loadedArscData, loadedArscData.length);
                Map<String, AndroidResDecoder.ArscStringEntry> entryMap = new LinkedHashMap<>();
                for (AndroidResDecoder.ArscStringEntry entry : loadedArscTable.strings) {
                    entryMap.put(entry.poolIndex + ":" + entry.stringIndex, entry);
                }
                BufferedReader reader = new BufferedReader(new StringReader(text));
                String line;
                int changed = 0;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (!trimmed.startsWith("[pool=")) continue;
                    int end = trimmed.indexOf(']');
                    if (end <= 0) continue;
                    String meta = trimmed.substring(1, end);
                    String value = trimmed.substring(end + 1).trim();
                    String[] parts = meta.split(",");
                    int pool = -1;
                    int index = -1;
                    for (String part : parts) {
                        String item = part.trim();
                        if (item.startsWith("pool=")) pool = Integer.parseInt(item.substring(5));
                        if (item.startsWith("index=")) index = Integer.parseInt(item.substring(6));
                    }
                    AndroidResDecoder.ArscStringEntry entry = entryMap.get(pool + ":" + index);
                    if (entry == null) continue;
                    if (!entry.value.equals(value)) {
                        AndroidResDecoder.replaceArscString(updated, entry, value);
                        changed++;
                    }
                }
                if (changed == 0) {
                    runOnUiThread(() -> {
                        progress.setVisibility(View.GONE);
                        Toast.makeText(this, "没有检测到变更", Toast.LENGTH_SHORT).show();
                    });
                    return;
                }
                persistArscBytes(updated, "ARSC 反编译文本已保存到工作区");
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    Toast.makeText(this, "保存失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private File resolveArscWorkspaceFile() {
        if (!workspaceReady) return null;
        File raw = new File(workspaceDir, "resources.arsc");
        return raw.exists() ? raw : null;
    }

    private byte[] readAll(InputStream is) throws IOException {
        try (InputStream input = is; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int len;
            while ((len = input.read(buffer)) != -1) {
                bos.write(buffer, 0, len);
            }
            return bos.toByteArray();
        }
    }

    private void showArscStringEditDialog(AndroidResDecoder.ArscStringEntry entry) {
        if (loadedArscData == null || loadedArscTable == null) {
            Toast.makeText(this, "ARSC 数据尚未加载完成", Toast.LENGTH_SHORT).show();
            return;
        }
        EditText et = new EditText(this);
        et.setText(entry.value);
        et.setTextColor(ThemeManager.colorOnSurface(this));
        et.setBackgroundColor(ThemeManager.colorSurface(this));
        et.setPadding(dp(12), dp(12), dp(12), dp(12));
        et.setMinLines(3);
        et.setGravity(Gravity.TOP | Gravity.START);

        new AlertDialog.Builder(this)
                .setTitle("编辑字符串 #" + entry.stringIndex)
                .setMessage("字符串池 " + entry.poolIndex + "。当前实现为原位保存，新文本不能超过原条目可容纳长度。")
                .setView(et)
                .setPositiveButton("保存", (d, w) -> saveArscString(entry, et.getText().toString()))
                .setNeutralButton("复制", (d, w) -> copyText("arsc_string", entry.value, "字符串已复制"))
                .setNegativeButton("取消", null)
                .show();
    }

    private void saveArscString(AndroidResDecoder.ArscStringEntry entry, String newValue) {
        progress.setVisibility(View.VISIBLE);
        infoLabel.setText("正在保存 ARSC 字符串...");
        executor.execute(() -> {
            try {
                byte[] updated = Arrays.copyOf(loadedArscData, loadedArscData.length);
                AndroidResDecoder.replaceArscString(updated, entry, newValue);
                persistArscBytes(updated, "字符串修改已保存到工作区 resources.arsc");
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    Toast.makeText(this, "保存失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void persistArscBytes(byte[] updated, String toastText) throws Exception {
        File outFile = resolveArscWorkspaceFile();
        if (outFile == null) {
            if (!workspaceDir.exists()) workspaceDir.mkdirs();
            outFile = new File(workspaceDir, "resources.arsc");
        }
        try (FileOutputStream fos = new FileOutputStream(outFile)) {
            fos.write(updated);
        }
        final File savedFile = outFile;
        loadedArscData = updated;
        loadedArscTable = AndroidResDecoder.parseArsc(updated, arscStringLimit);
        workspaceReady = true;
        workspaceFromApktool = false;
        runOnUiThread(() -> {
            progress.setVisibility(View.GONE);
            infoLabel.setText("ARSC 已保存: " + savedFile.getAbsolutePath());
            Toast.makeText(this, toastText, Toast.LENGTH_SHORT).show();
            showArscSummary("resources.arsc\n大小: " + formatSize(updated.length) +
                    "\n类型: 0x" + String.format(Locale.getDefault(), "%04X", readLE16(updated, 0)) +
                    " (RES_TABLE_TYPE)\n包数量: " + loadedArscTable.packageCount +
                    "\n字符串池: " + loadedArscTable.pools.size() +
                    "\n可编辑字符串(当前上限 " + (arscStringLimit <= 0 ? "全部" : arscStringLimit) + "): " +
                    loadedArscTable.strings.size(), loadedArscTable);
        });
    }

    private void copyText(String label, String text, String toast) {
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text));
            Toast.makeText(this, toast, Toast.LENGTH_SHORT).show();
        }
    }

    private boolean isManifestFile(File file) {
        return file != null && "AndroidManifest.xml".equalsIgnoreCase(file.getName());
    }

    private boolean isArscFile(File file) {
        return file != null && "resources.arsc".equalsIgnoreCase(file.getName());
    }

    private void ensureWorkspace(boolean forceRefresh) {
        progress.setVisibility(View.VISIBLE);
        infoLabel.setText(forceRefresh ? "正在重新解包 APK 工作区..." : "正在准备 APK 工作区...");
        executor.execute(() -> {
            try {
                if (forceRefresh) {
                    workspaceRequiresApktoolBuild = false;
                }
                if (forceRefresh && workspaceDir.exists()) {
                    FileUtils.deleteRecursive(workspaceDir);
                }
                if (!workspaceDir.exists()) {
                    File parent = workspaceDir.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    String apktoolBin = findBinary("apktool");
                    if (!apktoolBin.isEmpty()) {
                        runCommand(new File(apkFile.getParent()), apktoolBin, "d", "-f", "-o",
                                workspaceDir.getAbsolutePath(), apkFile.getAbsolutePath());
                        workspaceFromApktool = true;
                    } else if (canUseTermuxBridge()) {
                        runTermuxCommand(workspaceDir.getParentFile(),
                                "rm -rf " + shellQuote(workspaceDir.getAbsolutePath()) + "; " +
                                        "mkdir -p " + shellQuote(workspaceDir.getAbsolutePath()) + "; " +
                                        termuxApktoolCommand("d -f -o " + shellQuote(workspaceDir.getAbsolutePath()) + " " +
                                        shellQuote(apkFile.getAbsolutePath())));
                        workspaceFromApktool = true;
                    } else {
                        FileUtils.extractZip(apkFile, workspaceDir);
                        workspaceFromApktool = false;
                    }
                }
                if (!workspaceHasContent(workspaceDir)) {
                    if (workspaceDir.exists()) FileUtils.deleteRecursive(workspaceDir);
                    throw new IOException("解包后工作区为空，Termux 可能未真正输出文件\n命令: " +
                            lastTermuxCommand + "\nSTDERR:\n" + trimForError(lastTermuxStderr) +
                            "\nSTDOUT:\n" + trimForError(lastTermuxStdout));
                }
                workspaceReady = true;
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    currentTab = 0;
                    updateTabSelection();
                    infoLabel.setText("工作区已就绪: " + workspaceDir.getAbsolutePath());
                    renderWorkspaceDir(workspaceDir, "");
                    Toast.makeText(this,
                            workspaceFromApktool ? "APK 已反编译，可直接编辑资源与清单" : "APK 已解包，可直接编辑文件",
                            Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    showDetailedError("解包失败", e);
                });
            }
        });
    }

    private void rebuildApk() {
        if (!workspaceReady) {
            Toast.makeText(this, "请先解包到工作区", Toast.LENGTH_SHORT).show();
            return;
        }
        progress.setVisibility(View.VISIBLE);
        infoLabel.setText("正在重新打包 APK...");
        lastBuildNote = "";
        executor.execute(() -> {
            try {
                File outDir = new File(apkFile.getParentFile(), "apktool_output");
                if (!outDir.exists()) outDir.mkdirs();
                String baseName = apkFile.getName().toLowerCase().endsWith(".apk")
                        ? apkFile.getName().substring(0, apkFile.getName().length() - 4)
                        : apkFile.getName();
                File outFile = new File(outDir, baseName + "_edited_unsigned.apk");
                if (workspaceRequiresApktoolBuild &&
                        findBinary("apktool").isEmpty() &&
                        !canUseTermuxBridge()) {
                    throw new IOException("当前工作区包含反编译后的 Manifest 文本修改，重新打包必须使用 apktool。");
                }
                if (workspaceFromApktool && !findBinary("apktool").isEmpty()) {
                    runCommand(workspaceDir.getParentFile(), findBinary("apktool"), "b",
                            workspaceDir.getAbsolutePath(), "-o", outFile.getAbsolutePath());
                } else if (workspaceFromApktool && canUseTermuxBridge()) {
                    runTermuxCommand(workspaceDir.getParentFile(),
                            termuxApktoolCommand("b " + shellQuote(workspaceDir.getAbsolutePath()) +
                                    " -o " + shellQuote(outFile.getAbsolutePath())));
                } else {
                    rebuildFromWorkspace(workspaceDir, outFile);
                }
                File finalFile = autoSignApkIfPossible(outFile);
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    infoLabel.setText("已导出: " + finalFile.getAbsolutePath());
                    new AlertDialog.Builder(this)
                            .setTitle("打包完成")
                            .setMessage("APK 已导出到：\n" + finalFile.getAbsolutePath() +
                                    (lastBuildNote.isEmpty() ? "" : "\n\n" + lastBuildNote))
                            .setPositiveButton("确定", null)
                            .show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    showDetailedError("打包失败", e);
                });
            }
        });
    }

    private void rebuildFromWorkspace(File sourceDir, File outFile) throws IOException {
        if (outFile.exists()) outFile.delete();
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(outFile))) {
            writeDirToZip(sourceDir, sourceDir, zos);
        }
    }

    private void writeDirToZip(File root, File current, ZipOutputStream zos) throws IOException {
        File[] children = current.listFiles();
        if (children == null) return;
        Arrays.sort(children, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        byte[] buffer = new byte[65536];
        for (File child : children) {
            String entryName = root.toURI().relativize(child.toURI()).getPath();
            if (shouldSkipSigningEntry(entryName)) continue;
            if (child.isDirectory()) {
                if (!entryName.isEmpty()) {
                    ZipEntry dirEntry = new ZipEntry(entryName.endsWith("/") ? entryName : entryName + "/");
                    zos.putNextEntry(dirEntry);
                    zos.closeEntry();
                }
                writeDirToZip(root, child, zos);
            } else {
                ZipEntry entry = new ZipEntry(entryName);
                zos.putNextEntry(entry);
                try (FileInputStream fis = new FileInputStream(child)) {
                    int len;
                    while ((len = fis.read(buffer)) > 0) {
                        zos.write(buffer, 0, len);
                    }
                }
                zos.closeEntry();
            }
        }
    }

    private boolean shouldSkipSigningEntry(String entryName) {
        String upper = entryName.toUpperCase(Locale.ROOT);
        return upper.startsWith("META-INF/") &&
                (upper.endsWith(".RSA") || upper.endsWith(".DSA") || upper.endsWith(".SF") || upper.endsWith(".MF"));
    }

    private File autoSignApkIfPossible(File unsignedApk) throws Exception {
        String apksignerBin = findBinary("apksigner");
        String jarsignerBin = findBinary("jarsigner");
        String zipalignBin = findBinary("zipalign");
        boolean termuxBridge = canUseTermuxBridge();
        if (apksignerBin.isEmpty() && jarsignerBin.isEmpty() && !termuxBridge) {
            lastBuildNote = "未检测到签名工具，已保留未签名 APK。";
            return unsignedApk;
        }
        File keystore;
        try {
            keystore = ensureDebugKeystore();
        } catch (Exception e) {
            lastBuildNote = "自动签名失败：未找到 keytool，已保留未签名 APK。\n" +
                    "可在 Termux 安装 JDK/keytool 后重试。";
            return unsignedApk;
        }
        File signedFile = new File(unsignedApk.getParentFile(),
                unsignedApk.getName().replace("_unsigned.apk", "_signed.apk"));
        File alignedFile = unsignedApk;

        if (!zipalignBin.isEmpty()) {
            alignedFile = new File(unsignedApk.getParentFile(),
                    unsignedApk.getName().replace(".apk", "_aligned.apk"));
            runCommand(unsignedApk.getParentFile(), zipalignBin, "-f", "4",
                    unsignedApk.getAbsolutePath(), alignedFile.getAbsolutePath());
        } else if (termuxBridge) {
            alignedFile = new File(unsignedApk.getParentFile(),
                    unsignedApk.getName().replace(".apk", "_aligned.apk"));
            runTermuxCommand(unsignedApk.getParentFile(),
                    "zipalign -f 4 " + shellQuote(unsignedApk.getAbsolutePath()) + " " +
                            shellQuote(alignedFile.getAbsolutePath()));
        }

        if (!apksignerBin.isEmpty()) {
            runCommand(alignedFile.getParentFile(), apksignerBin, "sign",
                    "--ks", keystore.getAbsolutePath(),
                    "--ks-key-alias", DEBUG_KEY_ALIAS,
                    "--ks-pass", "pass:" + DEBUG_KEYSTORE_PASSWORD,
                    "--key-pass", "pass:" + DEBUG_KEYSTORE_PASSWORD,
                    "--out", signedFile.getAbsolutePath(),
                    alignedFile.getAbsolutePath());
            return signedFile;
        } else if (termuxBridge) {
            runTermuxCommand(alignedFile.getParentFile(),
                    "apksigner sign --ks " + shellQuote(keystore.getAbsolutePath()) +
                            " --ks-key-alias " + DEBUG_KEY_ALIAS +
                            " --ks-pass pass:" + DEBUG_KEYSTORE_PASSWORD +
                            " --key-pass pass:" + DEBUG_KEYSTORE_PASSWORD +
                            " --out " + shellQuote(signedFile.getAbsolutePath()) +
                            " " + shellQuote(alignedFile.getAbsolutePath()));
            lastBuildNote = "已使用 apksigner 自动签名。";
            return signedFile;
        }

        if (!jarsignerBin.isEmpty()) {
            File workingCopy = signedFile;
            FileUtils.copyFile(alignedFile, workingCopy);
            runCommand(workingCopy.getParentFile(), jarsignerBin,
                    "-keystore", keystore.getAbsolutePath(),
                    "-storepass", DEBUG_KEYSTORE_PASSWORD,
                    "-keypass", DEBUG_KEYSTORE_PASSWORD,
                    workingCopy.getAbsolutePath(), DEBUG_KEY_ALIAS);
            lastBuildNote = "已使用 jarsigner 自动签名。";
            return workingCopy;
        } else if (termuxBridge) {
            File workingCopy = signedFile;
            FileUtils.copyFile(alignedFile, workingCopy);
            runTermuxCommand(workingCopy.getParentFile(),
                    "jarsigner -keystore " + shellQuote(keystore.getAbsolutePath()) +
                            " -storepass " + DEBUG_KEYSTORE_PASSWORD +
                            " -keypass " + DEBUG_KEYSTORE_PASSWORD +
                            " " + shellQuote(workingCopy.getAbsolutePath()) + " " + DEBUG_KEY_ALIAS);
            lastBuildNote = "已通过 Termux jarsigner 自动签名。";
            return workingCopy;
        }
        lastBuildNote = "签名步骤被跳过，已保留未签名 APK。";
        return unsignedApk;
    }

    private File ensureDebugKeystore() throws Exception {
        File keystore = new File(getFilesDir(), "apktool-debug.keystore");
        if (keystore.exists()) return keystore;
        String keytoolBin = findBinary("keytool");
        if (!keytoolBin.isEmpty()) {
            runCommand(getFilesDir(), keytoolBin,
                    "-genkeypair",
                    "-v",
                    "-keystore", keystore.getAbsolutePath(),
                    "-storepass", DEBUG_KEYSTORE_PASSWORD,
                    "-alias", DEBUG_KEY_ALIAS,
                    "-keypass", DEBUG_KEYSTORE_PASSWORD,
                    "-keyalg", "RSA",
                    "-keysize", "2048",
                    "-validity", "10000",
                    "-dname", "CN=Android Debug,O=Android,C=US");
            return keystore;
        }
        if (canUseTermuxBridge()) {
            runTermuxCommand(getFilesDir(),
                    "keytool -genkeypair -v -keystore " + shellQuote(keystore.getAbsolutePath()) +
                            " -storepass " + DEBUG_KEYSTORE_PASSWORD +
                            " -alias " + DEBUG_KEY_ALIAS +
                            " -keypass " + DEBUG_KEYSTORE_PASSWORD +
                            " -keyalg RSA -keysize 2048 -validity 10000 -dname " +
                            shellQuote("CN=Android Debug,O=Android,C=US"));
            return keystore;
        }
        throw new IOException("未找到 keytool，无法自动生成签名证书");
    }

    private String runCommand(File workDir, String... command) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(command);
        if (workDir != null) pb.directory(workDir);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        StringBuilder out = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = br.readLine()) != null) {
                out.append(line).append('\n');
            }
        }
        int exit = p.waitFor();
        if (exit != 0) {
            throw new IOException("命令失败(" + exit + "): " + joinCommand(command) + "\n" + out);
        }
        return out.toString();
    }

    private String findBinary(String... names) {
        String[] searchDirs = {
                TERMUX_BIN,
                TERMUX_BIN_ALT,
                TERMUX_NIGHTLY_BIN,
                TERMUX_NIGHTLY_BIN_ALT,
                "/usr/bin", "/usr/local/bin", "/bin", "/sbin",
                "/usr/sbin", "/system/bin", "/system/xbin",
                "/data/local/tmp"
        };
        for (String name : names) {
            for (String dir : searchDirs) {
                File f = new File(dir, name);
                if (f.exists() && f.canExecute()) return f.getAbsolutePath();
            }
        }
        for (String name : names) {
            String probed = probeShellBinary(name);
            if (!probed.isEmpty()) return probed;
        }
        return "";
    }

    private String probeShellBinary(String name) {
        String extraPath = TERMUX_BIN + ":" + TERMUX_BIN_ALT + ":" + TERMUX_NIGHTLY_BIN + ":" + TERMUX_NIGHTLY_BIN_ALT;
        try {
            Process p = new ProcessBuilder("/system/bin/sh", "-c",
                    "export PATH=\"$PATH:" + extraPath + "\"; command -v " + name)
                    .redirectErrorStream(true)
                    .start();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line = br.readLine();
                p.waitFor(2, TimeUnit.SECONDS);
                if (line != null) {
                    line = line.trim();
                    if (!line.isEmpty() && !line.contains("not found")) return line;
                }
            }
        } catch (Exception ignored) {}
        return "";
    }

    private boolean isPackageInstalled(String... packageNames) {
        PackageManager pm = getPackageManager();
        for (String pkg : packageNames) {
            try {
                pm.getPackageInfo(pkg, 0);
                return true;
            } catch (Exception ignored) {}
        }
        return false;
    }

    private String joinCommand(String[] command) {
        StringBuilder sb = new StringBuilder();
        for (String part : command) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(part);
        }
        return sb.toString();
    }

    private String formatToolState(String path, boolean termuxInstalled) {
        if (!path.isEmpty()) return "已检测到: " + path;
        return termuxInstalled ? "Termux 已安装，但当前未找到可执行文件" : "未检测到";
    }

    private boolean hasTermuxRunCommandPermission() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                checkSelfPermission("com.termux.permission.RUN_COMMAND") == PackageManager.PERMISSION_GRANTED;
    }

    private boolean canUseTermuxBridge() {
        return hasTermuxRunCommandPermission() && resolveTermuxPackage() != null;
    }

    private String resolveTermuxPackage() {
        if (isPackageInstalled("com.termux")) return "com.termux";
        if (isPackageInstalled("com.termux.nightly")) return "com.termux.nightly";
        return null;
    }

    private String getTermuxBinDir() {
        String pkg = resolveTermuxPackage();
        if ("com.termux.nightly".equals(pkg)) {
            return new File(TERMUX_NIGHTLY_BIN).exists() ? TERMUX_NIGHTLY_BIN : TERMUX_NIGHTLY_BIN_ALT;
        }
        return new File(TERMUX_BIN).exists() ? TERMUX_BIN : TERMUX_BIN_ALT;
    }

    private void runTermuxCommand(File workDir, String shellCommand) throws Exception {
        String termuxPackage = resolveTermuxPackage();
        if (termuxPackage == null) throw new IOException("未检测到 Termux");
        if (!hasTermuxRunCommandPermission()) {
            throw new IOException("未授予 com.termux.permission.RUN_COMMAND");
        }
        lastTermuxCommand = shellCommand;
        lastTermuxStdout = "";
        lastTermuxStderr = "";
        File resultDir = new File(apkFile.getParentFile(), ".apktool_termux_results/" + System.currentTimeMillis());
        if (!resultDir.exists()) resultDir.mkdirs();
        File stdoutFile = new File(resultDir, "stdout.txt");
        File stderrFile = new File(resultDir, "stderr.txt");
        File exitFile = new File(resultDir, "exit_code.txt");
        String wrappedCommand =
                "mkdir -p " + shellQuote(resultDir.getAbsolutePath()) + "; " +
                "{ " + shellCommand + "; } >" + shellQuote(stdoutFile.getAbsolutePath()) +
                " 2>" + shellQuote(stderrFile.getAbsolutePath()) + "; " +
                "printf %s $? >" + shellQuote(exitFile.getAbsolutePath());
        CountDownLatch latch = new CountDownLatch(1);
        Bundle[] resultHolder = new Bundle[1];
        int executionId = TermuxCommandBridge.nextExecutionId();
        PendingIntent pendingIntent = TermuxCommandBridge.register(this, executionId, result -> {
            resultHolder[0] = result;
            latch.countDown();
        });

        Intent intent = new Intent(TermuxCommandBridge.ACTION_RUN_COMMAND);
        intent.setComponent(new ComponentName(termuxPackage, termuxPackage + TermuxCommandBridge.RUN_COMMAND_SERVICE));
        intent.putExtra(TermuxCommandBridge.EXTRA_COMMAND_PATH, "$PREFIX/bin/bash");
        String diagnosticPrefix =
                "echo 'PWD='$(pwd); " +
                "echo 'APKTOOL='$(command -v apktool || echo missing); " +
                "echo 'JAVA='$(command -v java || echo missing); ";
        intent.putExtra(TermuxCommandBridge.EXTRA_ARGUMENTS, new String[]{
                "-lc",
                "source ~/.profile >/dev/null 2>&1; " +
                        "source ~/.bashrc >/dev/null 2>&1; " +
                        "export PATH=\"$PATH:" + getTermuxBinDir() + "\"; " +
                        diagnosticPrefix + wrappedCommand
        });
        intent.putExtra(TermuxCommandBridge.EXTRA_WORKDIR, "~/");
        intent.putExtra(TermuxCommandBridge.EXTRA_BACKGROUND, true);
        intent.putExtra(TermuxCommandBridge.EXTRA_COMMAND_LABEL, "APK Tool");
        intent.putExtra(TermuxCommandBridge.EXTRA_PENDING_INTENT, pendingIntent);
        startService(intent);

        if (!latch.await(120, TimeUnit.SECONDS)) {
            if (exitFile.exists()) {
                consumeTermuxResultFiles(stdoutFile, stderrFile, exitFile);
                return;
            }
            throw new IOException("等待 Termux 命令结果超时");
        }
        Bundle result = resultHolder[0];
        if (result == null) throw new IOException("Termux 未返回结果");
        int pluginErr = getBundleInt(result,
                TermuxCommandBridge.EXTRA_ERR,
                TermuxCommandBridge.EXTRA_ERR_ALT);
        int exitCode = getBundleInt(result,
                TermuxCommandBridge.EXTRA_EXIT_CODE,
                TermuxCommandBridge.EXTRA_EXIT_CODE_ALT);
        String stdout = getBundleString(result,
                TermuxCommandBridge.EXTRA_STDOUT,
                TermuxCommandBridge.EXTRA_STDOUT_ALT);
        String stderr = getBundleString(result,
                TermuxCommandBridge.EXTRA_STDERR,
                TermuxCommandBridge.EXTRA_STDERR_ALT);
        String errmsg = getBundleString(result,
                TermuxCommandBridge.EXTRA_ERRMSG,
                TermuxCommandBridge.EXTRA_ERRMSG_ALT);
        lastTermuxStdout = stdout;
        lastTermuxStderr = stderr + (errmsg.isEmpty() ? "" : ("\n" + errmsg));
        boolean hasAnyResultField =
                result.containsKey(TermuxCommandBridge.EXTRA_ERR) ||
                result.containsKey(TermuxCommandBridge.EXTRA_ERR_ALT) ||
                result.containsKey(TermuxCommandBridge.EXTRA_EXIT_CODE) ||
                result.containsKey(TermuxCommandBridge.EXTRA_EXIT_CODE_ALT) ||
                result.containsKey(TermuxCommandBridge.EXTRA_STDOUT) ||
                result.containsKey(TermuxCommandBridge.EXTRA_STDOUT_ALT) ||
                result.containsKey(TermuxCommandBridge.EXTRA_STDERR) ||
                result.containsKey(TermuxCommandBridge.EXTRA_STDERR_ALT) ||
                result.containsKey(TermuxCommandBridge.EXTRA_ERRMSG) ||
                result.containsKey(TermuxCommandBridge.EXTRA_ERRMSG_ALT);
        if (!hasAnyResultField) {
            if (exitFile.exists()) {
                consumeTermuxResultFiles(stdoutFile, stderrFile, exitFile);
                return;
            }
            throw new IOException("Termux 返回了空结果，命令可能未真正执行或结果未被正确回传");
        }
        if (pluginErr >= 1) {
            throw new IOException("Termux 调用失败(" + pluginErr + ")\n" + errmsg + "\n" + stderr + "\n" + stdout);
        }
        if (exitCode == Integer.MIN_VALUE) {
            exitCode = 0;
        }
        if (exitCode != 0) {
            throw new IOException("Termux 命令失败(" + exitCode + ")\n" + stderr + "\n" + stdout + "\n" + errmsg);
        }
        if (exitFile.exists()) {
            consumeTermuxResultFiles(stdoutFile, stderrFile, exitFile);
        }
    }

    private String shellQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private String termuxApktoolCommand(String args) {
        return "$PREFIX/bin/bash \"$(command -v apktool)\" " + args;
    }

    private void consumeTermuxResultFiles(File stdoutFile, File stderrFile, File exitFile) throws Exception {
        lastTermuxStdout = stdoutFile.exists() ? FileUtils.readText(stdoutFile) : "";
        lastTermuxStderr = stderrFile.exists() ? FileUtils.readText(stderrFile) : "";
        String exitText = exitFile.exists() ? FileUtils.readText(exitFile).trim() : "";
        int exitCode = exitText.isEmpty() ? -1 : Integer.parseInt(exitText);
        if (exitCode != 0) {
            throw new IOException("Termux 命令失败(" + exitCode + ")\n" +
                    trimForError(lastTermuxStderr) + "\n" + trimForError(lastTermuxStdout));
        }
    }

    private void showDetailedError(String title, Exception e) {
        StringBuilder sb = new StringBuilder();
        sb.append(title).append('\n');
        sb.append("时间: ").append(FileUtils.formatDate(System.currentTimeMillis())).append('\n');
        sb.append("APK: ").append(apkFile != null ? apkFile.getAbsolutePath() : "(无)").append('\n');
        sb.append("工作区: ").append(workspaceDir != null ? workspaceDir.getAbsolutePath() : "(无)").append('\n');
        if (lastTermuxCommand != null && !lastTermuxCommand.isEmpty()) {
            sb.append("\n命令:\n").append(lastTermuxCommand).append('\n');
        }
        if (lastTermuxStdout != null && !lastTermuxStdout.trim().isEmpty()) {
            sb.append("\nSTDOUT:\n").append(lastTermuxStdout).append('\n');
        }
        if (lastTermuxStderr != null && !lastTermuxStderr.trim().isEmpty()) {
            sb.append("\nSTDERR:\n").append(lastTermuxStderr).append('\n');
        }
        sb.append("\n异常:\n").append(Log.getStackTraceString(e));
        String details = sb.toString();
        writeApkToolLog(details);

        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(details);
        tv.setTextIsSelectable(true);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setTextSize(12);
        tv.setTextColor(ThemeManager.colorOnSurface(this));
        tv.setPadding(dp(12), dp(12), dp(12), dp(12));
        sv.addView(tv);

        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton("复制", (d, w) -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("apktool_error", details));
                        Toast.makeText(this, "错误详情已复制", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void writeApkToolLog(String details) {
        try {
            File dir = new File(getExternalFilesDir("logs"), "apktool");
            if (!dir.exists()) dir.mkdirs();
            File logFile = new File(dir, "apktool_error_" + System.currentTimeMillis() + ".log");
            FileUtils.writeText(logFile, details);
            infoLabel.setText("错误日志已保存: " + logFile.getAbsolutePath());
        } catch (Exception ignored) {}
    }

    private String trimForError(String text) {
        if (text == null || text.trim().isEmpty()) return "(无)";
        text = text.trim();
        return text.length() > 1200 ? text.substring(text.length() - 1200) : text;
    }

    private boolean workspaceHasContent(File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) return false;
        File[] children = dir.listFiles();
        return children != null && children.length > 0;
    }

    private int getBundleInt(Bundle bundle, String... keys) {
        for (String key : keys) {
            if (bundle.containsKey(key)) return bundle.getInt(key, Integer.MIN_VALUE);
        }
        return Integer.MIN_VALUE;
    }

    private String getBundleString(Bundle bundle, String... keys) {
        for (String key : keys) {
            String value = bundle.getString(key);
            if (value != null) return value;
        }
        return "";
    }

    private void openAppPermissionPage() {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.fromParts("package", getPackageName(), null));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开权限页: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void requestTermuxRunCommandPermission() {
        try {
            if (hasTermuxRunCommandPermission()) {
                Toast.makeText(this, "RUN_COMMAND 权限已授权", Toast.LENGTH_SHORT).show();
                if (currentTab == 3) showBuildTools();
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                requestPermissions(new String[]{"com.termux.permission.RUN_COMMAND"}, REQ_TERMUX_RUN_COMMAND);
            } else {
                openAppPermissionPage();
            }
        } catch (Exception e) {
            Toast.makeText(this, "无法直接请求权限，已跳转设置页", Toast.LENGTH_SHORT).show();
            openAppPermissionPage();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_TERMUX_RUN_COMMAND) {
            boolean granted = hasTermuxRunCommandPermission();
            Toast.makeText(this,
                    granted ? "RUN_COMMAND 权限已授权" : "权限仍未授权，请在系统设置中手动检查",
                    Toast.LENGTH_SHORT).show();
            if (currentTab == 3) showBuildTools();
            if (!granted) openAppPermissionPage();
        }
    }

    private void addActionCard(String title, String desc, String primaryText, View.OnClickListener primaryAction,
                               String secondaryText, View.OnClickListener secondaryAction) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(15);
        tvTitle.setTextColor(ThemeManager.colorOnSurface(this));
        card.addView(tvTitle);

        TextView tvDesc = new TextView(this);
        tvDesc.setText(desc);
        tvDesc.setTextSize(12);
        tvDesc.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        tvDesc.setPadding(0, dp(6), 0, dp(10));
        card.addView(tvDesc);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        Button primary = new Button(this);
        primary.setText(primaryText);
        primary.setOnClickListener(primaryAction);
        actions.addView(primary, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button secondary = new Button(this);
        secondary.setText(secondaryText);
        secondary.setOnClickListener(secondaryAction);
        actions.addView(secondary, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(actions);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(12), dp(12), dp(12), 0);
        fileListLayout.addView(card, lp);
    }

    private void addSingleActionCard(String title, String desc, String actionText, View.OnClickListener action) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(15);
        tvTitle.setTextColor(ThemeManager.colorOnSurface(this));
        card.addView(tvTitle);

        TextView tvDesc = new TextView(this);
        tvDesc.setText(desc);
        tvDesc.setTextSize(12);
        tvDesc.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        tvDesc.setPadding(0, dp(6), 0, dp(10));
        card.addView(tvDesc);

        Button button = new Button(this);
        button.setText(actionText);
        button.setOnClickListener(action);
        card.addView(button, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(12), dp(12), dp(12), 0);
        fileListLayout.addView(card, lp);
    }

    private void addDualActionCard(String title, String desc, String primaryText, View.OnClickListener primaryAction,
                                   String secondaryText, View.OnClickListener secondaryAction) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(15);
        tvTitle.setTextColor(ThemeManager.colorOnSurface(this));
        card.addView(tvTitle);

        TextView tvDesc = new TextView(this);
        tvDesc.setText(desc);
        tvDesc.setTextSize(12);
        tvDesc.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        tvDesc.setPadding(0, dp(6), 0, dp(10));
        card.addView(tvDesc);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        Button primary = new Button(this);
        primary.setText(primaryText);
        primary.setOnClickListener(primaryAction);
        actions.addView(primary, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button secondary = new Button(this);
        secondary.setText(secondaryText);
        secondary.setOnClickListener(secondaryAction);
        actions.addView(secondary, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        card.addView(actions);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(12), dp(12), dp(12), 0);
        fileListLayout.addView(card, lp);
    }

    private void addInfoBlock(String title, String desc) {
        TextView tv = new TextView(this);
        tv.setText(title + "\n\n" + desc);
        tv.setTextSize(12);
        tv.setTextColor(ThemeManager.colorOnSurface(this));
        tv.setPadding(dp(16), dp(14), dp(16), dp(14));
        tv.setBackgroundColor(ThemeManager.colorSurface(this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(12), dp(12), dp(12), dp(12));
        fileListLayout.addView(tv, lp);
    }

    private void updateTabSelection() {
        for (int i = 0; i < tabBar.getChildCount(); i++) {
            Button b = (Button) tabBar.getChildAt(i);
            b.setBackgroundColor(i == currentTab ? ThemeManager.colorPrimaryContainer(this) : Color.TRANSPARENT);
            b.setTextColor(i == currentTab ? ThemeManager.colorPrimary(this) : ThemeManager.colorOnSurface(this));
        }
    }

    private String makeWorkspaceName(File apk) {
        return apk.getName().replaceAll("[^A-Za-z0-9._-]", "_") + "_" + Long.toHexString(apk.lastModified());
    }

    // ── Helpers ────────────────────────────────────────────────────────────────
    private String getIconFor(String name) {
        name = name.toLowerCase();
        if (name.endsWith(".xml"))  return "📋";
        if (name.endsWith(".dex"))  return "☕";
        if (name.endsWith(".arsc")) return "🗂️";
        if (name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".webp")) return "🖼️";
        if (name.endsWith(".so"))   return "⚙️";
        if (name.endsWith(".mf") || name.endsWith(".rsa") || name.endsWith(".sf")) return "🔑";
        if (name.endsWith(".jar") || name.endsWith(".aar")) return "📦";
        if (name.endsWith(".kotlin_module")) return "🔷";
        return "📃";
    }

    private int readLE16(byte[] data, int off) {
        return (data[off] & 0xFF) | ((data[off+1] & 0xFF) << 8);
    }

    private int readLE32(byte[] data, int off) {
        return (data[off] & 0xFF) | ((data[off+1] & 0xFF) << 8) |
               ((data[off+2] & 0xFF) << 16) | ((data[off+3] & 0xFF) << 24);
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
