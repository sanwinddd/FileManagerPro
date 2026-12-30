package com.filemanager.activities;

import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.utils.ThemeManager;
import com.filemanager.utils.FileUtils;

import org.json.*;

import java.io.*;
import java.util.*;

/**
 * 2D Game Editor — 关卡编辑 + 实时游玩
 * 对应 Godot GameEditor.gd
 */
public class GameEditorActivity extends AppCompatActivity {

    // ── Constants ──────────────────────────────────────────────────────────────
    private static final int GRID = 32;
    private static final float GRAVITY    = 900f;
    private static final float JUMP_VEL   = -530f;
    private static final float PLAYER_SPD = 240f;
    private static final float MAX_FALL   = 900f;
    private static final int MAX_UNDO     = 30;

    // Object types
    static final int OBJ_PLAYER  = 0;
    static final int OBJ_PLATFORM= 1;
    static final int OBJ_MOVE_P  = 2;
    static final int OBJ_COIN    = 3;
    static final int OBJ_ENEMY   = 4;
    static final int OBJ_GOAL    = 5;
    static final int OBJ_SPIKE   = 6;
    static final int OBJ_SPRING  = 7;
    static final int OBJ_DECO    = 8;

    static final int[]    OBJ_W    = {32,160,128,24,36,32,32,48,48};
    static final int[]    OBJ_H    = {48, 32, 24,24,36,48,24,20,48};
    static final int[]    OBJ_COLOR= {0xFF4FC3F7,0xFF78909C,0xFF5C9E8A,0xFFFFD740,0xFFEF5350,
                                      0xFF81C784,0xFFFF7043,0xFFCE93D8,0xFF90A4AE};
    static final String[] OBJ_ICON = {"🧑","⬛","↔","🪙","👾","🚩","🔺","🌀","🌿"};
    static final String[] OBJ_NAME = {"玩家","平台","移动平台","金币","敌人","终点","尖刺","弹簧","装饰"};

    // Tools
    static final int TOOL_SELECT=0, TOOL_ERASE=1, TOOL_PLAYER=2, TOOL_PLATFORM=3,
                     TOOL_MOVE_P=4, TOOL_COIN=5, TOOL_ENEMY=6, TOOL_GOAL=7,
                     TOOL_SPIKE=8, TOOL_SPRING=9, TOOL_DECO=10;

    // ── State ──────────────────────────────────────────────────────────────────
    private List<GameObject> objects = new ArrayList<>();
    private int nextId = 1, selId = -1, curTool = TOOL_PLATFORM;
    private boolean snap = true, playing = false;
    private float camX = 48, camY = 80, camZoom = 1f;
    private int score = 0, lives = 3;
    private boolean gameOver = false, cleared = false;

    // Player physics (runtime)
    private float px, py, pvx, pvy;
    private boolean onGround, inputLeft, inputRight, inputJump, jumpConsumed;

    // Undo
    private Deque<String> undoStack = new ArrayDeque<>();
    private Deque<String> redoStack = new ArrayDeque<>();

    // Pan
    private boolean panning = false;
    private float panSX, panSY, panOX, panOY;
    private float pinchDist0, pinchZoom0;

    // Drag
    private int dragId = -1;
    private float dragSX, dragSY, dragOX, dragOY;

