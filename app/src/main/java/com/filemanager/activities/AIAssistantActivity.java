package com.filemanager.activities;
import com.filemanager.utils.FileUtils;

import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.models.FileItem;
import com.filemanager.utils.*;

import org.json.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/**
 * AI 助手 — Agent 版
 *
 * 架构：
 *   用户消息 → [AI] → 解析 ToolCall JSON → 执行本地工具 → 注入结果 → [AI] → ... → 最终回复
 *
 * 工具列表：
 *   read_file      读取文件内容
 *   write_file     写入/创建文件（需确认）
 *   append_file    向文件追加内容
 *   list_dir       列出目录
 *   search_files   在目录递归搜索文件名
 *   find_large     找出最大文件
 *   get_file_info  获取文件详情
 *   delete_file    删除文件（需确认）
 *   create_dir     创建目录
 *   move_file      移动/重命名文件（需确认）
 *   copy_file      复制文件
 *   run_shell      通过 Termux 执行 Shell 命令
 */
public class AIAssistantActivity extends AppCompatActivity {

    // ── Providers ─────────────────────────────────────────────────────────────
    private static final Map<String, String> MODEL_ENDPOINT = new LinkedHashMap<>();
    private static final Map<String, String> MODEL_LABELS   = new LinkedHashMap<>();
    static {
        MODEL_ENDPOINT.put("deepseek-chat",     "https://api.deepseek.com/chat/completions");
        MODEL_ENDPOINT.put("deepseek-reasoner", "https://api.deepseek.com/chat/completions");
        MODEL_ENDPOINT.put("grok-3-mini",       "https://api.x.ai/v1/chat/completions");
        MODEL_ENDPOINT.put("grok-3",            "https://api.x.ai/v1/chat/completions");
        MODEL_ENDPOINT.put("gemini-2.0-flash",  "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent");
        MODEL_ENDPOINT.put("gemini-2.5-pro",    "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-pro:generateContent");
        MODEL_ENDPOINT.put("gpt-4o",            "https://api.openai.com/v1/chat/completions");
        MODEL_ENDPOINT.put("glm-4-flash",       "https://open.bigmodel.cn/api/paas/v4/chat/completions");

        MODEL_LABELS.put("deepseek-chat",     "🔵 DeepSeek Chat");
        MODEL_LABELS.put("deepseek-reasoner", "🔵 DeepSeek Reasoner");
        MODEL_LABELS.put("grok-3-mini",       "⚡ Grok 3 Mini");
        MODEL_LABELS.put("grok-3",            "⚡ Grok 3");
        MODEL_LABELS.put("gemini-2.0-flash",  "🟡 Gemini 2.0 Flash");
        MODEL_LABELS.put("gemini-2.5-pro",    "🟡 Gemini 2.5 Pro");
        MODEL_LABELS.put("gpt-4o",            "🟢 GPT-4o");
        MODEL_LABELS.put("glm-4-flash",       "🟣 GLM-4 Flash");
    }

    // ── Tool definitions (injected in system prompt) ──────────────────────────
    private static final String TOOLS_SCHEMA = "[\n" +
        "  {\"name\":\"read_file\",       \"desc\":\"读取文件内容\",           \"params\":{\"path\":\"string（必填，绝对路径）\", \"max_bytes\":\"int（可选，默认16384）\"}},\n" +
        "  {\"name\":\"write_file\",      \"desc\":\"写入文件（覆盖）\",         \"params\":{\"path\":\"string（必填）\", \"content\":\"string（必填）\"}},\n" +
        "  {\"name\":\"append_file\",     \"desc\":\"追加内容到文件末尾\",       \"params\":{\"path\":\"string（必填）\", \"content\":\"string（必填）\"}},\n" +
        "  {\"name\":\"list_dir\",        \"desc\":\"列出目录内容\",            \"params\":{\"path\":\"string（必填）\", \"show_hidden\":\"bool（可选）\"}},\n" +
        "  {\"name\":\"search_files\",    \"desc\":\"递归搜索文件名\",           \"params\":{\"dir\":\"string（必填）\", \"pattern\":\"string（必填，支持*通配符）\", \"max_results\":\"int（可选，默认50）\"}},\n" +
        "  {\"name\":\"find_large\",      \"desc\":\"找出最大的 N 个文件\",       \"params\":{\"dir\":\"string（必填）\", \"limit\":\"int（可选，默认10）\"}},\n" +
        "  {\"name\":\"get_file_info\",   \"desc\":\"获取文件/目录详细信息\",     \"params\":{\"path\":\"string（必填）\"}},\n" +
        "  {\"name\":\"delete_file\",     \"desc\":\"删除文件或目录\",           \"params\":{\"path\":\"string（必填）\"}},\n" +
        "  {\"name\":\"create_dir\",      \"desc\":\"创建目录（包含父目录）\",    \"params\":{\"path\":\"string（必填）\"}},\n" +
        "  {\"name\":\"move_file\",       \"desc\":\"移动或重命名文件\",         \"params\":{\"src\":\"string（必填）\", \"dst\":\"string（必填）\"}},\n" +
        "  {\"name\":\"copy_file\",       \"desc\":\"复制文件或目录\",           \"params\":{\"src\":\"string（必填）\", \"dst\":\"string（必填）\"}},\n" +
        "  {\"name\":\"run_shell\",       \"desc\":\"通过 Termux 执行 Shell 命令（需要安装 Termux）\", \"params\":{\"command\":\"string（必填）\"}}\n" +
        "]";

