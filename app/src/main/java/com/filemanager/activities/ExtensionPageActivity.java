package com.filemanager.activities;

import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.extensions.ExtensionManager;
import com.filemanager.utils.ThemeManager;
import com.google.gson.Gson;

import org.json.*;

import java.util.*;
import java.util.concurrent.*;

/**
 * ExtensionPageActivity — 扩展独立功能界面（原生 UI 版本）
 *
 * 设计理念：与 ApkToolActivity 保持一致的原生视觉风格。
 *
 * 扩展通过 register_page(title, renderFn) 注册界面。
 * renderFn 返回两种格式：
 *   1. JSON 对象（推荐）→ 渲染为原生卡片/按钮/列表视图
 *   2. 纯字符串       → 作为文本内容显示
 *
 * JSON 格式（render 函数返回）：
 * {
 *   "sections": [
 *     // 信息块
 *     {"type":"info", "title":"标题", "desc":"描述"},
 *     // 操作卡片（带按钮）
 *     {"type":"card", "title":"卡片标题", "desc":"描述",
 *      "buttons": [
 *        {"label":"按钮文字", "fn":"扩展函数名", "args":[], "style":"primary|secondary|danger|warn"},
 *        {"label":"另一个", "fn":"otherFn", "style":"secondary"}
 *      ]
 *     },
 *     // 列表条目
 *     {"type":"list", "items": [
 *       {"label":"条目标题", "sub":"副标题", "icon":"📄", "fn":"onItemClick", "args":["value"]}
 *     ]},
 *     // 文本输入
 *     {"type":"input", "label":"目录路径:", "key":"inputPath",
 *      "value":"/sdcard/", "hint":"输入路径...", "inputType":"text|number|path"},
 *     // 文本展示
 *     {"type":"text", "content":"结果内容...", "mono":true},
 *     // 水平按钮行
 *     {"type":"actions", "buttons":[...]},
 *     // 分割线
 *     {"type":"divider"}
 *   ]
 * }
 *
 * 扩展函数被调用时，输入框的当前值会作为 {key:value} Map 额外传入：
 *   fn(args..., inputState)
 * 调用结果如含 {refresh:true} 则自动刷新页面。
 */
public class ExtensionPageActivity extends AppCompatActivity {

    private ExtensionManager extManager;
    private String extId;

    private LinearLayout contentLayout;
    private TextView     titleView;
    private TextView     statusView;
    private ProgressBar  progress;
    private WebView      htmlWebView;

    // 输入框状态：key -> EditText（跨刷新保留用户输入）
    private final Map<String, String> inputState = new LinkedHashMap<>();

    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Gson gson = new Gson();

