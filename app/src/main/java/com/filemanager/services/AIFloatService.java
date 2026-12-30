package com.filemanager.services;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

import com.filemanager.utils.*;

import org.json.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/**
 * AIFloatService — 悬浮 AI 聊天窗口 (对应 Godot AIFloat.gd)
 * 使用 WindowManager 在其他应用上显示浮动 AI 球和聊天面板
 */
public class AIFloatService extends Service {

    public static final String ACTION_START = "start";
    public static final String ACTION_STOP  = "stop";

    private WindowManager windowManager;
    private View ballView, panelView;
    private boolean panelOpen = false;
    private int ballSize = 62;

    // Ball drag state
    private int initX, initY, initTouchX, initTouchY;
    private boolean wasDragged = false;

    // Chat
    private LinearLayout chatList;
    private ScrollView chatScroll;
    private EditText inputField;
    private List<JSONObject> messages = new ArrayList<>();
    private ExecutorService executor = Executors.newSingleThreadExecutor();
    private Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean isRequesting = false;
    private String currentDir = "";

    // Size options
    private static final int[][] SIZES = {{52, 300, 460}, {62, 360, 560}, {72, 420, 640}};
    private int sizeIdx = 1;

    // ── Quick prompts ──────────────────────────────────────────────────────────
    private static final String[] QUICK = {
        "📂 列出目录", "📊 分析大文件", "💡 整理建议", "🔍 搜索帮助"
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String action = intent.getStringExtra("action");
        currentDir = intent.getStringExtra("dir") != null ? intent.getStringExtra("dir") : "";

        if (ACTION_START.equals(action)) {
            if (Settings.canDrawOverlays(this)) showFloat();
            else stopSelf();
        } else if (ACTION_STOP.equals(action)) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void showFloat() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        showBall();
    }