    private static final String SYSTEM_PROMPT =
        "你是一个 Android 文件管理器的 AI 助手，可以直接操作本地文件系统。\n\n" +
        "## 使用工具\n" +
        "当你需要操作文件时，在回复中输出一个 JSON 代码块来调用工具。格式如下：\n" +
        "```tool_call\n" +
        "{\"tool\": \"工具名\", \"params\": {\"参数名\": \"参数值\"}}\n" +
        "```\n\n" +
        "工具调用后，系统会执行并将结果以 [TOOL_RESULT] 的形式返回给你。\n" +
        "你可以在一次回复中调用多个工具（依次写多个 tool_call 块），也可以根据上一个工具结果决定是否调用下一个。\n\n" +
        "## 可用工具\n" + TOOLS_SCHEMA + "\n\n" +
        "## 规则\n" +
        "- 使用绝对路径\n" +
        "- 对于写入、删除、移动等修改操作，在调用工具前先告知用户你的计划\n" +
        "- 如果工具返回错误，告知用户并提出替代方案\n" +
        "- 文件内容过长时，先读取部分内容\n" +
        "- 用中文回复，简洁专业\n" +
        "- 当前工作目录: {{CWD}}";

    // ── State ─────────────────────────────────────────────────────────────────
    private LinearLayout chatLayout;
    private ScrollView   chatScroll;
    private EditText     inputField;
    private Button       sendBtn;
    private TextView     modelLabel;
    private ProgressBar  typing;
    private TextView     statusLabel;    // shows "AI 正在调用工具…"
    private String       currentModel;
    private String       currentPath;
    private List<JSONObject> messages = new ArrayList<>();
    private ExecutorService executor  = Executors.newSingleThreadExecutor();
    private volatile boolean isBusy   = false;

    // Pending confirmations for destructive operations
    private volatile boolean confirmResult = false;
    private final Object confirmLock = new Object();

    // Quick prompts
    private static final String[][] QUICK_PROMPTS = {
        {"📂 列出当前目录", "列出当前目录 {{CWD}} 的所有文件和文件夹"},
        {"🔍 找最大文件",   "在 {{CWD}} 找出最大的10个文件"},
        {"📊 目录统计",     "统计 {{CWD}} 目录的大小和文件数量"},
        {"✏️ 分析文件",     "读取并分析 {{CWD}} 下的代码文件"},
        {"🔎 搜索文件",     "在 {{CWD}} 递归搜索文件"},
        {"🗂️ 整理建议",     "分析 {{CWD}} 目录结构，给出整理建议"},
    };

