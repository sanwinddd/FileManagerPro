package com.filemanager.activities;

import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.*;

import com.filemanager.utils.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class HexEditorActivity extends AppCompatActivity {

    private static final int CHUNK = 512; // bytes per load chunk
    private static final int BYTES_ROW = 16;

    private String filePath;
    private File file;
    private byte[] buffer;
    private int offset = 0;
    private boolean isDirty = false;

    private TextView offsetBar;
    private LinearLayout hexGrid;
    private ScrollView scrollView;
    private TextView asciiView;
    private ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        filePath = getIntent().getStringExtra("path");
        if (filePath != null && !filePath.trim().isEmpty()) file = new File(filePath);
        buildUI();
        if (file != null) {
            loadChunk(0);
        } else {
            offsetBar.setText("请选择要打开的文件");
            hexGrid.removeAllViews();
            asciiView.setText("");
            new Handler(Looper.getMainLooper()).post(this::showOpenFileDialog);
        }
    }

    private void buildUI() {
        Context c = this;
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.colorSurface(c));
        setContentView(root);

        // Toolbar
        root.addView(buildToolbar());

        // Offset bar
        offsetBar = new TextView(c);
        offsetBar.setTypeface(Typeface.MONOSPACE);
        offsetBar.setTextSize(12);
        offsetBar.setTextColor(ThemeManager.colorOnSurfaceVariant(c));
        offsetBar.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        offsetBar.setPadding(dp(12), dp(4), dp(12), dp(4));
        root.addView(offsetBar);

        // Column header
        TextView header = new TextView(c);
        header.setTypeface(Typeface.MONOSPACE);
        header.setTextSize(12);
        header.setTextColor(ThemeManager.colorPrimary(c));
        header.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        header.setPadding(dp(12), dp(2), dp(12), dp(2));
        StringBuilder hb = new StringBuilder("Offset    ");
        for (int i = 0; i < BYTES_ROW; i++) hb.append(String.format("%02X ", i));
        hb.append(" ASCII");
        header.setText(hb.toString());
        root.addView(header);

        // Hex content in scroll
        ScrollView sv = new ScrollView(c);
        HorizontalScrollView hsv = new HorizontalScrollView(c);
        hsv.setFillViewport(false);

        LinearLayout content = new LinearLayout(c);
        content.setOrientation(LinearLayout.HORIZONTAL);
        hsv.addView(content);

        hexGrid = new LinearLayout(c);
        hexGrid.setOrientation(LinearLayout.VERTICAL);
        hexGrid.setPadding(dp(8), dp(4), dp(8), dp(4));
        content.addView(hexGrid);

        asciiView = new TextView(c);
        asciiView.setTypeface(Typeface.MONOSPACE);
        asciiView.setTextSize(13);
        asciiView.setTextColor(ThemeManager.colorOnSurfaceVariant(c));
        asciiView.setPadding(dp(12), dp(4), dp(8), dp(4));
        content.addView(asciiView);

        sv.addView(hsv);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Navigation bar
        root.addView(buildNavBar());
    }

    private View buildToolbar() {
        Context c = this;
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorTopBar(c));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, dp(4), 0);
        bar.setMinimumHeight(dp(56));

        Button back = iconBtn("← ");
        back.setOnClickListener(v -> confirmClose());
        bar.addView(back, lp(dp(52), dp(52)));

        TextView title = new TextView(c);
        title.setText("🔬 " + (file != null ? file.getName() : "Hex 编辑器"));
        title.setTextSize(16);
        title.setTextColor(ThemeManager.colorOnSurface(c));
        title.setSingleLine(true);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button save = iconBtn("💾");
        save.setOnClickListener(v -> saveChanges());
        bar.addView(save, lp(dp(48), dp(48)));

        Button search = iconBtn("🔍");
        search.setOnClickListener(v -> {
            if (!ensureFileLoaded()) return;
            showSearchDialog();
        });
        bar.addView(search, lp(dp(48), dp(48)));

        Button jump = iconBtn("⤵");
        jump.setOnClickListener(v -> {
            if (!ensureFileLoaded()) return;
            showJumpDialog();
        });
        bar.addView(jump, lp(dp(48), dp(48)));

        return bar;
    }

    private View buildNavBar() {
        Context c = this;
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setMinimumHeight(dp(52));

        Button prev = new Button(c);
        prev.setText("◀ 上一块");
        prev.setTextColor(ThemeManager.colorPrimary(c));
        prev.setBackgroundColor(Color.TRANSPARENT);
        prev.setOnClickListener(v -> {
            if (!ensureFileLoaded()) return;
            if (offset >= CHUNK) loadChunk(offset - CHUNK);
        });
        bar.addView(prev, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button next = new Button(c);
        next.setText("下一块 ▶");
        next.setTextColor(ThemeManager.colorPrimary(c));
        next.setBackgroundColor(Color.TRANSPARENT);
        next.setOnClickListener(v -> {
            if (!ensureFileLoaded()) return;
            if (offset + CHUNK < file.length()) loadChunk(offset + CHUNK);
        });
        bar.addView(next, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        return bar;
    }

    // ── Data loading ──────────────────────────────────────────────────────────
    private void loadChunk(int start) {
        if (file == null || !file.exists()) {
            runOnUiThread(() -> Toast.makeText(this, "文件不存在", Toast.LENGTH_SHORT).show());
            return;
        }
        executor.execute(() -> {
            try {
                int len = (int) Math.min(CHUNK, file.length() - start);
                byte[] buf = new byte[len];
                try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
                    raf.seek(start);
                    raf.readFully(buf, 0, len);
                }
                final byte[] result = buf;
                runOnUiThread(() -> {
                    offset = start;
                    buffer = result;
                    renderHex();
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "读取失败: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void renderHex() {
        if (buffer == null) return;
        hexGrid.removeAllViews();
        StringBuilder ascii = new StringBuilder();

        for (int row = 0; row * BYTES_ROW < buffer.length; row++) {
            int rowStart = row * BYTES_ROW;
            LinearLayout rowView = new LinearLayout(this);
            rowView.setOrientation(LinearLayout.HORIZONTAL);

            // Offset label
            TextView offLbl = new TextView(this);
            offLbl.setTypeface(Typeface.MONOSPACE);
            offLbl.setTextSize(12);
            offLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            offLbl.setText(String.format("%08X  ", offset + rowStart));
            offLbl.setPadding(dp(4), 0, dp(8), 0);
            rowView.addView(offLbl);

            // Hex bytes
            for (int col = 0; col < BYTES_ROW && rowStart + col < buffer.length; col++) {
                final int byteIdx = rowStart + col;
                final byte b = buffer[byteIdx];
                TextView cell = new TextView(this);
                cell.setTypeface(Typeface.MONOSPACE);
                cell.setTextSize(13);
                cell.setText(String.format("%02X", b & 0xFF));
                cell.setPadding(dp(2), dp(2), dp(2), dp(2));
                cell.setTextColor(b == 0 ? ThemeManager.colorOnSurfaceVariant(this)
                        : (b < 0x20 || b > 0x7E) ? Color.parseColor("#F0A000")
                        : ThemeManager.colorOnSurface(this));
                cell.setOnClickListener(v -> editByte(byteIdx, b));
                rowView.addView(cell);
                // Space every 8
                if (col == 7) {
                    TextView sp = new TextView(this); sp.setText(" "); rowView.addView(sp);
                }
            }
            hexGrid.addView(rowView);

            // ASCII column
            for (int col = 0; col < BYTES_ROW; col++) {
                if (rowStart + col >= buffer.length) { ascii.append(' '); continue; }
                byte b = buffer[rowStart + col];
                ascii.append((b >= 0x20 && b <= 0x7E) ? (char) b : '.');
            }
            ascii.append('\n');
        }

        asciiView.setText(ascii.toString());
        offsetBar.setText(String.format("文件: %s  偏移: 0x%X (%d)  大小: %d 字节",
                file.getName(), offset, offset, file.length()));
    }

    private void editByte(int idx, byte current) {
        EditText et = new EditText(this);
        et.setHint("00-FF");
        et.setText(String.format("%02X", current & 0xFF));
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        new AlertDialog.Builder(this)
            .setTitle("编辑字节 [偏移 0x" + String.format("%X", offset + idx) + "]")
            .setView(et)
            .setPositiveButton("确定", (d, w) -> {
                try {
                    int val = Integer.parseInt(et.getText().toString().trim(), 16);
                    if (val < 0 || val > 0xFF) { Toast.makeText(this, "值超出范围", Toast.LENGTH_SHORT).show(); return; }
                    buffer[idx] = (byte) val;
                    isDirty = true;
                    renderHex();
                } catch (NumberFormatException e) {
                    Toast.makeText(this, "无效的十六进制值", Toast.LENGTH_SHORT).show();
                }
            })
            .setNegativeButton("取消", null).show();
    }

    private void saveChanges() {
        if (!ensureFileLoaded()) return;
        if (!isDirty) { Toast.makeText(this, "无更改", Toast.LENGTH_SHORT).show(); return; }
        executor.execute(() -> {
            try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
                raf.seek(offset);
                raf.write(buffer);
                runOnUiThread(() -> { isDirty = false; Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show(); });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "保存失败: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void showSearchDialog() {
        EditText et = new EditText(this);
        et.setHint("十六进制序列, 如: 4D 5A 90");
        new AlertDialog.Builder(this)
            .setTitle("搜索字节序列")
            .setView(et)
            .setPositiveButton("搜索", (d, w) -> searchHex(et.getText().toString().trim()))
            .setNegativeButton("取消", null).show();
    }

    private void searchHex(String hexStr) {
        executor.execute(() -> {
            try {
                String[] parts = hexStr.split("\\s+");
                byte[] pattern = new byte[parts.length];
                for (int i = 0; i < parts.length; i++) pattern[i] = (byte) Integer.parseInt(parts[i], 16);

                try (FileInputStream fis = new FileInputStream(file)) {
                    byte[] fileData = new byte[(int) file.length()];
                    fis.read(fileData);
                    for (int i = 0; i <= fileData.length - pattern.length; i++) {
                        boolean match = true;
                        for (int j = 0; j < pattern.length; j++) {
                            if (fileData[i + j] != pattern[j]) { match = false; break; }
                        }
                        if (match) {
                            final int found = i;
                            runOnUiThread(() -> {
                                Toast.makeText(this, "找到: 偏移 0x" + String.format("%X", found), Toast.LENGTH_LONG).show();
                                loadChunk((found / CHUNK) * CHUNK);
                            });
                            return;
                        }
                    }
                }
                runOnUiThread(() -> Toast.makeText(this, "未找到", Toast.LENGTH_SHORT).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "搜索失败: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void showJumpDialog() {
        EditText et = new EditText(this);
        et.setHint("十六进制偏移, 如: 1A2B");
        new AlertDialog.Builder(this)
            .setTitle("跳转到偏移")
            .setView(et)
            .setPositiveButton("跳转", (d, w) -> {
                try {
                    long jump = Long.parseLong(et.getText().toString().trim(), 16);
                    if (jump >= 0 && jump < file.length()) loadChunk((int) ((jump / CHUNK) * CHUNK));
                    else Toast.makeText(this, "偏移超出范围", Toast.LENGTH_SHORT).show();
                } catch (NumberFormatException e) {
                    Toast.makeText(this, "无效偏移", Toast.LENGTH_SHORT).show();
                }
            })
            .setNegativeButton("取消", null).show();
    }

    private void confirmClose() {
        if (!isDirty) { finish(); return; }
        new AlertDialog.Builder(this)
            .setTitle("未保存的修改")
            .setMessage("是否保存修改？")
            .setPositiveButton("保存", (d, w) -> { saveChanges(); finish(); })
            .setNegativeButton("放弃", (d, w) -> finish())
            .setNeutralButton("取消", null).show();
    }

    private Button iconBtn(String t) {
        Button b = new Button(this);
        b.setText(t); b.setTextSize(18);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setTextColor(ThemeManager.colorOnSurface(this));
        b.setPadding(0,0,0,0); b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }
    private boolean ensureFileLoaded() {
        if (file != null && file.exists()) return true;
        Toast.makeText(this, "请先打开一个文件", Toast.LENGTH_SHORT).show();
        showOpenFileDialog();
        return false;
    }
    private void showOpenFileDialog() {
        EditText et = new EditText(this);
        et.setHint("输入文件完整路径");
        if (filePath != null) et.setText(filePath);
        new AlertDialog.Builder(this)
                .setTitle("打开文件")
                .setView(et)
                .setPositiveButton("打开", (d, w) -> {
                    String path = et.getText().toString().trim();
                    if (path.isEmpty()) {
                        Toast.makeText(this, "路径不能为空", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    File target = new File(path);
                    if (!target.exists() || target.isDirectory()) {
                        Toast.makeText(this, "文件不存在", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    filePath = path;
                    file = target;
                    offset = 0;
                    buffer = null;
                    isDirty = false;
                    setTitle(file.getName());
                    loadChunk(0);
                })
                .setNegativeButton("取消", (d, w) -> {
                    if (file == null) finish();
                })
                .setCancelable(file != null)
                .show();
    }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w,h); }

    @Override public void onBackPressed() { confirmClose(); }
    @Override protected void onDestroy() { super.onDestroy(); executor.shutdownNow(); }
}
