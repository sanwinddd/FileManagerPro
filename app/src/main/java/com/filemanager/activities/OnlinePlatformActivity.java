package com.filemanager.activities;
import com.filemanager.utils.FileUtils;

import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Base64;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.utils.*;

import org.json.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/**
 * 在线平台 Activity — 修正版
 *
 * 修复清单（对照 main.py）：
 *  1. loadAnnouncements: API 返回 {items:[…]}，不是裸数组
 *  2. loadChat:          API 返回 {messages:[…]}，不是裸数组
 *  3. loadForum:         API 返回 {posts:[…]}，不是裸数组；字段 replies 非 comment_count
 *  4. loadCloud:         API 返回 {files:[…]}；文件字段是 filename 不是 name
 *  5. loadCloud stats:   调用 /api/cloud/stats 补充配额展示
 *  6. openPost:          API 返回 JSONObject {post:{…},comments:[…]}，不是裸数组
 *  7. showPostDetail:    评论字段是 author 不是 username
 *  8. uploadCloudFile:   API 需要 JSON+base64，不是 multipart
 *  9. downloadCloudFile: API 返回 {filename,data(base64),size}，不是裸流
 * 10. doLogin:           登录响应无 vip 字段；需额外请求 /api/profile 获取
 * 11. sendAiCloudMessage:API 需要 {messages:[],model:"…"}，不是 {message:""}
 * 12. AI 云端：加入模型选择、会话历史、管理员回复轮询
 * 13. 时间戳全部从 Unix int 转为可读字符串
 * 14. readBody:          HTTP 错误时正确读取 {"detail":"…"}
 * 15. getJsonArrayAuth:  只包装支持数组响应，新增 getJsonObjAuth
 */
public class OnlinePlatformActivity extends AppCompatActivity {

    private static final String DEFAULT_SERVER = "https://your-server.com";

    private String serverUrl;
    private String authToken = "";
    private String username  = "";
    private String userRole  = "user";
    private boolean isVip    = false;

    private LinearLayout tabBar;
    private FrameLayout  pageContainer;
    private int currentTab = 0;
    private ExecutorService executor = Executors.newCachedThreadPool();
    private Handler mainHandler = new Handler(Looper.getMainLooper());

    private static final String[] TABS = {"👤 账户", "📢 公告", "💬 聊天", "🗣️ 论坛", "☁️ 云盘", "🤖 AI云端"};

    // ── Chat state ─────────────────────────────────────────────────────────────
    private LinearLayout chatMessages;
    private ScrollView   chatScroll;
    private long lastChatTs = 0;
    private Runnable chatPoller;
    private static final int POLL_INTERVAL_MS = 5000;

    // ── AI state ───────────────────────────────────────────────────────────────
    private List<JSONObject> aiHistory    = new ArrayList<>();
    private String           aiModelId   = "claude-sonnet-4-20250514"; // default
    private Runnable         aiAdminPoller;
    private long             lastAiAdminTs = 0;
    private String           aiSessionId   = "";

    // ──────────────────────────────────────────────────────────────────────────
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        serverUrl = Prefs.get(this).getString("server_url", DEFAULT_SERVER);
        authToken = Prefs.get(this).getString("auth_token", "");
        username  = Prefs.get(this).getString("username",   "");
        userRole  = Prefs.get(this).getString("user_role",  "user");
        isVip     = Prefs.get(this).getBoolean("is_vip",    false);
        buildUI();
        switchTab(authToken.isEmpty() ? 0 : 1);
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
            b.setText(TABS[i]);
            b.setTextSize(12);
            b.setBackgroundColor(Color.TRANSPARENT);
            b.setTextColor(ThemeManager.colorOnSurface(this));
            b.setTag("tab_" + i);
            b.setOnClickListener(v -> switchTab(idx));
            tabBar.addView(b, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        }
        hsv.addView(tabBar);
        root.addView(hsv);