    // ─────────────────────────────────────────────────────────────────────────
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        currentModel = Prefs.getAIModel(this);
        if (currentModel.isEmpty() || !MODEL_ENDPOINT.containsKey(currentModel))
            currentModel = "deepseek-chat";
        currentPath = getIntent().getStringExtra("context_path");
        if (currentPath == null || currentPath.isEmpty())
            currentPath = FileUtils.getStorageRoot();
        buildUI();
    }

    private void buildUI() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.colorSurface(this));
        setContentView(root);

        root.addView(buildToolbar());
        root.addView(buildQuickPromptBar());

        chatScroll = new ScrollView(this);
        chatScroll.setFillViewport(true);
        chatLayout = new LinearLayout(this);
        chatLayout.setOrientation(LinearLayout.VERTICAL);
        chatLayout.setPadding(dp(8), dp(8), dp(8), dp(8));
        chatScroll.addView(chatLayout);
        root.addView(chatScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Status bar (tool activity indicator)
        statusLabel = new TextView(this);
        statusLabel.setTextSize(12);
        statusLabel.setTextColor(ThemeManager.colorPrimary(this));
        statusLabel.setPadding(dp(12), dp(4), dp(12), dp(4));
        statusLabel.setVisibility(View.GONE);
        root.addView(statusLabel);

        typing = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        typing.setIndeterminate(true);
        typing.setVisibility(View.GONE);
        root.addView(typing, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        root.addView(buildInputBar());

        addSystemMessage("👋 你好！我是 AI 文件助手，可以直接读取、修改本地文件。\n\n" +
                "📍 当前目录：" + currentPath + "\n\n" +
                "我支持的操作：读文件、写文件、列目录、搜索文件、删除、移动、复制等。\n" +
                "直接用自然语言告诉我要做什么。");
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

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("🤖 AI 文件助手");
        title.setTextSize(17); title.setTextColor(ThemeManager.colorOnSurface(this));
        titleCol.addView(title);
        modelLabel = new TextView(this);
        modelLabel.setText(MODEL_LABELS.getOrDefault(currentModel, currentModel));
        modelLabel.setTextSize(12); modelLabel.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        titleCol.addView(modelLabel);
        bar.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button modelBtn = iconBtn("🔄");
        modelBtn.setOnClickListener(v -> showModelPicker());
        bar.addView(modelBtn, lp(dp(44), dp(44)));

        Button keyBtn = iconBtn("🔑");
        keyBtn.setOnClickListener(v -> showApiKeySettings());
        bar.addView(keyBtn, lp(dp(44), dp(44)));

        Button cdBtn = iconBtn("📂");
        cdBtn.setOnClickListener(v -> showChangeDirDialog());
        bar.addView(cdBtn, lp(dp(44), dp(44)));

        Button floatBtn = iconBtn("🫧");
        floatBtn.setOnClickListener(v -> launchAIFloat());
        bar.addView(floatBtn, lp(dp(44), dp(44)));

        Button clearBtn = iconBtn("🗑");
        clearBtn.setOnClickListener(v -> clearChat());
        bar.addView(clearBtn, lp(dp(44), dp(44)));

        return bar;
    }

    private View buildQuickPromptBar() {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setPadding(dp(8), dp(6), dp(8), dp(6));
        strip.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        for (String[] qp : QUICK_PROMPTS) {
            Button b = new Button(this);
            b.setText(qp[0]);
            b.setTextSize(12);
            b.setTextColor(ThemeManager.colorPrimary(this));
            b.setBackgroundColor(ThemeManager.colorSurface(this));
            b.setPadding(dp(12), dp(4), dp(12), dp(4));
            b.setOnClickListener(v -> {
                String prompt = qp[1].replace("{{CWD}}", currentPath);
                sendMessage(prompt);
            });
            LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
            lp2.setMargins(0, 0, dp(8), 0);
            strip.addView(b, lp2);
        }
        hsv.addView(strip);
        return hsv;
    }

    private View buildInputBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        bar.setPadding(dp(8), dp(6), dp(8), dp(6));
        bar.setGravity(Gravity.BOTTOM);

        inputField = new EditText(this);
        inputField.setHint("向 AI 提问，或让它帮你操作文件...");
        inputField.setTextColor(ThemeManager.colorOnSurface(this));
        inputField.setHintTextColor(ThemeManager.colorOnSurfaceVariant(this));
        inputField.setTextSize(14);
        inputField.setMaxLines(6);
        inputField.setBackgroundColor(ThemeManager.colorSurface(this));
        inputField.setPadding(dp(10), dp(8), dp(10), dp(8));
        bar.addView(inputField, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        sendBtn = new Button(this);
        sendBtn.setText("▶");
        sendBtn.setTextSize(20);
        sendBtn.setTextColor(ThemeManager.colorSurface(this));
        sendBtn.setBackgroundColor(ThemeManager.colorPrimary(this));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(46), dp(46));
        slp.setMargins(dp(6), 0, 0, 0);
        sendBtn.setOnClickListener(v -> {
            String text = inputField.getText().toString().trim();
            if (!text.isEmpty()) sendMessage(text);
        });
        bar.addView(sendBtn, slp);
        return bar;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // AGENT LOOP
    // ══════════════════════════════════════════════════════════════════════════
    private void sendMessage(String text) {
        if (isBusy) { toast("AI 正忙，请稍候"); return; }
        inputField.setText("");
        addUserBubble(text);
        try {
            messages.add(new JSONObject().put("role", "user").put("content", text));
        } catch (JSONException ignored) {}

        String apiKey = getApiKey(currentModel);
        if (apiKey.isEmpty()) {
            addAssistantBubble("⚠️ 未配置 API Key，请点击工具栏 🔑 设置。");
            return;
        }

        setBusy(true);
        executor.execute(() -> agentLoop(apiKey, 0));
    }

    /**
     * 核心 Agent 循环：调用 AI → 解析 tool_call → 执行 → 注入结果 → 再次调用 AI
     * 最多迭代 MAX_TURNS 轮防止死循环
     */
    private static final int MAX_TURNS = 8;

    private void agentLoop(String apiKey, int turn) {
        if (turn >= MAX_TURNS) {
            runOnUiThread(() -> {
                addAssistantBubble("⚠️ 已达到最大工具调用轮次（" + MAX_TURNS + "），停止执行。");
                setBusy(false);
            });
            return;
        }
        try {
            String rawReply = callAI(apiKey);
            // Check for tool calls in reply
            List<ToolCall> calls = parseToolCalls(rawReply);
            // Extract the text part (everything outside tool_call blocks)
            String textPart = stripToolCallBlocks(rawReply).trim();

            if (!textPart.isEmpty()) {
                final String t = textPart;
                runOnUiThread(() -> addAssistantBubble(t));
            }

            if (calls.isEmpty()) {
                // No tool calls → final answer
                try {
                    messages.add(new JSONObject().put("role", "assistant").put("content", rawReply));
                } catch (JSONException ignored) {}
                runOnUiThread(() -> setBusy(false));
                return;
            }

            // Add AI reply to history
            try {
                messages.add(new JSONObject().put("role", "assistant").put("content", rawReply));
            } catch (JSONException ignored) {}

            // Execute each tool call sequentially
            StringBuilder toolResults = new StringBuilder();
            for (ToolCall call : calls) {
                runOnUiThread(() -> setStatus("🔧 调用工具: " + call.tool + " …"));
                ToolResult result = executeTool(call);
                toolResults.append("[TOOL_RESULT: ").append(call.tool).append("]\n")
                           .append(result.output).append("\n\n");

                // Show tool result as a system bubble
                final ToolCall fc = call;
                final ToolResult fr = result;
                runOnUiThread(() -> addToolBubble(fc, fr));

                if (result.fatal) break; // user cancelled or critical error
            }

            // Inject tool results back to context and loop
            try {
                messages.add(new JSONObject().put("role", "user")
                    .put("content", toolResults.toString().trim()));
            } catch (JSONException ignored) {}

            agentLoop(apiKey, turn + 1);

        } catch (Exception e) {
            final String msg = e.getMessage();
            runOnUiThread(() -> {
                addAssistantBubble("❌ 请求失败: " + msg);
                setBusy(false);
            });
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // TOOL CALL PARSING
    // ══════════════════════════════════════════════════════════════════════════
    private static class ToolCall {
        String tool;
        JSONObject params;
        ToolCall(String t, JSONObject p) { tool = t; params = p; }
    }

    private static class ToolResult {
        String output;
        boolean fatal;    // user cancelled a destructive op
        boolean success;
        ToolResult(String o, boolean s) { output = o; success = s; }
        ToolResult(String o, boolean s, boolean f) { output = o; success = s; fatal = f; }
    }

    /** Parse all ```tool_call … ``` blocks from AI reply */
    private List<ToolCall> parseToolCalls(String reply) {
        List<ToolCall> result = new ArrayList<>();
        // Match ```tool_call … ``` or ```json … ``` blocks with "tool" key
        Pattern p = Pattern.compile("```(?:tool_call|json)\\s*\\n([\\s\\S]*?)```", Pattern.MULTILINE);
        Matcher m = p.matcher(reply);
        while (m.find()) {
            String json = m.group(1).trim();
            try {
                JSONObject obj = new JSONObject(json);
                if (obj.has("tool")) {
                    result.add(new ToolCall(
                        obj.getString("tool"),
                        obj.optJSONObject("params") != null ? obj.getJSONObject("params") : new JSONObject()
                    ));
                }
            } catch (JSONException ignored) {}
        }
        return result;
    }

    /** Remove tool_call blocks, keep only text */
    private String stripToolCallBlocks(String reply) {
        return reply.replaceAll("```(?:tool_call|json)\\s*\\n[\\s\\S]*?```", "").trim();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // TOOL ENGINE
    // ══════════════════════════════════════════════════════════════════════════
    private static final int READ_MAX_DEFAULT = 16384;  // 16 KB default read
    private static final int READ_HARD_LIMIT  = 65536;  // 64 KB hard limit

    private ToolResult executeTool(ToolCall call) {
        try {
            switch (call.tool) {
                case "read_file":      return toolReadFile(call.params);
                case "write_file":     return toolWriteFile(call.params, false);
                case "append_file":    return toolWriteFile(call.params, true);
                case "list_dir":       return toolListDir(call.params);
                case "search_files":   return toolSearchFiles(call.params);
                case "find_large":     return toolFindLarge(call.params);
                case "get_file_info":  return toolGetFileInfo(call.params);
                case "delete_file":    return toolDeleteFile(call.params);
                case "create_dir":     return toolCreateDir(call.params);
                case "move_file":      return toolMoveFile(call.params);
                case "copy_file":      return toolCopyFile(call.params);
                case "run_shell":      return toolRunShell(call.params);
                default: return new ToolResult("未知工具: " + call.tool, false);
            }
        } catch (Exception e) {
            return new ToolResult("工具执行异常: " + e.getMessage(), false);
        }
    }

    // ── read_file ────────────────────────────────────────────────────────────
    private ToolResult toolReadFile(JSONObject p) throws Exception {
        String path = requirePath(p, "path");
        int maxBytes = Math.min(p.optInt("max_bytes", READ_MAX_DEFAULT), READ_HARD_LIMIT);
        File f = resolveFile(path);
        if (!f.exists()) return new ToolResult("文件不存在: " + f.getAbsolutePath(), false);
        if (f.isDirectory()) return new ToolResult("路径是目录，请用 list_dir", false);

        long size = f.length();
        String content = FileUtils.readText(f);
        boolean truncated = false;
        if (content.length() > maxBytes) {
            content = content.substring(0, maxBytes);
            truncated = true;
        }
        String info = "文件: " + f.getAbsolutePath() + "\n大小: " + fmtSize(size)
            + (truncated ? "  [仅读取前 " + fmtSize(maxBytes) + "]" : "") + "\n\n" + content;
        return new ToolResult(info, true);
    }

    // ── write_file / append_file ─────────────────────────────────────────────
    private ToolResult toolWriteFile(JSONObject p, boolean append) throws Exception {
        String path    = requirePath(p, "path");
        String content = p.optString("content", "");
        File f = resolveFile(path);

        boolean exists = f.exists();
        String action  = append ? "追加到" : (exists ? "覆盖写入" : "创建并写入");

        // Require confirmation on the main thread
        boolean confirmed = askConfirmOnMain(
            (append ? "追加文件" : "写入文件"),
            action + ":\n" + f.getAbsolutePath() + "\n\n前30个字符: "
            + content.substring(0, Math.min(30, content.length()))
            + (content.length() > 30 ? "…" : "")
        );
        if (!confirmed) return new ToolResult("用户取消了写入操作", false, true);

        if (append) {
            // Append mode
            try (FileOutputStream fos = new FileOutputStream(f, true);
                 OutputStreamWriter ow = new OutputStreamWriter(fos, StandardCharsets.UTF_8)) {
                ow.write(content);
            }
        } else {
            f.getParentFile().mkdirs();
            FileUtils.writeText(f, content);
        }
        return new ToolResult("✅ " + action + " " + f.getAbsolutePath() + " 成功\n写入 " + content.length() + " 字符", true);
    }

    // ── list_dir ─────────────────────────────────────────────────────────────
    private ToolResult toolListDir(JSONObject p) throws Exception {
        String path = requirePath(p, "path");
        boolean showHidden = p.optBoolean("show_hidden", false);
        File dir = resolveFile(path);
        if (!dir.exists()) return new ToolResult("目录不存在: " + dir.getAbsolutePath(), false);
        if (!dir.isDirectory()) return new ToolResult("不是目录: " + dir.getAbsolutePath(), false);

        List<File> files = FileUtils.listFiles(dir.getAbsolutePath(), showHidden);
        files.sort((a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            return a.getName().compareToIgnoreCase(b.getName());
        });

        int dirs = 0, fileCount = 0;
        long totalSize = 0;
        StringBuilder sb = new StringBuilder("📂 " + dir.getAbsolutePath() + "\n\n");
        for (File f : files) {
            FileItem fi = new FileItem(f);
            sb.append(fi.getEmoji()).append(" ").append(f.getName());
            if (f.isDirectory()) {
                dirs++;
                sb.append("/");
            } else {
                fileCount++;
                totalSize += f.length();
                sb.append("  (").append(fmtSize(f.length())).append(")");
            }
            sb.append("\n");
        }
        sb.append("\n共 ").append(dirs).append(" 个目录，").append(fileCount)
          .append(" 个文件，总大小 ").append(fmtSize(totalSize));
        return new ToolResult(sb.toString(), true);
    }

    // ── search_files ─────────────────────────────────────────────────────────
    private ToolResult toolSearchFiles(JSONObject p) throws Exception {
        String dir     = requirePath(p, "dir");
        String pattern = p.optString("pattern", "*");
        int max        = Math.min(p.optInt("max_results", 50), 200);
        File dirF = resolveFile(dir);
        if (!dirF.exists() || !dirF.isDirectory())
            return new ToolResult("目录不存在: " + dirF.getAbsolutePath(), false);

        // Convert glob to regex
        String regex = "(?i)" + pattern.replace(".", "\\.").replace("*", ".*").replace("?", ".");
        Pattern pat = Pattern.compile(regex);

        List<String> results = new ArrayList<>();
        searchRecursive(dirF, pat, results, max);

        if (results.isEmpty()) return new ToolResult("未找到匹配 '" + pattern + "' 的文件", true);
        StringBuilder sb = new StringBuilder("搜索 '" + pattern + "' 在 " + dir + ":\n\n");
        for (String r : results) sb.append(r).append("\n");
        if (results.size() == max) sb.append("\n（已达到最大结果数 ").append(max).append("，可能还有更多）");
        return new ToolResult(sb.toString(), true);
    }

    private void searchRecursive(File dir, Pattern pat, List<String> results, int max) {
        if (results.size() >= max) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (pat.matcher(f.getName()).matches()) {
                results.add((f.isDirectory() ? "📂 " : "📄 ") + f.getAbsolutePath()
                    + (f.isFile() ? "  (" + fmtSize(f.length()) + ")" : ""));
            }
            if (f.isDirectory()) searchRecursive(f, pat, results, max);
            if (results.size() >= max) return;
        }
    }

    // ── find_large ───────────────────────────────────────────────────────────
    private ToolResult toolFindLarge(JSONObject p) throws Exception {
        String dir = requirePath(p, "dir");
        int limit  = Math.min(p.optInt("limit", 10), 50);
        File dirF  = resolveFile(dir);
        if (!dirF.exists()) return new ToolResult("目录不存在: " + dirF.getAbsolutePath(), false);

        List<File> all = new ArrayList<>();
        collectFilesRecursive(dirF, all, 10000);
        all.sort((a, b) -> Long.compare(b.length(), a.length()));

        StringBuilder sb = new StringBuilder("最大的 " + Math.min(limit, all.size()) + " 个文件:\n\n");
        for (int i = 0; i < Math.min(limit, all.size()); i++) {
            File f = all.get(i);
            sb.append(i+1).append(". ").append(fmtSize(f.length()))
              .append("  ").append(f.getAbsolutePath()).append("\n");
        }
        return new ToolResult(sb.toString(), true);
    }

    private void collectFilesRecursive(File dir, List<File> out, int max) {
        if (out.size() >= max) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isFile()) { out.add(f); if (out.size() >= max) return; }
            else collectFilesRecursive(f, out, max);
        }
    }

    // ── get_file_info ─────────────────────────────────────────────────────────
    private ToolResult toolGetFileInfo(JSONObject p) throws Exception {
        String path = requirePath(p, "path");
        File f = resolveFile(path);
        if (!f.exists()) return new ToolResult("路径不存在: " + f.getAbsolutePath(), false);

        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
        StringBuilder sb = new StringBuilder();
        sb.append("路径: ").append(f.getAbsolutePath()).append("\n");
        sb.append("类型: ").append(f.isDirectory() ? "目录" : "文件").append("\n");
        if (f.isFile()) {
            sb.append("大小: ").append(fmtSize(f.length()))
              .append(" (").append(f.length()).append(" 字节)\n");
        } else {
            File[] children = f.listFiles();
            sb.append("子项: ").append(children == null ? 0 : children.length).append(" 个\n");
        }
        sb.append("修改时间: ").append(sdf.format(new Date(f.lastModified()))).append("\n");
        sb.append("可读: ").append(f.canRead()).append("\n");
        sb.append("可写: ").append(f.canWrite()).append("\n");
        sb.append("可执行: ").append(f.canExecute()).append("\n");
        sb.append("隐藏: ").append(f.isHidden()).append("\n");
        if (f.isFile()) {
            String ext = getExtension(f.getName());
            sb.append("扩展名: ").append(ext.isEmpty() ? "(无)" : ext).append("\n");
        }
        return new ToolResult(sb.toString(), true);
    }

    // ── delete_file ──────────────────────────────────────────────────────────
    private ToolResult toolDeleteFile(JSONObject p) throws Exception {
        String path = requirePath(p, "path");
        File f = resolveFile(path);
        if (!f.exists()) return new ToolResult("路径不存在: " + f.getAbsolutePath(), false);

        String sizeInfo = f.isFile() ? " (" + fmtSize(f.length()) + ")" : " (目录)";
        boolean confirmed = askConfirmOnMain("⚠️ 删除文件",
            "确认删除：\n" + f.getAbsolutePath() + sizeInfo + "\n\n此操作不可撤销！");
        if (!confirmed) return new ToolResult("用户取消了删除操作", false, true);

        boolean ok = FileUtils.deleteRecursive(f);
        return ok ? new ToolResult("✅ 已删除: " + f.getAbsolutePath(), true)
                  : new ToolResult("❌ 删除失败: " + f.getAbsolutePath(), false);
    }

    // ── create_dir ───────────────────────────────────────────────────────────
    private ToolResult toolCreateDir(JSONObject p) throws Exception {
        String path = requirePath(p, "path");
        File f = resolveFile(path);
        if (f.exists()) return new ToolResult("目录已存在: " + f.getAbsolutePath(), true);
        boolean ok = f.mkdirs();
        return ok ? new ToolResult("✅ 已创建目录: " + f.getAbsolutePath(), true)
                  : new ToolResult("❌ 创建失败: " + f.getAbsolutePath(), false);
    }

    // ── move_file ────────────────────────────────────────────────────────────
    private ToolResult toolMoveFile(JSONObject p) throws Exception {
        String srcPath = requirePath(p, "src");
        String dstPath = requirePath(p, "dst");
        File src = resolveFile(srcPath), dst = resolveFile(dstPath);
        if (!src.exists()) return new ToolResult("源不存在: " + src.getAbsolutePath(), false);

        boolean confirmed = askConfirmOnMain("移动/重命名",
            "移动:\n" + src.getAbsolutePath() + "\n→ " + dst.getAbsolutePath());
        if (!confirmed) return new ToolResult("用户取消", false, true);

        dst.getParentFile().mkdirs();
        boolean ok = FileUtils.moveFile(src, dst);
        return ok ? new ToolResult("✅ 已移动到: " + dst.getAbsolutePath(), true)
                  : new ToolResult("❌ 移动失败", false);
    }

    // ── copy_file ────────────────────────────────────────────────────────────
    private ToolResult toolCopyFile(JSONObject p) throws Exception {
        String srcPath = requirePath(p, "src");
        String dstPath = requirePath(p, "dst");
        File src = resolveFile(srcPath), dst = resolveFile(dstPath);
        if (!src.exists()) return new ToolResult("源不存在: " + src.getAbsolutePath(), false);
        dst.getParentFile().mkdirs();
        boolean ok = FileUtils.copyFile(src, dst);
        return ok ? new ToolResult("✅ 已复制到: " + dst.getAbsolutePath(), true)
                  : new ToolResult("❌ 复制失败", false);
    }

    // ── run_shell (via Termux) ────────────────────────────────────────────────
    private ToolResult toolRunShell(JSONObject p) throws Exception {
        String command = p.optString("command", "");
        if (command.isEmpty()) return new ToolResult("命令不能为空", false);
        if (!isTermuxInstalled()) {
            return new ToolResult("❌ Termux 未安装。请从 F-Droid 安装 Termux 后重试。", false);
        }
        boolean confirmed = askConfirmOnMain("执行 Shell 命令",
            "命令:\n" + command + "\n\n请确认命令安全后再执行。");
        if (!confirmed) return new ToolResult("用户取消", false, true);

        // Use TermuxCommandBridge
        final String[] resultHolder = {null};
        final Object lock = new Object();
        int execId = TermuxCommandBridge.nextExecutionId();
        android.app.PendingIntent pi = TermuxCommandBridge.register(this, execId, bundle -> {
            String stdout = bundle.getString(TermuxCommandBridge.EXTRA_STDOUT, "");
            String stderr = bundle.getString(TermuxCommandBridge.EXTRA_STDERR, "");
            int code = bundle.getInt(TermuxCommandBridge.EXTRA_EXIT_CODE, -1);
            resultHolder[0] = "退出码: " + code + "\n"
                + (stdout.isEmpty() ? "" : "stdout:\n" + stdout + "\n")
                + (stderr.isEmpty() ? "" : "stderr:\n" + stderr);
            synchronized (lock) { lock.notifyAll(); }
        });

        android.content.Intent intent = new android.content.Intent();
        intent.setClassName("com.termux", "com.termux.app.RunCommandService");
        intent.setAction("com.termux.RUN_COMMAND");
        intent.putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash");
        intent.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", new String[]{"-c", command});
        intent.putExtra("com.termux.RUN_COMMAND_WORKDIR", currentPath);
        intent.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
        intent.putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pi);
        startService(intent);

        // Wait up to 30 seconds
        synchronized (lock) {
            if (resultHolder[0] == null) lock.wait(30000);
        }
        return resultHolder[0] != null
            ? new ToolResult(resultHolder[0], true)
            : new ToolResult("⏱️ 命令超时（30秒）", false);
    }

    // ── Helper: resolve path (relative → absolute) ───────────────────────────
    private File resolveFile(String path) {
        if (path.startsWith("/")) return new File(path);
        return new File(currentPath, path);
    }

    private String requirePath(JSONObject p, String key) throws Exception {
        String v = p.optString(key, "").trim();
        if (v.isEmpty()) throw new Exception("参数 '" + key + "' 不能为空");
        return v;
    }

    // ── Blocking confirmation dialog on main thread ───────────────────────────
    private boolean askConfirmOnMain(String title, String message) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            throw new IllegalStateException("Cannot call askConfirmOnMain on main thread");
        }
        final boolean[] result = {false};
        final CountDownLatch latch = new CountDownLatch(1);
        runOnUiThread(() -> new AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("确认", (d, w) -> { result[0] = true;  latch.countDown(); })
            .setNegativeButton("取消", (d, w) -> { result[0] = false; latch.countDown(); })
            .setCancelable(false)
            .show());
        try { latch.await(60, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return result[0];
    }

    // ══════════════════════════════════════════════════════════════════════════
    // AI HTTP CALL
    // ══════════════════════════════════════════════════════════════════════════
    private String callAI(String apiKey) throws Exception {
        boolean isGemini = currentModel.startsWith("gemini");
        String endpoint  = MODEL_ENDPOINT.get(currentModel);
        if (endpoint == null) throw new Exception("未知模型: " + currentModel);

        URL url = new URL(isGemini ? endpoint + "?key=" + apiKey : endpoint);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(30000);
        conn.setReadTimeout(90000);
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json");
        if (!isGemini) conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        conn.setDoOutput(true);

        byte[] body = buildRequestBody(isGemini).toString().getBytes(StandardCharsets.UTF_8);
        conn.getOutputStream().write(body);

        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line; while ((line = br.readLine()) != null) sb.append(line).append('\n');
        }
        if (code < 200 || code >= 300) {
            String detail = sb.toString();
            try { detail = new JSONObject(detail.trim()).optString("error", detail); } catch (Exception ignored) {}
            throw new Exception("HTTP " + code + ": " + detail);
        }

        JSONObject resp = new JSONObject(sb.toString().trim());
        if (isGemini) {
            return resp.getJSONArray("candidates")
                       .getJSONObject(0).getJSONObject("content")
                       .getJSONArray("parts").getJSONObject(0).getString("text");
        } else {
            return resp.getJSONArray("choices").getJSONObject(0)
                       .getJSONObject("message").getString("content");
        }
    }

    private JSONObject buildRequestBody(boolean isGemini) throws JSONException {
        JSONObject body = new JSONObject();
        String sysPrmt  = SYSTEM_PROMPT.replace("{{CWD}}", currentPath);

        if (isGemini) {
            JSONArray contents = new JSONArray();
            // System instruction via first user+model turn
            contents.put(new JSONObject().put("role","user")
                .put("parts", new JSONArray().put(new JSONObject().put("text","[系统指令] "+sysPrmt))));
            contents.put(new JSONObject().put("role","model")
                .put("parts", new JSONArray().put(new JSONObject().put("text","明白，我会按照工具调用格式协助管理文件。"))));
            int start = Math.max(0, messages.size() - 10);
            for (int i = start; i < messages.size(); i++) {
                JSONObject m = messages.get(i);
                String role = "assistant".equals(m.optString("role")) ? "model" : "user";
                contents.put(new JSONObject().put("role", role)
                    .put("parts", new JSONArray().put(new JSONObject().put("text", m.getString("content")))));
            }
            body.put("contents", contents);
            body.put("generationConfig", new JSONObject().put("maxOutputTokens", 4096));
        } else {
            body.put("model", currentModel);
            body.put("max_tokens", 4096);
            body.put("stream", false);
            JSONArray msgs = new JSONArray();
            msgs.put(new JSONObject().put("role","system").put("content", sysPrmt));
            int start = Math.max(0, messages.size() - 12);
            for (int i = start; i < messages.size(); i++) msgs.put(messages.get(i));
            body.put("messages", msgs);
        }
        return body;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // BUBBLE BUILDERS
    // ══════════════════════════════════════════════════════════════════════════
    private void addUserBubble(String text) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.setMargins(dp(48), dp(6), dp(6), dp(6));
        row.setLayoutParams(lp2);

        TextView tv = new TextView(this);
        tv.setText(text); tv.setTextSize(14);
        tv.setTextColor(ThemeManager.colorSurface(this));
        tv.setBackgroundColor(ThemeManager.colorPrimary(this));
        tv.setPadding(dp(12), dp(10), dp(12), dp(10));
        tv.setTextIsSelectable(true);
        row.addView(tv);
        chatLayout.addView(row);
        scrollToBottom();
    }

    private void addAssistantBubble(String text) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.START);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.setMargins(dp(6), dp(6), dp(48), dp(6));
        row.setLayoutParams(lp2);

        TextView avatar = new TextView(this);
        avatar.setText("🤖"); avatar.setTextSize(20);
        avatar.setPadding(0, dp(4), dp(6), 0);
        row.addView(avatar);

        TextView tv = new TextView(this);
        tv.setText(text); tv.setTextSize(14);
        tv.setTextColor(ThemeManager.colorOnSurface(this));
        tv.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        tv.setPadding(dp(12), dp(10), dp(12), dp(10));
        tv.setTextIsSelectable(true);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        chatLayout.addView(row);
        scrollToBottom();
    }

    /** Tool call result bubble */
    private void addToolBubble(ToolCall call, ToolResult result) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(result.success
            ? Color.parseColor("#1A2A1A")
            : Color.parseColor("#2A1A1A"));
        card.setPadding(dp(10), dp(8), dp(10), dp(10));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.setMargins(dp(8), dp(3), dp(8), dp(3));
        card.setLayoutParams(lp2);

        TextView header = new TextView(this);
        header.setText((result.success ? "✅ " : "❌ ") + "工具: " + call.tool
            + "\n参数: " + call.params.toString());
        header.setTextSize(11); header.setTextColor(Color.parseColor("#88AABB"));
        card.addView(header);

        View div = new View(this);
        div.setBackgroundColor(Color.parseColor("#33FFFFFF"));
        card.addView(div, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1));

        TextView output = new TextView(this);
        // Limit display to 500 chars
        String displayOut = result.output.length() > 500
            ? result.output.substring(0, 500) + "\n…（结果过长，已截断显示，完整内容已传给AI）"
            : result.output;
        output.setText(displayOut);
        output.setTextSize(12); output.setTextColor(Color.parseColor("#CCDDCC"));
        output.setPadding(0, dp(6), 0, 0);
        output.setTextIsSelectable(true);
        card.addView(output);

        chatLayout.addView(card);
        scrollToBottom();
    }

    private void addSystemMessage(String text) {
        TextView tv = new TextView(this);
        tv.setText(text); tv.setTextSize(13);
        tv.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        tv.setPadding(dp(8), dp(6), dp(8), dp(6));
        tv.setTypeface(null, Typeface.ITALIC);
        chatLayout.addView(tv);
        scrollToBottom();
    }

    private void scrollToBottom() {
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    // ══════════════════════════════════════════════════════════════════════════
    // UI STATE
    // ══════════════════════════════════════════════════════════════════════════
    private void setBusy(boolean busy) {
        isBusy = busy;
        sendBtn.setEnabled(!busy);
        sendBtn.setBackgroundColor(busy
            ? ThemeManager.colorSurfaceVariant(this) : ThemeManager.colorPrimary(this));
        typing.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (!busy) setStatus(null);
    }

    private void setStatus(String msg) {
        if (msg == null || msg.isEmpty()) {
            statusLabel.setVisibility(View.GONE);
        } else {
            statusLabel.setText(msg);
            statusLabel.setVisibility(View.VISIBLE);
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // SETTINGS
    // ══════════════════════════════════════════════════════════════════════════
    private void showModelPicker() {
        String[] ids   = MODEL_LABELS.keySet().toArray(new String[0]);
        String[] names = MODEL_LABELS.values().toArray(new String[0]);
        new AlertDialog.Builder(this)
            .setTitle("选择 AI 模型")
            .setItems(names, (d, idx) -> {
                currentModel = ids[idx];
                Prefs.setAIModel(this, currentModel);
                modelLabel.setText(MODEL_LABELS.get(currentModel));
                addSystemMessage("📌 已切换到 " + MODEL_LABELS.get(currentModel));
            })
            .setNegativeButton("取消", null).show();
    }

    private void showApiKeySettings() {
        // Show all providers at once
        String[] providers = {"deepseek", "xai", "google", "openai", "zhipu"};
        String[] labels    = {"DeepSeek", "Grok (xAI)", "Gemini (Google)", "OpenAI", "Zhipu (GLM)"};

        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(16), dp(8), dp(16), dp(8));

        EditText[] fields = new EditText[providers.length];
        for (int i = 0; i < providers.length; i++) {
            TextView lbl = new TextView(this);
            lbl.setText(labels[i] + " API Key");
            lbl.setTextSize(12); lbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            lbl.setPadding(0, dp(10), 0, dp(2));
            ll.addView(lbl);

            EditText et = new EditText(this);
            et.setText(Prefs.getAIKey(this, providers[i]));
            et.setHint("sk-...");
            et.setTextSize(13);
            et.setInputType(android.text.InputType.TYPE_CLASS_TEXT |
                    android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
            et.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
            et.setPadding(dp(10), dp(8), dp(10), dp(8));
            ll.addView(et);
            fields[i] = et;
        }

        ScrollView sv = new ScrollView(this);
        sv.addView(ll);

        new AlertDialog.Builder(this)
            .setTitle("🔑 API Keys 设置")
            .setView(sv)
            .setPositiveButton("保存全部", (d, w) -> {
                for (int i = 0; i < providers.length; i++) {
                    String v = fields[i].getText().toString().trim();
                    if (!v.isEmpty()) Prefs.setAIKey(this, providers[i], v);
                }
                toast("API Keys 已保存");
            })
            .setNegativeButton("取消", null).show();
    }

    private void showChangeDirDialog() {
        EditText et = new EditText(this);
        et.setText(currentPath);
        et.setTextSize(13);
        new AlertDialog.Builder(this)
            .setTitle("📂 切换工作目录")
            .setView(et)
            .setPositiveButton("确认", (d, w) -> {
                String p = et.getText().toString().trim();
                if (new File(p).isDirectory()) {
                    currentPath = p;
                    addSystemMessage("📍 工作目录切换为: " + currentPath);
                } else {
                    toast("目录不存在: " + p);
                }
            })
            .setNegativeButton("取消", null).show();
    }

    private void clearChat() {
        messages.clear();
        chatLayout.removeAllViews();
        addSystemMessage("🗑 对话已清空。\n模型: " + MODEL_LABELS.getOrDefault(currentModel, currentModel)
            + "\n目录: " + currentPath);
    }

    private String getApiKey(String model) {
        return Prefs.getAIKey(this, getProvider(model));
    }

    private String getProvider(String model) {
        if (model.startsWith("deepseek")) return "deepseek";
        if (model.startsWith("grok"))     return "xai";
        if (model.startsWith("gemini"))   return "google";
        if (model.startsWith("gpt"))      return "openai";
        if (model.startsWith("glm"))      return "zhipu";
        return model;
    }

    private void launchAIFloat() {
        if (android.provider.Settings.canDrawOverlays(this)) {
            android.content.Intent svc = new android.content.Intent(this,
                com.filemanager.services.AIFloatService.class);
            svc.putExtra("action", "start");
            svc.putExtra("dir", currentPath);
            startService(svc);
            toast("🫧 AI 悬浮窗已启动");
        } else {
            startActivity(new android.content.Intent(
                android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:" + getPackageName())));
            toast("请授予「在其他应用上显示」权限");
        }
    }

    // ── Util ──────────────────────────────────────────────────────────────────
    private boolean isTermuxInstalled() {
        try { getPackageManager().getPackageInfo("com.termux", 0); return true; }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { return false; }
    }

    private static String fmtSize(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024*1024) return String.format(Locale.getDefault(), "%.1f KB", b/1024.0);
        if (b < 1024L*1024*1024) return String.format(Locale.getDefault(), "%.1f MB", b/1024.0/1024.0);
        return String.format(Locale.getDefault(), "%.2f GB", b/1024.0/1024.0/1024.0);
    }

    private static String getExtension(String name) {
        int dot = name.lastIndexOf('.');
        return (dot >= 0) ? name.substring(dot + 1).toLowerCase() : "";
    }

    private Button iconBtn(String t) {
        Button b = new Button(this); b.setText(t); b.setTextSize(18);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setTextColor(ThemeManager.colorOnSurface(this));
        b.setPadding(0,0,0,0); b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }
    private void toast(String m) { runOnUiThread(() -> Toast.makeText(this, m, Toast.LENGTH_SHORT).show()); }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }
}