    // ── Ball ───────────────────────────────────────────────────────────────────
    private void showBall() {
        ballSize = SIZES[sizeIdx][0];
        ballView = buildBall();

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                dp(ballSize), dp(ballSize),
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = dp(20);
        params.y = dp(200);

        ballView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = params.x; initY = params.y;
                        initTouchX = (int) e.getRawX(); initTouchY = (int) e.getRawY();
                        wasDragged = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) e.getRawX() - initTouchX;
                        int dy = (int) e.getRawY() - initTouchY;
                        if (Math.abs(dx) > 5 || Math.abs(dy) > 5) wasDragged = true;
                        params.x = initX + dx;
                        params.y = initY + dy;
                        if (ballView.isAttachedToWindow()) windowManager.updateViewLayout(ballView, params);
                        break;
                    case MotionEvent.ACTION_UP:
                        if (!wasDragged) togglePanel();
                        break;
                }
                return true;
            }
        });

        try { windowManager.addView(ballView, params); }
        catch (Exception e) { stopSelf(); }
    }

    private View buildBall() {
        FrameLayout ball = new FrameLayout(this);
        ball.setBackgroundColor(Color.TRANSPARENT);

        TextView icon = new TextView(this);
        icon.setText("🤖");
        icon.setTextSize(ballSize * 0.4f);
        icon.setGravity(Gravity.CENTER);
        icon.setBackgroundColor(Color.parseColor("#CC4A235A"));
        icon.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);

        int size = dp(ballSize);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
        ball.addView(icon, lp);
        return ball;
    }

    // ── Panel ──────────────────────────────────────────────────────────────────
    private void togglePanel() {
        if (panelOpen) closePanel(); else openPanel();
    }

    private void openPanel() {
        if (panelOpen) return;
        panelOpen = true;
        int pw = SIZES[sizeIdx][1], ph = SIZES[sizeIdx][2];

        panelView = buildPanel(pw, ph);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                dp(pw), dp(ph),
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.y = dp(100);

        try { windowManager.addView(panelView, params); }
        catch (Exception e) { panelOpen = false; }
    }

    private void closePanel() {
        if (!panelOpen || panelView == null) return;
        panelOpen = false;
        try { if (panelView.isAttachedToWindow()) windowManager.removeView(panelView); }
        catch (Exception ignored) {}
    }

    private View buildPanel(int pw, int ph) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(Color.parseColor("#E6141218"));

        // Title bar
        LinearLayout titleBar = new LinearLayout(this);
        titleBar.setOrientation(LinearLayout.HORIZONTAL);
        titleBar.setBackgroundColor(Color.parseColor("#994A235A"));
        titleBar.setGravity(Gravity.CENTER_VERTICAL);
        titleBar.setPadding(dp(8), dp(4), dp(4), dp(4));
        titleBar.setMinimumHeight(dp(44));

        TextView title = new TextView(this);
        title.setText("🤖 AI 助手");
        title.setTextSize(14); title.setTextColor(Color.WHITE);
        titleBar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Size toggle
        Button sizeBtn = new Button(this);
        sizeBtn.setText("◻");
        sizeBtn.setTextSize(14); sizeBtn.setTextColor(Color.WHITE);
        sizeBtn.setBackgroundColor(Color.TRANSPARENT);
        sizeBtn.setMinWidth(0); sizeBtn.setMinimumWidth(0);
        sizeBtn.setOnClickListener(v -> { closePanel(); sizeIdx = (sizeIdx+1)%3; openPanel(); });
        titleBar.addView(sizeBtn, new LinearLayout.LayoutParams(dp(36), dp(36)));

        Button closeBtn = new Button(this);
        closeBtn.setText("✕");
        closeBtn.setTextSize(16); closeBtn.setTextColor(Color.WHITE);
        closeBtn.setBackgroundColor(Color.TRANSPARENT);
        closeBtn.setMinWidth(0); closeBtn.setMinimumWidth(0);
        closeBtn.setOnClickListener(v -> closePanel());
        titleBar.addView(closeBtn, new LinearLayout.LayoutParams(dp(36), dp(36)));

        panel.addView(titleBar);

        // Quick prompts
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout qRow = new LinearLayout(this);
        qRow.setOrientation(LinearLayout.HORIZONTAL);
        qRow.setPadding(dp(4), dp(4), dp(4), dp(4));
        for (String q : QUICK) {
            Button b = new Button(this);
            b.setText(q); b.setTextSize(11);
            b.setTextColor(Color.WHITE);
            b.setBackgroundColor(Color.parseColor("#554A235A"));
            b.setPadding(dp(8), dp(2), dp(8), dp(2));
            b.setMinWidth(0); b.setMinimumWidth(0);
            b.setOnClickListener(v -> sendMessage(q));
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            qlp.setMargins(0, 0, dp(4), 0);
            qRow.addView(b, qlp);
        }
        hsv.addView(qRow);
        panel.addView(hsv);

        // Chat area
        chatScroll = new ScrollView(this);
        chatList = new LinearLayout(this);
        chatList.setOrientation(LinearLayout.VERTICAL);
        chatList.setPadding(dp(6), dp(6), dp(6), dp(6));
        chatScroll.addView(chatList);
        panel.addView(chatScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Welcome message
        appendBubble("👋 你好！我是浮动 AI 助手。\n当前目录: " + currentDir, false);

        // Input row
        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setBackgroundColor(Color.parseColor("#AA4A235A"));
        inputRow.setPadding(dp(6), dp(4), dp(4), dp(4));
        inputRow.setGravity(Gravity.CENTER_VERTICAL);

        inputField = new EditText(this);
        inputField.setHint("提问...");
        inputField.setHintTextColor(Color.parseColor("#AAAAAA"));
        inputField.setTextColor(Color.WHITE);
        inputField.setTextSize(13);
        inputField.setBackgroundColor(Color.parseColor("#22FFFFFF"));
        inputField.setPadding(dp(8), dp(4), dp(8), dp(4));
        inputField.setSingleLine(true);
        inputRow.addView(inputField, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button sendBtn = new Button(this);
        sendBtn.setText("▶");
        sendBtn.setTextSize(16); sendBtn.setTextColor(Color.WHITE);
        sendBtn.setBackgroundColor(Color.TRANSPARENT);
        sendBtn.setMinWidth(0); sendBtn.setMinimumWidth(0);
        sendBtn.setOnClickListener(v -> {
            String text = inputField.getText().toString().trim();
            if (!text.isEmpty()) { inputField.setText(""); sendMessage(text); }
        });
        inputRow.addView(sendBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));

        Button stopBtn = new Button(this);
        stopBtn.setText("⏹"); stopBtn.setTextSize(14); stopBtn.setTextColor(Color.WHITE);
        stopBtn.setBackgroundColor(Color.TRANSPARENT);
        stopBtn.setMinWidth(0); stopBtn.setMinimumWidth(0);
        stopBtn.setOnClickListener(v -> { isRequesting = false; });
        inputRow.addView(stopBtn, new LinearLayout.LayoutParams(dp(36), dp(36)));

        panel.addView(inputRow);
        return panel;
    }

    // ── Chat ───────────────────────────────────────────────────────────────────
    private void sendMessage(String text) {
        if (isRequesting) return;
        appendBubble(text, true);
        try { messages.add(new JSONObject().put("role","user").put("content",text)); }
        catch (Exception ignored) {}

        isRequesting = true;
        TextView typingBubble = appendBubble("⏳ 思考中...", false);

        executor.execute(() -> {
            try {
                String model = Prefs.getAIModel(this);
                String apiKey = Prefs.getAIKey(this, getProvider(model));
                if (apiKey.isEmpty()) {
                    mainHandler.post(() -> { typingBubble.setText("⚠️ 未配置 API Key\n请在主应用设置中配置。"); isRequesting = false; });
                    return;
                }
                String reply = callAI(model, apiKey, text);
                mainHandler.post(() -> { typingBubble.setText(reply); isRequesting = false; scrollToBottom(); });
            } catch (Exception e) {
                mainHandler.post(() -> { typingBubble.setText("❌ " + e.getMessage()); isRequesting = false; });
            }
        });
    }

    private String callAI(String model, String apiKey, String userText) throws Exception {
        boolean isGemini = model.startsWith("gemini");
        String endpoint = getEndpoint(model);
        if (isGemini) endpoint += "?key=" + apiKey;

        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        conn.setConnectTimeout(30000); conn.setReadTimeout(60000);
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json");
        if (!isGemini) conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        conn.setDoOutput(true);

        JSONObject body = new JSONObject();
        if (isGemini) {
            JSONArray contents = new JSONArray();
            contents.put(new JSONObject()
                .put("role", "user")
                .put("parts", new JSONArray().put(new JSONObject().put("text", userText))));
            body.put("contents", contents);
        } else {
            body.put("model", model);
            body.put("max_tokens", 1024);
            JSONArray msgs = new JSONArray();
            msgs.put(new JSONObject().put("role","system").put("content","你是一个文件管理助手，简洁回答。当前目录: " + currentDir));
            int start = Math.max(0, messages.size()-6);
            for (int i = start; i < messages.size(); i++) msgs.put(messages.get(i));
            body.put("messages", msgs);
        }

        conn.getOutputStream().write(body.toString().getBytes(StandardCharsets.UTF_8));
        int code = conn.getResponseCode();
        InputStream is = code < 400 ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line; while ((line = br.readLine()) != null) sb.append(line);
        }

        JSONObject resp = new JSONObject(sb.toString().trim());
        String reply;
        if (isGemini) {
            reply = resp.getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
        } else {
            reply = resp.getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content");
        }
        messages.add(new JSONObject().put("role","assistant").put("content",reply));
        return reply;
    }

    private TextView appendBubble(String text, boolean isUser) {
        if (chatList == null) return new TextView(this);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(isUser ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.setMargins(0, dp(3), 0, dp(3));
        row.setLayoutParams(rowLp);

        TextView bubble = new TextView(this);
        bubble.setText(text);
        bubble.setTextSize(12);
        bubble.setTextColor(Color.WHITE);
        bubble.setBackgroundColor(isUser ? Color.parseColor("#CC4A235A") : Color.parseColor("#884A4A5A"));
        bubble.setPadding(dp(8), dp(6), dp(8), dp(6));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(isUser ? dp(30) : dp(4), 0, isUser ? dp(4) : dp(30), 0);
        bubble.setLayoutParams(blp);
        row.addView(bubble);

        chatList.addView(row);
        scrollToBottom();
        return bubble;
    }

    private void scrollToBottom() {
        if (chatScroll != null) mainHandler.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private String getProvider(String model) {
        if (model.startsWith("deepseek")) return "deepseek";
        if (model.startsWith("grok"))     return "xai";
        if (model.startsWith("gemini"))   return "google";
        if (model.startsWith("gpt"))      return "openai";
        return "zhipu";
    }

    private String getEndpoint(String model) {
        if (model.startsWith("deepseek")) return "https://api.deepseek.com/chat/completions";
        if (model.startsWith("grok"))     return "https://api.x.ai/v1/chat/completions";
        if (model.startsWith("gemini"))   return "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent";
        if (model.startsWith("gpt"))      return "https://api.openai.com/v1/chat/completions";
        return "https://open.bigmodel.cn/api/paas/v4/chat/completions";
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
        try { if (ballView != null && ballView.isAttachedToWindow()) windowManager.removeView(ballView); } catch (Exception ignored) {}
        try { if (panelView != null && panelView.isAttachedToWindow()) windowManager.removeView(panelView); } catch (Exception ignored) {}
    }
}