    // ── UI ─────────────────────────────────────────────────────────────────────
    private GameCanvas canvas;
    private TextView statLbl, hudLbl;
    private Button playBtn, undoBtn, redoBtn;
    private View dpadView;
    private Handler gameHandler = new Handler(Looper.getMainLooper());
    private Runnable gameLoop;
    private long lastFrameTime;
    private String savePath = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        savePath = getIntent() != null ? getIntent().getStringExtra("path") : null;
        if (savePath == null) savePath = "";
        buildUI();
        if (!savePath.isEmpty() && new File(savePath).exists()) loadLevel(savePath);
        else addDefaultLevel();
    }

    private void buildUI() {
        Context c = this;
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0d1b2a"));
        setContentView(root);

        root.addView(buildToolbar());
        root.addView(buildToolStrip());

        // Canvas
        canvas = new GameCanvas(c);
        root.addView(canvas, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Stats bar
        statLbl = new TextView(c);
        statLbl.setTextSize(12);
        statLbl.setTextColor(Color.parseColor("#AAAAAA"));
        statLbl.setBackgroundColor(Color.parseColor("#1A1A2E"));
        statLbl.setPadding(dp(8), dp(4), dp(8), dp(4));
        root.addView(statLbl);

        // Gamepad (shown in play mode)
        dpadView = buildDpad();
        root.addView(dpadView);
        updateStatLbl();
    }

    private View buildToolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Color.parseColor("#1A1A2E"));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0,0,dp(4),0);
        bar.setMinimumHeight(dp(52));

        Button back = iconBtn("←"); back.setOnClickListener(v -> confirmExit());
        bar.addView(back, new LinearLayout.LayoutParams(dp(52),dp(52)));

        TextView title = new TextView(this);
        title.setText("🎮 游戏编辑器");
        title.setTextSize(16); title.setTextColor(Color.WHITE);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        undoBtn = iconBtn("↩"); undoBtn.setOnClickListener(v -> undo());
        redoBtn = iconBtn("↪"); redoBtn.setOnClickListener(v -> redo());
        bar.addView(undoBtn, new LinearLayout.LayoutParams(dp(40),dp(40)));
        bar.addView(redoBtn, new LinearLayout.LayoutParams(dp(40),dp(40)));

        playBtn = new Button(this);
        playBtn.setText("▶ 运行");
        playBtn.setTextSize(13); playBtn.setTextColor(Color.parseColor("#00FF41"));
        playBtn.setBackgroundColor(Color.TRANSPARENT);
        playBtn.setOnClickListener(v -> togglePlay());
        bar.addView(playBtn);

        Button saveBtn = new Button(this);
        saveBtn.setText("💾"); saveBtn.setTextSize(18);
        saveBtn.setBackgroundColor(Color.TRANSPARENT); saveBtn.setTextColor(Color.WHITE);
        saveBtn.setMinWidth(0); saveBtn.setMinimumWidth(0);
        saveBtn.setOnClickListener(v -> saveLevel());
        bar.addView(saveBtn, new LinearLayout.LayoutParams(dp(40),dp(40)));

        return bar;
    }

    private View buildToolStrip() {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setBackgroundColor(Color.parseColor("#0d1b2a"));
        strip.setPadding(dp(4), dp(2), dp(4), dp(2));

        int[] tools = {TOOL_SELECT, TOOL_ERASE, TOOL_PLAYER, TOOL_PLATFORM, TOOL_MOVE_P,
                       TOOL_COIN, TOOL_ENEMY, TOOL_GOAL, TOOL_SPIKE, TOOL_SPRING, TOOL_DECO};
        String[] icons = {"✥","⌫","🧑","⬛","↔","🪙","👾","🚩","🔺","🌀","🌿"};

        for (int i = 0; i < tools.length; i++) {
            final int tool = tools[i];
            Button b = new Button(this);
            b.setText(icons[i]); b.setTextSize(18);
            b.setBackgroundColor(tool == curTool
                    ? Color.parseColor("#1A3A5C") : Color.TRANSPARENT);
            b.setTextColor(Color.WHITE);
            b.setPadding(dp(4),0,dp(4),0); b.setMinWidth(0); b.setMinimumWidth(0);
            b.setTag(tool);
            b.setOnClickListener(v -> {
                curTool = (Integer) v.getTag();
                updateToolHighlight(strip);
                canvas.invalidate();
            });
            strip.addView(b, new LinearLayout.LayoutParams(dp(44), dp(40)));
        }

        // Snap toggle
        Button snapBtn = new Button(this);
        snapBtn.setText("⊞"); snapBtn.setTextSize(18);
        snapBtn.setBackgroundColor(snap ? Color.parseColor("#1A3A5C") : Color.TRANSPARENT);
        snapBtn.setTextColor(Color.parseColor("#FFD740"));
        snapBtn.setPadding(dp(4),0,dp(4),0); snapBtn.setMinWidth(0); snapBtn.setMinimumWidth(0);
        snapBtn.setOnClickListener(v -> { snap = !snap; snapBtn.setBackgroundColor(snap ? Color.parseColor("#1A3A5C") : Color.TRANSPARENT); });
        strip.addView(snapBtn, new LinearLayout.LayoutParams(dp(44),dp(40)));

        hsv.addView(strip);
        return hsv;
    }

    private View buildDpad() {
        LinearLayout dpad = new LinearLayout(this);
        dpad.setOrientation(LinearLayout.HORIZONTAL);
        dpad.setBackgroundColor(Color.parseColor("#1A1A2E"));
        dpad.setPadding(dp(8),dp(4),dp(8),dp(4));
        dpad.setGravity(Gravity.CENTER_VERTICAL);
        dpad.setTag("dpad");
        dpad.setVisibility(View.GONE);

        hudLbl = new TextView(this);
        hudLbl.setText("❤ 3  🪙 0");
        hudLbl.setTextSize(14); hudLbl.setTextColor(Color.WHITE);
        dpad.addView(hudLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button left = dpadBtn("◀");
        left.setOnTouchListener((v, e) -> {
            if (e.getAction()==MotionEvent.ACTION_DOWN) inputLeft=true;
            else if (e.getAction()==MotionEvent.ACTION_UP || e.getAction()==MotionEvent.ACTION_CANCEL) inputLeft=false;
            return true;
        });
        dpad.addView(left, new LinearLayout.LayoutParams(dp(60),dp(48)));

        Button jump = dpadBtn("▲");
        jump.setOnClickListener(v -> { if (!jumpConsumed && onGround) { pvy = JUMP_VEL; inputJump=true; } });
        dpad.addView(jump, new LinearLayout.LayoutParams(dp(60),dp(48)));

        Button right = dpadBtn("▶");
        right.setOnTouchListener((v, e) -> {
            if (e.getAction()==MotionEvent.ACTION_DOWN) inputRight=true;
            else if (e.getAction()==MotionEvent.ACTION_UP || e.getAction()==MotionEvent.ACTION_CANCEL) inputRight=false;
            return true;
        });
        dpad.addView(right, new LinearLayout.LayoutParams(dp(60),dp(48)));

        return dpad;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // GAME CANVAS
    // ══════════════════════════════════════════════════════════════════════════
    class GameCanvas extends View {
        Paint bgPaint = new Paint(), objPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint gridPaint = new Paint(), selPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        GameCanvas(Context ctx) {
            super(ctx);
            gridPaint.setColor(Color.parseColor("#1A2A3A"));
            gridPaint.setStrokeWidth(1f);
            selPaint.setColor(Color.parseColor("#80D0BCFF"));
            selPaint.setStrokeWidth(2f);
            selPaint.setStyle(Paint.Style.STROKE);
            textPaint.setTextSize(18f);
            textPaint.setTextAlign(Paint.Align.CENTER);
        }

        @Override
        protected void onDraw(Canvas c) {
            // Background
            c.drawColor(Color.parseColor("#0d1b2a"));
            // Grid
            if (!playing) drawGrid(c);
            // Objects
            for (GameObject obj : objects) drawObject(c, obj);
            // Selection highlight
            if (selId >= 0 && !playing) {
                GameObject sel = findObj(selId);
                if (sel != null) {
                    RectF r = objRect(sel);
                    c.drawRect(r, selPaint);
                }
            }
            // HUD
            if (playing) {
                String hud = "❤ " + lives + "   🪙 " + score;
                if (gameOver)   hud = "GAME OVER — 点击重试";
                if (cleared)    hud = "🎉 关卡通过！";
                Paint hp = new Paint(Paint.ANTI_ALIAS_FLAG);
                hp.setColor(Color.WHITE); hp.setTextSize(dp(16));
                hp.setTextAlign(Paint.Align.CENTER);
                c.drawText(hud, getWidth()/2f, dp(30), hp);
            }
        }

        private void drawGrid(Canvas c) {
            int gx = (int)(GRID * camZoom);
            int ox = (int)(-camX * camZoom % gx);
            int oy = (int)(-camY * camZoom % gx);
            for (int x = ox; x < getWidth();  x += gx) c.drawLine(x,0,x,getHeight(),gridPaint);
            for (int y = oy; y < getHeight(); y += gx) c.drawLine(0,y,getWidth(),y,gridPaint);
        }

        private void drawObject(Canvas c, GameObject obj) {
            RectF r = objRect(obj);
            if (r.right < 0 || r.left > getWidth() || r.bottom < 0 || r.top > getHeight()) return;
            objPaint.setColor(OBJ_COLOR[obj.type] | 0xFF000000);
            c.drawRect(r, objPaint);
            // Icon
            textPaint.setColor(Color.WHITE);
            textPaint.setTextSize(Math.min(r.width(), r.height()) * 0.55f);
            c.drawText(OBJ_ICON[obj.type], r.centerX(), r.centerY() + textPaint.getTextSize()*0.35f, textPaint);
        }

        private RectF objRect(GameObject obj) {
            float x = obj.x, y = obj.y;
            if (playing && obj.type == OBJ_PLAYER) { x = px; y = py; }
            return new RectF(
                (x - camX) * camZoom,
                (y - camY) * camZoom,
                (x - camX + obj.w) * camZoom,
                (y - camY + obj.h) * camZoom);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (playing) {
                if (gameOver || cleared) {
                    if (e.getAction() == MotionEvent.ACTION_DOWN) {
                        stopPlay(); startPlay(); return true;
                    }
                }
                return true; // Let D-pad handle input
            }
            if (e.getPointerCount() >= 2) { handlePinch(e); return true; }
            float tx = e.getX(), ty = e.getY();
            float wx = tx / camZoom + camX, wy = ty / camZoom + camY;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (curTool == TOOL_SELECT) {
                        selId = pickObject(wx, wy);
                        dragId = selId;
                        if (dragId >= 0) {
                            dragSX = wx; dragSY = wy;
                            GameObject obj = findObj(dragId);
                            if (obj != null) { dragOX = obj.x; dragOY = obj.y; }
                        }
                    } else if (curTool == TOOL_ERASE) {
                        int id = pickObject(wx, wy);
                        if (id >= 0) { pushUndo(); objects.removeIf(o -> o.id == id); }
                    } else {
                        placeObject(wx, wy);
                    }
                    invalidate(); break;
                case MotionEvent.ACTION_MOVE:
                    if (curTool == TOOL_SELECT && dragId >= 0) {
                        GameObject obj = findObj(dragId);
                        if (obj != null) {
                            float nx = dragOX + (wx - dragSX), ny = dragOY + (wy - dragSY);
                            if (snap) { nx = Math.round(nx / GRID) * GRID; ny = Math.round(ny / GRID) * GRID; }
                            obj.x = nx; obj.y = ny;
                        }
                    } else if (dragId < 0) {
                        // Pan
                        if (!panning) { panning=true; panSX=tx; panSY=ty; panOX=camX; panOY=camY; }
                        camX = panOX - (tx-panSX)/camZoom;
                        camY = panOY - (ty-panSY)/camZoom;
                    }
                    invalidate(); break;
                case MotionEvent.ACTION_UP:
                    dragId = -1; panning = false; invalidate(); break;
            }
            return true;
        }

        private void handlePinch(MotionEvent e) {
            float dx = e.getX(0)-e.getX(1), dy = e.getY(0)-e.getY(1);
            float dist = (float)Math.sqrt(dx*dx+dy*dy);
            if (e.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
                pinchDist0=dist; pinchZoom0=camZoom;
            } else {
                camZoom = Math.max(0.3f, Math.min(3f, pinchZoom0*dist/Math.max(1f,pinchDist0)));
                invalidate();
            }
        }
    }

    private void placeObject(float wx, float wy) {
        int type = curTool <= TOOL_ERASE ? OBJ_PLATFORM : curTool - 2;
        if (type < 0 || type >= OBJ_W.length) return;
        float x = wx - OBJ_W[type]/2f, y = wy - OBJ_H[type]/2f;
        if (snap) { x = Math.round(x/GRID)*GRID; y = Math.round(y/GRID)*GRID; }
        // Only one player
        if (type == OBJ_PLAYER) objects.removeIf(o -> o.type == OBJ_PLAYER);
        pushUndo();
        objects.add(new GameObject(nextId++, type, x, y, OBJ_W[type], OBJ_H[type]));
        canvas.invalidate();
    }

    private int pickObject(float wx, float wy) {
        for (int i = objects.size()-1; i >= 0; i--) {
            GameObject obj = objects.get(i);
            if (wx >= obj.x && wx <= obj.x+obj.w && wy >= obj.y && wy <= obj.y+obj.h)
                return obj.id;
        }
        return -1;
    }

    private GameObject findObj(int id) {
        for (GameObject o : objects) if (o.id == id) return o;
        return null;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // GAME PLAY
    // ══════════════════════════════════════════════════════════════════════════
    private void togglePlay() {
        if (playing) stopPlay(); else startPlay();
    }

    private void startPlay() {
        playing = true; gameOver = false; cleared = false;
        score = 0; lives = 3;
        // Find player start
        GameObject player = null;
        for (GameObject o : objects) if (o.type == OBJ_PLAYER) { player = o; break; }
        px = player != null ? player.x : 100;
        py = player != null ? player.y : 100;
        pvx = pvy = 0; onGround = false; inputLeft = inputRight = inputJump = false;
        playBtn.setText("⏹ 停止");
        setGameControlsVisible(true);
        updateHud();

        lastFrameTime = SystemClock.elapsedRealtime();
        gameLoop = new Runnable() {
            @Override public void run() {
                if (!playing) return;
                long now = SystemClock.elapsedRealtime();
                float dt = Math.min((now - lastFrameTime) / 1000f, 0.05f);
                lastFrameTime = now;
                tickPhysics(dt);
                canvas.invalidate();
                updateHud();
                gameHandler.postDelayed(this, 16);
            }
        };
        gameHandler.post(gameLoop);
    }

    private void stopPlay() {
        playing = false;
        gameHandler.removeCallbacks(gameLoop);
        setGameControlsVisible(false);
        playBtn.setText("▶ 运行");
        canvas.invalidate();
    }

    private void tickPhysics(float dt) {
        if (gameOver || cleared) return;
        // Horizontal
        pvx = inputLeft ? -PLAYER_SPD : inputRight ? PLAYER_SPD : 0;
        // Gravity
        pvy = Math.min(pvy + GRAVITY * dt, MAX_FALL);
        // Move
        float nx = px + pvx * dt, ny = py + pvy * dt;
        int pw = OBJ_W[OBJ_PLAYER], ph = OBJ_H[OBJ_PLAYER];
        onGround = false;

        for (GameObject obj : objects) {
            if (obj.type == OBJ_PLAYER) continue;
            if (!overlaps(nx, ny, pw, ph, obj.x, obj.y, obj.w, obj.h)) continue;

            switch (obj.type) {
                case OBJ_PLATFORM:
                case OBJ_MOVE_P:
                    // Resolve collision
                    if (pvy > 0 && py + ph <= obj.y + 4) { ny = obj.y - ph; pvy = 0; onGround = true; }
                    else if (pvy < 0 && py >= obj.y + obj.h - 4) { ny = obj.y + obj.h; pvy = 0; }
                    else if (pvx > 0) nx = obj.x - pw;
                    else if (pvx < 0) nx = obj.x + obj.w;
                    break;
                case OBJ_COIN:
                    obj.active = false; score++; break;
                case OBJ_SPIKE:
                case OBJ_ENEMY:
                    lives--; if (lives <= 0) gameOver = true;
                    else { px = 100; py = 100; pvy = 0; } return;
                case OBJ_GOAL:
                    cleared = true; return;
                case OBJ_SPRING:
                    pvy = JUMP_VEL * 1.5f; break;
            }
        }

        // Move platforms
        for (GameObject obj : objects) {
            if (obj.type == OBJ_MOVE_P) {
                obj.x += obj.vx * dt;
                if (obj.x < 0 || obj.x > 2000) obj.vx = -obj.vx;
            }
        }

        px = nx; py = ny;
        // Camera follow player
        camX = px - canvas.getWidth()/(2*camZoom);
        camY = py - canvas.getHeight()/(2*camZoom);
        // Fall death
        if (py > 2000) { lives--; if(lives<=0) gameOver=true; else { px=100;py=100;pvy=0; } }
    }

    private boolean overlaps(float ax, float ay, float aw, float ah,
                              float bx, float by, float bw, float bh) {
        return ax < bx+bw && ax+aw > bx && ay < by+bh && ay+ah > by;
    }

    private void updateHud() {
        if (hudLbl != null) {
            hudLbl.setText("❤ " + lives + "  🪙 " + score);
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // GAME CONTROLS
    private void setGameControlsVisible(boolean visible) {
        if (dpadView != null) dpadView.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (!visible) inputLeft = inputRight = inputJump = false;
    }

    // UNDO / REDO
    // ══════════════════════════════════════════════════════════════════════════
    private void pushUndo() {
        try {
            undoStack.push(serializeObjects());
            if (undoStack.size() > MAX_UNDO) {
                List<String> list = new ArrayList<>(undoStack);
                undoStack.clear();
                for (int i = 0; i < MAX_UNDO; i++) undoStack.addLast(list.get(i));
            }
            redoStack.clear();
        } catch (Exception ignored) {}
    }

    private void undo() {
        if (undoStack.isEmpty()) return;
        try { redoStack.push(serializeObjects()); deserializeObjects(undoStack.pop()); canvas.invalidate(); }
        catch (Exception ignored) {}
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        try { undoStack.push(serializeObjects()); deserializeObjects(redoStack.pop()); canvas.invalidate(); }
        catch (Exception ignored) {}
    }

    // ══════════════════════════════════════════════════════════════════════════
    // SAVE / LOAD
    // ══════════════════════════════════════════════════════════════════════════
    private void saveLevel() {
        if (savePath.isEmpty()) {
            EditText et = new EditText(this);
            et.setHint("保存路径 (.json)");
            et.setText(android.os.Environment.getExternalStorageDirectory() + "/game_level.json");
            new AlertDialog.Builder(this).setTitle("保存关卡").setView(et)
                .setPositiveButton("保存", (d,w) -> { savePath = et.getText().toString().trim(); doSave(); })
                .setNegativeButton("取消", null).show();
        } else {
            doSave();
        }
    }

    private void doSave() {
        try {
            String json = serializeObjects();
            FileUtils.writeText(new File(savePath), json);
            Toast.makeText(this, "💾 已保存: " + new File(savePath).getName(), Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "保存失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void loadLevel(String path) {
        try {
            String json = FileUtils.readText(new File(path));
            deserializeObjects(json);
            canvas.invalidate();
        } catch (Exception e) {
            Toast.makeText(this, "加载失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private String serializeObjects() throws JSONException {
        JSONArray arr = new JSONArray();
        for (GameObject obj : objects) {
            JSONObject jo = new JSONObject();
            jo.put("id",obj.id); jo.put("type",obj.type);
            jo.put("x",obj.x); jo.put("y",obj.y);
            jo.put("w",obj.w); jo.put("h",obj.h);
            jo.put("vx",obj.vx);
            arr.put(jo);
        }
        return arr.toString();
    }

    private void deserializeObjects(String json) throws JSONException {
        JSONArray arr = new JSONArray(json);
        objects.clear();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject jo = arr.getJSONObject(i);
            GameObject obj = new GameObject(
                jo.getInt("id"), jo.getInt("type"),
                (float)jo.getDouble("x"), (float)jo.getDouble("y"),
                jo.getInt("w"), jo.getInt("h"));
            obj.vx = (float)jo.optDouble("vx", 80);
            objects.add(obj);
        }
        nextId = objects.stream().mapToInt(o -> o.id).max().orElse(0) + 1;
    }

    private void addDefaultLevel() {
        // Ground platforms
        for (int x = 0; x < 1600; x += 160)
            objects.add(new GameObject(nextId++, OBJ_PLATFORM, x, 400, 160, 32));
        // Player
        objects.add(new GameObject(nextId++, OBJ_PLAYER, 100, 352, 32, 48));
        // Coins
        for (int x = 200; x < 800; x += 100)
            objects.add(new GameObject(nextId++, OBJ_COIN, x, 360, 24, 24));
        // Enemy
        objects.add(new GameObject(nextId++, OBJ_ENEMY, 500, 364, 36, 36));
        // Goal
        objects.add(new GameObject(nextId++, OBJ_GOAL, 1400, 352, 32, 48));
        canvas.invalidate();
    }

    // ── Helpers ────────────────────────────────────────────────────────────────
    private void confirmExit() {
        if (playing) stopPlay();
        new AlertDialog.Builder(this).setTitle("退出编辑器").setMessage("保存关卡再退出？")
            .setPositiveButton("保存", (d,w) -> { saveLevel(); finish(); })
            .setNegativeButton("不保存", (d,w) -> finish())
            .setNeutralButton("取消", null).show();
    }

    private void updateToolHighlight(LinearLayout strip) {
        for (int i = 0; i < strip.getChildCount(); i++) {
            View v = strip.getChildAt(i);
            if (v instanceof Button && v.getTag() instanceof Integer)
                v.setBackgroundColor(v.getTag().equals(curTool)
                        ? Color.parseColor("#1A3A5C") : Color.TRANSPARENT);
        }
    }

    private void updateStatLbl() {
        if (statLbl != null)
            statLbl.setText("对象: " + objects.size() + "  |  缩放: " +
                String.format("%.1f", camZoom) + "x  |  工具: " +
                (curTool < 2 ? (curTool==0?"选择":"橡皮") : OBJ_NAME[curTool-2]) +
                "  |  对齐: " + (snap?"开":"关"));
    }

    private Button iconBtn(String t) {
        Button b = new Button(this); b.setText(t); b.setTextSize(18);
        b.setBackgroundColor(Color.TRANSPARENT); b.setTextColor(Color.WHITE);
        b.setPadding(0,0,0,0); b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }

    private Button dpadBtn(String t) {
        Button b = new Button(this); b.setText(t); b.setTextSize(22);
        b.setBackgroundColor(Color.parseColor("#22334455")); b.setTextColor(Color.WHITE);
        return b;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }


    @Override
    protected void onDestroy() {
        super.onDestroy();
        gameHandler.removeCallbacksAndMessages(null);
    }

    // ══════════════════════════════════════════════════════════════════════════
    // DATA MODELS
    // ══════════════════════════════════════════════════════════════════════════
    static class GameObject {
        int    id, type, w, h;
        float  x, y, vx = 80f;
        boolean active = true;

        GameObject(int id, int type, float x, float y, int w, int h) {
            this.id=id; this.type=type; this.x=x; this.y=y; this.w=w; this.h=h;
            if (type == OBJ_MOVE_P) vx = 80f;
        }
    }
}