    // ── Lifecycle ─────────────────────────────────────────────────────────────
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        extManager = ExtensionManager.getInstance(this);
        extId = getIntent().getStringExtra("ext_id");
        buildUI();
        renderPage();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        destroyHtmlWebView();
        executor.shutdownNow();
    }

    // ── UI 骨架（仿 ApkToolActivity 风格）────────────────────────────────────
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
        bar.setMinimumHeight(dp(56));

        Button back = iconBtn("←");
        back.setOnClickListener(v -> finish());
        bar.addView(back, lp(dp(52), dp(52)));

        titleView = new TextView(this);
        titleView.setText(findTitle());
        titleView.setTextSize(16);
        titleView.setTextColor(ThemeManager.colorOnSurface(this));
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(titleView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button refreshBtn = iconBtn("\u21ba");
        refreshBtn.setOnClickListener(v -> renderPage());
        bar.addView(refreshBtn, lp(dp(52), dp(52)));

        root.addView(bar);

        // Status strip (like infoLabel in ApkToolActivity)
        statusView = new TextView(this);
        statusView.setTextSize(12);
        statusView.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        statusView.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        statusView.setPadding(dp(12), dp(5), dp(12), dp(5));
        statusView.setVisibility(View.GONE);
        root.addView(statusView);

        // Indeterminate progress bar
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        // Scrollable content
        ScrollView sv = new ScrollView(this);
        contentLayout = new LinearLayout(this);
        contentLayout.setOrientation(LinearLayout.VERTICAL);
        sv.addView(contentLayout);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    // ── 页面渲染入口 ──────────────────────────────────────────────────────────
    private void renderPage() {
        titleView.setText(findTitle());
        clearStatus();
        progress.setVisibility(View.VISIBLE);
        // 调用扩展的 render 函数
        extManager.renderExtensionPage(extId, raw -> runOnUiThread(() -> {
            progress.setVisibility(View.GONE);
            contentLayout.removeAllViews();
            destroyHtmlWebView();
            if (raw == null || raw.isEmpty()) {
                addInfoBlock("暂无内容", "扩展未提供界面内容。");
                return;
            }
            String content = unwrapJavascriptString(raw);
            JSONObject obj = parseJsonObject(content);
            if (obj != null) {
                try { renderNativeSections(obj); }
                catch (JSONException e) { addInfoBlock("页面解析失败", e.getMessage()); }
                return;
            }
            if (looksLikeHtml(content)) {
                renderHtmlPage(content);
            } else {
                addTextBlock(content, false);
            }
        }));
    }

    private String unwrapJavascriptString(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.startsWith("\"") && value.endsWith("\"")) {
            try {
                String unwrapped = gson.fromJson(value, String.class);
                if (unwrapped != null) return unwrapped.trim();
            } catch (Exception ignored) {}
        }
        return value;
    }

    private JSONObject parseJsonObject(String raw) {
        try { return new JSONObject(raw); }
        catch (JSONException ignored) { return null; }
    }

    private boolean looksLikeHtml(String content) {
        String lower = content.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("<!doctype")
                || lower.startsWith("<html")
                || lower.startsWith("<body")
                || lower.contains("<script")
                || lower.matches("(?s).*<\\s*(h[1-6]|p|div|section|article|ul|ol|li|button|form|input|pre|table|style|a)\\b.*");
    }

    private void renderHtmlPage(String html) {
        WebView webView = new WebView(this);
        htmlWebView = webView;
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setDefaultTextEncodingName("UTF-8");
        webView.setWebViewClient(new WebViewClient());
        webView.addJavascriptInterface(new PageBridge(), "ExtPageNative");

        int minHeight = Math.max(dp(480), getResources().getDisplayMetrics().heightPixels - dp(92));
        webView.setMinimumHeight(minHeight);
        contentLayout.addView(webView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, minHeight));
        webView.loadDataWithBaseURL(
                "file://" + getFilesDir().getAbsolutePath() + "/extensions/",
                buildHtmlShell(html),
                "text/html",
                "UTF-8",
                null
        );
    }

    private String buildHtmlShell(String html) {
        String bridge = "<script>" +
                "(function(){" +
                "var seq=1, callbacks={};" +
                "function safeJson(v,f){try{return JSON.parse(v);}catch(e){return f;}}" +
                "function formState(){var out={};document.querySelectorAll('input,textarea,select').forEach(function(el){" +
                "var key=el.name||el.id;if(!key)return;out[key]=el.type==='checkbox'?el.checked:el.value;});return out;}" +
                "function handleResult(raw){var res=typeof raw==='string'?safeJson(raw,null):raw;if(!res)return;" +
                "if(res.toast) ExtPage.toast(res.toast); if(res.refresh) ExtPage.refresh();}" +
                "window.ExtPage={" +
                "call:function(fn,args){ExtPageNative.call(String(fn),JSON.stringify(args||[]));}," +
                "callWithState:function(fn,args){args=(args||[]).slice();args.push(formState());ExtPageNative.call(String(fn),JSON.stringify(args));}," +
                "callAsync:function(fn,args){var id='req_'+(seq++);return new Promise(function(resolve){callbacks[id]=resolve;ExtPageNative.callWithCallback(id,String(fn),JSON.stringify(args||[]));});}," +
                "refresh:function(){ExtPageNative.refresh();}," +
                "toast:function(msg){ExtPageNative.toast(String(msg));}," +
                "getFormState:formState," +
                "_resolve:function(id,result){var cb=callbacks[id];if(cb){delete callbacks[id];cb(safeJson(result,result));handleResult(result);}}" +
                "};" +
                "document.addEventListener('click',function(e){var el=e.target.closest('[data-fn]');if(!el)return;" +
                "e.preventDefault();var args=el.dataset.args?safeJson(el.dataset.args,[]):[];" +
                "if(el.dataset.state==='true') ExtPage.callWithState(el.dataset.fn,args); else ExtPage.call(el.dataset.fn,args);});" +
                "})();" +
                "</script>";
        String style = "<style>" +
                "html,body{margin:0;padding:0;background:#fff;color:#202124;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;font-size:15px;}" +
                "body{padding:16px;line-height:1.45;box-sizing:border-box;}" +
                "h1,h2,h3{margin:0 0 12px;font-weight:650;}p{margin:0 0 12px;}pre{white-space:pre-wrap;word-break:break-word;background:#f3f4f6;padding:12px;border-radius:6px;}" +
                "button,[role=button],.button{min-height:40px;border:0;border-radius:6px;padding:8px 12px;margin:4px;background:#6750A4;color:#fff;font:inherit;}" +
                "input,textarea,select{box-sizing:border-box;width:100%;min-height:40px;margin:4px 0 10px;padding:8px;border:1px solid #dadce0;border-radius:6px;font:inherit;}" +
                "a{color:#6750A4;}ul,ol{padding-left:22px;}" +
                "@media (prefers-color-scheme:dark){html,body{background:#1c1b1f;color:#e6e1e5;}pre{background:#2b2930;}input,textarea,select{background:#211f26;color:#e6e1e5;border-color:#49454f;}}" +
                "</style>";
        String viewport = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">";
        String lower = html.toLowerCase(Locale.ROOT);
        if (lower.contains("<html")) {
            String out = html;
            if (!lower.contains("name=\"viewport\"") && !lower.contains("name='viewport'")) {
                out = insertBeforeIgnoreCase(out, "</head>", viewport);
            }
            out = insertBeforeIgnoreCase(out, "</head>", style + bridge);
            if (!out.contains(bridge)) out = bridge + out;
            return out;
        }
        return "<!doctype html><html><head>" + viewport + style + bridge + "</head><body>" + html + "</body></html>";
    }

    private String insertBeforeIgnoreCase(String text, String marker, String insert) {
        int idx = text.toLowerCase(Locale.ROOT).indexOf(marker.toLowerCase(Locale.ROOT));
        if (idx < 0) return insert + text;
        return text.substring(0, idx) + insert + text.substring(idx);
    }

    // ── 原生 Section 渲染 ─────────────────────────────────────────────────────
    private void renderNativeSections(JSONObject page) throws JSONException {
        // 页面级 title/status 可选
        if (page.has("title")) titleView.setText(page.getString("title"));
        if (page.has("status")) {
            statusView.setText(page.getString("status"));
            statusView.setVisibility(View.VISIBLE);
        }

        JSONArray sections = page.optJSONArray("sections");
        if (sections == null) {
            // 可能直接是顶层按钮/desc，包装成 card
            addInfoBlock(
                page.optString("title", findTitle()),
                page.optString("desc", page.optString("description", ""))
            );
            return;
        }

        for (int i = 0; i < sections.length(); i++) {
            JSONObject s = sections.getJSONObject(i);
            String type = s.optString("type", "info");
            switch (type) {
                case "info":    renderInfo(s);    break;
                case "card":    renderCard(s);    break;
                case "list":    renderList(s);    break;
                case "input":   renderInput(s);   break;
                case "text":    renderText(s);    break;
                case "actions": renderActions(s); break;
                case "divider": renderDivider();  break;
                default:        renderInfo(s);    break;
            }
        }
    }

    // ── info: 标题 + 描述 ─────────────────────────────────────────────────────
    private void renderInfo(JSONObject s) {
        String title = s.optString("title", "");
        String desc  = s.optString("desc", s.optString("description", ""));
        addInfoBlock(title, desc);
    }

    private void addInfoBlock(String title, String desc) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(dp(16), dp(12), dp(16), dp(12));
        block.setBackgroundColor(ThemeManager.colorSurface(this));

        if (!title.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText(title);
            tv.setTextSize(15);
            tv.setTextColor(ThemeManager.colorOnSurface(this));
            block.addView(tv);
        }
        if (!desc.isEmpty()) {
            TextView dv = new TextView(this);
            dv.setText(desc);
            dv.setTextSize(12);
            dv.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            dv.setPadding(0, title.isEmpty() ? 0 : dp(4), 0, 0);
            block.addView(dv);
        }

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(12), dp(8), dp(12), 0);
        contentLayout.addView(block, lp);
    }

    // ── card: 卡片 + 按钮 ─────────────────────────────────────────────────────
    private void renderCard(JSONObject s) {
        String title = s.optString("title", "");
        String desc  = s.optString("desc", s.optString("description", ""));
        JSONArray buttons = s.optJSONArray("buttons");

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));

        if (!title.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText(title);
            tv.setTextSize(15);
            tv.setTextColor(ThemeManager.colorOnSurface(this));
            card.addView(tv);
        }
        if (!desc.isEmpty()) {
            TextView dv = new TextView(this);
            dv.setText(desc);
            dv.setTextSize(12);
            dv.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            dv.setPadding(0, dp(4), 0, dp(8));
            card.addView(dv);
        }

        if (buttons != null && buttons.length() > 0) {
            card.addView(buildButtonRow(buttons));
        }

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(12), dp(8), dp(12), 0);
        contentLayout.addView(card, lp);
    }

    // ── actions: 独立按钮行 ───────────────────────────────────────────────────
    private void renderActions(JSONObject s) {
        JSONArray buttons = s.optJSONArray("buttons");
        if (buttons == null || buttons.length() == 0) return;

        LinearLayout row = buildButtonRow(buttons);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(12), dp(8), dp(12), 0);
        contentLayout.addView(row, lp);
    }

    // ── 公共按钮行构建 ────────────────────────────────────────────────────────
    private LinearLayout buildButtonRow(JSONArray buttons) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(2), 0, 0);

        for (int i = 0; i < buttons.length(); i++) {
            final JSONObject b = buttons.optJSONObject(i);
            if (b == null) continue;
            String label = b.optString("label", "操作");
            String style = b.optString("style", "primary");

            Button btn = new Button(this);
            btn.setText(label);
            btn.setTextSize(13);
            btn.setPadding(dp(10), 0, dp(10), 0);
            btn.setMinWidth(0); btn.setMinimumWidth(0);

            switch (style) {
                case "secondary":
                    btn.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
                    btn.setTextColor(ThemeManager.colorOnSurface(this));
                    break;
                case "danger":
                    btn.setBackgroundColor(Color.parseColor("#D32F2F"));
                    btn.setTextColor(Color.WHITE);
                    break;
                case "warn":
                    btn.setBackgroundColor(Color.parseColor("#E65100"));
                    btn.setTextColor(Color.WHITE);
                    break;
                default: // primary
                    btn.setBackgroundColor(ThemeManager.colorPrimary(this));
                    btn.setTextColor(ThemeManager.colorSurface(this));
            }

            btn.setOnClickListener(v -> invokeExtFn(b));

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.setMargins(dp(6), 0, 0, 0);
            row.addView(btn, lp);
        }
        return row;
    }

    // ── list: 条目列表 ────────────────────────────────────────────────────────
    private void renderList(JSONObject s) {
        JSONArray items = s.optJSONArray("items");
        if (items == null || items.length() == 0) {
            String empty = s.optString("empty", "（暂无数据）");
            addInfoBlock("", empty);
            return;
        }

        // Optional list title
        String listTitle = s.optString("title", "");
        if (!listTitle.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText(listTitle);
            tv.setTextSize(13);
            tv.setTextColor(ThemeManager.colorPrimary(this));
            tv.setPadding(dp(16), dp(10), dp(16), dp(4));
            contentLayout.addView(tv);
        }

        for (int i = 0; i < items.length(); i++) {
            final JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String label = item.optString("label", "");
            String sub   = item.optString("sub", item.optString("subtitle", ""));
            String icon  = item.optString("icon", "");

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(9), dp(16), dp(9));
            int bg = i % 2 == 0
                    ? ThemeManager.colorSurface(this)
                    : ThemeManager.colorSurfaceVariant(this);
            row.setBackgroundColor(bg);

            // Icon column
            if (!icon.isEmpty()) {
                TextView iconTv = new TextView(this);
                iconTv.setText(icon);
                iconTv.setTextSize(18);
                iconTv.setPadding(0, 0, dp(10), 0);
                row.addView(iconTv);
            }

            // Text column
            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            TextView labelTv = new TextView(this);
            labelTv.setText(label);
            labelTv.setTextSize(13);
            labelTv.setTextColor(ThemeManager.colorOnSurface(this));
            labelTv.setSingleLine(true);
            labelTv.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            textCol.addView(labelTv);
            if (!sub.isEmpty()) {
                TextView subTv = new TextView(this);
                subTv.setText(sub);
                subTv.setTextSize(11);
                subTv.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
                textCol.addView(subTv);
            }
            row.addView(textCol, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            // Chevron if has action
            if (item.has("fn")) {
                TextView chev = new TextView(this);
                chev.setText("›");
                chev.setTextSize(20);
                chev.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
                row.addView(chev, lp(dp(24), ViewGroup.LayoutParams.WRAP_CONTENT));
                row.setOnClickListener(v -> invokeExtFn(item));
                // long-press for secondary action
                if (item.has("longFn")) {
                    row.setLongClickable(true);
                    row.setOnLongClickListener(v -> {
                        try {
                            JSONObject longBtn = new JSONObject();
                            longBtn.put("fn", item.getString("longFn"));
                            if (item.has("args")) longBtn.put("args", item.getJSONArray("args"));
                            invokeExtFn(longBtn);
                        } catch (JSONException ignored) {}
                        return true;
                    });
                }
            }
            contentLayout.addView(row);
        }
    }

    // ── input: 输入框（跨刷新保留值）────────────────────────────────────────
    private void renderInput(JSONObject s) {
        String label    = s.optString("label", "");
        String key      = s.optString("key", "input_" + contentLayout.getChildCount());
        String defValue = s.optString("value", "");
        String hint     = s.optString("hint", "");
        boolean isNumber = "number".equals(s.optString("inputType", ""));

        // Use saved value if available
        String currentValue = inputState.getOrDefault(key, defValue);

        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(dp(16), dp(8), dp(16), dp(4));

        if (!label.isEmpty()) {
            TextView lv = new TextView(this);
            lv.setText(label);
            lv.setTextSize(13);
            lv.setTextColor(ThemeManager.colorOnSurface(this));
            block.addView(lv);
        }

        EditText et = new EditText(this);
        et.setText(currentValue);
        et.setHint(hint);
        et.setTextSize(14);
        et.setTextColor(ThemeManager.colorOnSurface(this));
        et.setHintTextColor(ThemeManager.colorOnSurfaceVariant(this));
        et.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        if (isNumber) et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int s, int cnt, int a) {}
            @Override public void onTextChanged(CharSequence c, int s, int b, int cnt) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                inputState.put(key, e.toString());
            }
        });
        block.addView(et, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(dp(12), dp(4), dp(12), 0);
        contentLayout.addView(block, blp);
    }

    // ── text: 内容文本块 ──────────────────────────────────────────────────────
    private void renderText(JSONObject s) {
        String content = s.optString("content", "");
        boolean mono   = s.optBoolean("mono", false);
        boolean selectable = s.optBoolean("selectable", true);
        addTextBlock(content, mono);
    }

    private void addTextBlock(String content, boolean mono) {
        TextView tv = new TextView(this);
        tv.setText(content);
        tv.setTextSize(12);
        tv.setTextColor(ThemeManager.colorOnSurface(this));
        tv.setPadding(dp(16), dp(10), dp(16), dp(10));
        tv.setTextIsSelectable(true);
        tv.setBackgroundColor(mono ? ThemeManager.colorSurfaceVariant(this)
                                   : ThemeManager.colorSurface(this));
        if (mono) tv.setTypeface(Typeface.MONOSPACE);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(12), dp(8), dp(12), 0);
        contentLayout.addView(tv, lp);
    }

    // ── divider ───────────────────────────────────────────────────────────────
    private void renderDivider() {
        View line = new View(this);
        line.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.setMargins(dp(12), dp(10), dp(12), 0);
        contentLayout.addView(line, lp);
    }

    // ── 调用扩展函数 ──────────────────────────────────────────────────────────
    /**
     * 把按钮/列表项绑定的 fn 传到扩展运行时执行。
     * args 数组末尾自动追加 inputState（当前所有输入框的值）。
     * 若返回 {refresh:true} 则刷新页面；{status:...} 更新状态栏。
     */
    private void invokeExtFn(JSONObject spec) {
        String fn = spec.optString("fn", "");
        if (fn.isEmpty()) return;

        // 合并 args + inputState
        JSONArray baseArgs = spec.optJSONArray("args");
        if (baseArgs == null) baseArgs = new JSONArray();
        JSONArray args = new JSONArray();
        for (int i = 0; i < baseArgs.length(); i++) {
            try { args.put(baseArgs.get(i)); } catch (JSONException ignored) {}
        }
        args.put(new JSONObject(inputState));

        setStatus("\u267f \u6267\u884c\u4e2d\u2026");
        progress.setVisibility(View.VISIBLE);

        final JSONArray finalArgs = args;
        extManager.callPageFunction(extId, fn, finalArgs.toString(), result -> {
            runOnUiThread(() -> {
                progress.setVisibility(View.GONE);
                handlePageFunctionResult(result);
            });
        });
    }

    private void handlePageFunctionResult(String result) {
        if (result == null || result.equals("null")) {
            clearStatus();
            return;
        }

        String val = unwrapJavascriptString(result);
        JSONObject res = parseJsonObject(val);
        if (res == null) {
            clearStatus();
            return;
        }

        if (res.has("error") || res.has("__error")) {
            String err = res.optString("error", res.optString("__error", "未知错误"));
            setStatus("\u274c " + err);
            Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            return;
        }
        if (res.has("toast")) {
            Toast.makeText(this, res.optString("toast"), Toast.LENGTH_SHORT).show();
        }
        if (res.has("status")) {
            setStatus(res.optString("status"));
        } else {
            clearStatus();
        }
        if (res.has("dialog")) {
            try {
                JSONObject dlg = res.getJSONObject("dialog");
                new AlertDialog.Builder(this)
                        .setTitle(dlg.optString("title", ""))
                        .setMessage(dlg.optString("message", ""))
                        .setPositiveButton("\u786e\u5b9a", null).show();
            } catch (Exception ignored) {}
        }
        if (res.has("html")) {
            contentLayout.removeAllViews();
            destroyHtmlWebView();
            renderHtmlPage(res.optString("html", ""));
            return;
        }
        if (res.has("sections")) {
            contentLayout.removeAllViews();
            destroyHtmlWebView();
            try { renderNativeSections(res); } catch (Exception ignored) {}
            return;
        }
        if (res.optBoolean("refresh", false)) {
            renderPage();
        }
    }

    private void destroyHtmlWebView() {
        if (htmlWebView == null) return;
        htmlWebView.stopLoading();
        htmlWebView.loadUrl("about:blank");
        htmlWebView.removeAllViews();
        htmlWebView.destroy();
        htmlWebView = null;
    }

    private class PageBridge {
        @JavascriptInterface public void call(String fn, String argsJson) {
            runOnUiThread(() -> {
                setStatus("\u267f \u6267\u884c\u4e2d\u2026");
                progress.setVisibility(View.VISIBLE);
            });
            extManager.callPageFunction(extId, fn, normalizeArgsJson(argsJson), result -> runOnUiThread(() -> {
                progress.setVisibility(View.GONE);
                handlePageFunctionResult(result);
            }));
        }

        @JavascriptInterface public void callWithCallback(String requestId, String fn, String argsJson) {
            extManager.callPageFunction(extId, fn, normalizeArgsJson(argsJson), result -> runOnUiThread(() -> {
                if (htmlWebView != null) {
                    htmlWebView.evaluateJavascript(
                            "window.ExtPage&&ExtPage._resolve(" + gson.toJson(requestId) + "," + gson.toJson(unwrapJavascriptString(result)) + ")",
                            null
                    );
                }
                handlePageFunctionResult(result);
            }));
        }

        @JavascriptInterface public void refresh() {
            runOnUiThread(() -> renderPage());
        }

        @JavascriptInterface public void toast(String message) {
            runOnUiThread(() -> Toast.makeText(ExtensionPageActivity.this, message, Toast.LENGTH_SHORT).show());
        }
    }

    private String normalizeArgsJson(String argsJson) {
        if (argsJson == null || argsJson.trim().isEmpty()) return "[]";
        try {
            new JSONArray(argsJson);
            return argsJson;
        } catch (JSONException e) {
            JSONArray arr = new JSONArray();
            arr.put(argsJson);
            return arr.toString();
        }
    }

    private void setStatus(String text) {
        statusView.setText(text);
        statusView.setVisibility(View.VISIBLE);
    }

    private void clearStatus() {
        statusView.setVisibility(View.GONE);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────
    private String findTitle() {
        for (ExtensionManager.ExtensionPage page : extManager.getExtensionPages())
            if (page.extId.equals(extId)) return page.title;
        for (ExtensionManager.Extension ext : extManager.getExtensions())
            if (ext.id.equals(extId)) return ext.icon + " " + ext.name;
        return "\u6269\u5c55\u5de5\u5177";
    }

    private Button iconBtn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(18);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setTextColor(ThemeManager.colorOnSurface(this));
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
    private LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }
}
