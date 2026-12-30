package com.filemanager.activities;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.webkit.*;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.utils.*;

import com.google.gson.*;
import com.google.gson.reflect.TypeToken;

import java.util.*;

public class BrowserActivity extends AppCompatActivity {
    private static final boolean ENABLE_INTERNAL_WEBVIEW = true;

    // Default bookmarks
    private static final String[][] DEFAULT_BOOKMARKS = {
        {"🌐", "Google",          "https://www.google.com"},
        {"📖", "Wikipedia",       "https://en.m.wikipedia.org"},
        {"🐙", "GitHub",          "https://github.com"},
        {"📦", "npm",             "https://www.npmjs.com"},
        {"🐍", "PyPI",            "https://pypi.org"},
        {"🤖", "Android 开发者",  "https://developer.android.com"},
        {"🔎", "DuckDuckGo",      "https://duckduckgo.com"},
        {"📰", "Hacker News",     "https://news.ycombinator.com"},
        {"🦀", "crates.io",       "https://crates.io"},
        {"📚", "MDN",             "https://developer.mozilla.org"},
    };

    private WebView webView;
    private EditText urlBar;
    private ProgressBar loadProgress;
    private Button backBtn, fwdBtn;
    private TextView titleLbl;
    private LinearLayout bookmarkPanel;
    private boolean bookmarkPanelOpen = false;
    private boolean webViewAvailable = false;

