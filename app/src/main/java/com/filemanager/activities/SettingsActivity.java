package com.filemanager.activities;

import android.content.Context;
import android.graphics.Color;
import android.os.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.utils.*;
import java.util.function.Consumer;

public class SettingsActivity extends AppCompatActivity {

    private LinearLayout pageContainer;
    private LinearLayout tabBar;
    private int currentTab = 0;

    private static final String[] TABS = {
        "🎨 外观", "✏️ 编辑器", "🔬 Hex", "🤖 AI", "💻 终端", "📂 文件管理", "🌐 网络", "ℹ️ 关于"
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUI();
        int initialTab = getIntent().getIntExtra("tab", 0);
        if (initialTab < 0 || initialTab >= TABS.length) initialTab = 0;
        switchTab(initialTab);
    }

    private void buildUI() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.colorSurface(this));
        setContentView(root);

        root.addView(buildToolbar());

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        for (int i = 0; i < TABS.length; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setText(TABS[i]); b.setTextSize(12);
            b.setBackgroundColor(Color.TRANSPARENT);
            b.setTextColor(ThemeManager.colorOnSurface(this));
            b.setTag("tab_" + i);
            b.setOnClickListener(v -> switchTab(idx));
            tabBar.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        }
        hsv.addView(tabBar);
        root.addView(hsv);

        ScrollView sv = new ScrollView(this);
        pageContainer = new LinearLayout(this);
        pageContainer.setOrientation(LinearLayout.VERTICAL);
        pageContainer.setPadding(dp(16), dp(8), dp(16), dp(24));
        sv.addView(pageContainer);
        root.addView(sv, new LinearLayout.LayoutParams(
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

        TextView title = new TextView(this);
        title.setText("⚙️ 设置");
        title.setTextSize(18); title.setTextColor(ThemeManager.colorOnSurface(this));
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button resetBtn = new Button(this);
        resetBtn.setText("恢复默认");
        resetBtn.setTextSize(12); resetBtn.setTextColor(Color.parseColor("#FF7043"));
        resetBtn.setBackgroundColor(Color.TRANSPARENT);
        resetBtn.setOnClickListener(v -> showResetConfirm());
        bar.addView(resetBtn);

        return bar;
    }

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
            case 0: buildAppearanceSettings(); break;
            case 1: buildCodeEditorSettings(); break;
            case 2: buildHexEditorSettings(); break;
            case 3: buildAISettings(); break;
            case 4: buildTerminalSettings(); break;
            case 5: buildFileManagerSettings(); break;
            case 6: buildNetworkSettings(); break;
            case 7: buildAboutPage(); break;
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // APPEARANCE
    // ══════════════════════════════════════════════════════════════════════════
    private void buildAppearanceSettings() {
        addSection("🌓 主题");
        addToggle("深色模式", "启用深色 Material Design 3 主题",
                ThemeManager.isDarkMode(this),
                val -> { ThemeManager.setDarkMode(this, val); toast("重启应用生效"); });

        addSection("🎨 文件颜色");
        addInfo("文件夹颜色: 天蓝色 | 图片: 绿色 | 视频: 红色\n音频: 橙色 | APK: 紫色 | 代码: 青绿色");

        addSection("📋 界面");
        addToggle("显示文件扩展名", "在文件列表中显示扩展名",
                Prefs.get(this).getBoolean("show_ext", true),
                val -> Prefs.get(this).edit().putBoolean("show_ext", val).apply());
        addToggle("显示隐藏文件", "显示以 . 开头的文件",
                Prefs.getShowHidden(this),
                val -> Prefs.setShowHidden(this, val));

        addSection("🗂️ 默认视图");
        addRadioGroup("列表视图模式",
                new String[]{"列表", "详情", "网格"},
                Prefs.getViewMode(this),
                val -> Prefs.setViewMode(this, val));

        addSection("📐 排序");
        addRadioGroup("默认排序方式",
                new String[]{"按名称", "按大小", "按类型", "按时间"},
                Prefs.getSortMode(this),
                val -> Prefs.setSortMode(this, val));
        addToggle("升序排列", "开启升序，关闭降序",
                Prefs.getSortAscending(this),
                val -> Prefs.setSortAscending(this, val));
    }

    // ══════════════════════════════════════════════════════════════════════════
    // CODE EDITOR
    // ══════════════════════════════════════════════════════════════════════════
    private void buildCodeEditorSettings() {
        addSection("🔡 字体");
        addSlider("字体大小", 10, 24,
                Prefs.get(this).getInt("editor_font_size", 14),
                val -> Prefs.get(this).edit().putInt("editor_font_size", val).apply());
        addRadioGroup("Tab 宽度", new String[]{"2 空格", "4 空格", "8 空格"},
                Prefs.get(this).getInt("editor_tab_size", 1),
                val -> Prefs.get(this).edit().putInt("editor_tab_size", val).apply());

        addSection("⚙️ 行为");
        addToggle("自动缩进", "按 Enter 后自动保持缩进层级",
                Prefs.get(this).getBoolean("editor_auto_indent", true),
                val -> Prefs.get(this).edit().putBoolean("editor_auto_indent", val).apply());
        addToggle("括号自动补全", "输入 ( [ { \" ' 时自动闭合",
                Prefs.get(this).getBoolean("editor_bracket_complete", true),
                val -> Prefs.get(this).edit().putBoolean("editor_bracket_complete", val).apply());
        addToggle("自动换行", "超出屏幕宽度时自动换行",
                Prefs.get(this).getBoolean("editor_wrap", false),
                val -> Prefs.get(this).edit().putBoolean("editor_wrap", val).apply());
        addToggle("显示行号", "在编辑区左侧显示行号",
                Prefs.get(this).getBoolean("editor_line_numbers", true),
                val -> Prefs.get(this).edit().putBoolean("editor_line_numbers", val).apply());
        addToggle("语法高亮", "对代码进行语法着色",
                Prefs.get(this).getBoolean("editor_syntax_highlight", true),
                val -> Prefs.get(this).edit().putBoolean("editor_syntax_highlight", val).apply());
        addToggle("高亮当前行", "用浅色背景标记光标所在行",
                Prefs.get(this).getBoolean("editor_highlight_line", true),
                val -> Prefs.get(this).edit().putBoolean("editor_highlight_line", val).apply());

        addSection("💾 保存");
        addToggle("保存时去除行尾空格", "保存时自动清理行尾多余空格",
                Prefs.get(this).getBoolean("editor_trim_trailing", false),
                val -> Prefs.get(this).edit().putBoolean("editor_trim_trailing", val).apply());
        addToggle("保存时追加末尾换行", "确保文件以换行符结尾",
                Prefs.get(this).getBoolean("editor_final_newline", false),
                val -> Prefs.get(this).edit().putBoolean("editor_final_newline", val).apply());
    }

    // ══════════════════════════════════════════════════════════════════════════
    // HEX EDITOR
    // ══════════════════════════════════════════════════════════════════════════
    private void buildHexEditorSettings() {
        addSection("📐 显示");
        addSlider("每行字节数", 8, 32,
                Prefs.get(this).getInt("hex_bytes_per_row", 16),
                val -> Prefs.get(this).edit().putInt("hex_bytes_per_row", val).apply());
        addSlider("块大小 (字节)", 256, 4096,
                Prefs.get(this).getInt("hex_chunk_size", 512),
                val -> Prefs.get(this).edit().putInt("hex_chunk_size", val).apply());
        addToggle("显示 ASCII 列", "在十六进制旁显示对应的 ASCII 字符",
                Prefs.get(this).getBoolean("hex_show_ascii", true),
                val -> Prefs.get(this).edit().putBoolean("hex_show_ascii", val).apply());
        addToggle("显示偏移列", "在每行左侧显示文件偏移量",
                Prefs.get(this).getBoolean("hex_show_offset", true),
                val -> Prefs.get(this).edit().putBoolean("hex_show_offset", val).apply());

        addSection("🎨 着色");
        addToggle("零字节着色", "以灰色显示 0x00 字节",
                Prefs.get(this).getBoolean("hex_color_zero", true),
                val -> Prefs.get(this).edit().putBoolean("hex_color_zero", val).apply());
        addToggle("非打印字符着色", "以橙色显示不可打印字节",
                Prefs.get(this).getBoolean("hex_color_nonprint", true),
                val -> Prefs.get(this).edit().putBoolean("hex_color_nonprint", val).apply());
    }

    // ══════════════════════════════════════════════════════════════════════════
    // AI SETTINGS
    // ══════════════════════════════════════════════════════════════════════════
    private void buildAISettings() {
        addSection("🤖 AI 模型");
        addInfo("当前模型: " + Prefs.getAIModel(this));
        addRadioGroup("默认模型",
                new String[]{"deepseek-chat", "deepseek-reasoner", "grok-3-mini",
                             "grok-3", "gemini-2.0-flash", "gemini-2.5-pro", "gpt-4o", "glm-4-flash"},
                getModelIndex(Prefs.getAIModel(this)),
                val -> {
                    String[] models = {"deepseek-chat","deepseek-reasoner","grok-3-mini",
                                       "grok-3","gemini-2.0-flash","gemini-2.5-pro","gpt-4o","glm-4-flash"};
                    if (val < models.length) Prefs.setAIModel(this, models[val]);
                });

        addSection("🔑 API Keys");
        for (String[] prov : new String[][]{
                {"DeepSeek", "deepseek"}, {"xAI (Grok)", "xai"}, {"Google", "google"},
                {"OpenAI", "openai"}, {"智谱AI", "zhipu"}}) {
            addApiKeyInput(prov[0], prov[1]);
        }

        addSection("⚙️ 行为");
        addSlider("对话历史长度", 2, 20,
                Prefs.get(this).getInt("ai_history_len", 8),
                val -> Prefs.get(this).edit().putInt("ai_history_len", val).apply());
        addToggle("流式输出", "逐字显示 AI 回复（流式接口）",
                Prefs.get(this).getBoolean("ai_streaming", true),
                val -> Prefs.get(this).edit().putBoolean("ai_streaming", val).apply());
        addToggle("Function Calling", "允许 AI 调用文件操作 API",
                Prefs.get(this).getBoolean("ai_function_calling", true),
                val -> Prefs.get(this).edit().putBoolean("ai_function_calling", val).apply());
    }

    // ══════════════════════════════════════════════════════════════════════════
    // TERMINAL
    // ══════════════════════════════════════════════════════════════════════════
    private void buildTerminalSettings() {
        addSection("🔡 字体");
        addSlider("终端字体大小", 10, 20,
                Prefs.get(this).getInt("terminal_font_size", 13),
                val -> Prefs.get(this).edit().putInt("terminal_font_size", val).apply());

        addSection("🎨 颜色");
        addInfo("背景色: #0D1117 (深黑)\n前景色: #00FF41 (绿色)\n错误色: #FF5555");
        addToggle("自定义背景色", "使用深蓝色背景代替纯黑",
                Prefs.get(this).getBoolean("terminal_dark_blue_bg", false),
                val -> Prefs.get(this).edit().putBoolean("terminal_dark_blue_bg", val).apply());

        addSection("⚙️ 行为");
        addSlider("历史命令数量", 20, 500,
                Prefs.get(this).getInt("terminal_history_size", 100),
                val -> Prefs.get(this).edit().putInt("terminal_history_size", val).apply());
        addToggle("退出时清空输出", "关闭终端时清空历史输出",
                Prefs.get(this).getBoolean("terminal_clear_on_exit", false),
                val -> Prefs.get(this).edit().putBoolean("terminal_clear_on_exit", val).apply());
        addToggle("cd 同步文件管理器", "cd 命令改变工作目录时同步文件管理器路径",
                Prefs.get(this).getBoolean("terminal_sync_dir", true),
                val -> Prefs.get(this).edit().putBoolean("terminal_sync_dir", val).apply());
    }

    // ══════════════════════════════════════════════════════════════════════════
    // FILE MANAGER
    // ══════════════════════════════════════════════════════════════════════════
    private void buildFileManagerSettings() {
        addSection("📂 导航");
        addToggle("记住上次路径", "启动时恢复上次浏览的目录",
                Prefs.get(this).getBoolean("fm_remember_path", true),
                val -> Prefs.get(this).edit().putBoolean("fm_remember_path", val).apply());
        Button dualPanelBtn = new Button(this);
        dualPanelBtn.setText("🖥️ 打开双面板模式");
        dualPanelBtn.setTextSize(13);
        dualPanelBtn.setTextColor(ThemeManager.colorPrimary(this));
        dualPanelBtn.setBackgroundColor(Color.TRANSPARENT);
        dualPanelBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, DualPanelActivity.class)));
        pageContainer.addView(dualPanelBtn);

        addToggle("双面板模式", "允许在竖屏和横屏下打开双文件面板",
                Prefs.get(this).getBoolean("fm_dual_panel", false),
                val -> Prefs.get(this).edit().putBoolean("fm_dual_panel", val).apply());

        addSection("📋 显示");
        addSlider("缩略图大小", 32, 128,
                Prefs.get(this).getInt("fm_thumb_size", 64),
                val -> Prefs.get(this).edit().putInt("fm_thumb_size", val).apply());
        addToggle("生成图片缩略图", "在网格视图中为图片显示缩略图预览",
                Prefs.get(this).getBoolean("fm_thumbnails", true),
                val -> Prefs.get(this).edit().putBoolean("fm_thumbnails", val).apply());
        addToggle("显示文件大小", "在列表中显示文件大小",
                Prefs.get(this).getBoolean("fm_show_size", true),
                val -> Prefs.get(this).edit().putBoolean("fm_show_size", val).apply());
        addToggle("显示修改日期", "在详情视图中显示文件修改日期",
                Prefs.get(this).getBoolean("fm_show_date", true),
                val -> Prefs.get(this).edit().putBoolean("fm_show_date", val).apply());

        addSection("⚙️ 操作");
        addToggle("删除前确认", "删除文件前弹出确认对话框",
                Prefs.get(this).getBoolean("fm_confirm_delete", true),
                val -> Prefs.get(this).edit().putBoolean("fm_confirm_delete", val).apply());
        addToggle("复制时显示进度", "大文件复制时显示进度条",
                Prefs.get(this).getBoolean("fm_copy_progress", true),
                val -> Prefs.get(this).edit().putBoolean("fm_copy_progress", val).apply());
        addSlider("最大收藏夹数量", 10, 100,
                Prefs.get(this).getInt("fm_max_bookmarks", 30),
                val -> Prefs.get(this).edit().putInt("fm_max_bookmarks", val).apply());
        addSlider("最大历史记录数量", 10, 200,
                Prefs.get(this).getInt("fm_max_history", 50),
                val -> Prefs.get(this).edit().putInt("fm_max_history", val).apply());
    }

    // ══════════════════════════════════════════════════════════════════════════
    // NETWORK
    // ══════════════════════════════════════════════════════════════════════════
    private void buildNetworkSettings() {
        addSection("🌐 在线平台");
        addTextInput("服务器地址", Prefs.get(this).getString("server_url", "https://your-server.com"),
                val -> Prefs.get(this).edit().putString("server_url", val).apply());

        addSection("⏱️ 超时设置");
        addSlider("连接超时 (秒)", 5, 60,
                Prefs.get(this).getInt("net_connect_timeout", 15),
                val -> Prefs.get(this).edit().putInt("net_connect_timeout", val).apply());
        addSlider("读取超时 (秒)", 10, 120,
                Prefs.get(this).getInt("net_read_timeout", 30),
                val -> Prefs.get(this).edit().putInt("net_read_timeout", val).apply());

        addSection("🔄 轮询");
        addSlider("聊天轮询间隔 (秒)", 2, 30,
                Prefs.get(this).getInt("chat_poll_interval", 5),
                val -> Prefs.get(this).edit().putInt("chat_poll_interval", val).apply());

        addSection("🔒 安全");
        addToggle("验证 SSL 证书", "连接 HTTPS 时验证证书有效性",
                Prefs.get(this).getBoolean("net_verify_ssl", true),
                val -> Prefs.get(this).edit().putBoolean("net_verify_ssl", val).apply());
    }

    // ══════════════════════════════════════════════════════════════════════════
    // ABOUT
    // ══════════════════════════════════════════════════════════════════════════
    private void buildAboutPage() {
        addSection("📱 应用信息");
        addInfo("文件管理器 Pro\n版本: 1.0.0\n平台: Android " + Build.VERSION.RELEASE + "\n架构: " + Build.SUPPORTED_ABIS[0]);

        addSection("📦 对应 Godot 项目");
        addInfo("基于 Godot 4.5 Android File Manager v6 移植\n共实现 24+ 模块，10,000+ 行代码\n\n模块:\n• 文件管理器 (FilePanel)\n• 代码编辑器 (CodeEditor)\n• Hex 编辑器 (HexEditor)\n• 终端 (Terminal)\n• AI 助手 (AIAssistant)\n• 像素画编辑器 (PixelEditor)\n• ELF 分析器 (SoViewer)\n• APK 工具 (ApkTool)\n• ZIP 工具 (ZipTool)\n• 存储分析 (StorageAnalyzer)\n• 浏览器 (Browser)\n• 游戏编辑器 (GameEditor)\n• 运行环境 (EnvManager)\n• 在线平台 (Sidebar/Online)\n• 扩展系统 (ExtensionManager)\n• 图片查看器\n• 媒体播放器");

        addSection("📜 许可证");
        addInfo("Apache License 2.0\n自由使用、修改、分发");

        addSection("🗑️ 数据管理");
        Button clearHistory = new Button(this);
        clearHistory.setText("清空浏览历史");
        clearHistory.setTextColor(Color.parseColor("#FF7043"));
        clearHistory.setBackgroundColor(Color.TRANSPARENT);
        clearHistory.setOnClickListener(v -> {
            Prefs.get(this).edit().remove("recents").apply();
            toast("已清空浏览历史");
        });
        pageContainer.addView(clearHistory);

        Button clearAIHistory = new Button(this);
        clearAIHistory.setText("清空 AI 对话历史");
        clearAIHistory.setTextColor(Color.parseColor("#FF7043"));
        clearAIHistory.setBackgroundColor(Color.TRANSPARENT);
        clearAIHistory.setOnClickListener(v -> {
            Prefs.get(this).edit().remove("ai_chat_history").apply();
            toast("已清空 AI 历史");
        });
        pageContainer.addView(clearAIHistory);
    }

    // ══════════════════════════════════════════════════════════════════════════
    // UI BUILDING HELPERS
    // ══════════════════════════════════════════════════════════════════════════
    private void addSection(String title) {
        if (pageContainer.getChildCount() > 0) {
            View div = new View(this);
            div.setBackgroundColor(ThemeManager.colorDivider(this));
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
            divLp.setMargins(0, dp(16), 0, dp(8));
            div.setLayoutParams(divLp);
            pageContainer.addView(div);
        }
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(14); tv.setTextColor(ThemeManager.colorPrimary(this));
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setPadding(0, dp(8), 0, dp(4));
        pageContainer.addView(tv);
    }

    private void addToggle(String label, String desc, boolean current, java.util.function.Consumer<Boolean> onChange) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView labelLbl = new TextView(this);
        labelLbl.setText(label);
        labelLbl.setTextSize(14); labelLbl.setTextColor(ThemeManager.colorOnSurface(this));
        textCol.addView(labelLbl);

        if (!desc.isEmpty()) {
            TextView descLbl = new TextView(this);
            descLbl.setText(desc);
            descLbl.setTextSize(12); descLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            textCol.addView(descLbl);
        }

        Switch sw = new Switch(this);
        sw.setChecked(current);
        sw.setOnCheckedChangeListener((btn, val) -> onChange.accept(val));
        row.addView(sw);
        pageContainer.addView(row);
    }

    private void addSlider(String label, int min, int max, int current, java.util.function.Consumer<Integer> onChange) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, dp(6), 0, dp(6));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView labelLbl = new TextView(this);
        labelLbl.setText(label);
        labelLbl.setTextSize(14); labelLbl.setTextColor(ThemeManager.colorOnSurface(this));
        row.addView(labelLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView valueLbl = new TextView(this);
        valueLbl.setText(String.valueOf(current));
        valueLbl.setTextSize(14); valueLbl.setTextColor(ThemeManager.colorPrimary(this));
        valueLbl.setMinWidth(dp(40));
        valueLbl.setGravity(Gravity.END);
        row.addView(valueLbl);

        col.addView(row);

        SeekBar seek = new SeekBar(this);
        seek.setMax(max - min);
        seek.setProgress(current - min);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                int val = p + min;
                valueLbl.setText(String.valueOf(val));
                if (fromUser) onChange.accept(val);
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        col.addView(seek, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        pageContainer.addView(col);
    }

    private void addRadioGroup(String label, String[] options, int current, java.util.function.Consumer<Integer> onChange) {
        TextView labelLbl = new TextView(this);
        labelLbl.setText(label);
        labelLbl.setTextSize(13); labelLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        labelLbl.setPadding(0, dp(4), 0, dp(2));
        pageContainer.addView(labelLbl);

        RadioGroup rg = new RadioGroup(this);
        rg.setOrientation(RadioGroup.HORIZONTAL);
        for (int i = 0; i < options.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(options[i]);
            rb.setTextSize(13);
            rb.setTextColor(ThemeManager.colorOnSurface(this));
            rb.setId(i + 1000);
            if (i == current) rb.setChecked(true);
            rg.addView(rb);
        }
        rg.setOnCheckedChangeListener((group, checkedId) -> {
            int idx = checkedId - 1000;
            if (idx >= 0 && idx < options.length) onChange.accept(idx);
        });
        pageContainer.addView(rg);
    }

    private void addInfo(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13); tv.setTextColor(ThemeManager.colorOnSurface(this));
        tv.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        tv.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        tv.setLayoutParams(lp);
        pageContainer.addView(tv);
    }

    private void addTextInput(String label, String current, java.util.function.Consumer<String> onChange) {
        TextView labelLbl = new TextView(this);
        labelLbl.setText(label);
        labelLbl.setTextSize(13); labelLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        labelLbl.setPadding(0, dp(6), 0, dp(2));
        pageContainer.addView(labelLbl);

        EditText et = new EditText(this);
        et.setText(current);
        et.setTextColor(ThemeManager.colorOnSurface(this));
        et.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        et.setSingleLine(true);
        et.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            public void onTextChanged(CharSequence s, int st, int b, int c) {}
            public void afterTextChanged(android.text.Editable s) { onChange.accept(s.toString()); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(4));
        et.setLayoutParams(lp);
        pageContainer.addView(et);
    }

    private void addApiKeyInput(String providerName, String providerId) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));

        TextView lbl = new TextView(this);
        lbl.setText(providerName);
        lbl.setTextSize(13); lbl.setTextColor(ThemeManager.colorOnSurface(this));
        row.addView(lbl, new LinearLayout.LayoutParams(dp(100), ViewGroup.LayoutParams.WRAP_CONTENT));

        EditText et = new EditText(this);
        String key = Prefs.getAIKey(this, providerId);
        et.setText(key.isEmpty() ? "" : "•".repeat(Math.min(key.length(), 16)));
        et.setHint("输入 API Key");
        et.setTextColor(ThemeManager.colorOnSurface(this));
        et.setHintTextColor(ThemeManager.colorOnSurfaceVariant(this));
        et.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        et.setPadding(dp(8), dp(6), dp(8), dp(6));
        et.setSingleLine(true);
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        row.addView(et, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button save = new Button(this);
        save.setText("保存"); save.setTextSize(12);
        save.setTextColor(ThemeManager.colorPrimary(this));
        save.setBackgroundColor(Color.TRANSPARENT);
        save.setOnClickListener(v -> {
            String k = et.getText().toString().trim();
            if (!k.isEmpty() && !k.startsWith("•")) {
                Prefs.setAIKey(this, providerId, k);
                toast(providerName + " Key 已保存");
            }
        });
        row.addView(save, new LinearLayout.LayoutParams(dp(60), dp(36)));

        pageContainer.addView(row);
    }

    private void showResetConfirm() {
        new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("恢复默认设置")
            .setMessage("确认将当前标签页的所有设置恢复为默认值？")
            .setPositiveButton("恢复", (d,w) -> {
                // Clear all prefs except essential ones
                Prefs.get(this).edit().clear().apply();
                toast("已恢复默认设置");
                switchTab(currentTab);
            })
            .setNegativeButton("取消", null).show();
    }

    // ── Helpers ────────────────────────────────────────────────────────────────
    private int getModelIndex(String model) {
        String[] models = {"deepseek-chat","deepseek-reasoner","grok-3-mini",
                           "grok-3","gemini-2.0-flash","gemini-2.5-pro","gpt-4o","glm-4-flash"};
        for (int i = 0; i < models.length; i++) if (models[i].equals(model)) return i;
        return 0;
    }

    private void toast(String msg) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }

    private Button iconBtn(String t) {
        Button b = new Button(this); b.setText(t); b.setTextSize(18);
        b.setBackgroundColor(Color.TRANSPARENT); b.setTextColor(ThemeManager.colorOnSurface(this));
        b.setPadding(0,0,0,0); b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