        pageContainer = new FrameLayout(this);
        root.addView(pageContainer, new LinearLayout.LayoutParams(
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
        bar.addView(back, lp(dp(52), dp(52)));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("🌐 在线平台");
        title.setTextSize(17); title.setTextColor(ThemeManager.colorOnSurface(this));
        col.addView(title);
        TextView sub = new TextView(this);
        sub.setTag("username_lbl");
        sub.setTextSize(12); sub.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        refreshToolbarSub(sub);
        col.addView(sub);
        bar.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button settings = iconBtn("⚙️");
        settings.setOnClickListener(v -> showServerSettings());
        bar.addView(settings, lp(dp(44), dp(44)));

        return bar;
    }

    private void refreshToolbarSub(TextView v) {
        if (v == null) { v = getWindow().getDecorView().findViewWithTag("username_lbl"); }
        if (v == null) return;
        if (username.isEmpty()) v.setText("未登录");
        else v.setText(username + (isVip ? "  👑 VIP" : "") + ("admin".equals(userRole) ? "  🛡" : ""));
    }

    // ══════════════════════════════════════════════════════════════════════════
    // TAB SWITCHING
    // ══════════════════════════════════════════════════════════════════════════
    private void switchTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < tabBar.getChildCount(); i++) {
            View v = tabBar.getChildAt(i);
            if (v instanceof Button) {
                ((Button)v).setTextColor(i==idx ? ThemeManager.colorPrimary(this) : ThemeManager.colorOnSurface(this));
                v.setBackgroundColor(i==idx ? ThemeManager.colorPrimaryContainer(this) : Color.TRANSPARENT);
            }
        }
        stopChatPoll();
        stopAiAdminPoll();
        pageContainer.removeAllViews();
        switch (idx) {
            case 0: pageContainer.addView(buildAccountPage()); break;
            case 1: pageContainer.addView(buildAnnouncePage()); loadAnnouncements(); break;
            case 2: pageContainer.addView(buildChatPage()); loadChat(); startChatPoll(); break;
            case 3: pageContainer.addView(buildForumPage()); loadForum(); break;
            case 4: pageContainer.addView(buildCloudPage()); loadCloud(); break;
            case 5: pageContainer.addView(buildAiCloudPage()); initAiSession(); break;
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // ACCOUNT PAGE
    // ══════════════════════════════════════════════════════════════════════════
    private View buildAccountPage() {
        ScrollView sv = new ScrollView(this);
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(20), dp(20), dp(20), dp(20));
        sv.addView(ll);

        if (!authToken.isEmpty()) {
            // ── Logged in ──────────────────────────────────────────────────────
            TextView avatar = new TextView(this);
            avatar.setText(username.isEmpty() ? "👤" : String.valueOf(username.charAt(0)).toUpperCase());
            avatar.setTextSize(36); avatar.setGravity(Gravity.CENTER);
            avatar.setBackgroundColor(ThemeManager.colorPrimaryContainer(this));
            LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(dp(80), dp(80));
            avLp.gravity = Gravity.CENTER_HORIZONTAL;
            avatar.setLayoutParams(avLp);
            ll.addView(avatar);

            TextView uname = new TextView(this);
            uname.setText(username + (isVip ? "  👑 VIP" : "") + ("admin".equals(userRole) ? "  🛡 管理员" : ""));
            uname.setTextSize(20); uname.setTextColor(ThemeManager.colorOnSurface(this));
            uname.setTypeface(null, Typeface.BOLD);
            uname.setGravity(Gravity.CENTER); uname.setPadding(0, dp(12), 0, dp(4));
            ll.addView(uname);

            TextView status = new TextView(this);
            status.setText("✅ 已登录  |  " + serverUrl);
            status.setTextSize(12); status.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            status.setGravity(Gravity.CENTER); status.setPadding(0, 0, 0, dp(16));
            ll.addView(status);

            // Cloud quota bar
            addSectionTitle(ll, "云盘配额");
            TextView quotaLbl = new TextView(this); quotaLbl.setTag("quota_lbl");
            quotaLbl.setTextSize(12); quotaLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            ll.addView(quotaLbl);
            loadCloudStats(quotaLbl);

            // Change password
            addSectionTitle(ll, "修改密码");
            EditText oldPw = new EditText(this); oldPw.setHint("当前密码");
            oldPw.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            styleInput(oldPw); ll.addView(oldPw);
            EditText newPw = new EditText(this); newPw.setHint("新密码");
            newPw.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            styleInput(newPw); ll.addView(newPw);
            Button chgPw = makeFilledBtn("🔒 修改密码", ThemeManager.colorPrimary(this));
            chgPw.setOnClickListener(v -> changePassword(
                    oldPw.getText().toString(), newPw.getText().toString()));
            ll.addView(chgPw, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

            ll.addView(spacer(dp(24)));
            Button logout = makeFilledBtn("🚪 退出登录", Color.parseColor("#CC3333"));
            logout.setOnClickListener(v -> {
                authToken = ""; username = ""; isVip = false; userRole = "user";
                Prefs.get(this).edit()
                    .remove("auth_token").remove("username").remove("is_vip").remove("user_role").apply();
                toast("已退出登录"); switchTab(0);
            });
            ll.addView(logout, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        } else {
            // ── Not logged in ──────────────────────────────────────────────────
            addSectionTitle(ll, "登录");
            EditText userEt = new EditText(this); userEt.setHint("用户名");
            styleInput(userEt); ll.addView(userEt);
            EditText passEt = new EditText(this); passEt.setHint("密码");
            passEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            styleInput(passEt); ll.addView(passEt);

            Button loginBtn = makeFilledBtn("🔑 登录", ThemeManager.colorPrimary(this));
            loginBtn.setOnClickListener(v ->
                doLogin(userEt.getText().toString().trim(), passEt.getText().toString()));
            ll.addView(loginBtn, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

            ll.addView(spacer(dp(24)));
            addSectionTitle(ll, "注册新账户");
            EditText regUser = new EditText(this); regUser.setHint("用户名（至少2字符）");
            styleInput(regUser); ll.addView(regUser);
            EditText regPass = new EditText(this); regPass.setHint("密码（至少4字符）");
            regPass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            styleInput(regPass); ll.addView(regPass);
            EditText regEmail = new EditText(this); regEmail.setHint("邮箱（可选）");
            regEmail.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
            styleInput(regEmail); ll.addView(regEmail);

            Button regBtn = makeFilledBtn("📝 注册", ThemeManager.colorSecondary(this));
            regBtn.setOnClickListener(v ->
                doRegister(regUser.getText().toString().trim(),
                           regPass.getText().toString(),
                           regEmail.getText().toString().trim()));
            ll.addView(regBtn, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        }
        return sv;
    }

    // FIX #10: 登录后需额外 /api/profile 获取 vip、role 字段
    private void doLogin(String user, String pass) {
        if (user.isEmpty() || pass.isEmpty()) { toast("请填写用户名和密码"); return; }
        showProgress("登录中...");
        executor.execute(() -> {
            try {
                JSONObject body = new JSONObject()
                    .put("username", user).put("password", pass)
                    .put("device", buildDeviceInfo());
                JSONObject res = postJson(serverUrl + "/auth/login", body.toString());
                String token = res.optString("token", "");
                if (token.isEmpty()) throw new Exception(res.optString("detail", "登录失败"));
                // Fetch full profile for vip / role
                JSONObject profile = getJsonObjWithToken(serverUrl + "/api/profile", token);
                boolean vip  = profile.optInt("vip", 0) == 1;
                String  role = profile.optString("role", "user");
                mainHandler.post(() -> {
                    hideProgress();
                    authToken = token; username = user; isVip = vip; userRole = role;
                    Prefs.get(this).edit()
                        .putString("auth_token", token).putString("username", user)
                        .putBoolean("is_vip", vip).putString("user_role", role).apply();
                    toast("✅ 登录成功！");
                    refreshToolbarSub(null);
                    switchTab(1);
                });
            } catch (Exception e) {
                mainHandler.post(() -> { hideProgress(); toast("登录失败: " + e.getMessage()); });
            }
        });
    }

    // FIX: register 传 email + device
    private void doRegister(String user, String pass, String email) {
        if (user.isEmpty() || pass.isEmpty()) { toast("请填写用户名和密码"); return; }
        showProgress("注册中...");
        executor.execute(() -> {
            try {
                JSONObject body = new JSONObject()
                    .put("username", user).put("password", pass).put("email", email)
                    .put("device", buildDeviceInfo());
                JSONObject res = postJson(serverUrl + "/auth/register", body.toString());
                if (res.has("token")) {
                    // auto login
                    String token = res.optString("token");
                    JSONObject profile = getJsonObjWithToken(serverUrl + "/api/profile", token);
                    boolean vip  = profile.optInt("vip", 0) == 1;
                    String  role = profile.optString("role", "user");
                    mainHandler.post(() -> {
                        hideProgress();
                        authToken = token; username = user; isVip = vip; userRole = role;
                        Prefs.get(this).edit()
                            .putString("auth_token", token).putString("username", user)
                            .putBoolean("is_vip", vip).putString("user_role", role).apply();
                        toast("✅ 注册并登录成功！");
                        refreshToolbarSub(null); switchTab(1);
                    });
                } else {
                    mainHandler.post(() -> { hideProgress(); toast("注册失败: " + res.optString("detail","未知错误")); });
                }
            } catch (Exception e) {
                mainHandler.post(() -> { hideProgress(); toast("注册失败: " + e.getMessage()); });
            }
        });
    }

    private void changePassword(String oldPw, String newPw) {
        if (oldPw.isEmpty() || newPw.isEmpty()) { toast("请填写密码"); return; }
        showProgress("更新中...");
        executor.execute(() -> {
            try {
                JSONObject body = new JSONObject().put("old_password", oldPw).put("new_password", newPw);
                postJsonAuth(serverUrl + "/auth/change-password", body.toString());
                mainHandler.post(() -> { hideProgress(); toast("✅ 密码已更新"); });
            } catch (Exception e) {
                mainHandler.post(() -> { hideProgress(); toast("修改失败: " + e.getMessage()); });
            }
        });
    }

    private void loadCloudStats(TextView lbl) {
        executor.execute(() -> {
            try {
                JSONObject s = getJsonObjAuth(serverUrl + "/api/cloud/stats");
                long used  = s.optLong("total_bytes", 0);
                long quota = s.optLong("quota_bytes", 500L * 1024 * 1024);
                boolean vip2 = s.optBoolean("is_vip", false);
                mainHandler.post(() -> {
                    if (lbl != null) lbl.setText(
                        "已用 " + fmtSize(used) + " / " + fmtSize(quota)
                        + "  (" + s.optInt("count", 0) + " 个文件)"
                        + (vip2 ? "  👑 VIP" : ""));
                });
            } catch (Exception ignored) {}
        });
    }

    // ══════════════════════════════════════════════════════════════════════════
    // ANNOUNCEMENTS  FIX #1: API returns {"items":[…]}
    // ══════════════════════════════════════════════════════════════════════════
    private View buildAnnouncePage() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setTag("announce_outer");

        LinearLayout hdrRow = new LinearLayout(this);
        hdrRow.setOrientation(LinearLayout.HORIZONTAL);
        hdrRow.setGravity(Gravity.CENTER_VERTICAL);
        hdrRow.setPadding(dp(16), dp(10), dp(16), dp(8));
        TextView hdr = new TextView(this);
        hdr.setText("📢 系统公告"); hdr.setTextSize(16);
        hdr.setTextColor(ThemeManager.colorPrimary(this));
        hdr.setTypeface(null, Typeface.BOLD);
        hdrRow.addView(hdr, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button refresh = iconBtn("↻");
        refresh.setOnClickListener(v -> loadAnnouncements());
        hdrRow.addView(refresh, lp(dp(40), dp(40)));
        outer.addView(hdrRow);

        ProgressBar pb = new ProgressBar(this); pb.setTag("announce_loading");
        outer.addView(pb, lp(dp(32), dp(32)));

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
        list.setTag("announce_list");
        sv.addView(list);
        outer.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return outer;
    }

    private void loadAnnouncements() {
        executor.execute(() -> {
            try {
                // FIX: API returns {"items":[…]}, not bare array
                JSONObject resp = getJsonObjAuth(serverUrl + "/api/announcements");
                JSONArray  arr  = resp.optJSONArray("items");
                if (arr == null) arr = new JSONArray();
                final JSONArray items = arr;
                mainHandler.post(() -> {
                    View outer = pageContainer.findViewWithTag("announce_outer");
                    if (outer == null) return;
                    View loading = outer.findViewWithTag("announce_loading");
                    if (loading != null) loading.setVisibility(View.GONE);
                    LinearLayout list = outer.findViewWithTag("announce_list");
                    if (list == null) return;
                    list.removeAllViews();
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject item = items.optJSONObject(i);
                        if (item == null) continue;
                        LinearLayout card = new LinearLayout(this);
                        card.setOrientation(LinearLayout.VERTICAL);
                        boolean pinned = item.optInt("pinned", 0) == 1;
                        card.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
                        card.setPadding(dp(14), dp(12), dp(14), dp(14));
                        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        cardLp.setMargins(dp(12), dp(5), dp(12), dp(5));
                        card.setLayoutParams(cardLp);

                        // Pinned strip
                        if (pinned) {
                            TextView pin = new TextView(this);
                            pin.setText("📌 置顶");
                            pin.setTextSize(11); pin.setTextColor(Color.parseColor("#F6C90E"));
                            card.addView(pin);
                        }

                        TextView title = new TextView(this);
                        title.setText(item.optString("title", "公告"));
                        title.setTextSize(15); title.setTextColor(ThemeManager.colorPrimary(this));
                        title.setTypeface(null, Typeface.BOLD);
                        card.addView(title);

                        TextView body = new TextView(this);
                        body.setText(item.optString("content", ""));
                        body.setTextSize(13); body.setTextColor(ThemeManager.colorOnSurface(this));
                        body.setPadding(0, dp(4), 0, dp(4));
                        card.addView(body);

                        // FIX: created_at is Unix timestamp integer
                        TextView time = new TextView(this);
                        time.setText(item.optString("author","") + "  "
                                + fmtTimestamp(item.optLong("created_at", 0)));
                        time.setTextSize(11);
                        time.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
                        card.addView(time);

                        list.addView(card);
                    }
                    if (items.length() == 0) {
                        TextView empty = new TextView(this);
                        empty.setText("暂无公告");
                        empty.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
                        empty.setPadding(dp(16),dp(24),dp(16),dp(16));
                        list.addView(empty);
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> toast("获取公告失败: " + e.getMessage()));
            }
        });
    }

    // ══════════════════════════════════════════════════════════════════════════
    // CHAT  FIX #2: API returns {"messages":[…]}
    // ══════════════════════════════════════════════════════════════════════════
    private View buildChatPage() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);

        chatScroll = new ScrollView(this);
        chatMessages = new LinearLayout(this);
        chatMessages.setOrientation(LinearLayout.VERTICAL);
        chatMessages.setPadding(dp(8), dp(8), dp(8), dp(8));
        chatScroll.addView(chatMessages);
        outer.addView(chatScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        inputRow.setPadding(dp(8), dp(6), dp(8), dp(6));
        inputRow.setGravity(Gravity.CENTER_VERTICAL);

        EditText input = new EditText(this);
        input.setHint("发送消息...");
        input.setTextSize(14); input.setTextColor(ThemeManager.colorOnSurface(this));
        input.setSingleLine(true);
        input.setBackgroundColor(ThemeManager.colorSurface(this));
        input.setPadding(dp(10), dp(8), dp(10), dp(8));
        inputRow.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button send = new Button(this);
        send.setText("发送");
        send.setTextSize(13); send.setTextColor(ThemeManager.colorSurface(this));
        send.setBackgroundColor(ThemeManager.colorPrimary(this));
        send.setOnClickListener(v -> {
            String msg = input.getText().toString().trim();
            if (msg.isEmpty()) return;
            if (authToken.isEmpty()) { toast("请先登录"); return; }
            input.setText("");
            sendChatMessage(msg);
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(64), dp(40));
        slp.setMargins(dp(8), 0, 0, 0);
        inputRow.addView(send, slp);
        outer.addView(inputRow);
        return outer;
    }

    private void loadChat() {
        executor.execute(() -> {
            try {
                String url = serverUrl + "/api/chat?since=" + lastChatTs;
                // FIX: API returns {"messages":[…]}
                JSONObject resp = getJsonObjAuth(url);
                JSONArray  arr  = resp.optJSONArray("messages");
                if (arr == null) arr = new JSONArray();
                final JSONArray msgs = arr;
                mainHandler.post(() -> {
                    for (int i = 0; i < msgs.length(); i++) {
                        JSONObject m = msgs.optJSONObject(i);
                        if (m == null) continue;
                        long ts = m.optLong("ts", 0);
                        if (ts <= lastChatTs) continue; // deduplicate
                        appendChatMessage(
                            m.optString("username", "?"),
                            m.optString("content", ""),
                            m.optString("username", "").equals(username),
                            ts);
                        lastChatTs = Math.max(lastChatTs, ts);
                    }
                });
            } catch (Exception ignored) {}
        });
    }

    private void sendChatMessage(String text) {
        executor.execute(() -> {
            try {
                JSONObject body = new JSONObject().put("content", text);
                JSONObject res = postJsonAuth(serverUrl + "/api/chat", body.toString());
                long ts = res.optLong("ts", System.currentTimeMillis() / 1000);
                mainHandler.post(() -> appendChatMessage(username, text, true, ts));
                lastChatTs = Math.max(lastChatTs, ts);
            } catch (Exception e) {
                mainHandler.post(() -> toast("发送失败: " + e.getMessage()));
            }
        });
    }

    private void appendChatMessage(String user, String text, boolean isMine, long ts) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(isMine ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.setMargins(0, dp(4), 0, dp(2));
        row.setLayoutParams(rowLp);

        if (!isMine) {
            TextView userLbl = new TextView(this);
            userLbl.setText(user);
            userLbl.setTextSize(11); userLbl.setTextColor(ThemeManager.colorPrimary(this));
            userLbl.setPadding(dp(8), 0, 0, 0);
            row.addView(userLbl);
        }

        TextView bubble = new TextView(this);
        bubble.setText(text);
        bubble.setTextSize(14);
        bubble.setTextColor(isMine ? ThemeManager.colorSurface(this) : ThemeManager.colorOnSurface(this));
        bubble.setBackgroundColor(isMine ? ThemeManager.colorPrimary(this) : ThemeManager.colorSurfaceVariant(this));
        bubble.setPadding(dp(12), dp(8), dp(12), dp(8));
        bubble.setTextIsSelectable(true);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(isMine ? dp(60) : dp(4), 0, isMine ? dp(4) : dp(60), 0);
        bubble.setLayoutParams(blp);
        row.addView(bubble);

        // Timestamp  FIX: ts is Unix int
        TextView timeLbl = new TextView(this);
        timeLbl.setText(fmtTimestamp(ts));
        timeLbl.setTextSize(10); timeLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        timeLbl.setPadding(isMine ? 0 : dp(8), 0, isMine ? dp(4) : 0, 0);
        timeLbl.setGravity(isMine ? Gravity.END : Gravity.START);
        row.addView(timeLbl);

        chatMessages.addView(row);
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void startChatPoll() {
        chatPoller = new Runnable() {
            @Override public void run() {
                loadChat();
                mainHandler.postDelayed(this, POLL_INTERVAL_MS);
            }
        };
        mainHandler.postDelayed(chatPoller, POLL_INTERVAL_MS);
    }

    private void stopChatPoll() {
        if (chatPoller != null) mainHandler.removeCallbacks(chatPoller);
    }

    // ══════════════════════════════════════════════════════════════════════════
    // FORUM  FIX #3: API returns {"posts":[…]} + field replies not comment_count
    // ══════════════════════════════════════════════════════════════════════════
    private View buildForumPage() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setTag("forum_outer");

        LinearLayout hdrRow = new LinearLayout(this);
        hdrRow.setOrientation(LinearLayout.HORIZONTAL);
        hdrRow.setGravity(Gravity.CENTER_VERTICAL);
        hdrRow.setPadding(dp(12), dp(8), dp(12), dp(8));
        TextView hdr = new TextView(this);
        hdr.setText("🗣️ 社区论坛"); hdr.setTextSize(16);
        hdr.setTextColor(ThemeManager.colorPrimary(this));
        hdr.setTypeface(null, Typeface.BOLD);
        hdrRow.addView(hdr, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button newPost = makeFilledBtn("+ 发帖", ThemeManager.colorPrimary(this));
        newPost.setOnClickListener(v -> showNewPostDialog());
        hdrRow.addView(newPost, lp(dp(80), dp(36)));
        outer.addView(hdrRow);

        ProgressBar pb = new ProgressBar(this); pb.setTag("forum_loading");
        outer.addView(pb, lp(dp(32), dp(32)));

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
        list.setTag("forum_list");
        sv.addView(list);
        outer.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return outer;
    }

    private void loadForum() {
        executor.execute(() -> {
            try {
                // FIX: API returns {"total":N,"page":N,"posts":[…]}
                JSONObject resp = getJsonObjAuth(serverUrl + "/api/forum/posts");
                JSONArray  arr  = resp.optJSONArray("posts");
                if (arr == null) arr = new JSONArray();
                final JSONArray posts = arr;
                mainHandler.post(() -> {
                    View outer = pageContainer.findViewWithTag("forum_outer");
                    if (outer == null) return;
                    View loading = outer.findViewWithTag("forum_loading");
                    if (loading != null) loading.setVisibility(View.GONE);
                    LinearLayout list = outer.findViewWithTag("forum_list");
                    if (list == null) return;
                    list.removeAllViews();
                    for (int i = 0; i < posts.length(); i++) {
                        JSONObject post = posts.optJSONObject(i);
                        if (post == null) continue;
                        list.addView(buildPostCard(post));
                    }
                    if (posts.length() == 0) {
                        TextView empty = new TextView(this);
                        empty.setText("暂无帖子，来发第一帖吧！");
                        empty.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
                        empty.setPadding(dp(16),dp(24),dp(16),dp(16));
                        list.addView(empty);
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> toast("加载论坛失败: " + e.getMessage()));
            }
        });
    }

    private View buildPostCard(JSONObject post) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.setMargins(dp(8), dp(4), dp(8), dp(4));
        card.setLayoutParams(lp2);

        TextView title = new TextView(this);
        title.setText(post.optString("title", "无标题"));
        title.setTextSize(15); title.setTextColor(ThemeManager.colorPrimary(this));
        title.setTypeface(null, Typeface.BOLD);
        card.addView(title);

        // FIX: field is "replies" not "comment_count"
        TextView meta = new TextView(this);
        meta.setText("👤 " + post.optString("author", "")
                + "  💬 " + post.optInt("replies", 0) + " 回复"
                + "  🕐 " + fmtTimestamp(post.optLong("created_at", 0)));
        meta.setTextSize(11); meta.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        meta.setPadding(0, dp(4), 0, 0);
        card.addView(meta);

        card.setOnClickListener(v -> openPost(post));
        return card;
    }

    private void showNewPostDialog() {
        if (authToken.isEmpty()) { toast("请先登录"); return; }
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL); ll.setPadding(dp(16),dp(8),dp(16),dp(8));
        EditText titleEt = new EditText(this); titleEt.setHint("标题（必填）"); styleInput(titleEt); ll.addView(titleEt);
        EditText bodyEt  = new EditText(this); bodyEt.setHint("内容"); bodyEt.setMinLines(4); styleInput(bodyEt); ll.addView(bodyEt);
        new AlertDialog.Builder(this).setTitle("发帖").setView(ll)
            .setPositiveButton("发布", (d,w) -> {
                String t = titleEt.getText().toString().trim();
                String b = bodyEt.getText().toString().trim();
                if (t.isEmpty()) { toast("标题不能为空"); return; }
                executor.execute(() -> {
                    try {
                        postJsonAuth(serverUrl + "/api/forum/posts",
                            new JSONObject().put("title",t).put("content",b).toString());
                        mainHandler.post(() -> { toast("✅ 发帖成功"); loadForum(); });
                    } catch (Exception e) { mainHandler.post(() -> toast("发帖失败: "+e.getMessage())); }
                });
            })
            .setNegativeButton("取消", null).show();
    }

    // FIX #6: API returns JSONObject {post:{}, comments:[]}
    private void openPost(JSONObject post) {
        int pid = post.optInt("id", -1);
        if (pid < 0) return;
        showProgress("加载帖子...");
        executor.execute(() -> {
            try {
                JSONObject resp = getJsonObjAuth(serverUrl + "/api/forum/posts/" + pid);
                mainHandler.post(() -> {
                    hideProgress();
                    showPostDetail(resp.optJSONObject("post"), resp.optJSONArray("comments"));
                });
            } catch (Exception e) {
                mainHandler.post(() -> { hideProgress(); toast("加载失败: "+e.getMessage()); });
            }
        });
    }

    // FIX #7: comment field is "author" not "username"
    private void showPostDetail(JSONObject post, JSONArray comments) {
        if (post == null) { toast("帖子数据异常"); return; }
        if (comments == null) comments = new JSONArray();
        final JSONArray cmts = comments;

        ScrollView sv = new ScrollView(this);
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(12),dp(12),dp(12),dp(12));

        TextView title = new TextView(this);
        title.setText(post.optString("title",""));
        title.setTextSize(18); title.setTextColor(ThemeManager.colorPrimary(this));
        title.setTypeface(null, Typeface.BOLD);
        ll.addView(title);

        TextView meta = new TextView(this);
        meta.setText("👤 " + post.optString("author","") + "  🕐 " + fmtTimestamp(post.optLong("created_at",0)));
        meta.setTextSize(11); meta.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        meta.setPadding(0, dp(4), 0, dp(8));
        ll.addView(meta);

        TextView body = new TextView(this);
        body.setText(post.optString("content",""));
        body.setTextSize(14); body.setTextColor(ThemeManager.colorOnSurface(this));
        body.setTextIsSelectable(true);
        body.setPadding(0,dp(6),0,dp(12));
        ll.addView(body);

        // Divider
        View div = new View(this); div.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        ll.addView(div, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        addSectionTitle(ll, "回复 (" + cmts.length() + ")");
        for (int i = 0; i < cmts.length(); i++) {
            JSONObject c = cmts.optJSONObject(i);
            if (c == null) continue;
            LinearLayout cCard = new LinearLayout(this);
            cCard.setOrientation(LinearLayout.VERTICAL);
            cCard.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
            cCard.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMargins(0, dp(3), 0, dp(3));
            cCard.setLayoutParams(clp);

            TextView cmeta = new TextView(this);
            // FIX: field is "author" not "username"
            cmeta.setText("💬 " + c.optString("author","?") + "  " + fmtTimestamp(c.optLong("created_at",0)));
            cmeta.setTextSize(11); cmeta.setTextColor(ThemeManager.colorPrimary(this));
            cCard.addView(cmeta);

            TextView ctext = new TextView(this);
            ctext.setText(c.optString("content",""));
            ctext.setTextSize(13); ctext.setTextColor(ThemeManager.colorOnSurface(this));
            cCard.addView(ctext);
            ll.addView(cCard);
        }
        sv.addView(ll);
        new AlertDialog.Builder(this).setTitle("帖子详情").setView(sv)
            .setPositiveButton("关闭", null)
            .setNeutralButton("回复", (d,w) -> showReplyDialog(post.optInt("id",-1)))
            .show();
    }

    private void showReplyDialog(int pid) {
        if (authToken.isEmpty()) { toast("请先登录"); return; }
        EditText et = new EditText(this); et.setHint("输入回复..."); et.setMinLines(3); styleInput(et);
        new AlertDialog.Builder(this).setTitle("回复").setView(et)
            .setPositiveButton("发送", (d,w) -> {
                String text = et.getText().toString().trim();
                if (text.isEmpty()) return;
                executor.execute(() -> {
                    try {
                        postJsonAuth(serverUrl + "/api/forum/posts/"+pid+"/comments",
                            new JSONObject().put("content", text).toString());
                        mainHandler.post(() -> toast("✅ 回复成功"));
                    } catch (Exception e) { mainHandler.post(() -> toast("回复失败: "+e.getMessage())); }
                });
            })
            .setNegativeButton("取消", null).show();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // CLOUD  FIX #4: {"files":[…]}, field is "filename" not "name"
    //         FIX #8: upload uses JSON+base64
    //         FIX #9: download decodes base64 JSON response
    // ══════════════════════════════════════════════════════════════════════════
    private View buildCloudPage() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setTag("cloud_outer");

        LinearLayout hdrRow = new LinearLayout(this);
        hdrRow.setOrientation(LinearLayout.HORIZONTAL);
        hdrRow.setGravity(Gravity.CENTER_VERTICAL);
        hdrRow.setPadding(dp(12), dp(8), dp(12), dp(8));
        TextView hdr = new TextView(this);
        hdr.setText("☁️ 云盘"); hdr.setTextSize(16);
        hdr.setTextColor(ThemeManager.colorPrimary(this));
        hdr.setTypeface(null, Typeface.BOLD);
        hdrRow.addView(hdr, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button refresh = iconBtn("↻");
        refresh.setOnClickListener(v -> loadCloud());
        hdrRow.addView(refresh, lp(dp(40), dp(40)));
        Button upload = makeFilledBtn("⬆ 上传", ThemeManager.colorPrimary(this));
        upload.setOnClickListener(v -> showUploadDialog());
        hdrRow.addView(upload, lp(dp(80), dp(36)));
        outer.addView(hdrRow);

        TextView statsLbl = new TextView(this);
        statsLbl.setTag("cloud_stats");
        statsLbl.setTextSize(12); statsLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        statsLbl.setPadding(dp(12), dp(4), dp(12), dp(6));
        statsLbl.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        outer.addView(statsLbl);

        ProgressBar pb = new ProgressBar(this); pb.setTag("cloud_loading");
        outer.addView(pb, lp(dp(32), dp(32)));

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
        list.setTag("cloud_list");
        sv.addView(list);
        outer.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return outer;
    }

    private void loadCloud() {
        if (authToken.isEmpty()) return;
        executor.execute(() -> {
            try {
                // FIX: API returns {"files":[…]}
                JSONObject resp = getJsonObjAuth(serverUrl + "/api/cloud/files");
                JSONArray  files = resp.optJSONArray("files");
                if (files == null) files = new JSONArray();

                // Also load stats
                JSONObject stats = getJsonObjAuth(serverUrl + "/api/cloud/stats");

                final JSONArray finalFiles = files;
                final JSONObject finalStats = stats;
                mainHandler.post(() -> {
                    View outer = pageContainer.findViewWithTag("cloud_outer");
                    if (outer == null) return;
                    View loading = outer.findViewWithTag("cloud_loading");
                    if (loading != null) loading.setVisibility(View.GONE);

                    // Update stats bar
                    TextView statsLbl = outer.findViewWithTag("cloud_stats");
                    if (statsLbl != null) {
                        long used  = finalStats.optLong("total_bytes", 0);
                        long quota = finalStats.optLong("quota_bytes", 500L*1024*1024);
                        statsLbl.setText("已用 " + fmtSize(used) + " / " + fmtSize(quota)
                            + "  (" + finalFiles.length() + " 个文件)"
                            + (finalStats.optBoolean("is_vip") ? "  👑 VIP" : ""));
                    }

                    LinearLayout list = outer.findViewWithTag("cloud_list");
                    if (list == null) return;
                    list.removeAllViews();
                    for (int i = 0; i < finalFiles.length(); i++) {
                        JSONObject f = finalFiles.optJSONObject(i);
                        if (f == null) continue;
                        list.addView(buildCloudFileRow(f, i));
                    }
                    if (finalFiles.length() == 0) {
                        TextView empty = new TextView(this);
                        empty.setText("云盘中暂无文件");
                        empty.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
                        empty.setPadding(dp(16),dp(24),dp(16),dp(16));
                        list.addView(empty);
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> toast("加载云盘失败: " + e.getMessage()));
            }
        });
    }

    private View buildCloudFileRow(JSONObject f, int idx) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(8), dp(8), dp(8));
        row.setBackgroundColor(idx%2==0 ? ThemeManager.colorSurface(this) : ThemeManager.colorSurfaceVariant(this));

        // File type icon
        String fname = f.optString("filename", "?"); // FIX: field is "filename"
        TextView icon = new TextView(this);
        icon.setText(fileIcon(fname)); icon.setTextSize(20);
        row.addView(icon, lp(dp(32), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout textCol = new LinearLayout(this); textCol.setOrientation(LinearLayout.VERTICAL);
        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(this); name.setText(fname);
        name.setTextSize(14); name.setTextColor(ThemeManager.colorOnSurface(this));
        name.setSingleLine(true); name.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(name);

        TextView meta = new TextView(this);
        // FIX: size is integer bytes; created_at is Unix timestamp
        meta.setText(fmtSize(f.optLong("size",0)) + "  " + fmtTimestamp(f.optLong("created_at",0)));
        meta.setTextSize(11); meta.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        textCol.addView(meta);

        Button dl = iconBtn("⬇");
        dl.setTextColor(ThemeManager.colorPrimary(this));
        dl.setOnClickListener(v -> downloadCloudFile(f.optString("id",""), fname));
        row.addView(dl, lp(dp(40), dp(40)));

        Button del = iconBtn("🗑");
        del.setTextColor(Color.parseColor("#FF4444"));
        del.setOnClickListener(v -> confirmDeleteCloud(f.optString("id",""), fname));
        row.addView(del, lp(dp(40), dp(40)));

        return row;
    }

    private void showUploadDialog() {
        if (authToken.isEmpty()) { toast("请先登录"); return; }
        EditText et = new EditText(this); et.setHint("本地文件完整路径");
        styleInput(et);
        new AlertDialog.Builder(this).setTitle("上传文件到云盘").setView(et)
            .setPositiveButton("上传", (d,w) -> {
                String path = et.getText().toString().trim();
                if (path.isEmpty()) { toast("请输入路径"); return; }
                File file = new File(path);
                if (!file.exists()) { toast("文件不存在: " + path); return; }
                uploadCloudFile(file);
            })
            .setNegativeButton("取消", null).show();
    }

    // FIX #8: Server expects JSON {filename, data(base64)}, NOT multipart
    private void uploadCloudFile(File f) {
        long maxBytes = 50L * 1024 * 1024;
        if (f.length() > maxBytes) { toast("文件超过50MB限制"); return; }
        showProgress("读取文件: " + f.getName());
        executor.execute(() -> {
            try {
                // Read file → base64
                byte[] bytes;
                try (FileInputStream fis = new FileInputStream(f)) {
                    bytes = new byte[(int) f.length()];
                    int off = 0, read;
                    while (off < bytes.length && (read = fis.read(bytes, off, bytes.length-off)) > 0)
                        off += read;
                }
                String b64 = Base64.encodeToString(bytes, Base64.NO_WRAP);
                mainHandler.post(() -> showProgress("上传: " + f.getName()));
                // POST JSON
                JSONObject body = new JSONObject().put("filename", f.getName()).put("data", b64);
                JSONObject res = postJsonAuth(serverUrl + "/api/cloud/upload", body.toString());
                mainHandler.post(() -> {
                    hideProgress();
                    toast("✅ 上传成功  " + fmtSize(res.optLong("size", f.length())));
                    loadCloud();
                });
            } catch (Exception e) {
                mainHandler.post(() -> { hideProgress(); toast("上传失败: " + e.getMessage()); });
            }
        });
    }

    // FIX #9: Server returns {filename, data(base64), size}
    private void downloadCloudFile(String fid, String fname) {
        showProgress("下载: " + fname);
        executor.execute(() -> {
            try {
                JSONObject res = getJsonObjAuth(serverUrl + "/api/cloud/download/" + fid);
                String b64 = res.optString("data", "");
                if (b64.isEmpty()) throw new Exception("服务器未返回文件数据");
                byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                // Save to Downloads
                File dest = new File(android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS), fname);
                try (FileOutputStream fos = new FileOutputStream(dest)) {
                    fos.write(bytes);
                }
                mainHandler.post(() -> {
                    hideProgress();
                    toast("✅ 已保存到: " + dest.getPath());
                });
            } catch (Exception e) {
                mainHandler.post(() -> { hideProgress(); toast("下载失败: " + e.getMessage()); });
            }
        });
    }

    private void confirmDeleteCloud(String fid, String fname) {
        new AlertDialog.Builder(this).setTitle("删除云文件").setMessage("确认删除 " + fname + "？")
            .setPositiveButton("删除", (d,w) -> {
                executor.execute(() -> {
                    try {
                        deleteAuth(serverUrl + "/api/cloud/files/" + fid);
                        mainHandler.post(() -> { toast("✅ 已删除"); loadCloud(); });
                    } catch (Exception e) { mainHandler.post(() -> toast("删除失败: "+e.getMessage())); }
                });
            })
            .setNegativeButton("取消", null).show();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // AI CLOUD  FIX #11: API needs {messages:[],model:"…"}; add model picker;
    //                     poll for admin replies; session persistence
    // ══════════════════════════════════════════════════════════════════════════
    private View buildAiCloudPage() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setTag("ai_outer");

        if (authToken.isEmpty()) {
            TextView info = new TextView(this);
            info.setText("🤖 云端 AI 对话\n\n请先登录才能使用此功能。");
            info.setTextSize(14); info.setTextColor(ThemeManager.colorOnSurface(this));
            info.setPadding(dp(20),dp(40),dp(20),dp(20));
            outer.addView(info);
            Button login = makeFilledBtn("去登录", ThemeManager.colorPrimary(this));
            login.setOnClickListener(v -> switchTab(0));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
            blp.setMargins(dp(20),0,dp(20),0);
            outer.addView(login, blp);
            return outer;
        }

        // Model picker row
        LinearLayout modelRow = new LinearLayout(this);
        modelRow.setOrientation(LinearLayout.HORIZONTAL);
        modelRow.setGravity(Gravity.CENTER_VERTICAL);
        modelRow.setPadding(dp(12), dp(6), dp(12), dp(6));
        modelRow.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        TextView modelLbl = new TextView(this); modelLbl.setText("模型: ");
        modelLbl.setTextSize(13); modelLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        modelRow.addView(modelLbl);
        Spinner modelSpin = new Spinner(this); modelSpin.setTag("ai_model_spinner");
        modelRow.addView(modelSpin, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button clearBtn = iconBtn("🗑");
        clearBtn.setOnClickListener(v -> {
            aiHistory.clear();
            LinearLayout chat = outer.findViewWithTag("ai_chat");
            if (chat != null) chat.removeAllViews();
            toast("对话已清空");
        });
        modelRow.addView(clearBtn, lp(dp(40), dp(40)));
        outer.addView(modelRow);

        // Chat area
        ScrollView sv = new ScrollView(this); sv.setTag("ai_scroll");
        LinearLayout chat = new LinearLayout(this);
        chat.setOrientation(LinearLayout.VERTICAL);
        chat.setPadding(dp(8),dp(8),dp(8),dp(8));
        chat.setTag("ai_chat");
        sv.addView(chat);
        outer.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Input row
        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        inputRow.setPadding(dp(8),dp(6),dp(8),dp(6));
        inputRow.setGravity(Gravity.BOTTOM);
        EditText input = new EditText(this);
        input.setHint("向云端 AI 提问...");
        input.setMaxLines(4);
        input.setBackgroundColor(ThemeManager.colorSurface(this));
        input.setPadding(dp(10),dp(8),dp(10),dp(8));
        input.setTextColor(ThemeManager.colorOnSurface(this));
        input.setTag("ai_input");
        inputRow.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button send = makeFilledBtn("▶", ThemeManager.colorPrimary(this));
        send.setTag("ai_send");
        send.setOnClickListener(v -> {
            String q = input.getText().toString().trim();
            if (q.isEmpty()) return;
            input.setText("");
            sendAiCloudMessage(q, outer);
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(52),dp(44));
        slp.setMargins(dp(6),0,0,0);
        inputRow.addView(send, slp);
        outer.addView(inputRow);

        // Load model list
        loadAiModels(modelSpin);
        return outer;
    }

    private void loadAiModels(Spinner spinner) {
        executor.execute(() -> {
            try {
                JSONObject resp = getJsonObjAuth(serverUrl + "/api/ai/models");
                JSONArray  models = resp.optJSONArray("models");
                List<String> names = new ArrayList<>();
                List<String> ids   = new ArrayList<>();
                if (models != null) {
                    for (int i = 0; i < models.length(); i++) {
                        JSONObject m = models.optJSONObject(i);
                        if (m == null || !m.optBoolean("available", false)) continue;
                        names.add(m.optString("name", m.optString("model")));
                        ids.add(m.optString("model"));
                    }
                }
                if (names.isEmpty()) { names.add("claude-sonnet-4-20250514"); ids.add("claude-sonnet-4-20250514"); }
                final List<String> finalNames = names;
                final List<String> finalIds   = ids;
                mainHandler.post(() -> {
                    ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                        android.R.layout.simple_spinner_item, finalNames);
                    adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                    spinner.setAdapter(adapter);
                    spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                        @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                            aiModelId = finalIds.get(pos);
                        }
                        @Override public void onNothingSelected(AdapterView<?> p) {}
                    });
                    // Default to first available
                    if (!finalIds.isEmpty()) aiModelId = finalIds.get(0);
                });
            } catch (Exception ignored) {}
        });
    }

    private void initAiSession() {
        if (authToken.isEmpty()) return;
        executor.execute(() -> {
            try {
                JSONObject res = getJsonObjAuth(serverUrl + "/api/ai/session/id");
                aiSessionId = res.optString("session_id", "");
                // Load existing messages
                if (!aiSessionId.isEmpty()) {
                    JSONObject msgs = getJsonObjAuth(serverUrl + "/api/ai/session/messages?session_id=" + aiSessionId);
                    JSONArray arr = msgs.optJSONArray("messages");
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject m = arr.optJSONObject(i);
                            if (m != null) {
                                String role    = m.optString("role","user");
                                String content = m.optString("content","");
                                long ts        = m.optLong("ts", 0);
                                String model   = m.optString("model","");
                                String sender  = m.optString("sender_name","");
                                mainHandler.post(() -> {
                                    View outer = pageContainer.findViewWithTag("ai_outer");
                                    if (outer == null) return;
                                    LinearLayout chat = outer.findViewWithTag("ai_chat");
                                    ScrollView   scroll = outer.findViewWithTag("ai_scroll");
                                    if (chat != null) addAiBubble(chat, scroll, role, content, model, sender, ts);
                                });
                            }
                        }
                    }
                }
                startAiAdminPoll();
            } catch (Exception ignored) {}
        });
    }

    // FIX #11: correct message format for /api/ai/chat
    private void sendAiCloudMessage(String q, LinearLayout outer) {
        LinearLayout chat   = outer.findViewWithTag("ai_chat");
        ScrollView   scroll = outer.findViewWithTag("ai_scroll");
        Button       send   = outer.findViewWithTag("ai_send");
        if (chat == null) return;

        long now = System.currentTimeMillis() / 1000;
        addAiBubble(chat, scroll, "user", q, "", "", now);

        // Add to history
        try { aiHistory.add(new JSONObject().put("role","user").put("content",q)); } catch (Exception ignored) {}

        if (send != null) { send.setEnabled(false); send.setText("…"); }

        // Loading bubble
        TextView loading = new TextView(this);
        loading.setText("⏳ AI 思考中…");
        loading.setTextSize(13); loading.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        loading.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        loading.setPadding(dp(12),dp(8),dp(12),dp(8));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.gravity = Gravity.START;
        llp.setMargins(dp(4),dp(4),dp(60),dp(4));
        loading.setLayoutParams(llp);
        chat.addView(loading);
        if (scroll != null) scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));

        executor.execute(() -> {
            try {
                // Build messages array from history
                JSONArray msgs = new JSONArray();
                for (JSONObject h : aiHistory) msgs.put(h);
                JSONObject body = new JSONObject()
                    .put("messages", msgs)
                    .put("model", aiModelId);
                JSONObject res = postJsonAuth(serverUrl + "/api/ai/chat", body.toString());
                String reply = res.optString("reply", "AI 无响应");
                String model = res.optString("model", aiModelId);

                // Save to server session
                try {
                    aiHistory.add(new JSONObject().put("role","assistant").put("content",reply).put("model",model));
                    JSONArray saveArr = new JSONArray();
                    for (JSONObject h : aiHistory) saveArr.put(h);
                    postJsonAuth(serverUrl + "/api/ai/session/save",
                        new JSONObject().put("session_id", aiSessionId).put("messages", saveArr).toString());
                } catch (Exception ignored) {}

                long ts = System.currentTimeMillis() / 1000;
                mainHandler.post(() -> {
                    chat.removeView(loading);
                    addAiBubble(chat, scroll, "assistant", reply, model, "", ts);
                    if (send != null) { send.setEnabled(true); send.setText("▶"); }
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    chat.removeView(loading);
                    addAiBubble(chat, scroll, "assistant", "❌ 请求失败: " + e.getMessage(), "", "", 0);
                    if (send != null) { send.setEnabled(true); send.setText("▶"); }
                });
            }
        });
    }

    private void addAiBubble(LinearLayout chat, ScrollView scroll,
                              String role, String content, String model, String sender, long ts) {
        boolean isUser  = "user".equals(role);
        boolean isAdmin = "admin".equals(role);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(isUser ? Gravity.END : Gravity.START);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Role label
        if (!isUser) {
            TextView roleLbl = new TextView(this);
            String   roleStr = isAdmin ? ("🛡 " + (sender.isEmpty() ? "管理员" : sender)) : ("🤖 AI" + (model.isEmpty() ? "" : "  ["+model+"]"));
            roleLbl.setText(roleStr);
            roleLbl.setTextSize(11);
            roleLbl.setTextColor(isAdmin ? Color.parseColor("#FC8181") : ThemeManager.colorPrimary(this));
            roleLbl.setPadding(dp(8), dp(2), 0, 0);
            row.addView(roleLbl);
        }

        TextView bubble = new TextView(this);
        bubble.setText(content); bubble.setTextSize(14);
        bubble.setTextIsSelectable(true);
        int bgColor;
        int textColor;
        if (isUser)  { bgColor = ThemeManager.colorPrimary(this);         textColor = ThemeManager.colorSurface(this); }
        else if (isAdmin) { bgColor = Color.parseColor("#2D1E1E");         textColor = Color.parseColor("#FFCCCC"); }
        else         { bgColor = ThemeManager.colorSurfaceVariant(this);   textColor = ThemeManager.colorOnSurface(this); }
        bubble.setBackgroundColor(bgColor);
        bubble.setTextColor(textColor);
        bubble.setPadding(dp(12),dp(8),dp(12),dp(8));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(isUser?dp(60):dp(4), 0, isUser?dp(4):dp(60), 0);
        bubble.setLayoutParams(blp);
        row.addView(bubble);

        if (ts > 0) {
            TextView tl = new TextView(this);
            tl.setText(fmtTimestamp(ts)); tl.setTextSize(10);
            tl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            tl.setPadding(isUser?0:dp(8), 0, isUser?dp(4):0, 0);
            tl.setGravity(isUser ? Gravity.END : Gravity.START);
            row.addView(tl);
        }

        chat.addView(row);
        if (scroll != null) scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
    }

    // Poll for admin replies
    private void startAiAdminPoll() {
        if (aiSessionId.isEmpty()) return;
        aiAdminPoller = new Runnable() {
            @Override public void run() {
                pollAdminMessages();
                mainHandler.postDelayed(this, 8000);
            }
        };
        mainHandler.postDelayed(aiAdminPoller, 8000);
    }

    private void stopAiAdminPoll() {
        if (aiAdminPoller != null) mainHandler.removeCallbacks(aiAdminPoller);
    }

    private void pollAdminMessages() {
        if (aiSessionId.isEmpty() || authToken.isEmpty()) return;
        executor.execute(() -> {
            try {
                String url = serverUrl + "/api/ai/session/messages?session_id=" + aiSessionId
                           + "&since=" + lastAiAdminTs;
                JSONObject resp = getJsonObjAuth(url);
                JSONArray msgs = resp.optJSONArray("messages");
                if (msgs == null || msgs.length() == 0) return;
                for (int i = 0; i < msgs.length(); i++) {
                    JSONObject m = msgs.optJSONObject(i);
                    if (m == null || !"admin".equals(m.optString("role"))) continue;
                    long ts = m.optLong("ts", 0);
                    if (ts <= lastAiAdminTs) continue;
                    lastAiAdminTs = ts;
                    String content = m.optString("content","");
                    String sender  = m.optString("sender_name","管理员");
                    mainHandler.post(() -> {
                        View outer = pageContainer.findViewWithTag("ai_outer");
                        if (outer == null) return;
                        LinearLayout chat   = outer.findViewWithTag("ai_chat");
                        ScrollView   scroll = outer.findViewWithTag("ai_scroll");
                        if (chat != null) addAiBubble(chat, scroll, "admin", content, "", sender, ts);
                        toast("📩 收到管理员回复");
                    });
                }
            } catch (Exception ignored) {}
        });
    }

    // ══════════════════════════════════════════════════════════════════════════
    // HTTP HELPERS — all fixed to handle {"detail":"…"} errors properly
    // ══════════════════════════════════════════════════════════════════════════
    private JSONObject postJson(String url, String body) throws Exception {
        HttpURLConnection conn = openConn(url, "POST", null);
        conn.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
        return readJsonObj(conn);
    }

    private JSONObject postJsonAuth(String url, String body) throws Exception {
        HttpURLConnection conn = openConn(url, "POST", authToken);
        conn.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
        return readJsonObj(conn);
    }

    private JSONObject getJsonObjAuth(String url) throws Exception {
        HttpURLConnection conn = openConn(url, "GET", authToken);
        return readJsonObj(conn);
    }

    private JSONObject getJsonObjWithToken(String url, String token) throws Exception {
        HttpURLConnection conn = openConn(url, "GET", token);
        return readJsonObj(conn);
    }

    // Kept for backward compat (chat page used it but now uses getJsonObjAuth)
    private JSONArray getJsonArrayAuth(String url) throws Exception {
        HttpURLConnection conn = openConn(url, "GET", authToken);
        return new JSONArray(readBodyThrowing(conn));
    }

    private void deleteAuth(String url) throws Exception {
        HttpURLConnection conn = openConn(url, "DELETE", authToken);
        readBodyThrowing(conn); // throws on error
    }

    private HttpURLConnection openConn(String url, String method, String token) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15000); conn.setReadTimeout(60000);
        conn.setRequestMethod(method);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Accept", "application/json");
        if (token != null && !token.isEmpty())
            conn.setRequestProperty("Authorization", "Bearer " + token);
        if ("POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method))
            conn.setDoOutput(true);
        return conn;
    }

    private JSONObject readJsonObj(HttpURLConnection conn) throws Exception {
        return new JSONObject(readBodyThrowing(conn));
    }

    // FIX: Reads body from error stream on HTTP error; extracts {"detail":"…"}
    private String readBodyThrowing(HttpURLConnection conn) throws Exception {
        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        if (is == null) {
            if (code >= 200 && code < 300) return "{}";
            throw new Exception("HTTP " + code);
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line; while ((line = br.readLine()) != null) sb.append(line);
        }
        String bodyStr = sb.toString();
        if (code < 200 || code >= 300) {
            // Extract {"detail": "…"} from FastAPI error
            try {
                JSONObject err = new JSONObject(bodyStr);
                String detail = err.optString("detail", "HTTP " + code);
                throw new Exception(detail);
            } catch (JSONException ex) {
                throw new Exception("HTTP " + code + ": " + bodyStr);
            }
        }
        return bodyStr;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // SETTINGS
    // ══════════════════════════════════════════════════════════════════════════
    private void showServerSettings() {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(16),dp(8),dp(16),dp(8));
        EditText et = new EditText(this); et.setText(serverUrl); styleInput(et); ll.addView(et);
        TextView hint = new TextView(this);
        hint.setText("例: https://your-server.railway.app");
        hint.setTextSize(11); hint.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        ll.addView(hint);
        new AlertDialog.Builder(this).setTitle("⚙️ 服务器地址").setView(ll)
            .setPositiveButton("保存", (d,w) -> {
                String v = et.getText().toString().trim();
                if (v.endsWith("/")) v = v.substring(0, v.length()-1);
                serverUrl = v;
                Prefs.get(this).edit().putString("server_url", serverUrl).apply();
                toast("服务器已更新");
            })
            .setNegativeButton("取消", null).show();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // PROGRESS / UI HELPERS
    // ══════════════════════════════════════════════════════════════════════════
    private AlertDialog progressDialog;
    private void showProgress(String msg) {
        mainHandler.post(() -> {
            if (progressDialog != null && progressDialog.isShowing()) progressDialog.dismiss();
            ProgressBar pb = new ProgressBar(this);
            LinearLayout ll = new LinearLayout(this);
            ll.setOrientation(LinearLayout.HORIZONTAL);
            ll.setPadding(dp(24),dp(16),dp(24),dp(16));
            ll.setGravity(Gravity.CENTER_VERTICAL);
            ll.addView(pb, lp(dp(32),dp(32)));
            TextView tv = new TextView(this); tv.setText("  "+msg); tv.setTextSize(14);
            tv.setTextColor(ThemeManager.colorOnSurface(this)); ll.addView(tv);
            progressDialog = new AlertDialog.Builder(this).setView(ll).setCancelable(false).create();
            progressDialog.show();
        });
    }
    private void hideProgress() {
        mainHandler.post(() -> { if (progressDialog != null) progressDialog.dismiss(); });
    }

    private void addSectionTitle(LinearLayout parent, String title) {
        TextView tv = new TextView(this); tv.setText(title); tv.setTextSize(14);
        tv.setTextColor(ThemeManager.colorPrimary(this)); tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, dp(12), 0, dp(4)); parent.addView(tv);
    }

    private void styleInput(EditText et) {
        et.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        et.setTextColor(ThemeManager.colorOnSurface(this));
        et.setHintTextColor(ThemeManager.colorOnSurfaceVariant(this));
        et.setPadding(dp(12),dp(10),dp(12),dp(10));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.setMargins(0, dp(6), 0, dp(6));
        et.setLayoutParams(lp2);
    }

    private Button makeFilledBtn(String text, int color) {
        Button b = new Button(this); b.setText(text); b.setTextSize(14);
        b.setTextColor(Color.WHITE); b.setBackgroundColor(color);
        return b;
    }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h));
        return v;
    }

    private Button iconBtn(String t) {
        Button b = new Button(this); b.setText(t); b.setTextSize(18);
        b.setBackgroundColor(Color.TRANSPARENT); b.setTextColor(ThemeManager.colorOnSurface(this));
        b.setPadding(0,0,0,0); b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }

    private void toast(String m) { mainHandler.post(() -> Toast.makeText(this, m, Toast.LENGTH_SHORT).show()); }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }

    // ── Utility ────────────────────────────────────────────────────────────────
    private static final SimpleDateFormat SDF = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
    private static String fmtTimestamp(long unixSec) {
        if (unixSec <= 0) return "";
        return SDF.format(new Date(unixSec * 1000));
    }

    private static String fmtSize(long bytes) {
        if (bytes <= 0) return "0 B";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.getDefault(), "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.getDefault(), "%.1f MB", bytes / 1024.0 / 1024.0);
        return String.format(Locale.getDefault(), "%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0);
    }

    private static String fileIcon(String name) {
        if (name == null) return "📄";
        String n = name.toLowerCase();
        if (n.endsWith(".jpg")||n.endsWith(".jpeg")||n.endsWith(".png")||n.endsWith(".gif")||n.endsWith(".webp")) return "🖼";
        if (n.endsWith(".mp4")||n.endsWith(".mkv")||n.endsWith(".avi")||n.endsWith(".mov")) return "🎬";
        if (n.endsWith(".mp3")||n.endsWith(".flac")||n.endsWith(".wav")||n.endsWith(".ogg")) return "🎵";
        if (n.endsWith(".pdf")) return "📕";
        if (n.endsWith(".zip")||n.endsWith(".rar")||n.endsWith(".7z")||n.endsWith(".tar")||n.endsWith(".gz")) return "🗜";
        if (n.endsWith(".apk")) return "📦";
        if (n.endsWith(".java")||n.endsWith(".py")||n.endsWith(".js")||n.endsWith(".cpp")||n.endsWith(".kt")) return "📝";
        return "📄";
    }

    private JSONObject buildDeviceInfo() throws JSONException {
        return new JSONObject()
            .put("model", Build.MODEL)
            .put("manufacturer", Build.MANUFACTURER)
            .put("os_version", Build.VERSION.RELEASE)
            .put("sdk", Build.VERSION.SDK_INT);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopChatPoll();
        stopAiAdminPoll();
        executor.shutdownNow();
    }
}
