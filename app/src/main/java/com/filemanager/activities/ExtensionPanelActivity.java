package com.filemanager.activities;
import com.filemanager.utils.FileUtils;

import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.extensions.ExtensionManager;
import com.filemanager.utils.*;

import java.io.File;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public class ExtensionPanelActivity extends AppCompatActivity
        implements ExtensionManager.ExtensionObserver {

    private ExtensionManager extManager;
    private LinearLayout tabBar, pageContainer;
    private int currentTab = 0;
    private static final String[] TABS = {"🧩 已安装", "✏️ 新建", "🤖 AI生成", "📖 帮助", "📋 日志"};

    // Log page
    private LinearLayout logList;
    private ScrollView logScroll;

    // Installed page
    private LinearLayout installedList;
    private final ExecutorService aiExecutor = Executors.newSingleThreadExecutor();

    private static final Map<String, String> AI_ENDPOINTS = new LinkedHashMap<>();
    static {
        AI_ENDPOINTS.put("deepseek-chat",     "https://api.deepseek.com/chat/completions");
        AI_ENDPOINTS.put("deepseek-reasoner", "https://api.deepseek.com/chat/completions");
        AI_ENDPOINTS.put("grok-3-mini",       "https://api.x.ai/v1/chat/completions");
        AI_ENDPOINTS.put("grok-3",            "https://api.x.ai/v1/chat/completions");
        AI_ENDPOINTS.put("gemini-2.0-flash",  "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent");
        AI_ENDPOINTS.put("gemini-2.5-pro",    "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-pro:generateContent");
        AI_ENDPOINTS.put("gpt-4o",            "https://api.openai.com/v1/chat/completions");
        AI_ENDPOINTS.put("glm-4-flash",       "https://open.bigmodel.cn/api/paas/v4/chat/completions");
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        extManager = ExtensionManager.getInstance(this);
        extManager.setObserver(this);
        buildUI();
        switchTab(0);
    }

    private void buildUI() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.colorSurface(this));
        setContentView(root);

        root.addView(buildToolbar());

        // Tab bar
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        for (int i = 0; i < TABS.length; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setText(TABS[i]); b.setTextSize(13);
            b.setBackgroundColor(Color.TRANSPARENT);
            b.setTextColor(ThemeManager.colorOnSurface(this));
            b.setTag("tab_" + i);
            b.setOnClickListener(v -> switchTab(idx));
            tabBar.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        }
        hsv.addView(tabBar);
        root.addView(hsv);

        pageContainer = new LinearLayout(this);
        pageContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(pageContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private View buildToolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorTopBar(this));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0,0,dp(8),0);
        bar.setMinimumHeight(dp(56));

        Button back = iconBtn("←");
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(52),dp(52)));

        LinearLayout col = new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this); title.setText("🧩 扩展系统");
        title.setTextSize(17); title.setTextColor(ThemeManager.colorOnSurface(this));
        col.addView(title);
        TextView sub = new TextView(this);
        sub.setText("API v4.0  |  " + extManager.getExtensions().size() + " 个扩展已安装");
        sub.setTextSize(11); sub.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        sub.setTag("subtitle");
        col.addView(sub);
        bar.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button install = new Button(this);
        install.setText("安装");
        install.setTextSize(12); install.setTextColor(ThemeManager.colorPrimary(this));
        install.setBackgroundColor(Color.TRANSPARENT);
        install.setOnClickListener(v -> showInstallDialog());
        bar.addView(install);

        return bar;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // TABS
    // ══════════════════════════════════════════════════════════════════════════
    private void switchTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < tabBar.getChildCount(); i++) {
            View v = tabBar.getChildAt(i);
            if (v instanceof Button) {
                v.setBackgroundColor(i==idx? ThemeManager.colorPrimaryContainer(this): Color.TRANSPARENT);
                ((Button)v).setTextColor(i==idx? ThemeManager.colorPrimary(this): ThemeManager.colorOnSurface(this));
            }
        }
        pageContainer.removeAllViews();
        switch (idx) {
            case 0: pageContainer.addView(buildInstalledPage()); break;
            case 1: pageContainer.addView(buildNewExtPage()); break;
            case 2: pageContainer.addView(buildAIGeneratePage()); break;
            case 3: pageContainer.addView(buildHelpPage()); break;
            case 4: pageContainer.addView(buildLogPage()); break;
        }
    }

    // ── Installed tab ──────────────────────────────────────────────────────────
    private View buildInstalledPage() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);

        ScrollView sv = new ScrollView(this);
        installedList = new LinearLayout(this);
        installedList.setOrientation(LinearLayout.VERTICAL);
        sv.addView(installedList);
        outer.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        refreshInstalledList();
        return outer;
    }

    private void refreshInstalledList() {
        if (installedList == null) return;
        installedList.removeAllViews();
        List<ExtensionManager.Extension> exts = extManager.getExtensions();

        if (exts.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无已安装扩展\n\n点击工具栏「安装」来安装 .js 扩展文件\n或在「新建」标签页创建扩展");
            empty.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(32), dp(48), dp(32), dp(48));
            empty.setTextSize(14);
            installedList.addView(empty);
            return;
        }

        for (int i = 0; i < exts.size(); i++) {
            installedList.addView(buildExtCard(exts.get(i), i));
        }
    }

    private View buildExtCard(ExtensionManager.Extension ext, int idx) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.setMargins(dp(10), dp(4), dp(10), dp(4));
        card.setLayoutParams(cardLp);

        // Header row
        LinearLayout hdrRow = new LinearLayout(this);
        hdrRow.setOrientation(LinearLayout.HORIZONTAL);
        hdrRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView iconLbl = new TextView(this);
        iconLbl.setText(ext.icon); iconLbl.setTextSize(24);
        iconLbl.setPadding(0, 0, dp(10), 0);
        hdrRow.addView(iconLbl);

        LinearLayout nameCol = new LinearLayout(this);
        nameCol.setOrientation(LinearLayout.VERTICAL);
        hdrRow.addView(nameCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView nameLbl = new TextView(this);
        nameLbl.setText(ext.name + "  v" + ext.version);
        nameLbl.setTextSize(15); nameLbl.setTextColor(ThemeManager.colorOnSurface(this));
        nameLbl.setTypeface(null, Typeface.BOLD);
        nameCol.addView(nameLbl);

        TextView authorLbl = new TextView(this);
        authorLbl.setText(ext.author.isEmpty() ? "" : "作者: " + ext.author);
        authorLbl.setTextSize(12); authorLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        nameCol.addView(authorLbl);

        // Toggle switch
        Switch toggle = new Switch(this);
        toggle.setChecked(ext.enabled);
        toggle.setOnCheckedChangeListener((btn, checked) -> extManager.setEnabled(ext.id, checked));
        hdrRow.addView(toggle);

        card.addView(hdrRow);

        // Description
        if (!ext.description.isEmpty()) {
            TextView descLbl = new TextView(this);
            descLbl.setText(ext.description);
            descLbl.setTextSize(13); descLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            descLbl.setPadding(0, dp(6), 0, dp(6));
            card.addView(descLbl);
        }

        // Action buttons
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(8), 0, 0);

        Button settingsBtn = new Button(this);
        settingsBtn.setText("⚙️ 设置");
        settingsBtn.setTextSize(12); settingsBtn.setTextColor(ThemeManager.colorPrimary(this));
        settingsBtn.setBackgroundColor(Color.TRANSPARENT);
        settingsBtn.setOnClickListener(v -> showExtSettings(ext));
        actions.addView(settingsBtn);

        Button pageBtn = new Button(this);
        pageBtn.setText("🖥️ 界面");
        pageBtn.setTextSize(12); pageBtn.setTextColor(ThemeManager.colorPrimary(this));
        pageBtn.setBackgroundColor(Color.TRANSPARENT);
        pageBtn.setOnClickListener(v -> openExtPage(ext.id));
        actions.addView(pageBtn);

        Button logsBtn = new Button(this);
        logsBtn.setText("📋 日志");
        logsBtn.setTextSize(12); logsBtn.setTextColor(ThemeManager.colorPrimary(this));
        logsBtn.setBackgroundColor(Color.TRANSPARENT);
        logsBtn.setOnClickListener(v -> switchTab(4));
        actions.addView(logsBtn);

        View spacer = new View(this);
        actions.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        Button deleteBtn = new Button(this);
        deleteBtn.setText("🗑️ 删除");
        deleteBtn.setTextSize(12); deleteBtn.setTextColor(Color.parseColor("#FF5555"));
        deleteBtn.setBackgroundColor(Color.TRANSPARENT);
        deleteBtn.setOnClickListener(v -> confirmDelete(ext));
        actions.addView(deleteBtn);

        card.addView(actions);
        return card;
    }

    private void showExtSettings(ExtensionManager.Extension ext) {
        ScrollView sv = new ScrollView(this);
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(16), dp(8), dp(16), dp(8));
        sv.addView(ll);

        Map<String, View> controls = new LinkedHashMap<>();
        Map<String, String> types = new LinkedHashMap<>();
        try {
            JSONArray schema = new JSONArray(ext.settingsSchemaJson == null ? "[]" : ext.settingsSchemaJson);
            for (int i = 0; i < schema.length(); i++) {
                JSONObject item = schema.getJSONObject(i);
                String key = item.optString("key");
                if (key.isEmpty()) continue;
                String type = item.optString("type", "text");
                types.put(key, type);
                addSettingControl(ll, ext.id, item, controls);
            }
        } catch (Exception e) {
            addSettingsHint(ll, "设置 schema 解析失败: " + e.getMessage());
        }

        addSettingsHint(ll, "高级设置");
        EditText keyEt = new EditText(this); keyEt.setHint("自定义 Key");
        styleInput(keyEt); ll.addView(keyEt);
        EditText valEt = new EditText(this); valEt.setHint("自定义 Value");
        styleInput(valEt); ll.addView(valEt);

        Map<String, Object> current = extManager.getSettingsSnapshot(ext.id);
        TextView currentLbl = new TextView(this);
        currentLbl.setText("当前设置:\n" + (current.isEmpty() ? "(无)" : current.toString()));
        currentLbl.setTextSize(12); currentLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        currentLbl.setPadding(0, dp(8), 0, 0);
        ll.addView(currentLbl);

        new AlertDialog.Builder(this)
            .setTitle(ext.icon + " " + ext.name + " 设置")
            .setView(sv)
            .setPositiveButton("保存", (d,w) -> {
                for (Map.Entry<String, View> entry : controls.entrySet()) {
                    extManager.api_set_setting(ext.id, entry.getKey(),
                            readSettingValue(entry.getValue(), types.get(entry.getKey())));
                }
                String k = keyEt.getText().toString().trim();
                String v = valEt.getText().toString().trim();
                if (!k.isEmpty()) extManager.api_set_setting(ext.id, k, v);
                Toast.makeText(this, "设置已保存，重新启用扩展后生效", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("关闭", null).show();
    }

    private void addSettingControl(LinearLayout parent, String extId, JSONObject item, Map<String, View> controls) {
        String key = item.optString("key");
        String label = item.optString("label", key);
        String type = item.optString("type", "text");
        Object defaultVal = item.opt("default");
        Object value = extManager.api_get_setting(extId, key, defaultVal);

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextSize(13);
        lbl.setTextColor(ThemeManager.colorOnSurface(this));
        lbl.setPadding(0, dp(8), 0, dp(2));
        parent.addView(lbl);

        if ("boolean".equals(type)) {
            Switch sw = new Switch(this);
            sw.setText(item.optString("description", ""));
            sw.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            sw.setChecked(Boolean.parseBoolean(String.valueOf(value)));
            parent.addView(sw);
            controls.put(key, sw);
        } else if ("select".equals(type)) {
            Spinner sp = new Spinner(this);
            List<String> opts = new ArrayList<>();
            JSONArray arr = item.optJSONArray("options");
            if (arr != null) for (int i = 0; i < arr.length(); i++) opts.add(arr.optString(i));
            if (opts.isEmpty()) opts.add(String.valueOf(value == null ? "" : value));
            sp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, opts));
            int idx = Math.max(0, opts.indexOf(String.valueOf(value)));
            sp.setSelection(idx);
            parent.addView(sp);
            controls.put(key, sp);
        } else {
            EditText et = new EditText(this);
            et.setSingleLine(!"textarea".equals(type));
            et.setText(value == null ? "" : String.valueOf(value));
            et.setHint(item.optString("placeholder", ""));
            styleInput(et);
            parent.addView(et);
            controls.put(key, et);
        }
        String desc = item.optString("description", "");
        if (!desc.isEmpty()) addSettingsHint(parent, desc);
    }

    private Object readSettingValue(View view, String type) {
        if (view instanceof Switch) return ((Switch) view).isChecked();
        if (view instanceof Spinner) return String.valueOf(((Spinner) view).getSelectedItem());
        String text = view instanceof EditText ? ((EditText) view).getText().toString() : "";
        if ("number".equals(type)) {
            try { return Double.parseDouble(text); } catch (Exception ignored) { return 0; }
        }
        return text;
    }

    private void addSettingsHint(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        tv.setPadding(0, dp(4), 0, dp(4));
        parent.addView(tv);
    }

    private void confirmDelete(ExtensionManager.Extension ext) {
        new AlertDialog.Builder(this)
            .setTitle("删除扩展")
            .setMessage("确认删除「" + ext.name + "」？此操作不可撤销。")
            .setPositiveButton("删除", (d,w) -> {
                extManager.removeExtension(ext.id);
                refreshInstalledList();
                Toast.makeText(this, "已删除: " + ext.name, Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("取消", null).show();
    }

    // ── New Extension tab ──────────────────────────────────────────────────────
    private View buildNewExtPage() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(12), dp(8), dp(12), dp(8));

        TextView info = new TextView(this);
        info.setText("📝 创建新扩展\n编写 JavaScript 扩展代码，使用 // @hook 声明要监听的钩子。");
        info.setTextSize(13); info.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        info.setPadding(0, 0, 0, dp(8));
        outer.addView(info);

        // Template selector
        TextView tmplLbl = new TextView(this);
        tmplLbl.setText("选择模板:");
        tmplLbl.setTextSize(13); tmplLbl.setTextColor(ThemeManager.colorOnSurface(this));
        outer.addView(tmplLbl);

        LinearLayout tmplRow = new LinearLayout(this);
        tmplRow.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView tmplScroll = new HorizontalScrollView(this);
        tmplScroll.setHorizontalScrollBarEnabled(false);
        String[][] templates = {
            {"空白", TEMPLATE_BLANK},
            {"文件日志", TEMPLATE_FILE_LOGGER},
            {"快捷导航", TEMPLATE_QUICK_NAV},
            {"统计", TEMPLATE_STATS},
            {"界面/API", TEMPLATE_UI_API},
            {"设置面板", TEMPLATE_SETTINGS},
            {"路径工具", TEMPLATE_PATH_TOOLS},
            {"文件清单", TEMPLATE_DIR_INDEX},
            {"类型统计", TEMPLATE_TYPE_STATS},
            {"目录快照", TEMPLATE_DIR_SNAPSHOT},
            {"搜索面板", TEMPLATE_SEARCH_PANEL},
            {"广播演示", TEMPLATE_BROADCAST_DEMO},
        };
        EditText codeEdit = new EditText(this);
        codeEdit.setTypeface(Typeface.MONOSPACE);
        codeEdit.setTextSize(12);
        codeEdit.setTextColor(ThemeManager.colorOnSurface(this));
        codeEdit.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        codeEdit.setPadding(dp(8), dp(8), dp(8), dp(8));
        codeEdit.setGravity(Gravity.TOP | Gravity.START);
        codeEdit.setText(TEMPLATE_BLANK);

        for (String[] tmpl : templates) {
            Button b = new Button(this);
            b.setText(tmpl[0]); b.setTextSize(11);
            b.setTextColor(ThemeManager.colorPrimary(this));
            b.setBackgroundColor(ThemeManager.colorPrimaryContainer(this));
            b.setPadding(dp(8), dp(4), dp(8), dp(4));
            b.setMinWidth(0); b.setMinimumWidth(0);
            final String code = tmpl[1];
            b.setOnClickListener(v -> codeEdit.setText(code));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
            lp.setMargins(0, 0, dp(6), 0);
            tmplRow.addView(b, lp);
        }
        tmplScroll.addView(tmplRow);
        outer.addView(tmplScroll);

        // Filename
        EditText filenameEt = new EditText(this);
        filenameEt.setHint("文件名 (如: my_extension.js)");
        styleInput(filenameEt);
        filenameEt.setText("my_extension.js");
        outer.addView(filenameEt);

        // Code editor
        ScrollView sv = new ScrollView(this);
        sv.addView(codeEdit, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        outer.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Actions
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(8), 0, 0);

        Button saveBtn = new Button(this);
        saveBtn.setText("💾 保存并安装");
        saveBtn.setTextSize(14); saveBtn.setTextColor(ThemeManager.colorSurface(this));
        saveBtn.setBackgroundColor(ThemeManager.colorPrimary(this));
        saveBtn.setOnClickListener(v -> saveAndInstall(
            filenameEt.getText().toString().trim(), codeEdit.getText().toString()));
        actions.addView(saveBtn, new LinearLayout.LayoutParams(0, dp(44), 1f));

        outer.addView(actions);
        return outer;
    }

    private void saveAndInstall(String filename, String code) {
        code = cleanGeneratedExtensionCode(code);
        String validationError = validateExtensionCode(code);
        if (validationError != null) {
            Toast.makeText(this, "❌ 扩展代码无效: " + validationError, Toast.LENGTH_LONG).show();
            return;
        }
        filename = normalizeExtensionFilename(filename, code);
        try {
            File tempFile = new File(getCacheDir(), filename);
            FileUtils.writeText(tempFile, code);
            extManager.installExtension(tempFile, new ExtensionManager.InstallCallback() {
                public void onSuccess(ExtensionManager.Extension ext) {
                    Toast.makeText(ExtensionPanelActivity.this, "✅ 已安装: " + ext.name, Toast.LENGTH_SHORT).show();
                    refreshInstalledList();
                    switchTab(0);
                }
                public void onError(String error) {
                    Toast.makeText(ExtensionPanelActivity.this, "❌ 安装失败: " + error, Toast.LENGTH_LONG).show();
                }
            });
        } catch (Exception e) {
            Toast.makeText(this, "❌ 错误: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private String cleanGeneratedExtensionCode(String raw) {
        if (raw == null) return "";
        String code = raw.replace("\uFEFF", "").trim();
        String fenced = extractFirstCodeFence(code);
        if (!fenced.isEmpty()) code = fenced.trim();

        int metaStart = findMetadataCommentStart(code);
        if (metaStart > 0) code = code.substring(metaStart).trim();
        if (code.endsWith("```")) code = code.substring(0, code.lastIndexOf("```")).trim();
        return code;
    }

    private String extractFirstCodeFence(String text) {
        int fenceStart = text.indexOf("```");
        if (fenceStart < 0) return "";
        int bodyStart = text.indexOf('\n', fenceStart + 3);
        if (bodyStart < 0) return "";
        int fenceEnd = text.indexOf("```", bodyStart + 1);
        if (fenceEnd < 0) return "";
        return text.substring(bodyStart + 1, fenceEnd);
    }

    private String validateExtensionCode(String code) {
        if (code == null || code.trim().isEmpty()) return "代码为空";
        String json = extractMetadataJson(code);
        if (json == null) return "缺少文件开头的 JSON 元数据注释块";
        try {
            JSONObject obj = new JSONObject(json);
            if (obj.optString("id", "").trim().isEmpty()) return "元数据缺少 id";
            if (obj.optString("name", "").trim().isEmpty()) return "元数据缺少 name";
        } catch (Exception e) {
            return "元数据 JSON 解析失败: " + e.getMessage();
        }
        return null;
    }

    private String extractMetadataJson(String code) {
        int start = findMetadataCommentStart(code);
        int end = start >= 0 ? code.indexOf("*/", start) : -1;
        if (start < 0 || end <= start) return null;
        return code.substring(start + 2, end).trim();
    }

    private int findMetadataCommentStart(String code) {
        int start = code.indexOf("/*");
        while (start >= 0) {
            int end = code.indexOf("*/", start + 2);
            if (end > start && code.substring(start + 2, end).trim().startsWith("{")) return start;
            start = code.indexOf("/*", start + 2);
        }
        return -1;
    }

    private String normalizeExtensionFilename(String filename, String code) {
        String safe = filename == null ? "" : filename.trim().replace('\\', '/');
        int slash = safe.lastIndexOf('/');
        if (slash >= 0) safe = safe.substring(slash + 1);
        if (safe.isEmpty()) safe = extractIdFromCode(code) + ".js";
        if (!safe.toLowerCase(Locale.US).endsWith(".js")) safe += ".js";
        safe = safe.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safe.equals(".js") || safe.startsWith(".")) safe = "extension_" + System.currentTimeMillis() + ".js";
        return safe;
    }

    // ── AI Generate tab ────────────────────────────────────────────────────────
    private View buildAIGeneratePage() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(12), dp(8), dp(12), dp(8));

        // Header info
        String model = Prefs.getAIModel(this);
        String provider = getAIProvider(model);
        String apiKey = Prefs.getAIKey(this, provider);
        boolean hasKey = apiKey != null && !apiKey.isEmpty();

        TextView infoTv = new TextView(this);
        infoTv.setText("🤖 AI 生成扩展\n当前模型: " + model + (hasKey ? " ✅" : " ❌ (未配置API Key)"));
        infoTv.setTextSize(13);
        infoTv.setTextColor(hasKey ? ThemeManager.colorOnSurfaceVariant(this) : Color.parseColor("#FF7043"));
        infoTv.setPadding(0, 0, 0, dp(8));
        outer.addView(infoTv);

        if (!hasKey) {
            Button goSettings = new Button(this);
            goSettings.setText("⚙️ 前往 AI 设置配置 API Key");
            goSettings.setTextSize(13);
            goSettings.setTextColor(ThemeManager.colorPrimary(this));
            goSettings.setBackgroundColor(ThemeManager.colorPrimaryContainer(this));
            goSettings.setOnClickListener(v -> {
                android.content.Intent i = new android.content.Intent(this,
                        com.filemanager.activities.SettingsActivity.class);
                i.putExtra("tab", 3);
                startActivity(i);
            });
            outer.addView(goSettings, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sp.setMargins(0, dp(8), 0, 0);
            outer.getChildAt(outer.getChildCount() - 1).setLayoutParams(sp);
        }

        // Prompt input label
        TextView promptLbl = new TextView(this);
        promptLbl.setText("描述你想要的扩展功能:");
        promptLbl.setTextSize(13);
        promptLbl.setTextColor(ThemeManager.colorOnSurface(this));
        promptLbl.setPadding(0, dp(8), 0, dp(4));
        outer.addView(promptLbl);

        // Prompt suggestion chips
        LinearLayout chipsRow = new LinearLayout(this);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView chipsScroll = new HorizontalScrollView(this);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        String[] suggestions = {
            "记录所有文件操作到日志",
            "右键菜单添加复制路径",
            "定时清理缓存目录",
            "统计目录文件类型分布",
            "监听剪贴板自动保存文本"
        };

        EditText promptEt = new EditText(this);
        promptEt.setHint("例如: 监听文件操作并记录到存储根目录的 file_log.txt");
        styleInput(promptEt);
        promptEt.setMinLines(3);
        promptEt.setMaxLines(6);
        promptEt.setGravity(Gravity.TOP | Gravity.START);

        for (String s : suggestions) {
            Button chip = new Button(this);
            chip.setText(s);
            chip.setTextSize(11);
            chip.setTextColor(ThemeManager.colorOnSurface(this));
            chip.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
            chip.setPadding(dp(8), dp(2), dp(8), dp(2));
            chip.setMinWidth(0); chip.setMinimumWidth(0);
            chip.setOnClickListener(v -> promptEt.setText(s));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            lp.setMargins(0, 0, dp(6), 0);
            chipsRow.addView(chip, lp);
        }
        chipsScroll.addView(chipsRow);
        outer.addView(chipsScroll);

        outer.addView(promptEt);

        // Generated code editor (hidden initially)
        TextView codeLbl = new TextView(this);
        codeLbl.setText("生成的代码 (可编辑后安装):");
        codeLbl.setTextSize(13);
        codeLbl.setTextColor(ThemeManager.colorOnSurface(this));
        codeLbl.setPadding(0, dp(10), 0, dp(4));
        codeLbl.setVisibility(View.GONE);

        EditText codeEdit = new EditText(this);
        codeEdit.setTypeface(Typeface.MONOSPACE);
        codeEdit.setTextSize(11);
        codeEdit.setTextColor(ThemeManager.colorOnSurface(this));
        codeEdit.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        codeEdit.setPadding(dp(8), dp(8), dp(8), dp(8));
        codeEdit.setGravity(Gravity.TOP | Gravity.START);
        codeEdit.setVisibility(View.GONE);
        ScrollView codeSv = new ScrollView(this);
        codeSv.addView(codeEdit, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        codeSv.setVisibility(View.GONE);
        outer.addView(codeLbl);
        outer.addView(codeSv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Status text
        TextView statusTv = new TextView(this);
        statusTv.setText("");
        statusTv.setTextSize(12);
        statusTv.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        statusTv.setPadding(0, dp(4), 0, 0);
        outer.addView(statusTv);

        // Filename input (shown after generation)
        EditText filenameEt = new EditText(this);
        filenameEt.setHint("文件名 (如: my_extension.js)");
        styleInput(filenameEt);
        filenameEt.setVisibility(View.GONE);
        outer.addView(filenameEt);

        // Action buttons row
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(8), 0, 0);

        Button genBtn = new Button(this);
        genBtn.setText("✨ 生成扩展");
        genBtn.setTextSize(14);
        genBtn.setTextColor(ThemeManager.colorSurface(this));
        genBtn.setBackgroundColor(ThemeManager.colorPrimary(this));
        actions.addView(genBtn, new LinearLayout.LayoutParams(0, dp(44), 1f));

        Button installBtn = new Button(this);
        installBtn.setText("💾 安装");
        installBtn.setTextSize(14);
        installBtn.setTextColor(ThemeManager.colorSurface(this));
        installBtn.setBackgroundColor(Color.parseColor("#4CAF50"));
        installBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams installLp = new LinearLayout.LayoutParams(0, dp(44), 0.6f);
        installLp.setMargins(dp(8), 0, 0, 0);
        actions.addView(installBtn, installLp);

        outer.addView(actions);

        // ── Button logic ───────────────────────────────────────────────────────
        genBtn.setOnClickListener(v -> {
            String prompt = promptEt.getText().toString().trim();
            if (prompt.isEmpty()) {
                Toast.makeText(this, "请先描述你想要的扩展功能", Toast.LENGTH_SHORT).show();
                return;
            }
            String curModel = Prefs.getAIModel(this);
            String curProvider = getAIProvider(curModel);
            String curKey = Prefs.getAIKey(this, curProvider);
            if (curKey == null || curKey.isEmpty()) {
                Toast.makeText(this, "❌ 未配置 " + curProvider + " 的 API Key，请前往设置", Toast.LENGTH_LONG).show();
                return;
            }

            genBtn.setEnabled(false);
            genBtn.setText("⏳ 生成中...");
            statusTv.setText("正在调用 " + curModel + " 生成扩展代码...");
            codeSv.setVisibility(View.GONE);
            codeLbl.setVisibility(View.GONE);
            installBtn.setVisibility(View.GONE);
            filenameEt.setVisibility(View.GONE);

            aiExecutor.execute(() -> {
                try {
                    String code = cleanGeneratedExtensionCode(callAIGenerateExtension(curModel, curKey, prompt));
                    String validationError = validateExtensionCode(code);
                    runOnUiThread(() -> {
                        codeEdit.setText(code);
                        codeLbl.setVisibility(View.VISIBLE);
                        codeSv.setVisibility(View.VISIBLE);
                        filenameEt.setVisibility(View.VISIBLE);
                        // Auto-suggest filename from generated id
                        String suggestedName = extractIdFromCode(code);
                        filenameEt.setText(suggestedName + ".js");
                        installBtn.setVisibility(View.VISIBLE);
                        statusTv.setText(validationError == null
                                ? "✅ 生成完成！可在上方编辑代码后安装。"
                                : "⚠️ 生成完成，但需要修正: " + validationError);
                        genBtn.setEnabled(true);
                        genBtn.setText("✨ 重新生成");
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        statusTv.setText("❌ 生成失败: " + e.getMessage());
                        genBtn.setEnabled(true);
                        genBtn.setText("✨ 生成扩展");
                    });
                }
            });
        });

        installBtn.setOnClickListener(v -> {
            String code = cleanGeneratedExtensionCode(codeEdit.getText().toString());
            codeEdit.setText(code);
            String fname = filenameEt.getText().toString().trim();
            saveAndInstall(fname, code);
        });

        return outer;
    }

    // ── AI call for extension generation ──────────────────────────────────────
    private static final String AI_EXT_SYSTEM_PROMPT =
        "你是一个专门为 FileManagerPro Android 应用生成 JavaScript 扩展的 AI 助手。\n" +
        "用户描述想要的功能，你需要生成完整、可运行的扩展 .js 文件代码。\n\n" +
        "【扩展格式规范】\n" +
        "文件开头必须有 JSON 元数据注释块，然后用 // @hook 声明要监听的钩子，再实现函数：\n\n" +
        "/* {\n" +
        "  \"id\": \"unique_snake_case_id\",\n" +
        "  \"name\": \"扩展名称\",\n" +
        "  \"version\": \"1.0\",\n" +
        "  \"description\": \"扩展功能描述\",\n" +
        "  \"author\": \"AI生成\",\n" +
        "  \"icon\": \"🧩\",\n" +
        "  \"settings\": [\n" +
        "    {\"key\":\"key_name\",\"label\":\"显示名\",\"type\":\"boolean|text|number|select\",\"default\":true}\n" +
        "  ]\n" +
        "} */\n\n" +
        "// @hook on_dir_change\n" +
        "function on_dir_change(path) { ... }\n\n" +
        "【可用钩子 (30+)】\n" +
        "文件操作: on_file_open(path), on_file_save(path,content), on_file_created(path),\n" +
        "  on_file_deleted(path), on_file_renamed(old,new), on_file_copy(src,dst),\n" +
        "  on_file_move(src,dst), on_file_paste(dir,dst), on_file_shared(path),\n" +
        "  on_file_properties(path), on_archive_created(path,count)\n" +
        "导航/列表: on_dir_change(path), on_dir_reload(path,count), on_search(query,path),\n" +
        "  on_search_results(query,count), on_selection_changed(paths[]),\n" +
        "  on_view_mode_changed(mode), on_sort_changed(key,asc)\n" +
        "应用生命周期: on_app_ready(), on_app_pause(), on_app_resume(), on_app_stop(),\n" +
        "  on_app_destroy(), on_periodic_tick(elapsed), on_theme_changed(is_dark)\n" +
        "编辑器: on_editor_ready(), on_editor_closed(path), on_editor_saved(path,content)\n" +
        "其他: on_context_menu(path,is_dir), on_tool_menu_open(path),\n" +
        "  on_terminal_command(cmd), on_broadcast(channel,data), on_open_3d_viewer(path)\n" +
        "特殊生命周期: on_extension_enabled() (安装/启用时调用，用于注册菜单/工具栏/文件处理器)\n\n" +
        "【ExtAPI 对象 - 所有 API】\n" +
        "// 文件操作\n" +
        "ExtAPI.read_file(path) → String\n" +
        "ExtAPI.write_file(path, text) → bool\n" +
        "ExtAPI.file_exists(path) → bool\n" +
        "ExtAPI.file_size(path) → long\n" +
        "ExtAPI.dir_size(path) → long\n" +
        "ExtAPI.format_size(bytes) → String\n" +
        "ExtAPI.file_info(path) → Object\n" +
        "ExtAPI.search_files(dir, q, recursive, limit) → String[]\n" +
        "ExtAPI.delete_file(path) → bool\n" +
        "ExtAPI.make_dir(path) → bool\n" +
        "ExtAPI.list_dir(path) → String[]  // 返回子项名称，使用 path + '/' + name 拼完整路径\n" +
        "ExtAPI.copy_file(src, dst) → bool\n" +
        "ExtAPI.move_file(src, dst) → bool\n" +
        "ExtAPI.file_name(path) → String\n" +
        "ExtAPI.file_ext(path) → String\n" +
        "ExtAPI.parent_dir(path) → String\n" +
        "ExtAPI.is_dir(path) → bool\n" +
        "ExtAPI.last_modified(path) → long\n" +
        "ExtAPI.abs_path(path) → String\n" +
        "ExtAPI.get_storage_root() → String\n" +
        "// UI\n" +
        "ExtAPI.show_toast(msg, duration_sec)\n" +
        "ExtAPI.show_dialog(title, message)\n" +
        "ExtAPI.log(ext_id, text, '#RRGGBB')\n" +
        "ExtAPI.get_app_info() → Object\n" +
        "// 导航\n" +
        "ExtAPI.navigate(path)\n" +
        "// 网络 (异步)\n" +
        "ExtAPI.http_get(url, function(code, body) {})\n" +
        "ExtAPI.http_post(url, body_json, function(code, body) {})\n" +
        "// 定时器\n" +
        "var id = ExtAPI.set_timer(interval_ms, function() {})\n" +
        "ExtAPI.clear_timer(id)\n" +
        "// 缓存\n" +
        "ExtAPI.cache_set(key, value, ttl_ms)  // ttl=-1永不过期\n" +
        "ExtAPI.cache_get(key) → value|null\n" +
        "ExtAPI.cache_clear(key)\n" +
        "// 广播\n" +
        "ExtAPI.broadcast(channel, data)\n" +
        "ExtAPI.subscribe(channel, function(ch, data) {})\n" +
        "// 注册\n" +
        "ExtAPI.register_context_menu(label, function(path,isDir){}, function(path,isDir){return true;})\n" +
        "ExtAPI.register_toolbar(label, icon, function(){})\n" +
        "ExtAPI.register_file_handler(['ext1','ext2'], function(path){})\n" +
        "ExtAPI.register_page('标题', renderFn)  // renderFn 返回 JSON 对象（见下方格式）\n" +
        "ExtAPI.open_page()\n" +
        "// 设置\n" +
        "ExtAPI.get_setting(ext_id, key, default)\n" +
        "ExtAPI.set_setting(ext_id, key, value)\n" +
        "ExtAPI.get_settings_schema(ext_id)\n\n" +
        "【★ 独立界面 register_page 的 render 函数返回格式（重要！）】\n" +
        "界面现在是原生 Android UI，render 函数必须返回如下 JSON 对象（不是 HTML 字符串）：\n\n" +
        "function renderMyPage() {\n" +
        "  var root = ExtAPI.get_storage_root();\n" +
        "  var files = ExtAPI.list_dir(root);\n" +
        "  return {\n" +
        "    sections: [\n" +
        "      // ─ info: 信息块（标题+描述）\n" +
        "      {type:'info', title:'文件统计', desc:'存储根目录共 '+files.length+' 项'},\n\n" +
        "      // ─ card: 操作卡片（带按钮）\n" +
        "      {type:'card', title:'清理操作', desc:'清理临时文件和缓存',\n" +
        "       buttons:[\n" +
        "         {label:'🧹 立即清理', fn:'doClean', args:[], style:'primary'},\n" +
        "         {label:'📋 查看日志', fn:'showLog', style:'secondary'}\n" +
        "       ]},\n\n" +
        "      // ─ input: 输入框（key 用于保留用户输入，fn 调用时会附带 inputState）\n" +
        "      {type:'input', label:'目标目录:', key:'targetDir',\n" +
        "       value:root+'/Download', hint:'输入路径...'},\n\n" +
        "      // ─ actions: 独立按钮行\n" +
        "      {type:'actions', buttons:[\n" +
        "         {label:'✅ 确认', fn:'doAction', args:['confirm'], style:'primary'},\n" +
        "         {label:'❌ 取消', fn:'doCancel', style:'danger'}\n" +
        "      ]},\n\n" +
        "      // ─ list: 条目列表（fn 为点击回调，args 是传入的参数）\n" +
        "      {type:'list', title:'文件列表', items: files.slice(0,20).map(function(name){\n" +
        "         var fullPath = root + '/' + name;\n" +
        "         return {label:name, sub:ExtAPI.format_size(ExtAPI.file_size(fullPath)),\n" +
        "                 icon: ExtAPI.is_dir(fullPath)?'📁':'📄', fn:'openFile', args:[fullPath]};\n" +
        "       })},\n\n" +
        "      // ─ text: 文本/代码块\n" +
        "      {type:'text', content:'操作结果...', mono:true},\n\n" +
        "      // ─ divider: 分割线\n" +
        "      {type:'divider'}\n" +
        "    ]\n" +
        "  };\n" +
        "}\n\n" +
        "【操作函数的返回值（控制界面响应）】\n" +
        "操作函数（fn 指向的函数）收到的最后一个参数是 inputState（所有输入框当前值）。\n" +
        "返回值控制界面行为：\n" +
        "  {refresh:true}              → 重新调用 render 刷新整个界面\n" +
        "  {toast:'操作成功'}           → 显示 Toast 提示\n" +
        "  {status:'处理中...'}         → 更新顶部状态栏\n" +
        "  {dialog:{title:'T',message:'M'}} → 弹出原生对话框\n" +
        "  {error:'错误信息'}           → 显示错误提示\n" +
        "  {sections:[...]}             → 直接渲染新的 section 列表（不重新调 render）\n" +
        "  null/undefined              → 不做任何界面操作\n\n" +
        "示例操作函数：\n" +
        "function doClean(inputState) {\n" +
        "  var dir = inputState.targetDir || ExtAPI.get_storage_root();\n" +
        "  // ... 执行清理 ...\n" +
        "  return {refresh:true, toast:'清理完成'};\n" +
        "}\n" +
        "function openFile(filePath, inputState) {\n" +
        "  ExtAPI.show_dialog('文件', filePath);\n" +
        "  return null;\n" +
        "}\n\n" +
        "【要求】\n" +
        "1. 只输出纯 JavaScript 代码，不要任何 markdown 代码块标记（不要 ```javascript 等）\n" +
        "2. 代码必须完整可运行，包含所有必要的函数实现\n" +
        "3. 合理选择钩子，所有用到的钩子都要在顶部用 // @hook 声明\n" +
        "4. id 使用 snake_case，唯一且描述性强\n" +
        "5. 代码注释用中文\n" +
        "6. 错误处理要完善，使用 try-catch\n" +
        "7. 如果需要持久化数据，使用 ExtAPI.write_file() 或 ExtAPI.cache_set()\n" +
        "8. register_page 的 render 函数必须返回上面描述的 JSON 对象，不要返回 HTML 字符串\n";

    private String callAIGenerateExtension(String model, String apiKey, String userPrompt) throws Exception {
        boolean isGemini = model.startsWith("gemini");
        String endpoint = AI_ENDPOINTS.get(model);
        if (endpoint == null) throw new Exception("未知模型: " + model);

        URL url = new URL(isGemini ? endpoint + "?key=" + apiKey : endpoint);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(30000);
        conn.setReadTimeout(120000);
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json");
        if (!isGemini) conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        conn.setDoOutput(true);

        JSONObject body = buildAIExtBody(model, isGemini, userPrompt);
        byte[] bodyBytes = body.toString().getBytes(StandardCharsets.UTF_8);
        conn.getOutputStream().write(bodyBytes);

        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line; while ((line = br.readLine()) != null) sb.append(line).append('\n');
        }
        if (code < 200 || code >= 300) {
            String detail = sb.toString().trim();
            detail = extractAIErrorMessage(detail);
            throw new Exception("HTTP " + code + ": " + detail);
        }

        JSONObject resp = new JSONObject(sb.toString().trim());
        String result = extractAIText(resp, isGemini);
        // Strip any markdown code fences the model might have added anyway
        result = result.trim();
        if (result.startsWith("```")) {
            int firstNl = result.indexOf('\n');
            if (firstNl != -1) result = result.substring(firstNl + 1);
            if (result.endsWith("```")) result = result.substring(0, result.lastIndexOf("```")).trim();
        }
        return result;
    }

    private String extractAIErrorMessage(String body) {
        if (body == null || body.trim().isEmpty()) return "请求失败且服务未返回错误详情";
        try {
            JSONObject obj = new JSONObject(body.trim());
            Object error = obj.opt("error");
            if (error instanceof JSONObject) {
                JSONObject e = (JSONObject) error;
                return e.optString("message", e.toString());
            }
            if (error != null) return String.valueOf(error);
            return obj.optString("message", body);
        } catch (Exception ignored) {
            return body;
        }
    }

    private String extractAIText(JSONObject resp, boolean isGemini) throws JSONException {
        if (isGemini) {
            JSONArray candidates = resp.optJSONArray("candidates");
            if (candidates == null || candidates.length() == 0) {
                throw new JSONException("Gemini 响应为空: " + resp.optString("promptFeedback", resp.toString()));
            }
            JSONObject candidate = candidates.getJSONObject(0);
            JSONObject content = candidate.optJSONObject("content");
            JSONArray parts = content != null ? content.optJSONArray("parts") : null;
            if (parts == null || parts.length() == 0) {
                throw new JSONException("Gemini 没有返回文本，finishReason=" + candidate.optString("finishReason", "unknown"));
            }
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                String text = parts.getJSONObject(i).optString("text", "");
                if (!text.isEmpty()) out.append(text);
            }
            if (out.length() == 0) throw new JSONException("Gemini 返回内容不包含 text 字段");
            return out.toString();
        }

        JSONArray choices = resp.optJSONArray("choices");
        if (choices == null || choices.length() == 0) {
            throw new JSONException("AI 响应为空: " + resp.toString());
        }
        JSONObject choice = choices.getJSONObject(0);
        JSONObject message = choice.optJSONObject("message");
        String content = message != null ? message.optString("content", "") : choice.optString("text", "");
        if (content == null || content.trim().isEmpty()) {
            throw new JSONException("AI 没有返回文本，finishReason=" + choice.optString("finish_reason", "unknown"));
        }
        return content;
    }

    private JSONObject buildAIExtBody(String model, boolean isGemini, String userPrompt) throws JSONException {
        JSONObject body = new JSONObject();
        String userMsg = "请根据以下需求生成一个 FileManagerPro 扩展:\n\n" + userPrompt;

        if (isGemini) {
            JSONArray contents = new JSONArray();
            // System instruction as first user+model turn
            contents.put(new JSONObject().put("role", "user")
                    .put("parts", new JSONArray().put(new JSONObject().put("text", "[系统指令]\n" + AI_EXT_SYSTEM_PROMPT))));
            contents.put(new JSONObject().put("role", "model")
                    .put("parts", new JSONArray().put(new JSONObject().put("text", "明白，我将严格按照格式要求生成扩展代码，只输出纯 JS 代码。"))));
            contents.put(new JSONObject().put("role", "user")
                    .put("parts", new JSONArray().put(new JSONObject().put("text", userMsg))));
            body.put("contents", contents);
            body.put("generationConfig", new JSONObject().put("maxOutputTokens", 4096));
        } else {
            body.put("model", model);
            body.put("max_tokens", 4096);
            body.put("stream", false);
            JSONArray msgs = new JSONArray();
            msgs.put(new JSONObject().put("role", "system").put("content", AI_EXT_SYSTEM_PROMPT));
            msgs.put(new JSONObject().put("role", "user").put("content", userMsg));
            body.put("messages", msgs);
        }
        return body;
    }

    private String extractIdFromCode(String code) {
        try {
            String json = extractMetadataJson(code);
            if (json != null) {
                String id = new JSONObject(json).optString("id", "").trim();
                if (!id.isEmpty()) return id.replaceAll("[^A-Za-z0-9_-]", "_");
            }
        } catch (Exception ignored) {}
        return "ai_extension_" + System.currentTimeMillis();
    }

    private String getAIProvider(String model) {
        if (model.startsWith("deepseek")) return "deepseek";
        if (model.startsWith("grok"))     return "xai";
        if (model.startsWith("gemini"))   return "google";
        if (model.startsWith("gpt"))      return "openai";
        if (model.startsWith("glm"))      return "zhipu";
        return "deepseek";
    }

    // ── Help tab ───────────────────────────────────────────────────────────────
    private View buildHelpPage() {
        ScrollView sv = new ScrollView(this);
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(16), dp(12), dp(16), dp(24));

        addHelpSection(ll, "📌 扩展格式 (JavaScript)", HELP_FORMAT);
        addHelpSection(ll, "🔔 可用钩子 (30+)", HELP_HOOKS);
        addHelpSection(ll, "🛠️ 文件操作 API", HELP_FILE_API);
        addHelpSection(ll, "🖥️ UI API", HELP_UI_API);
        addHelpSection(ll, "🌐 网络 API", HELP_NET_API);
        addHelpSection(ll, "⏱️ 定时器 API", HELP_TIMER_API);
        addHelpSection(ll, "💾 缓存 API", HELP_CACHE_API);
        addHelpSection(ll, "📡 广播总线 API", HELP_BROADCAST_API);
        addHelpSection(ll, "📐 注册 API", HELP_REGISTER_API);
        addHelpSection(ll, "⚙️ 设置 API", HELP_SETTINGS_API);
        sv.addView(ll);
        return sv;
    }

    private void addHelpSection(LinearLayout parent, String title, String content) {
        TextView titleLbl = new TextView(this);
        titleLbl.setText(title);
        titleLbl.setTextSize(15); titleLbl.setTextColor(ThemeManager.colorPrimary(this));
        titleLbl.setTypeface(null, Typeface.BOLD);
        titleLbl.setPadding(0, dp(14), 0, dp(4));
        parent.addView(titleLbl);

        TextView contentLbl = new TextView(this);
        contentLbl.setText(content);
        contentLbl.setTextSize(12); contentLbl.setTextColor(ThemeManager.colorOnSurface(this));
        contentLbl.setTypeface(Typeface.MONOSPACE);
        contentLbl.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        contentLbl.setPadding(dp(10), dp(8), dp(10), dp(8));
        contentLbl.setTextIsSelectable(true);
        parent.addView(contentLbl);
    }

    // ── Log tab ────────────────────────────────────────────────────────────────
    private View buildLogPage() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);

        LinearLayout hdrRow = new LinearLayout(this);
        hdrRow.setOrientation(LinearLayout.HORIZONTAL);
        hdrRow.setGravity(Gravity.CENTER_VERTICAL);
        hdrRow.setPadding(dp(12), dp(6), dp(12), dp(6));
        hdrRow.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));

        TextView hdr = new TextView(this);
        hdr.setText("📋 扩展运行日志");
        hdr.setTextSize(14); hdr.setTextColor(ThemeManager.colorPrimary(this));
        hdrRow.addView(hdr, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button clearBtn = new Button(this);
        clearBtn.setText("清空"); clearBtn.setTextSize(12);
        clearBtn.setTextColor(ThemeManager.colorPrimary(this));
        clearBtn.setBackgroundColor(Color.TRANSPARENT);
        clearBtn.setOnClickListener(v -> { if (logList != null) logList.removeAllViews(); });
        hdrRow.addView(clearBtn);

        outer.addView(hdrRow);

        logScroll = new ScrollView(this);
        logList = new LinearLayout(this);
        logList.setOrientation(LinearLayout.VERTICAL);
        logList.setPadding(dp(8), dp(4), dp(8), dp(4));
        logList.setBackgroundColor(Color.parseColor("#0D1117"));
        logScroll.addView(logList);
        outer.addView(logScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Load existing logs
        for (ExtensionManager.LogEntry entry : extManager.getLog()) addLogEntry(entry);

        return outer;
    }

    private void addLogEntry(ExtensionManager.LogEntry entry) {
        if (logList == null) return;
        SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        TextView tv = new TextView(this);
        tv.setText("[" + sdf.format(entry.timestamp) + "] [" + entry.extId + "] " + entry.text);
        tv.setTextSize(11);
        tv.setTypeface(Typeface.MONOSPACE);
        try { tv.setTextColor(Color.parseColor(entry.color)); }
        catch (Exception e) { tv.setTextColor(Color.parseColor("#E6E1E5")); }
        tv.setPadding(0, dp(2), 0, dp(2));
        logList.addView(tv);
        if (logScroll != null) logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }

    // ── Install dialog ─────────────────────────────────────────────────────────
    private void showInstallDialog() {
        EditText et = new EditText(this);
        et.setHint(".js 扩展文件的完整路径");
        et.setText(android.os.Environment.getExternalStorageDirectory() + "/");
        styleInput(et);

        new AlertDialog.Builder(this)
            .setTitle("📦 安装扩展")
            .setMessage("输入 .js 扩展文件路径:")
            .setView(et)
            .setPositiveButton("安装", (d, w) -> {
                String path = et.getText().toString().trim();
                File f = new File(path);
                if (!f.exists()) { Toast.makeText(this, "文件不存在", Toast.LENGTH_SHORT).show(); return; }
                extManager.installExtension(f, new ExtensionManager.InstallCallback() {
                    public void onSuccess(ExtensionManager.Extension ext) {
                        Toast.makeText(ExtensionPanelActivity.this, "✅ 安装成功: " + ext.name, Toast.LENGTH_SHORT).show();
                        refreshInstalledList();
                    }
                    public void onError(String error) {
                        Toast.makeText(ExtensionPanelActivity.this, "❌ " + error, Toast.LENGTH_LONG).show();
                    }
                });
            })
            .setNegativeButton("取消", null).show();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // OBSERVER CALLBACKS
    // ══════════════════════════════════════════════════════════════════════════
    @Override public void onExtensionsChanged()  { runOnUiThread(this::refreshInstalledList); }
    @Override public void onShowToast(String m, int ms) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }
    @Override public void onShowDialog(String t, String m) {
        runOnUiThread(() -> new AlertDialog.Builder(this).setTitle(t).setMessage(m).setPositiveButton("确定",null).show());
    }
    @Override public void onLog(ExtensionManager.LogEntry e) { runOnUiThread(() -> addLogEntry(e)); }
    @Override public void onContextMenuChanged() {}
    @Override public void onToolbarChanged()     {}
    @Override public void onOpenExtensionPage(String extId) { runOnUiThread(() -> openExtPage(extId)); }

    private void openExtPage(String extId) {
        android.content.Intent i = new android.content.Intent(this, ExtensionPageActivity.class);
        i.putExtra("ext_id", extId);
        startActivity(i);
    }

    // ── Helpers ────────────────────────────────────────────────────────────────
    private void styleInput(EditText et) {
        et.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        et.setTextColor(ThemeManager.colorOnSurface(this));
        et.setHintTextColor(ThemeManager.colorOnSurfaceVariant(this));
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        et.setLayoutParams(lp);
    }

    private Button iconBtn(String t) {
        Button b = new Button(this); b.setText(t); b.setTextSize(18);
        b.setBackgroundColor(Color.TRANSPARENT); b.setTextColor(ThemeManager.colorOnSurface(this));
        b.setPadding(0,0,0,0); b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onDestroy() {
        super.onDestroy();
        aiExecutor.shutdownNow();
        extManager.setObserver(null);
    }

    // ══════════════════════════════════════════════════════════════════════════
    // TEMPLATES & HELP TEXT
    // ══════════════════════════════════════════════════════════════════════════
    private static final String TEMPLATE_BLANK =
"/* {\n  \"id\": \"my_ext\",\n  \"name\": \"我的扩展\",\n  \"version\": \"1.0\",\n  \"description\": \"扩展功能描述\",\n  \"author\": \"作者名\",\n  \"icon\": \"🧩\"\n} */\n\n// @hook on_dir_change\n// @hook on_file_open\n\nfunction on_dir_change(path) {\n  ExtAPI.log('my_ext', '目录切换: ' + path, '#80CBC4');\n}\n\nfunction on_file_open(path) {\n  ExtAPI.log('my_ext', '打开文件: ' + path, '#A5D6A7');\n}\n";

    private static final String TEMPLATE_FILE_LOGGER =
"/* {\n  \"id\": \"file_logger\",\n  \"name\": \"文件访问日志\",\n  \"version\": \"1.0\",\n  \"description\": \"记录所有文件操作到日志文件\",\n  \"author\": \"示例\",\n  \"icon\": \"📝\"\n} */\n\n// @hook on_file_open\n// @hook on_file_save\n// @hook on_file_deleted\n// @hook on_file_created\n\nvar LOG_PATH = ExtAPI.get_storage_root() + '/file_log.txt';\n\nfunction _log(type, path) {\n  var line = new Date().toISOString() + ' [' + type + '] ' + path + '\\n';\n  var existing = ExtAPI.read_file(LOG_PATH);\n  ExtAPI.write_file(LOG_PATH, existing + line);\n  ExtAPI.log('file_logger', type + ': ' + path, '#A5D6A7');\n}\n\nfunction on_file_open(path)    { _log('OPEN', path); }\nfunction on_file_save(path)    { _log('SAVE', path); }\nfunction on_file_deleted(path) { _log('DEL', path);  }\nfunction on_file_created(path) { _log('NEW', path);  }\n";

    private static final String TEMPLATE_QUICK_NAV =
"/* {\n  \"id\": \"quick_nav\",\n  \"name\": \"快捷导航\",\n  \"version\": \"1.1\",\n  \"description\": \"为常用路径添加右键菜单快捷跳转\",\n  \"icon\": \"⚡\"\n} */\n\n// @hook on_context_menu\n\nvar QUICK_PATHS = [\n  ExtAPI.get_storage_root() + '/Download',\n  ExtAPI.get_storage_root() + '/DCIM',\n  ExtAPI.get_storage_root() + '/Documents'\n];\n\nfunction on_extension_enabled() {\n  for (var i = 0; i < QUICK_PATHS.length; i++) {\n    registerPath(QUICK_PATHS[i]);\n  }\n}\n\nfunction registerPath(targetPath) {\n  ExtAPI.register_context_menu('⚡ 跳转: ' + targetPath.split('/').pop(),\n    function(path) {\n      ExtAPI.navigate(targetPath);\n      ExtAPI.show_toast('跳转到: ' + targetPath, 1.5);\n    },\n    function(path, isDir) { return isDir && ExtAPI.file_exists(targetPath); });\n}\n\nfunction on_context_menu(path, isDir) {\n  ExtAPI.log('quick_nav', '右键: ' + path, '#FFD740');\n}\n";

    private static final String TEMPLATE_STATS =
"/* {\n  \"id\": \"file_stats\",\n  \"name\": \"文件统计\",\n  \"version\": \"1.1\",\n  \"description\": \"统计当前目录的文件、文件夹数量和总大小\",\n  \"icon\": \"📊\"\n} */\n\n// @hook on_dir_change\n\nfunction on_dir_change(path) {\n  var names = ExtAPI.list_dir(path);\n  var fileCount = 0;\n  var dirCount = 0;\n  var totalSize = 0;\n  for (var i = 0; i < names.length; i++) {\n    var fullPath = path + '/' + names[i];\n    if (ExtAPI.is_dir(fullPath)) {\n      dirCount += 1;\n      totalSize += ExtAPI.dir_size(fullPath);\n    } else {\n      fileCount += 1;\n      totalSize += ExtAPI.file_size(fullPath);\n    }\n  }\n  var sizeStr = ExtAPI.format_size(totalSize);\n  ExtAPI.show_toast('📊 文件 ' + fileCount + ' 个，文件夹 ' + dirCount + ' 个，共 ' + sizeStr, 2.0);\n  ExtAPI.log('file_stats', '目录: ' + path + ' | 文件: ' + fileCount + ' | 文件夹: ' + dirCount + ' | ' + sizeStr, '#CE93D8');\n}\n";

    private static final String TEMPLATE_UI_API =
"/* {\n  \"id\": \"extension_dashboard\",\n  \"name\": \"扩展独立界面示例\",\n  \"version\": \"1.2\",\n  \"description\": \"演示工具栏按钮、文件处理器、独立界面和广播 API\",\n  \"author\": \"示例\",\n  \"icon\": \"🖥️\",\n  \"settings\": [\n    {\"key\":\"show_details\",\"label\":\"显示文件详情\",\"type\":\"boolean\",\"default\":true},\n    {\"key\":\"limit\",\"label\":\"列表数量\",\"type\":\"number\",\"default\":20}\n  ]\n} */\n\n// @hook on_app_ready\n// @hook on_file_open\n\nvar EXT_ID = 'extension_dashboard';\nvar opened = 0;\n\nfunction on_extension_enabled() {\n  ExtAPI.register_toolbar('打开扩展界面', '🖥️', function() {\n    ExtAPI.open_page();\n  });\n\n  ExtAPI.register_page('扩展独立界面', renderDashboard);\n\n  ExtAPI.register_file_handler(['demo'], function(path) {\n    ExtAPI.show_dialog('自定义文件处理器', '由扩展打开: ' + path);\n  });\n}\n\nfunction renderDashboard() {\n  return {sections: buildDashboardSections(ExtAPI.get_storage_root())};\n}\n\nfunction buildDashboardSections(dirPath) {\n  var limit = ExtAPI.get_setting(EXT_ID, 'limit', 20);\n  var names = ExtAPI.list_dir(dirPath).slice(0, limit);\n  var items = names.map(function(name) {\n    var fullPath = dirPath + '/' + name;\n    var isDir = ExtAPI.is_dir(fullPath);\n    var size = isDir ? ExtAPI.dir_size(fullPath) : ExtAPI.file_size(fullPath);\n    return {label:name,sub:ExtAPI.format_size(size),icon:isDir?'📁':'📄',fn:'openPath',args:[fullPath]};\n  });\n  return [\n    {type:'info',title:'扩展独立界面',desc:'目录: ' + dirPath + '\\n文件打开次数: ' + opened},\n    {type:'card',title:'操作',desc:'',buttons:[\n      {label:'📂 刷新',fn:'refreshDash',style:'primary'},\n      {label:'🗑 重置',fn:'resetCount',style:'secondary'}]},\n    {type:'input',label:'目录:',key:'listDir',value:dirPath,hint:'输入目录路径'},\n    {type:'list',title:'目录项目',items:items}\n  ];\n}\n\nfunction refreshDash(inputState) {\n  var dirPath = inputState.listDir || ExtAPI.get_storage_root();\n  if (!ExtAPI.file_exists(dirPath) || !ExtAPI.is_dir(dirPath)) return {error:'目录不存在: ' + dirPath};\n  return {sections: buildDashboardSections(dirPath)};\n}\nfunction resetCount(inputState) {\n  opened = 0;\n  return {sections: buildDashboardSections(inputState.listDir || ExtAPI.get_storage_root()), toast:'已重置'};\n}\nfunction openPath(filePath,inputState) {\n  var isDir = ExtAPI.is_dir(filePath);\n  var size = isDir ? ExtAPI.dir_size(filePath) : ExtAPI.file_size(filePath);\n  ExtAPI.show_dialog(isDir ? '文件夹' : '文件', filePath+'\\n大小: '+ExtAPI.format_size(size));\n  return null;\n}\nfunction on_app_ready() {\n  ExtAPI.log(EXT_ID, 'App ready', '#80CBC4');\n}\n\nfunction on_file_open(path) {\n  opened += 1;\n  ExtAPI.cache_set('last_open', path, -1);\n  ExtAPI.broadcast('files', { last_open: path });\n}\n";

    private static final String TEMPLATE_SETTINGS =
"/* {\n  \"id\": \"smart_settings_demo\",\n  \"name\": \"设置面板示例\",\n  \"version\": \"1.0\",\n  \"description\": \"演示文本、数字、开关和下拉设置\",\n  \"author\": \"示例\",\n  \"icon\": \"⚙️\",\n  \"settings\": [\n    {\"key\":\"prefix\",\"label\":\"日志前缀\",\"type\":\"text\",\"default\":\"DEMO\",\"placeholder\":\"例如 DEMO\"},\n    {\"key\":\"max_results\",\"label\":\"最大搜索结果\",\"type\":\"number\",\"default\":30},\n    {\"key\":\"include_dirs\",\"label\":\"包含文件夹\",\"type\":\"boolean\",\"default\":true,\"description\":\"关闭后仅处理文件\"},\n    {\"key\":\"color\",\"label\":\"日志颜色\",\"type\":\"select\",\"default\":\"#80CBC4\",\"options\":[\"#80CBC4\",\"#A5D6A7\",\"#FFD740\",\"#CE93D8\"]},\n    {\"key\":\"notes\",\"label\":\"备注\",\"type\":\"textarea\",\"default\":\"\"}\n  ]\n} */\n\n// @hook on_dir_reload\n// @hook on_search_results\n\nvar EXT_ID = 'smart_settings_demo';\n\nfunction on_extension_enabled() {\n  ExtAPI.register_toolbar('查看设置', '⚙️', function() { ExtAPI.open_page(); });\n  ExtAPI.register_page('设置面板示例', function() {\n    var schema = ExtAPI.get_settings_schema(EXT_ID);\n    return {sections:[\n      {type:'info',title:'设置面板示例',desc:'可在扩展卡片的设置按钮中编辑。'},\n      {type:'text',content:JSON.stringify(schema,null,2),mono:true}]};\n  });\n}\n\nfunction on_dir_reload(path, count) {\n  var prefix = ExtAPI.get_setting(EXT_ID, 'prefix', 'DEMO');\n  var color = ExtAPI.get_setting(EXT_ID, 'color', '#80CBC4');\n  ExtAPI.log(EXT_ID, prefix + ' 目录刷新: ' + path + ' (' + count + '项)', color);\n}\n\nfunction on_search_results(query, count) {\n  ExtAPI.show_toast('搜索 ' + query + ': ' + count + ' 项', 1.5);\n}\n";

    private static final String TEMPLATE_PATH_TOOLS =
"/* {\n  \"id\": \"path_tools\",\n  \"name\": \"路径工具\",\n  \"version\": \"1.0\",\n  \"description\": \"右键查看路径、跳转父目录，并为文本文件提供快速预览\",\n  \"author\": \"示例\",\n  \"icon\": \"📋\"\n} */\n\nvar EXT_ID = 'path_tools';\n\nfunction on_extension_enabled() {\n  ExtAPI.register_context_menu('📋 查看路径信息', function(path, isDir) {\n    var info = ExtAPI.file_info(path);\n    ExtAPI.show_dialog('路径信息',\n      '路径: ' + path + '\\n' +\n      '名称: ' + ExtAPI.file_name(path) + '\\n' +\n      '类型: ' + (isDir ? '文件夹' : '文件') + '\\n' +\n      '大小: ' + ExtAPI.format_size(isDir ? ExtAPI.dir_size(path) : ExtAPI.file_size(path)) + '\\n' +\n      '信息: ' + JSON.stringify(info, null, 2));\n    ExtAPI.log(EXT_ID, '查看路径: ' + path, '#80CBC4');\n  }, function(path, isDir) { return true; });\n\n  ExtAPI.register_context_menu('📁 跳到父目录', function(path, isDir) {\n    var parent = ExtAPI.parent_dir(path);\n    if (parent) ExtAPI.navigate(parent);\n  }, function(path, isDir) { return !!ExtAPI.parent_dir(path); });\n\n  ExtAPI.register_file_handler(['txt','md','json','log','js'], function(path) {\n    var text = ExtAPI.read_file(path);\n    if (text.length > 4000) text = text.substring(0, 4000) + '\\n...（已截断）';\n    ExtAPI.show_dialog('文本预览: ' + ExtAPI.file_name(path), text);\n  });\n}\n";

    private static final String TEMPLATE_DIR_INDEX =
"/* {\n  \"id\": \"dir_index_exporter\",\n  \"name\": \"目录清单导出\",\n  \"version\": \"1.0\",\n  \"description\": \"在文件夹右键菜单中导出文件清单到 file_index.txt\",\n  \"author\": \"示例\",\n  \"icon\": \"🧾\"\n} */\n\nvar EXT_ID = 'dir_index_exporter';\n\nfunction on_extension_enabled() {\n  ExtAPI.register_context_menu('🧾 导出文件清单', exportIndex, function(path, isDir) { return isDir; });\n}\n\nfunction exportIndex(dirPath, isDir) {\n  var names = ExtAPI.list_dir(dirPath);\n  var lines = [];\n  lines.push('目录清单: ' + dirPath);\n  lines.push('生成时间: ' + new Date().toLocaleString());\n  lines.push('项目数: ' + names.length);\n  lines.push('');\n  for (var i = 0; i < names.length; i++) {\n    var fullPath = dirPath + '/' + names[i];\n    var tag = ExtAPI.is_dir(fullPath) ? '[DIR ]' : '[FILE]';\n    var size = ExtAPI.is_dir(fullPath) ? ExtAPI.format_size(ExtAPI.dir_size(fullPath)) : ExtAPI.format_size(ExtAPI.file_size(fullPath));\n    lines.push(tag + ' ' + size + '  ' + names[i]);\n  }\n  var outPath = dirPath + '/file_index.txt';\n  ExtAPI.write_file(outPath, lines.join('\\n'));\n  ExtAPI.show_toast('已导出: ' + outPath, 2.0);\n  ExtAPI.log(EXT_ID, '导出清单: ' + outPath, '#A5D6A7');\n}\n";

    private static final String TEMPLATE_TYPE_STATS =
"/* {\n  \"id\": \"type_stats_panel\",\n  \"name\": \"文件类型统计面板\",\n  \"version\": \"1.0\",\n  \"description\": \"独立界面统计指定目录下的文件类型分布\",\n  \"author\": \"示例\",\n  \"icon\": \"📊\"\n} */\n\nvar EXT_ID = 'type_stats_panel';\n\nfunction on_extension_enabled() {\n  ExtAPI.register_toolbar('文件类型统计', '📊', function() { ExtAPI.open_page(); });\n  ExtAPI.register_page('文件类型统计', renderTypeStats);\n}\n\nfunction renderTypeStats() {\n  var root = ExtAPI.get_storage_root();\n  return {sections: buildStatsSections(root)};\n}\n\nfunction buildStatsSections(dirPath) {\n  var names = ExtAPI.list_dir(dirPath);\n  var counts = {};\n  var totalFiles = 0;\n  var totalDirs = 0;\n  for (var i = 0; i < names.length; i++) {\n    var fullPath = dirPath + '/' + names[i];\n    if (ExtAPI.is_dir(fullPath)) { totalDirs += 1; continue; }\n    totalFiles += 1;\n    var ext = ExtAPI.file_ext(fullPath) || '(无扩展名)';\n    counts[ext] = (counts[ext] || 0) + 1;\n  }\n  var items = [];\n  for (var key in counts) items.push({label:key, sub:counts[key] + ' 个文件', icon:'📄'});\n  items.sort(function(a, b) { return parseInt(b.sub) - parseInt(a.sub); });\n  return [\n    {type:'info', title:'文件类型统计', desc:'目录: ' + dirPath + '\\n文件: ' + totalFiles + '，文件夹: ' + totalDirs},\n    {type:'input', label:'目标目录:', key:'dir', value:dirPath, hint:'输入目录路径'},\n    {type:'actions', buttons:[{label:'🔎 统计', fn:'analyzeTypes', style:'primary'}]},\n    {type:'list', title:'类型分布', items:items},\n    {type:'text', content:'提示: list_dir 返回子项名称，模板已自动拼接完整路径。'}\n  ];\n}\n\nfunction analyzeTypes(inputState) {\n  var dirPath = inputState.dir || ExtAPI.get_storage_root();\n  if (!ExtAPI.file_exists(dirPath) || !ExtAPI.is_dir(dirPath)) return {error:'目录不存在: ' + dirPath};\n  return {sections: buildStatsSections(dirPath)};\n}\n";

    private static final String TEMPLATE_DIR_SNAPSHOT =
"/* {\n  \"id\": \"dir_snapshot\",\n  \"name\": \"目录快照对比\",\n  \"version\": \"1.0\",\n  \"description\": \"为目录保存快照并对比新增、删除和变更项目\",\n  \"author\": \"示例\",\n  \"icon\": \"🧭\"\n} */\n\nvar EXT_ID = 'dir_snapshot';\n\nfunction on_extension_enabled() {\n  ExtAPI.register_context_menu('🧭 保存目录快照', saveSnapshot, function(path, isDir) { return isDir; });\n  ExtAPI.register_context_menu('🔍 对比目录快照', compareSnapshot, function(path, isDir) { return isDir; });\n}\n\nfunction snapshotKey(dirPath) { return 'snapshot:' + dirPath; }\n\nfunction collectSnapshot(dirPath) {\n  var names = ExtAPI.list_dir(dirPath);\n  var rows = [];\n  for (var i = 0; i < names.length; i++) {\n    var fullPath = dirPath + '/' + names[i];\n    rows.push(names[i] + '|' + (ExtAPI.is_dir(fullPath) ? 'D' : 'F') + '|' + ExtAPI.file_size(fullPath) + '|' + ExtAPI.last_modified(fullPath));\n  }\n  rows.sort();\n  return rows;\n}\n\nfunction saveSnapshot(dirPath, isDir) {\n  var rows = collectSnapshot(dirPath);\n  ExtAPI.cache_set(snapshotKey(dirPath), rows, -1);\n  ExtAPI.show_toast('已保存快照: ' + rows.length + ' 项', 2.0);\n  ExtAPI.log(EXT_ID, '保存快照: ' + dirPath, '#80CBC4');\n}\n\nfunction compareSnapshot(dirPath, isDir) {\n  var oldRows = ExtAPI.cache_get(snapshotKey(dirPath)) || [];\n  if (!oldRows.length) { ExtAPI.show_dialog('目录快照', '还没有保存过该目录的快照。'); return; }\n  var newRows = collectSnapshot(dirPath);\n  var oldMap = {}; var newMap = {};\n  for (var i = 0; i < oldRows.length; i++) oldMap[oldRows[i]] = true;\n  for (var j = 0; j < newRows.length; j++) newMap[newRows[j]] = true;\n  var added = []; var removed = [];\n  for (var n = 0; n < newRows.length; n++) if (!oldMap[newRows[n]]) added.push(newRows[n]);\n  for (var o = 0; o < oldRows.length; o++) if (!newMap[oldRows[o]]) removed.push(oldRows[o]);\n  var text = '目录: ' + dirPath + '\\n新增/变更: ' + added.length + '\\n删除/变更: ' + removed.length + '\\n\\n新增/变更:\\n' + added.slice(0, 20).join('\\n') + '\\n\\n删除/变更:\\n' + removed.slice(0, 20).join('\\n');\n  ExtAPI.show_dialog('目录快照对比', text);\n}\n";

    private static final String TEMPLATE_SEARCH_PANEL =
"/* {\n  \"id\": \"search_panel\",\n  \"name\": \"搜索面板\",\n  \"version\": \"1.0\",\n  \"description\": \"独立界面搜索文件并查看结果详情\",\n  \"author\": \"示例\",\n  \"icon\": \"🔎\"\n} */\n\nvar EXT_ID = 'search_panel';\n\nfunction on_extension_enabled() {\n  ExtAPI.register_toolbar('搜索面板', '🔎', function() { ExtAPI.open_page(); });\n  ExtAPI.register_page('搜索面板', renderSearchPanel);\n}\n\nfunction renderSearchPanel() {\n  var root = ExtAPI.get_storage_root();\n  return {sections:[\n    {type:'info', title:'搜索面板', desc:'输入关键词后在指定目录中递归搜索。'},\n    {type:'input', label:'搜索目录:', key:'dir', value:root, hint:'目录路径'},\n    {type:'input', label:'关键词:', key:'query', value:'', hint:'例如 .txt 或 report'},\n    {type:'actions', buttons:[{label:'🔎 搜索', fn:'runSearch', style:'primary'}]}\n  ]};\n}\n\nfunction runSearch(inputState) {\n  var dirPath = inputState.dir || ExtAPI.get_storage_root();\n  var query = (inputState.query || '').trim();\n  if (!query) return {toast:'请输入关键词'};\n  if (!ExtAPI.file_exists(dirPath) || !ExtAPI.is_dir(dirPath)) return {error:'目录不存在: ' + dirPath};\n  var results = ExtAPI.search_files(dirPath, query, true, 50);\n  var items = results.map(function(path) {\n    return {label:ExtAPI.file_name(path), sub:path, icon:ExtAPI.is_dir(path)?'📁':'📄', fn:'showSearchHit', args:[path]};\n  });\n  return {sections:[\n    {type:'info', title:'搜索结果', desc:'关键词: ' + query + '\\n命中: ' + results.length},\n    {type:'input', label:'搜索目录:', key:'dir', value:dirPath, hint:'目录路径'},\n    {type:'input', label:'关键词:', key:'query', value:query, hint:'例如 .txt 或 report'},\n    {type:'actions', buttons:[{label:'🔎 重新搜索', fn:'runSearch', style:'primary'}]},\n    {type:'list', title:'结果', items:items}\n  ]};\n}\n\nfunction showSearchHit(path, inputState) {\n  var size = ExtAPI.is_dir(path) ? ExtAPI.format_size(ExtAPI.dir_size(path)) : ExtAPI.format_size(ExtAPI.file_size(path));\n  ExtAPI.show_dialog('搜索结果', path + '\\n大小: ' + size);\n  return null;\n}\n";

    private static final String TEMPLATE_BROADCAST_DEMO =
"/* {\n  \"id\": \"broadcast_demo\",\n  \"name\": \"广播总线演示\",\n  \"version\": \"1.0\",\n  \"description\": \"演示扩展内广播发送、订阅和独立界面刷新\",\n  \"author\": \"示例\",\n  \"icon\": \"📡\"\n} */\n\nvar EXT_ID = 'broadcast_demo';\nvar lastMessage = '暂无消息';\n\nfunction on_extension_enabled() {\n  ExtAPI.register_toolbar('广播演示', '📡', function() { ExtAPI.open_page(); });\n  ExtAPI.register_page('广播演示', renderBroadcastPage);\n  ExtAPI.subscribe('demo_channel', function(channel, data) {\n    lastMessage = JSON.stringify(data, null, 2);\n    ExtAPI.log(EXT_ID, '收到广播: ' + lastMessage, '#FFD740');\n  });\n}\n\nfunction renderBroadcastPage() {\n  return {sections:[\n    {type:'info', title:'广播总线演示', desc:'最近消息:\\n' + lastMessage},\n    {type:'input', label:'消息内容:', key:'message', value:'Hello from extension', hint:'输入要广播的内容'},\n    {type:'actions', buttons:[\n      {label:'📡 发送广播', fn:'sendDemoBroadcast', style:'primary'},\n      {label:'🔄 刷新', fn:'refreshBroadcastPage', style:'secondary'}\n    ]}\n  ]};\n}\n\nfunction sendDemoBroadcast(inputState) {\n  var message = inputState.message || 'Hello from extension';\n  ExtAPI.broadcast('demo_channel', {message:message, time:new Date().toLocaleString()});\n  return {refresh:true, toast:'广播已发送'};\n}\n\nfunction refreshBroadcastPage(inputState) {\n  return {refresh:true};\n}\n";

    private static final String HELP_FORMAT =
"扩展文件格式 (.js):\n\n/* {\n  \"id\": \"unique_id\",\n  \"name\": \"扩展名称\",\n  \"version\": \"1.0\",\n  \"description\": \"描述\",\n  \"author\": \"作者\",\n  \"icon\": \"🧩\",\n  \"settings\": [\n    {\"key\":\"enabled\",\"label\":\"启用功能\",\"type\":\"boolean\",\"default\":true},\n    {\"key\":\"limit\",\"label\":\"数量\",\"type\":\"number\",\"default\":20},\n    {\"key\":\"mode\",\"label\":\"模式\",\"type\":\"select\",\"default\":\"fast\",\"options\":[\"fast\",\"safe\"]}\n  ]\n} */\n\n// @hook on_dir_change\nfunction on_dir_change(path) {\n  // 处理事件\n}\n\n扩展文件使用 JavaScript 语法，\n通过 ExtAPI 对象访问所有 API。";

    private static final String HELP_HOOKS =
"文件操作:\n  on_file_open(path)\n  on_file_save(path, content)\n  on_file_created(path)\n  on_file_deleted(path)\n  on_file_renamed(old, new)\n  on_file_copy(src, dst)\n  on_file_move(src, dst)\n  on_file_paste(dir, dst)\n  on_file_shared(path)\n  on_file_properties(path)\n  on_archive_created(path, count)\n\n导航/列表:\n  on_dir_change(path)\n  on_dir_reload(path, count)\n  on_search(query, path)\n  on_search_results(query, count)\n  on_sort_changed(key, asc)\n  on_selection_changed(paths[])\n  on_view_mode_changed(mode)\n\n应用生命周期:\n  on_app_ready()\n  on_app_pause()\n  on_app_resume()\n  on_app_stop()\n  on_app_destroy()\n  on_periodic_tick(elapsed)\n  on_theme_changed(is_dark)\n\n编辑器:\n  on_editor_ready()\n  on_editor_closed(path)\n  on_editor_saved(path, content)\n\n其他:\n  on_context_menu(path, is_dir)\n  on_tool_menu_open(path)\n  on_terminal_command(cmd)\n  on_broadcast(channel, data)\n  on_open_3d_viewer(path)";

    private static final String HELP_FILE_API =
"// 读写文件\nExtAPI.read_file(path)        → String\nExtAPI.write_file(path, text) → bool\nExtAPI.file_exists(path)      → bool\nExtAPI.file_size(path)        → long\nExtAPI.dir_size(path)         → long\nExtAPI.format_size(bytes)     → String\nExtAPI.file_info(path)        → Object\nExtAPI.search_files(dir, q, recursive, limit) → String[]\nExtAPI.delete_file(path)      → bool\nExtAPI.make_dir(path)         → bool\nExtAPI.list_dir(path)         → String[]  // 返回子项名称，使用 path + '/' + name 拼完整路径\nExtAPI.copy_file(src, dst)    → bool\nExtAPI.move_file(src, dst)    → bool\nExtAPI.file_name(path)        → String\nExtAPI.file_ext(path)         → String\nExtAPI.parent_dir(path)       → String\nExtAPI.is_dir(path)           → bool\nExtAPI.last_modified(path)    → long\nExtAPI.abs_path(path)         → String\nExtAPI.get_storage_root()     → String";

    private static final String HELP_UI_API =
"// 显示消息\nExtAPI.show_toast(msg, duration_sec)\nExtAPI.show_dialog(title, message)\nExtAPI.log(ext_id, text, color)\nExtAPI.get_app_info() → Object\n\n// 颜色格式: \"#RRGGBB\" 或 \"#AARRGGBB\"";

    private static final String HELP_NET_API =
"// HTTP 请求 (异步)\nExtAPI.http_get(url, function(code, body) {\n  // code: HTTP状态码\n  // body: 响应正文\n})\n\nExtAPI.http_post(url, body_json,\n  function(code, body) {\n  // ...\n})";

    private static final String HELP_TIMER_API =
"// 定时器\nvar id = ExtAPI.set_timer(\n  interval_ms,\n  function() { /* 每隔 N ms 执行 */ }\n)\n\nExtAPI.clear_timer(id)  // 停止定时器";

    private static final String HELP_CACHE_API =
"// 内存缓存\nExtAPI.cache_set(key, value, ttl_ms)\n// ttl_ms = -1 表示永不过期\n\nExtAPI.cache_get(key) → value | null\nExtAPI.cache_clear(key)";

    private static final String HELP_BROADCAST_API =
"// 广播总线\nExtAPI.broadcast(channel, data)\n// 向频道广播消息\n\nExtAPI.subscribe(channel,\n  function(ch, data) { /* 处理消息 */ }\n)";

    private static final String HELP_REGISTER_API =
"// 注册右键菜单项\nExtAPI.register_context_menu(\n  label,\n  function(path, isDir) { /* 点击处理 */ },\n  function(path, isDir) { return true; /* 条件 */ }\n)\n\n// 注册工具栏按钮，会出现在文件管理器更多菜单\nExtAPI.register_toolbar(\n  label, icon,\n  function() { /* 点击处理 */ }\n)\n\n// 注册文件类型处理器\nExtAPI.register_file_handler(\n  ['txt', 'md'],\n  function(path) { /* 打开处理 */ }\n)\n\n// 注册扩展独立界面\nExtAPI.register_page('界面标题', function() {\n  return {sections:[{type:'info',title:'Hello',desc:'页面内容'}]};\n})\nExtAPI.open_page()";

    private static final String HELP_SETTINGS_API =
"// 读写扩展设置 (持久化)\nExtAPI.get_setting(ext_id, key, default)\nExtAPI.set_setting(ext_id, key, value)\nExtAPI.get_settings_schema(ext_id)\n\n// 设置 schema 支持:\n// type: text | textarea | number | boolean | select\n// select 使用 options 数组。\n// 设置会自动保存到文件，App 重启后仍然有效。";
}
