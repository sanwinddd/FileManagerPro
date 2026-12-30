package com.filemanager.activities;
import java.lang.Process;
import com.filemanager.utils.FileUtils;

import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.utils.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class TerminalActivity extends AppCompatActivity {

    private ScrollView scrollView;
    private TextView outputView;
    private EditText inputField;
    private String currentDir;
    private final List<String> history = new ArrayList<>();
    private int historyIdx = -1;
    private Process shellProcess;
    private PrintWriter shellWriter;
    private ExecutorService executor = Executors.newFixedThreadPool(2);
    private StringBuilder outputBuffer = new StringBuilder();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        currentDir = FileUtils.getStorageRoot();
        buildUI();
        startShell();
    }

    private void buildUI() {
        Context c = this;
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0D1117")); // Dark terminal bg
        setContentView(root);

        // Toolbar
        root.addView(buildToolbar());

        // Output
        scrollView = new ScrollView(c);
        scrollView.setFillViewport(true);
        outputView = new TextView(c);
        outputView.setTypeface(Typeface.MONOSPACE);
        outputView.setTextSize(13);
        outputView.setTextColor(Color.parseColor("#00FF41")); // Green terminal text
        outputView.setBackgroundColor(Color.TRANSPARENT);
        outputView.setPadding(dp(8), dp(8), dp(8), dp(8));
        outputView.setTextIsSelectable(true);
        scrollView.addView(outputView);
        root.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Input bar
        root.addView(buildInputBar());

        appendOutput("Android Shell Terminal\n");
        appendOutput("当前目录: " + currentDir + "\n");
        appendOutput("$ ");
    }

    private View buildToolbar() {
        Context c = this;
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Color.parseColor("#161B22"));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, dp(4), 0);
        bar.setMinimumHeight(dp(52));

        Button back = new Button(c);
        back.setText("←");
        back.setTextSize(20);
        back.setTextColor(Color.parseColor("#00FF41"));
        back.setBackgroundColor(Color.TRANSPARENT);
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(52), dp(52)));

        TextView title = new TextView(c);
        title.setText("💻 终端");
        title.setTextSize(17);
        title.setTextColor(Color.parseColor("#00FF41"));
        title.setPadding(dp(4), 0, 0, 0);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button clear = new Button(c);
        clear.setText("清空");
        clear.setTextSize(13);
        clear.setTextColor(Color.parseColor("#00FF41"));
        clear.setBackgroundColor(Color.TRANSPARENT);
        clear.setOnClickListener(v -> { outputView.setText(""); outputBuffer.setLength(0); appendOutput("$ "); });
        bar.addView(clear);

        return bar;
    }

    private View buildInputBar() {
        Context c = this;
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Color.parseColor("#161B22"));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(4), dp(4), dp(4));
        bar.setMinimumHeight(dp(52));

        // Prompt
        TextView prompt = new TextView(c);
        prompt.setText("$ ");
        prompt.setTextColor(Color.parseColor("#00FF41"));
        prompt.setTypeface(Typeface.MONOSPACE);
        prompt.setTextSize(14);
        bar.addView(prompt);

        inputField = new EditText(c);
        inputField.setHint("输入命令...");
        inputField.setHintTextColor(Color.parseColor("#444444"));
        inputField.setTextColor(Color.parseColor("#E6EDF3"));
        inputField.setTextSize(14);
        inputField.setTypeface(Typeface.MONOSPACE);
        inputField.setBackgroundColor(Color.TRANSPARENT);
        inputField.setSingleLine(true);
        inputField.setOnEditorActionListener((v, action, event) -> { executeCommand(); return true; });
        bar.addView(inputField, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // History up/down
        Button up = new Button(c);
        up.setText("▲");
        up.setTextColor(Color.parseColor("#00FF41"));
        up.setBackgroundColor(Color.TRANSPARENT);
        up.setTextSize(14);
        up.setOnClickListener(v -> navigateHistory(-1));
        bar.addView(up, new LinearLayout.LayoutParams(dp(40), dp(40)));

        Button down = new Button(c);
        down.setText("▼");
        down.setTextColor(Color.parseColor("#00FF41"));
        down.setBackgroundColor(Color.TRANSPARENT);
        down.setTextSize(14);
        down.setOnClickListener(v -> navigateHistory(1));
        bar.addView(down, new LinearLayout.LayoutParams(dp(40), dp(40)));

        Button send = new Button(c);
        send.setText("▶");
        send.setTextSize(18);
        send.setTextColor(Color.parseColor("#00FF41"));
        send.setBackgroundColor(Color.TRANSPARENT);
        send.setOnClickListener(v -> executeCommand());
        bar.addView(send, new LinearLayout.LayoutParams(dp(44), dp(44)));

        // Quick keys
        buildQuickKeys(bar);
        return bar;
    }

    private void buildQuickKeys(LinearLayout parent) {
        // Separate row for quick keys — add to parent's parent after
        // Use horizontal scroll quick key strip
        LinearLayout bar = (LinearLayout) parent.getParent();
        if (bar == null) return;
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setPadding(dp(4), 0, dp(4), dp(4));
        String[] keys = {"ls", "pwd", "cd ..", "cd /", "cat", "rm", "cp", "mv", "mkdir", "chmod", "find", "grep", "su"};
        for (String k : keys) {
            Button b = new Button(this);
            b.setText(k);
            b.setTextSize(12);
            b.setTextColor(Color.parseColor("#00FFFF"));
            b.setBackgroundColor(Color.parseColor("#1C2128"));
            b.setPadding(dp(12), dp(4), dp(12), dp(4));
            b.setOnClickListener(v -> {
                String cur = inputField.getText().toString();
                inputField.setText(cur.isEmpty() ? k : cur + " " + k);
                inputField.setSelection(inputField.getText().length());
            });
            strip.addView(b, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
            View spacer = new View(this);
            strip.addView(spacer, new LinearLayout.LayoutParams(dp(4), ViewGroup.LayoutParams.MATCH_PARENT));
        }
        hsv.addView(strip);
        bar.addView(hsv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    // ── Shell ──────────────────────────────────────────────────────────────────
    private void startShell() {
        executor.execute(() -> {
            try {
                ProcessBuilder pb = new ProcessBuilder("/system/bin/sh");
                pb.directory(new File(currentDir));
                pb.redirectErrorStream(true);
                shellProcess = pb.start();
                shellWriter = new PrintWriter(new OutputStreamWriter(shellProcess.getOutputStream()));
                readOutput(shellProcess.getInputStream());
            } catch (Exception e) {
                runOnUiThread(() -> appendOutput("Shell 启动失败: " + e.getMessage() + "\n(使用内置命令模式)\n$ "));
            }
        });
    }

    private void readOutput(InputStream is) {
        executor.execute(() -> {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(is))) {
                String line;
                while ((line = br.readLine()) != null) {
                    final String fline = line;
                    runOnUiThread(() -> appendOutput(stripAnsi(fline) + "\n"));
                }
            } catch (Exception ignored) {}
        });
    }

    private void executeCommand() {
        String cmd = inputField.getText().toString().trim();
        if (cmd.isEmpty()) return;
        history.remove(cmd);
        history.add(0, cmd);
        historyIdx = -1;
        inputField.setText("");
        appendOutput(cmd + "\n");

        // Handle cd locally for path tracking
        if (cmd.startsWith("cd ") || cmd.equals("cd")) {
            handleCd(cmd); return;
        }

        if (shellWriter != null) {
            // Send to real shell
            shellWriter.println("cd " + currentDir + " && " + cmd);
            shellWriter.flush();
        } else {
            // Fallback: exec directly
            executor.execute(() -> {
                try {
                    Process p = Runtime.getRuntime().exec(new String[]{"/system/bin/sh", "-c",
                            "cd " + currentDir + " && " + cmd});
                    StringBuilder out = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                        String line;
                        while ((line = br.readLine()) != null) out.append(stripAnsi(line)).append('\n');
                    }
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getErrorStream()))) {
                        String line;
                        while ((line = br.readLine()) != null) out.append("[err] ").append(stripAnsi(line)).append('\n');
                    }
                    p.waitFor();
                    final String result = out.toString();
                    runOnUiThread(() -> { appendOutput(result.isEmpty() ? "" : result); appendOutput("$ "); });
                } catch (Exception e) {
                    runOnUiThread(() -> { appendOutput("执行失败: " + e.getMessage() + "\n"); appendOutput("$ "); });
                }
            });
        }
    }

    private void handleCd(String cmd) {
        String target;
        if (cmd.equals("cd") || cmd.equals("cd ~")) target = FileUtils.getStorageRoot();
        else if (cmd.equals("cd ..")) target = new File(currentDir).getParent();
        else if (cmd.equals("cd /")) target = "/";
        else target = cmd.substring(3).trim();

        if (target == null) target = "/";
        if (!target.startsWith("/")) target = currentDir + "/" + target;
        File dir = new File(target);
        if (dir.exists() && dir.isDirectory()) {
            currentDir = dir.getAbsolutePath();
            appendOutput("[切换到: " + currentDir + "]\n");
        } else {
            appendOutput("cd: " + target + ": 目录不存在\n");
        }
        appendOutput("$ ");
    }

    private void navigateHistory(int dir) {
        if (history.isEmpty()) return;
        historyIdx = Math.max(-1, Math.min(history.size() - 1, historyIdx + dir));
        if (historyIdx >= 0) {
            inputField.setText(history.get(historyIdx));
            inputField.setSelection(inputField.getText().length());
        } else {
            inputField.setText("");
        }
    }

    private void appendOutput(String text) {
        outputBuffer.append(text);
        outputView.setText(outputBuffer.toString());
        scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
    }

    private String stripAnsi(String s) {
        // Remove ANSI escape codes
        return s.replaceAll("\u001B\\[[;\\d]*[mGKHF]", "");
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (shellProcess != null) shellProcess.destroy();
        executor.shutdownNow();
    }
}