    private List<String[]> userBookmarks = new ArrayList<>(); // {icon, label, url}
    private List<String>   history       = new ArrayList<>();
    private static final String BM_KEY  = "browser_bookmarks";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loadBookmarks();
        buildUI();
        String startUrl = getIntent() != null ? getIntent().getStringExtra("url") : null;
        navigateTo(startUrl != null ? startUrl : "https://www.google.com");
    }

    private void buildUI() {
        Context c = this;
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.colorSurface(c));
        setContentView(root);

        root.addView(buildToolbar());
        root.addView(buildUrlBar());

        // Progress bar
        loadProgress = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        loadProgress.setMax(100);
        root.addView(loadProgress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        // Bookmark panel (hidden by default)
        bookmarkPanel = buildBookmarkPanel();
        bookmarkPanel.setVisibility(View.GONE);
        root.addView(bookmarkPanel);

        View browserContent = buildBrowserContent(c);
        root.addView(browserContent, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom controls
        root.addView(buildBottomBar());
    }

    private View buildBrowserContent(Context c) {
        if (!ENABLE_INTERNAL_WEBVIEW) {
            webView = null;
            webViewAvailable = false;
            loadProgress.setVisibility(View.GONE);
            titleLbl.setText("外部浏览器模式");
            return buildWebViewUnavailableView(c);
        }
        if (!hasUsableWebViewProvider()) {
            webView = null;
            webViewAvailable = false;
            loadProgress.setVisibility(View.GONE);
            titleLbl.setText("浏览器不可用");
            return buildWebViewUnavailableView(c);
        }
        try {
            webView = new WebView(c);
            webViewAvailable = true;
            WebSettings settings = webView.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setLoadWithOverviewMode(true);
            settings.setUseWideViewPort(true);
            settings.setBuiltInZoomControls(true);
            settings.setDisplayZoomControls(false);
            settings.setSupportZoom(true);
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
            settings.setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK);
            settings.setUserAgentString(
                "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/121.0.0.0 Mobile Safari/537.36");

            webView.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                    urlBar.setText(url);
                    titleLbl.setText("加载中...");
                    loadProgress.setVisibility(View.VISIBLE);
                    updateNavButtons();
                }
                @Override
                public void onPageFinished(WebView view, String url) {
                    loadProgress.setVisibility(View.GONE);
                    titleLbl.setText(view.getTitle() != null ? view.getTitle() : url);
                    history.remove(url);
                    history.add(0, url);
                    if (history.size() > 100) history = new ArrayList<>(history.subList(0, 100));
                    updateNavButtons();
                }
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                    return false;
                }
            });

            webView.setWebChromeClient(new WebChromeClient() {
                @Override
                public void onProgressChanged(WebView view, int progress) {
                    loadProgress.setProgress(progress);
                }
                @Override
                public void onReceivedTitle(WebView view, String title) {
                    titleLbl.setText(title);
                }
            });
            return webView;
        } catch (Throwable t) {
            webView = null;
            webViewAvailable = false;
            loadProgress.setVisibility(View.GONE);
            titleLbl.setText("浏览器不可用");
            return buildWebViewUnavailableView(c);
        }
    }

    private boolean hasUsableWebViewProvider() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PackageInfo current = WebView.getCurrentWebViewPackage();
                return current != null && current.applicationInfo != null && current.applicationInfo.enabled;
            }
        } catch (Throwable ignored) {}

        PackageManager pm = getPackageManager();
        String[] candidates = {"com.google.android.webview", "com.android.webview", "com.android.chrome"};
        for (String pkg : candidates) {
            try {
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                if (info.enabled) return true;
            } catch (Exception ignored) {}
        }
        return false;
    }

    private View buildWebViewUnavailableView(Context c) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(24), dp(24), dp(24), dp(24));

        TextView msg = new TextView(c);
        msg.setText(ENABLE_INTERNAL_WEBVIEW
                ? "当前设备没有可用的 WebView 实现，或系统未启用它，内置浏览器暂时无法启动。"
                : "当前已使用外部浏览器模式，以避免设备上的 WebView 运行环境导致闪退。");
        msg.setTextSize(14);
        msg.setTextColor(ThemeManager.colorOnSurface(c));
        msg.setGravity(Gravity.CENTER);
        box.addView(msg);

        TextView hint = new TextView(c);
        hint.setText(ENABLE_INTERNAL_WEBVIEW
                ? "如果你已经安装了 Android System WebView，请检查开发者选项中的 WebView 实现，或直接使用外部浏览器打开。"
                : "输入链接后可直接用系统外部浏览器打开，收藏和历史记录仍可继续使用。");
        hint.setTextSize(12);
        hint.setTextColor(ThemeManager.colorOnSurfaceVariant(c));
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(10), 0, dp(16));
        box.addView(hint);

        Button openExternal = new Button(c);
        openExternal.setText("外部浏览器打开");
        openExternal.setOnClickListener(v -> openInExternalBrowser(urlBar.getText().toString().trim()));
        box.addView(openExternal, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Button copyLink = new Button(c);
        copyLink.setText("复制当前链接");
        copyLink.setOnClickListener(v -> copyCurrentUrl());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        box.addView(copyLink, lp);

        return box;
    }

    private View buildToolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorTopBar(this));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, dp(4), 0);
        bar.setMinimumHeight(dp(48));

        Button close = iconBtn("←");
        close.setOnClickListener(v -> finish());
        bar.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));

        titleLbl = new TextView(this);
        titleLbl.setText("浏览器");
        titleLbl.setTextSize(14);
        titleLbl.setTextColor(ThemeManager.colorOnSurface(this));
        titleLbl.setSingleLine(true);
        titleLbl.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(titleLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button bm = iconBtn("🔖");
        bm.setOnClickListener(v -> toggleBookmarkPanel());
        bar.addView(bm, new LinearLayout.LayoutParams(dp(44), dp(44)));

        Button menu = iconBtn("⋮");
        menu.setOnClickListener(v -> showMoreMenu(menu));
        bar.addView(menu, new LinearLayout.LayoutParams(dp(44), dp(44)));

        return bar;
    }

    private View buildUrlBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        bar.setPadding(dp(6), dp(4), dp(6), dp(4));
        bar.setGravity(Gravity.CENTER_VERTICAL);

        urlBar = new EditText(this);
        urlBar.setInputType(android.text.InputType.TYPE_TEXT_VARIATION_URI);
        urlBar.setSingleLine(true);
        urlBar.setTextSize(13);
        urlBar.setTextColor(ThemeManager.colorOnSurface(this));
        urlBar.setHintTextColor(ThemeManager.colorOnSurfaceVariant(this));
        urlBar.setHint("输入网址或搜索...");
        urlBar.setBackgroundColor(ThemeManager.colorSurface(this));
        urlBar.setPadding(dp(10), dp(6), dp(10), dp(6));
        urlBar.setOnEditorActionListener((v, action, event) -> {
            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_GO ||
                action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                navigateTo(urlBar.getText().toString().trim());
                return true;
            }
            return false;
        });
        bar.addView(urlBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button go = new Button(this);
        go.setText("➜");
        go.setTextSize(18); go.setTextColor(ThemeManager.colorPrimary(this));
        go.setBackgroundColor(Color.TRANSPARENT);
        go.setPadding(dp(4),0,dp(4),0); go.setMinWidth(0); go.setMinimumWidth(0);
        go.setOnClickListener(v -> navigateTo(urlBar.getText().toString().trim()));
        bar.addView(go, new LinearLayout.LayoutParams(dp(40), dp(40)));

        return bar;
    }

    private LinearLayout buildBookmarkPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setTag("bm_list");
        sv.addView(list);
        panel.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        refreshBookmarkList(list);

        Button addBtn = new Button(this);
        addBtn.setText("＋ 收藏当前页面");
        addBtn.setTextSize(13);
        addBtn.setTextColor(ThemeManager.colorPrimary(this));
        addBtn.setBackgroundColor(Color.TRANSPARENT);
        addBtn.setOnClickListener(v -> addCurrentPageBookmark(list));
        panel.addView(addBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));

        return panel;
    }

    private void refreshBookmarkList(LinearLayout list) {
        list.removeAllViews();
        // Default bookmarks
        for (String[] bm : DEFAULT_BOOKMARKS) {
            list.addView(buildBmRow(bm[0] + " " + bm[1], bm[2], false, list));
        }
        // User bookmarks
        for (String[] bm : userBookmarks) {
            list.addView(buildBmRow(bm[0] + " " + bm[1], bm[2], true, list));
        }
        // Recent history
        if (!history.isEmpty()) {
            TextView hdr = new TextView(this);
            hdr.setText("🕐 最近访问");
            hdr.setTextSize(12);
            hdr.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            hdr.setPadding(dp(12), dp(6), dp(12), dp(2));
            list.addView(hdr);
            for (int i = 0; i < Math.min(10, history.size()); i++) {
                list.addView(buildBmRow("🕐 " + history.get(i), history.get(i), false, list));
            }
        }
    }

    private View buildBmRow(String label, String url, boolean deletable, LinearLayout list) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(6), dp(8), dp(6));

        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(13);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setTextColor(ThemeManager.colorOnSurface(this));
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setOnClickListener(v -> {
            navigateTo(url);
            toggleBookmarkPanel();
        });
        row.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (deletable) {
            Button del = new Button(this);
            del.setText("✕");
            del.setTextSize(13); del.setTextColor(Color.parseColor("#FF4444"));
            del.setBackgroundColor(Color.TRANSPARENT);
            del.setMinWidth(0); del.setMinimumWidth(0); del.setPadding(dp(4),0,dp(4),0);
            del.setOnClickListener(v -> {
                userBookmarks.removeIf(bm -> bm[2].equals(url));
                saveBookmarks();
                refreshBookmarkList(list);
            });
            row.addView(del, new LinearLayout.LayoutParams(dp(36), dp(36)));
        }
        return row;
    }

    private View buildBottomBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorTopBar(this));
        bar.setGravity(Gravity.CENTER_VERTICAL);

        backBtn = iconBtn("◀");
        backBtn.setAlpha(0.4f);
        backBtn.setOnClickListener(v -> {
            if (webViewAvailable && webView != null && webView.canGoBack()) webView.goBack();
        });
        bar.addView(backBtn, new LinearLayout.LayoutParams(0, dp(48), 1f));

        fwdBtn = iconBtn("▶");
        fwdBtn.setAlpha(0.4f);
        fwdBtn.setOnClickListener(v -> {
            if (webViewAvailable && webView != null && webView.canGoForward()) webView.goForward();
        });
        bar.addView(fwdBtn, new LinearLayout.LayoutParams(0, dp(48), 1f));

        Button reload = iconBtn("🔄");
        reload.setOnClickListener(v -> {
            if (webViewAvailable && webView != null) webView.reload();
            else openInExternalBrowser(urlBar.getText().toString().trim());
        });
        bar.addView(reload, new LinearLayout.LayoutParams(0, dp(48), 1f));

        Button home = iconBtn("🏠");
        home.setOnClickListener(v -> navigateTo("https://www.google.com"));
        bar.addView(home, new LinearLayout.LayoutParams(0, dp(48), 1f));

        Button share = iconBtn("📤");
        share.setOnClickListener(v -> shareUrl());
        bar.addView(share, new LinearLayout.LayoutParams(0, dp(48), 1f));

        return bar;
    }

    // ── Navigation ─────────────────────────────────────────────────────────────
    private void navigateTo(String input) {
        if (input.isEmpty()) return;
        String url;
        if (input.startsWith("http://") || input.startsWith("https://") || input.startsWith("file://")) {
            url = input;
        } else if (input.contains(".") && !input.contains(" ")) {
            url = "https://" + input;
        } else {
            url = "https://www.google.com/search?q=" + android.net.Uri.encode(input);
        }
        urlBar.setText(url);
        if (webViewAvailable && webView != null) {
            webView.loadUrl(url);
        } else {
            titleLbl.setText("浏览器不可用");
        }
    }

    private void updateNavButtons() {
        boolean canGoBack = webViewAvailable && webView != null && webView.canGoBack();
        boolean canGoForward = webViewAvailable && webView != null && webView.canGoForward();
        backBtn.setAlpha(canGoBack ? 1.0f : 0.35f);
        fwdBtn.setAlpha(canGoForward ? 1.0f : 0.35f);
    }

    private void toggleBookmarkPanel() {
        bookmarkPanelOpen = !bookmarkPanelOpen;
        bookmarkPanel.setVisibility(bookmarkPanelOpen ? View.VISIBLE : View.GONE);
    }

    // ── Bookmarks ──────────────────────────────────────────────────────────────
    private void addCurrentPageBookmark(LinearLayout list) {
        String url = webViewAvailable && webView != null && webView.getUrl() != null
                ? webView.getUrl()
                : urlBar.getText().toString().trim();
        String title = webViewAvailable && webView != null && webView.getTitle() != null
                ? webView.getTitle()
                : url;
        if (url.isEmpty()) { Toast.makeText(this, "没有当前页面", Toast.LENGTH_SHORT).show(); return; }
        for (String[] bm : userBookmarks) if (bm[2].equals(url)) { Toast.makeText(this,"已收藏",Toast.LENGTH_SHORT).show(); return; }
        userBookmarks.add(new String[]{"⭐", title.length() > 30 ? title.substring(0,30) : title, url});
        saveBookmarks();
        refreshBookmarkList(list);
        Toast.makeText(this, "✅ 已收藏: " + title, Toast.LENGTH_SHORT).show();
    }

    private void loadBookmarks() {
        String json = Prefs.get(this).getString(BM_KEY, "[]");
        try {
            userBookmarks = new Gson().fromJson(json, new TypeToken<List<String[]>>(){}.getType());
            if (userBookmarks == null) userBookmarks = new ArrayList<>();
        } catch (Exception e) { userBookmarks = new ArrayList<>(); }
    }

    private void saveBookmarks() {
        Prefs.get(this).edit().putString(BM_KEY, new Gson().toJson(userBookmarks)).apply();
    }

    // ── More menu ──────────────────────────────────────────────────────────────
    private void showMoreMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 0, 0, "🔄 刷新页面");
        menu.getMenu().add(0, 1, 0, "🖥️ 桌面版网页");
        menu.getMenu().add(0, 2, 0, "📄 查看源代码");
        menu.getMenu().add(0, 3, 0, "🔍 在页面中搜索");
        menu.getMenu().add(0, 4, 0, "📤 分享链接");
        menu.getMenu().add(0, 5, 0, "🗑️ 清除浏览数据");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 0: if (webViewAvailable && webView != null) webView.reload(); else openInExternalBrowser(urlBar.getText().toString().trim()); break;
                case 1: toggleDesktopMode(); break;
                case 2: viewSource(); break;
                case 3: showFindInPage(); break;
                case 4: shareUrl(); break;
                case 5: clearData(); break;
            }
            return true;
        });
        menu.show();
    }

    private void toggleDesktopMode() {
        if (!webViewAvailable || webView == null) {
            Toast.makeText(this, "当前设备不支持内置 WebView", Toast.LENGTH_SHORT).show();
            return;
        }
        WebSettings ws = webView.getSettings();
        String ua = ws.getUserAgentString();
        if (ua.contains("Mobile")) {
            ws.setUserAgentString("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/121.0.0.0 Safari/537.36");
            Toast.makeText(this, "已切换到桌面版", Toast.LENGTH_SHORT).show();
        } else {
            ws.setUserAgentString("Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/121.0.0.0 Mobile Safari/537.36");
            Toast.makeText(this, "已切换到移动版", Toast.LENGTH_SHORT).show();
        }
        webView.reload();
    }

    private void viewSource() {
        String url = webViewAvailable && webView != null ? webView.getUrl() : urlBar.getText().toString().trim();
        if (url == null) return;
        navigateTo("view-source:" + url);
    }

    private void showFindInPage() {
        if (!webViewAvailable || webView == null) {
            Toast.makeText(this, "当前设备不支持页内查找", Toast.LENGTH_SHORT).show();
            return;
        }
        EditText et = new EditText(this); et.setHint("在页面中搜索...");
        new AlertDialog.Builder(this).setTitle("🔍 搜索").setView(et)
            .setPositiveButton("搜索", (d,w) -> {
                webView.findAllAsync(et.getText().toString());
            })
            .setNeutralButton("下一个", (d,w) -> webView.findNext(true))
            .setNegativeButton("关闭", (d,w) -> webView.clearMatches())
            .show();
    }

    private void shareUrl() {
        String url = webViewAvailable && webView != null ? webView.getUrl() : urlBar.getText().toString().trim();
        if (url == null) return;
        android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(android.content.Intent.EXTRA_TEXT, url);
        startActivity(android.content.Intent.createChooser(intent, "分享链接"));
    }

    private void clearData() {
        new AlertDialog.Builder(this).setTitle("清除浏览数据")
            .setMessage("清除 Cookie、缓存和历史记录？")
            .setPositiveButton("清除", (d,w) -> {
                if (webViewAvailable && webView != null) {
                    webView.clearCache(true);
                    webView.clearHistory();
                    android.webkit.CookieManager.getInstance().removeAllCookies(null);
                }
                history.clear();
                Toast.makeText(this, "已清除", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("取消", null).show();
    }

    private void openInExternalBrowser(String input) {
        if (input == null || input.trim().isEmpty()) {
            Toast.makeText(this, "没有可打开的链接", Toast.LENGTH_SHORT).show();
            return;
        }
        String url = input.startsWith("http://") || input.startsWith("https://") || input.startsWith("file://")
                ? input
                : (input.contains(".") && !input.contains(" ")
                ? "https://" + input
                : "https://www.google.com/search?q=" + Uri.encode(input));
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "未找到可用的外部浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    private void copyCurrentUrl() {
        String url = urlBar.getText().toString().trim();
        if (url.isEmpty()) {
            Toast.makeText(this, "没有可复制的链接", Toast.LENGTH_SHORT).show();
            return;
        }
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText("url", url));
            Toast.makeText(this, "链接已复制", Toast.LENGTH_SHORT).show();
        }
    }

    private Button iconBtn(String t) {
        Button b = new Button(this); b.setText(t); b.setTextSize(18);
        b.setBackgroundColor(Color.TRANSPARENT); b.setTextColor(ThemeManager.colorOnSurface(this));
        b.setPadding(0,0,0,0); b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    public void onBackPressed() {
        if (bookmarkPanelOpen) { toggleBookmarkPanel(); return; }
        if (webViewAvailable && webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (webView != null) { webView.stopLoading(); webView.destroy(); }
    }
}
