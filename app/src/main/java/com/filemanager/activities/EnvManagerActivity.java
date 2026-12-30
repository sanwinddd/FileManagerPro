package com.filemanager.activities;
import java.lang.Process;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.utils.TermuxCommandBridge;
import com.filemanager.utils.ThemeManager;

import java.io.File;
import java.util.*;
import java.util.concurrent.*;

public class EnvManagerActivity extends AppCompatActivity {

    private static final String TERMUX_BIN = "/data/data/com.termux/files/usr/bin";
    private static final String[] TERMUX_PACKAGES = {"com.termux", "com.termux.nightly"};

    private static final Map<String, String[]> PACKAGES = new LinkedHashMap<>();
    static {
        PACKAGES.put("Python 3",    new String[]{"python3","python",  "python3","python",  "python"});
        PACKAGES.put("Node.js",     new String[]{"node","nodejs",     "nodejs", "nodejs",  "nodejs"});
        PACKAGES.put("Lua",         new String[]{"lua5.4","lua5.3","lua", "lua5.4","lua", "lua54"});
        PACKAGES.put("Bash",        new String[]{"bash","sh",         "bash",   "bash",    "bash"});
        PACKAGES.put("Ruby",        new String[]{"ruby",              "ruby",   "ruby",    "ruby"});
        PACKAGES.put("PHP",         new String[]{"php",               "php",    "php",     "php"});
        PACKAGES.put("Perl",        new String[]{"perl",              "perl",   "perl",    "perl"});
        PACKAGES.put("Git",         new String[]{"git",               "git",    "git",     "git"});
        PACKAGES.put("curl",        new String[]{"curl",              "curl",   "curl",    "curl"});
        PACKAGES.put("wget",        new String[]{"wget",              "wget",   "wget",    "wget"});
        PACKAGES.put("ffmpeg",      new String[]{"ffmpeg",            "ffmpeg", "ffmpeg",  "ffmpeg"});
        PACKAGES.put("clang",       new String[]{"clang",             "clang",  "clang",   "clang"});
        PACKAGES.put("make",        new String[]{"make",              "make",   "make",    "make"});
        PACKAGES.put("vim",         new String[]{"vim",               "vim",    "vim",     "vim"});
        PACKAGES.put("openssh",     new String[]{"ssh",               "openssh-client","openssh","openssh"});
    }

