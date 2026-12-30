package com.filemanager.activities;
import com.filemanager.utils.FileUtils;

import android.content.*;
import android.graphics.Color;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.utils.*;

import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/**
 * GlobalSearchActivity — 全局递归文件搜索
 * 支持: 名称搜索、正则、大小过滤、类型过滤、修改时间过滤
 */
public class GlobalSearchActivity extends AppCompatActivity {

    private EditText queryField;
    private LinearLayout resultsLayout;
    private ScrollView scrollView;
    private TextView statusLbl;
    private ProgressBar searchProgress;
    private CheckBox regexCb, caseCb;
    private Spinner typeSpinner, sizeSpinner, dateSpinner;
    private Button searchBtn, stopBtn;

    private String searchRoot;
    private ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile boolean searching = false;
    private volatile boolean stopSearch = false;
    private Handler mainHandler = new Handler(Looper.getMainLooper());
    private int resultCount = 0;

    private static final String[] TYPE_OPTS  = {"所有类型", "文件夹", "图片", "视频", "音频", "文档", "代码", "APK", "压缩包"};
    private static final String[] SIZE_OPTS  = {"不限大小", "< 100 KB", "100KB-1MB", "1MB-100MB", "> 100 MB"};
    private static final String[] DATE_OPTS  = {"不限时间", "今天", "本周", "本月", "今年"};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        searchRoot = getIntent() != null
                ? getIntent().getStringExtra("root") : FileUtils.getStorageRoot();
        if (searchRoot == null) searchRoot = FileUtils.getStorageRoot();
        buildUI();
    }

    private void buildUI() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.colorSurface(this));
        setContentView(root);

        root.addView(buildToolbar());
        root.addView(buildSearchForm());

        statusLbl = new TextView(this);
        statusLbl.setText("输入关键词后点击搜索");
        statusLbl.setTextSize(12);
        statusLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        statusLbl.setPadding(dp(12), dp(6), dp(12), dp(6));
        statusLbl.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        root.addView(statusLbl);

        searchProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        searchProgress.setIndeterminate(true);
        searchProgress.setVisibility(View.GONE);
        root.addView(searchProgress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));

        scrollView = new ScrollView(this);
        resultsLayout = new LinearLayout(this);
        resultsLayout.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(resultsLayout);
        root.addView(scrollView, new LinearLayout.LayoutParams(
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
        bar.addView(back, lp(dp(52), dp(52)));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("🔍 全局搜索");
        title.setTextSize(17); title.setTextColor(ThemeManager.colorOnSurface(this));
        col.addView(title);
        TextView sub = new TextView(this);
        sub.setText("搜索范围: " + searchRoot);
        sub.setTextSize(11); sub.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        sub.setSingleLine(true); sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        col.addView(sub);
        bar.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        return bar;
    }

    private View buildSearchForm() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        form.setPadding(dp(12), dp(10), dp(12), dp(10));

        // Query row
        LinearLayout queryRow = new LinearLayout(this);
        queryRow.setOrientation(LinearLayout.HORIZONTAL);
        queryRow.setGravity(Gravity.CENTER_VERTICAL);

        queryField = new EditText(this);
        queryField.setHint("文件名关键词...");
        queryField.setTextColor(ThemeManager.colorOnSurface(this));
        queryField.setHintTextColor(ThemeManager.colorOnSurfaceVariant(this));
        queryField.setTextSize(15);
        queryField.setBackgroundColor(ThemeManager.colorSurface(this));
        queryField.setPadding(dp(10), dp(8), dp(10), dp(8));
        queryField.setSingleLine(true);
        queryField.setOnEditorActionListener((v, action, e) -> { startSearch(); return true; });
        queryRow.addView(queryField, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        searchBtn = new Button(this);
        searchBtn.setText("🔍");
        searchBtn.setTextSize(20); searchBtn.setBackgroundColor(ThemeManager.colorPrimary(this));
        searchBtn.setTextColor(ThemeManager.colorSurface(this));
        searchBtn.setOnClickListener(v -> startSearch());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(52), dp(44));
        slp.setMargins(dp(6), 0, 0, 0);
        queryRow.addView(searchBtn, slp);

        stopBtn = new Button(this);
        stopBtn.setText("⏹");
        stopBtn.setTextSize(18); stopBtn.setBackgroundColor(Color.parseColor("#FF5555"));
        stopBtn.setTextColor(Color.WHITE);
        stopBtn.setVisibility(View.GONE);
        stopBtn.setOnClickListener(v -> { stopSearch = true; });
        queryRow.addView(stopBtn, slp);
        form.addView(queryRow);

        // Options row 1: regex + case
        LinearLayout opt1 = new LinearLayout(this);
        opt1.setOrientation(LinearLayout.HORIZONTAL);
        opt1.setPadding(0, dp(6), 0, 0);
        opt1.setGravity(Gravity.CENTER_VERTICAL);

        regexCb = new CheckBox(this);
        regexCb.setText("正则表达式");
        regexCb.setTextColor(ThemeManager.colorOnSurface(this));
        regexCb.setTextSize(13);
        opt1.addView(regexCb);

        caseCb = new CheckBox(this);
        caseCb.setText("区分大小写");
        caseCb.setTextColor(ThemeManager.colorOnSurface(this));
        caseCb.setTextSize(13);
        caseCb.setPadding(dp(16), 0, 0, 0);
        opt1.addView(caseCb);
        form.addView(opt1);

        // Filter row
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setPadding(0, dp(6), 0, 0);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);

        typeSpinner = makeSpinner(TYPE_OPTS);
        sizeSpinner = makeSpinner(SIZE_OPTS);
        dateSpinner = makeSpinner(DATE_OPTS);

        addLabeledSpinner(filterRow, "类型:", typeSpinner);
        addLabeledSpinner(filterRow, "大小:", sizeSpinner);
        addLabeledSpinner(filterRow, "时间:", dateSpinner);
        form.addView(filterRow);

        // Search path override
        LinearLayout pathRow = new LinearLayout(this);
        pathRow.setOrientation(LinearLayout.HORIZONTAL);
        pathRow.setPadding(0, dp(6), 0, 0);
        pathRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView pathLbl = new TextView(this);
        pathLbl.setText("范围:");
        pathLbl.setTextSize(13); pathLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        pathRow.addView(pathLbl);

        EditText pathEt = new EditText(this);
        pathEt.setText(searchRoot);
        pathEt.setTextSize(12);
        pathEt.setTextColor(ThemeManager.colorOnSurface(this));
        pathEt.setBackgroundColor(ThemeManager.colorSurface(this));
        pathEt.setPadding(dp(8), dp(4), dp(8), dp(4));
        pathEt.setSingleLine(true);
        pathEt.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int st,int c,int a) {}
            public void onTextChanged(CharSequence s,int st,int b,int c) { searchRoot = s.toString().trim(); }
            public void afterTextChanged(Editable s) {}
        });
        pathRow.addView(pathEt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        form.addView(pathRow);

        return form;
    }

    private void addLabeledSpinner(LinearLayout parent, String label, Spinner spinner) {
        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        wlp.setMargins(dp(4), 0, dp(4), 0);
        wrapper.setLayoutParams(wlp);

        TextView lbl = new TextView(this);
        lbl.setText(label); lbl.setTextSize(11);
        lbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        wrapper.addView(lbl);
        wrapper.addView(spinner);
        parent.addView(wrapper);
    }

    private Spinner makeSpinner(String[] items) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        return spinner;
    }

    // ── Search ─────────────────────────────────────────────────────────────────
    private void startSearch() {
        String query = queryField.getText().toString().trim();
        if (query.isEmpty()) { toast("请输入搜索关键词"); return; }
        if (searching) return;

        resultsLayout.removeAllViews();
        resultCount = 0;
        stopSearch = false;
        searching = true;
        searchBtn.setVisibility(View.GONE);
        stopBtn.setVisibility(View.VISIBLE);
        searchProgress.setVisibility(View.VISIBLE);
        statusLbl.setText("搜索中: " + query + " ...");

        // Hide keyboard
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(queryField.getWindowToken(), 0);

        // Prepare filters
        boolean useRegex    = regexCb.isChecked();
        boolean caseSens    = caseCb.isChecked();
        int     typeFilter  = typeSpinner.getSelectedItemPosition();
        int     sizeFilter  = sizeSpinner.getSelectedItemPosition();
        int     dateFilter  = dateSpinner.getSelectedItemPosition();

        Pattern pattern = null;
        if (useRegex) {
            try { pattern = caseSens ? Pattern.compile(query) : Pattern.compile(query, Pattern.CASE_INSENSITIVE); }
            catch (Exception e) { toast("无效的正则: " + e.getMessage()); resetSearchUI(); return; }
        }
        final Pattern finalPattern = pattern;
        final String  finalQuery   = caseSens ? query : query.toLowerCase();

        executor.execute(() -> {
            searchDir(new File(searchRoot), finalQuery, finalPattern, caseSens, typeFilter, sizeFilter, dateFilter);
            mainHandler.post(() -> {
                searching = false;
                searchProgress.setVisibility(View.GONE);
                searchBtn.setVisibility(View.VISIBLE);
                stopBtn.setVisibility(View.GONE);
                statusLbl.setText(stopSearch
                        ? "搜索已停止，找到 " + resultCount + " 个结果"
                        : "搜索完成，共找到 " + resultCount + " 个结果");
            });
        });
    }

    private void searchDir(File dir, String query, Pattern pattern, boolean caseSens,
                           int typeF, int sizeF, int dateF) {
        if (stopSearch) return;
        File[] files = dir.listFiles();
        if (files == null) return;

        for (File f : files) {
            if (stopSearch) return;

            // Name match
            String name = caseSens ? f.getName() : f.getName().toLowerCase();
            boolean matched = (pattern != null) ? pattern.matcher(name).find() : name.contains(query);
            if (!matched) {
                if (f.isDirectory()) searchDir(f, query, pattern, caseSens, typeF, sizeF, dateF);
                continue;
            }

            // Type filter
            if (typeF > 0 && !matchType(f, typeF)) {
                if (f.isDirectory()) searchDir(f, query, pattern, caseSens, typeF, sizeF, dateF);
                continue;
            }

            // Size filter
            if (!f.isDirectory() && sizeF > 0 && !matchSize(f.length(), sizeF)) continue;

            // Date filter
            if (dateF > 0 && !matchDate(f.lastModified(), dateF)) continue;

            // Match!
            resultCount++;
            final File matched_file = f;
            final int count = resultCount;
            mainHandler.post(() -> addResult(matched_file, count));

            // Recurse into directories
            if (f.isDirectory()) searchDir(f, query, pattern, caseSens, typeF, sizeF, dateF);

            // Update status every 10 results
            if (resultCount % 10 == 0) {
                final int c = resultCount;
                mainHandler.post(() -> statusLbl.setText("搜索中... 已找到 " + c + " 个"));
            }
        }
    }

    private boolean matchType(File f, int typeF) {
        if (typeF == 1) return f.isDirectory();
        if (f.isDirectory()) return false;
        String ext = getExt(f.getName());
        switch (typeF) {
            case 2: return "jpg,jpeg,png,gif,bmp,webp,heic".contains(ext);
            case 3: return "mp4,mkv,avi,mov,webm,3gp,flv".contains(ext);
            case 4: return "mp3,aac,flac,ogg,wav,m4a,opus".contains(ext);
            case 5: return "txt,pdf,doc,docx,xls,xlsx,ppt,pptx,md,odt".contains(ext);
            case 6: return "java,kt,py,js,ts,cpp,c,h,gd,rs,go,lua,sh,php,rb,cs,swift".contains(ext);
            case 7: return "apk".equals(ext);
            case 8: return "zip,rar,7z,tar,gz,bz2,xz".contains(ext);
            default: return true;
        }
    }

    private boolean matchSize(long size, int sizeF) {
        switch (sizeF) {
            case 1: return size < 100 * 1024;
            case 2: return size >= 100 * 1024 && size < 1024 * 1024;
            case 3: return size >= 1024 * 1024 && size < 100L * 1024 * 1024;
            case 4: return size >= 100L * 1024 * 1024;
            default: return true;
        }
    }

    private boolean matchDate(long modified, int dateF) {
        long now = System.currentTimeMillis();
        switch (dateF) {
            case 1: return now - modified < 86400000L;            // 24h
            case 2: return now - modified < 7 * 86400000L;       // 7d
            case 3: return now - modified < 30L * 86400000L;     // 30d
            case 4: return now - modified < 365L * 86400000L;    // 1y
            default: return true;
        }
    }

    private void addResult(File f, int index) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(8), dp(12), dp(8));
        row.setBackgroundColor(index % 2 == 0
                ? ThemeManager.colorSurface(this) : ThemeManager.colorSurfaceVariant(this));
        row.setOnClickListener(v -> openFile(f));
        row.setOnLongClickListener(v -> { showFileMenu(f); return true; });

        com.filemanager.models.FileItem fi = new com.filemanager.models.FileItem(f);
        TextView iconV = new TextView(this);
        iconV.setText(fi.getEmoji());
        iconV.setTextSize(20);
        iconV.setPadding(0, 0, dp(8), 0);
        row.addView(iconV, lp(dp(32), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(this);
        name.setText(f.getName());
        name.setTextSize(14);
        name.setTextColor(ThemeManager.fileColor(this, fi.getType()));
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        col.addView(name);

        TextView path = new TextView(this);
        path.setText(f.getParent());
        path.setTextSize(11);
        path.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        path.setSingleLine(true);
        path.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        col.addView(path);

        TextView meta = new TextView(this);
        meta.setText(fi.getFormattedSize() + "  " + FileUtils.formatDate(f.lastModified()));
        meta.setTextSize(11);
        meta.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        col.addView(meta);

        resultsLayout.addView(row);
    }

    private void openFile(File f) {
        if (f.isDirectory()) {
            Intent intent = new Intent(this, MainActivity.class);
            intent.putExtra("open_path", f.getAbsolutePath());
            startActivity(intent);
            return;
        }
        try { startActivity(FileUtils.openFileIntent(this, f)); }
        catch (Exception e) { toast("无法打开此文件"); }
    }

    private void showFileMenu(File f) {
        android.widget.PopupMenu menu = new android.widget.PopupMenu(this, resultsLayout);
        menu.getMenu().add(0, 0, 0, "📂 在文件管理器中显示");
        menu.getMenu().add(0, 1, 0, "📋 复制路径");
        menu.getMenu().add(0, 2, 0, "🗑️ 删除");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 0:
                    Intent i = new Intent(this, MainActivity.class);
                    i.putExtra("open_path", f.getParent());
                    startActivity(i); break;
                case 1:
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("path", f.getAbsolutePath()));
                    toast("路径已复制"); break;
                case 2:
                    new androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle("删除文件").setMessage("确认删除 " + f.getName() + "？")
                        .setPositiveButton("删除", (d,w) -> {
                            if (FileUtils.deleteRecursive(f)) {
                                toast("已删除");
                                resultsLayout.removeAllViews();
                                startSearch();
                            } else toast("删除失败");
                        })
                        .setNegativeButton("取消", null).show(); break;
            }
            return true;
        });
        menu.show();
    }

    private void resetSearchUI() {
        searching = false;
        searchBtn.setVisibility(View.VISIBLE);
        stopBtn.setVisibility(View.GONE);
        searchProgress.setVisibility(View.GONE);
    }

    private String getExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1).toLowerCase() : "";
    }

    private Button iconBtn(String t) {
        Button b = new Button(this); b.setText(t); b.setTextSize(18);
        b.setBackgroundColor(Color.TRANSPARENT); b.setTextColor(ThemeManager.colorOnSurface(this));
        b.setPadding(0,0,0,0); b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }
    private void toast(String m)  { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }
    private int  dp(int v)        { return Math.round(v * getResources().getDisplayMetrics().density); }
    private LinearLayout.LayoutParams lp(int w,int h) { return new LinearLayout.LayoutParams(w,h); }

    @Override protected void onDestroy() { super.onDestroy(); stopSearch=true; executor.shutdownNow(); }
}