    private LinearLayout resultList;
    private TextView statusLbl;
    private ProgressBar scanProgress;
    private ExecutorService executor = Executors.newFixedThreadPool(4);
    private Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean termuxDetected = false;
    private String termuxPackageName = "";
    private String packageManager = "";
    private String kernelInfo = "";
    private String systemAbi = "";
    private String shellPath = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUI();
        runDetection();
    }

    private void buildUI() {
        Context c = this;
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.colorSurface(c));
        setContentView(root);

        root.addView(buildToolbar());

        // Status card
        LinearLayout statusCard = new LinearLayout(c);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        statusCard.setPadding(dp(16), dp(12), dp(16), dp(12));

        statusLbl = new TextView(c);
        statusLbl.setText("正在检测运行环境...");
        statusLbl.setTextSize(14);
        statusLbl.setTextColor(ThemeManager.colorOnSurface(c));
        statusCard.addView(statusLbl);

        scanProgress = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        scanProgress.setIndeterminate(true);
        statusCard.addView(scanProgress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));
        root.addView(statusCard);

        // Results
        ScrollView sv = new ScrollView(c);
        resultList = new LinearLayout(c);
        resultList.setOrientation(LinearLayout.VERTICAL);
        resultList.setPadding(0, dp(4), 0, dp(16));
        sv.addView(resultList);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private View buildToolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorTopBar(this));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, dp(8), 0);
        bar.setMinimumHeight(dp(56));

        Button back = iconBtn("←");
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(52), dp(52)));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("🔧 运行环境管理器");
        title.setTextSize(17); title.setTextColor(ThemeManager.colorOnSurface(this));
        col.addView(title);
        TextView sub = new TextView(this);
        sub.setText("检测已安装的解释器和工具");
        sub.setTextSize(12); sub.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        col.addView(sub);
        bar.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button rescan = new Button(this);
        rescan.setText("重新扫描");
        rescan.setTextSize(12); rescan.setTextColor(ThemeManager.colorPrimary(this));
        rescan.setBackgroundColor(Color.TRANSPARENT);
        rescan.setOnClickListener(v -> { resultList.removeAllViews(); runDetection(); });
        bar.addView(rescan);

        return bar;
    }

    // ── Detection ──────────────────────────────────────────────────────────────
    private void runDetection() {
        scanProgress.setVisibility(View.VISIBLE);
        scanProgress.setIndeterminate(true);

        executor.execute(() -> {
            // Detect Termux
            termuxPackageName = detectTermuxPackage();
            termuxDetected = !termuxPackageName.isEmpty();
            // Detect package manager
            packageManager = detectPkgManager();
            kernelInfo = firstNonEmpty(runShellCommand("uname -srmo", 1500), "Unknown");
            systemAbi = firstNonEmpty(getProp("ro.product.cpu.abi"), Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "unknown");
            shellPath = firstNonEmpty(runShellCommand("echo $PATH", 1000), "(空)");

            String os = Build.VERSION.SDK_INT >= 1 ? "Android " + Build.VERSION.RELEASE : "Unknown";
            String arch = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "unknown";
            String termuxStatus = termuxDetected ? "✅ 已安装" : "❌ 未安装";
            String pkgStatus = packageManager.isEmpty() ? "(无)" : packageManager;

            mainHandler.post(() -> {
                statusLbl.setText(
                    "系统: " + os + " (" + arch + ")\n" +
                    "Termux: " + termuxStatus + "\n" +
                    "包管理器: " + pkgStatus);
                addSysInfoCards();
            });

            // Check each tool in parallel
            java.util.concurrent.atomic.AtomicInteger remaining = new java.util.concurrent.atomic.AtomicInteger(PACKAGES.size());
            for (Map.Entry<String, String[]> entry : PACKAGES.entrySet()) {
                final String name = entry.getKey();
                final String[] bins = entry.getValue();
                executor.execute(() -> {
                    String found = findBinary(bins);
                    String version = found.isEmpty() ? "" : getVersion(found);
                    int done = PACKAGES.size() - remaining.decrementAndGet();
                    mainHandler.post(() -> {
                        addToolRow(name, found, version);
                        statusLbl.setText(
                            "系统: " + os + " (" + arch + ")\n" +
                            "Termux: " + termuxStatus + "\n" +
                            "包管理器: " + pkgStatus + "\n" +
                            "工具扫描: " + done + "/" + PACKAGES.size());
                        if (remaining.get() == 0) {
                            scanProgress.setVisibility(View.GONE);
                        }
                    });
                });
            }
        });
    }

    private void addSysInfoCards() {
        addSectionHeader("💻 系统环境");

        // Android info
        addInfoCard("Android 版本", "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        addInfoCard("设备型号",      Build.MANUFACTURER + " " + Build.MODEL);
        addInfoCard("CPU 架构",      Arrays.toString(Build.SUPPORTED_ABIS));
        addInfoCard("系统 ABI",      systemAbi);
        addInfoCard("内核",          kernelInfo);
        addInfoCard("Shell PATH",    shellPath);
        addInfoCard("Termux",        termuxDetected ? "✅ 已安装  " + termuxPackageName : "❌ 未安装");
        addInfoCard("包管理器",       packageManager.isEmpty() ? "❌ 未检测到" : "✅ " + packageManager);
        if (termuxDetected) {
            addInfoCard("Termux 前缀", "/data/data/" + termuxPackageName + "/files/usr");
        }

        addSectionHeader("🔍 已安装工具");
    }

    private void addSectionHeader(String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(14);
        tv.setTextColor(ThemeManager.colorPrimary(this));
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setPadding(dp(16), dp(12), dp(16), dp(4));
        resultList.addView(tv);
    }

    private void addInfoCard(String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(6), dp(16), dp(6));

        TextView lblV = new TextView(this);
        lblV.setText(label);
        lblV.setTextSize(13);
        lblV.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        row.addView(lblV, new LinearLayout.LayoutParams(dp(120), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView valV = new TextView(this);
        valV.setText(value);
        valV.setTextSize(13);
        valV.setTextColor(ThemeManager.colorOnSurface(this));
        valV.setTypeface(android.graphics.Typeface.MONOSPACE);
        row.addView(valV, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        resultList.addView(row);
    }

    private void addToolRow(String name, String path, String version) {
        boolean installed = !path.isEmpty();
        int rowColor = resultList.getChildCount() % 2 == 0
                ? ThemeManager.colorSurface(this) : ThemeManager.colorSurfaceVariant(this);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(8), dp(12), dp(8));
        row.setBackgroundColor(rowColor);

        // Status icon
        TextView statusIcon = new TextView(this);
        statusIcon.setText(installed ? "✅" : "❌");
        statusIcon.setTextSize(16);
        row.addView(statusIcon, new LinearLayout.LayoutParams(dp(28), ViewGroup.LayoutParams.WRAP_CONTENT));

        // Name + path
        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView nameLbl = new TextView(this);
        nameLbl.setText(name);
        nameLbl.setTextSize(14);
        nameLbl.setTextColor(ThemeManager.colorOnSurface(this));
        textCol.addView(nameLbl);

        if (installed) {
            TextView pathLbl = new TextView(this);
            pathLbl.setText(path);
            pathLbl.setTextSize(11);
            pathLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            pathLbl.setTypeface(android.graphics.Typeface.MONOSPACE);
            textCol.addView(pathLbl);
        }

        // Version
        if (!version.isEmpty()) {
            TextView verLbl = new TextView(this);
            verLbl.setText(version);
            verLbl.setTextSize(12);
            verLbl.setTextColor(installed ? ThemeManager.colorPrimary(this) : ThemeManager.colorOnSurfaceVariant(this));
            verLbl.setPadding(dp(8), 0, 0, 0);
            row.addView(verLbl);
        }

        // Install button (only if Termux available and not installed)
        if (!installed && termuxDetected && !packageManager.isEmpty()) {
            Button installBtn = new Button(this);
            installBtn.setText("安装");
            installBtn.setTextSize(12);
            installBtn.setTextColor(ThemeManager.colorPrimary(this));
            installBtn.setBackgroundColor(ThemeManager.colorPrimaryContainer(this));
            installBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
            installBtn.setOnClickListener(v -> installPackage(name, row, statusIcon, textCol, installBtn));
            row.addView(installBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        }

        resultList.addView(row);
    }

    private void installPackage(String name, LinearLayout row, TextView statusIcon,
                                LinearLayout textCol, Button installBtn) {
        installBtn.setEnabled(false);
        installBtn.setText("安装中...");

        // Show log dialog
        ScrollView sv = new ScrollView(this);
        TextView log = new TextView(this);
        log.setTypeface(android.graphics.Typeface.MONOSPACE);
        log.setTextSize(12);
        log.setTextColor(Color.parseColor("#00FF41"));
        log.setBackgroundColor(Color.BLACK);
        log.setPadding(dp(12), dp(12), dp(12), dp(12));
        sv.addView(log);

        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
            .setTitle("📦 安装 " + name)
            .setView(sv)
            .setNegativeButton("关闭", null)
            .show();

        String[] bins = PACKAGES.get(name);
        if (bins == null) return;
        String pkg = bins[bins.length - 1]; // last element is pkg name for termux

        executor.execute(() -> {
            appendLog(log, sv, "📦 安装包: " + pkg);
            appendLog(log, sv, "🔧 包管理器: " + packageManager);
            appendLog(log, sv, "");

            try {
                ProcessBuilder pb;
                if (packageManager.equals("termux")) {
                    pb = new ProcessBuilder(TERMUX_BIN + "/pkg", "install", "-y", pkg);
                } else if (packageManager.equals("apt")) {
                    pb = new ProcessBuilder("apt-get", "install", "-y", pkg);
                } else {
                    appendLog(log, sv, "❌ 不支持自动安装，请手动运行:\n  pkg install " + pkg);
                    mainHandler.post(() -> { installBtn.setEnabled(true); installBtn.setText("安装"); });
                    return;
                }

                pb.redirectErrorStream(true);
                Process p = pb.start();
                java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(p.getInputStream()));
                String line;
                while ((line = br.readLine()) != null) {
                    final String fl = line;
                    appendLog(log, sv, fl);
                }
                int exitCode = p.waitFor();

                if (exitCode == 0) {
                    appendLog(log, sv, "\n✅ 安装成功！");
                    String found = findBinary(bins);
                    String ver = found.isEmpty() ? "" : getVersion(found);
                    final String fp = found, fv = ver;
                    mainHandler.post(() -> {
                        statusIcon.setText("✅");
                        if (!fp.isEmpty()) {
                            TextView pathLbl = new TextView(this);
                            pathLbl.setText(fp);
                            pathLbl.setTextSize(11);
                            pathLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
                            pathLbl.setTypeface(android.graphics.Typeface.MONOSPACE);
                            textCol.addView(pathLbl);
                        }
                        installBtn.setVisibility(View.GONE);
                        Toast.makeText(this, "✅ " + name + " 安装成功", Toast.LENGTH_SHORT).show();
                    });
                } else {
                    appendLog(log, sv, "\n❌ 安装失败 (退出码 " + exitCode + ")");
                    mainHandler.post(() -> { installBtn.setEnabled(true); installBtn.setText("重试"); });
                }
            } catch (Exception e) {
                appendLog(log, sv, "❌ 错误: " + e.getMessage());
                mainHandler.post(() -> { installBtn.setEnabled(true); installBtn.setText("重试"); });
            }
        });
    }

    private void appendLog(TextView log, ScrollView sv, String text) {
        mainHandler.post(() -> {
            log.setText(log.getText() + text + "\n");
            sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
        });
    }

    // ── Binary detection ───────────────────────────────────────────────────────
    private String findBinary(String[] names) {
        int commandCount = Math.max(1, names.length - 1);
        for (int i = 0; i < commandCount; i++) {
            String found = runShellCommand("command -v " + shellQuote(names[i]), 1200);
            if (!found.isEmpty()) return found.split("\\R", 2)[0].trim();
        }

        if (termuxDetected) {
            for (int i = 0; i < commandCount; i++) {
                String found = runTermuxCommand("command -v " + shellQuote(names[i]), 2500);
                if (!found.isEmpty()) return found.split("\\R", 2)[0].trim();
            }
        }

        String[] searchDirs = {
            termuxDetected ? "/data/data/" + termuxPackageName + "/files/usr/bin" : TERMUX_BIN,
            "/usr/bin", "/usr/local/bin", "/bin", "/sbin",
            "/usr/sbin", "/system/bin", "/system/xbin",
            "/data/local/tmp"
        };
        for (int i = 0; i < commandCount; i++) {
            String name = names[i];
            for (String dir : searchDirs) {
                File f = new File(dir, name);
                if (f.exists() && f.canExecute()) return f.getAbsolutePath();
            }
        }
        return "";
    }

    private String getVersion(String binaryPath) {
        String[] versionFlags = {"--version", "-version", "-V", "version"};
        for (String flag : versionFlags) {
            try {
                if (isTermuxPath(binaryPath)) {
                    String output = runTermuxCommand(shellQuote(binaryPath) + " " + flag, 2500);
                    String line = firstLine(output);
                    if (!line.isEmpty()) return shortVersion(line);
                    continue;
                }
                Process p = new ProcessBuilder(binaryPath, flag)
                        .redirectErrorStream(true).start();
                java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(p.getInputStream()));
                String line = br.readLine();
                p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS);
                if (line != null && !line.isEmpty()) {
                    return shortVersion(line);
                }
            } catch (Exception ignored) {}
        }
        return "已安装";
    }

    private String detectPkgManager() {
        if (termuxDetected) return "termux";
        // Check system package managers
        String[] pms = {"apt-get", "apt", "pacman", "dnf"};
        for (String pm : pms) {
            String found = runShellCommand("command -v " + pm, 1000);
            if (!found.isEmpty()) return pm.equals("apt-get") ? "apt" : pm;
        }
        return "";
    }

    private String detectTermuxPackage() {
        for (String pkg : TERMUX_PACKAGES) {
            if (isPackageInstalled(pkg)) return pkg;
        }
        return "";
    }

    private boolean isPackageInstalled(String packageName) {
        try {
            PackageManager pm = getPackageManager();
            PackageInfo ignored;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ignored = pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0));
            } else {
                ignored = pm.getPackageInfo(packageName, 0);
            }
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private String getProp(String key) {
        return runShellCommand("getprop " + shellQuote(key), 1000);
    }

    private String runShellCommand(String command, long timeoutMs) {
        Process p = null;
        try {
            p = new ProcessBuilder("/system/bin/sh", "-c", command)
                    .redirectErrorStream(true)
                    .start();
            final Process proc = p;
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                try {
                    byte[] buf = new byte[1024];
                    int n;
                    while ((n = proc.getInputStream().read(buf)) != -1) {
                        out.write(buf, 0, n);
                    }
                } catch (Exception ignored) {}
            });
            reader.start();
            boolean finished = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                p.destroyForcibly();
                return "";
            }
            reader.join(200);
            return out.toString().trim();
        } catch (Exception ignored) {
            if (p != null) p.destroyForcibly();
            return "";
        }
    }

    private String runTermuxCommand(String command, long timeoutMs) {
        if (!termuxDetected || termuxPackageName.isEmpty()) return "";
        try {
            int executionId = TermuxCommandBridge.nextExecutionId();
            CountDownLatch latch = new CountDownLatch(1);
            final String[] output = {""};
            PendingIntent pendingIntent = TermuxCommandBridge.register(this, executionId, bundle -> {
                String stdout = readBundleString(bundle,
                        TermuxCommandBridge.EXTRA_STDOUT,
                        TermuxCommandBridge.EXTRA_STDOUT_ALT);
                String stderr = readBundleString(bundle,
                        TermuxCommandBridge.EXTRA_STDERR,
                        TermuxCommandBridge.EXTRA_STDERR_ALT);
                output[0] = firstNonEmpty(stdout, stderr);
                latch.countDown();
            });

            Intent intent = new Intent(TermuxCommandBridge.ACTION_RUN_COMMAND);
            intent.setComponent(new ComponentName(termuxPackageName,
                    termuxPackageName + TermuxCommandBridge.RUN_COMMAND_SERVICE));
            intent.putExtra(TermuxCommandBridge.EXTRA_COMMAND_PATH,
                    "/data/data/" + termuxPackageName + "/files/usr/bin/sh");
            intent.putExtra(TermuxCommandBridge.EXTRA_ARGUMENTS,
                    new String[]{"-c", command});
            intent.putExtra(TermuxCommandBridge.EXTRA_WORKDIR,
                    "/data/data/" + termuxPackageName + "/files/home");
            intent.putExtra(TermuxCommandBridge.EXTRA_BACKGROUND, true);
            intent.putExtra(TermuxCommandBridge.EXTRA_COMMAND_LABEL, "FileManagerPro 环境检测");
            intent.putExtra(TermuxCommandBridge.EXTRA_PENDING_INTENT, pendingIntent);
            startService(intent);

            return latch.await(timeoutMs, TimeUnit.MILLISECONDS) ? output[0].trim() : "";
        } catch (Exception ignored) {
            return "";
        }
    }

    private String readBundleString(Bundle bundle, String primary, String alt) {
        if (bundle == null) return "";
        String value = bundle.getString(primary);
        if (value == null) value = bundle.getString(alt);
        return value == null ? "" : value.trim();
    }

    private boolean isTermuxPath(String path) {
        return termuxDetected
                && path != null
                && path.startsWith("/data/data/" + termuxPackageName + "/files/usr/");
    }

    private String firstLine(String text) {
        if (text == null) return "";
        String trimmed = text.trim();
        return trimmed.isEmpty() ? "" : trimmed.split("\\R", 2)[0].trim();
    }

    private String shortVersion(String line) {
        String v = line.replaceAll(".*(\\d+\\.\\d+\\.?\\d*).*", "$1");
        return v.matches("\\d+\\..*") ? v : line.substring(0, Math.min(40, line.length()));
    }

    private String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private String firstNonEmpty(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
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
