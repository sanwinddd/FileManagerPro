package com.filemanager.activities;

import android.content.Context;
import android.graphics.Color;
import android.opengl.GLSurfaceView;
import android.os.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.utils.ThemeManager;
import com.filemanager.viewer3d.*;

import java.io.File;
import java.util.*;
import java.util.concurrent.*;

/**
 * ModelViewerActivity — 3D 模型查看器
 *
 * 支持格式: GLB / GLTF / XPS / .mesh / .mesh.ascii
 *
 * 新增功能（参照 ModelViewer3D.gd / XpsViewer.gd）：
 *   • 三指平移（1指旋转 / 2指捏合缩放 / 3指平移，无需切换模式）
 *   • 渲染风格面板（主光/补光/顶光/环境光/高光 独立滑条）
 *   • 网格列表：可见性眼睛按钮 + 单击选中高亮
 *   • FOV 视野角度调节
 *   • 近裁切面调节（小物件近距查看）
 *   • XPS 贴图自动从模型目录加载
 *   • 背景颜色预设（8色，与 ModelViewerSettings.gd 对应）
 *   • 自动旋转速度调节
 */
public class ModelViewerActivity extends AppCompatActivity {

    private GLSurfaceView glView;
    private Model3DRenderer renderer;
    private String filePath;
    private File   file;

    // ── 触控状态 ──────────────────────────────────────────────────────────────
    private float   lastX, lastY;            // 单指旋转记录
    private float   pinchDist0;              // 捏合初始距离
    private float   pinchDistCam0;           // 捏合开始时的相机距离
    private float   threeCx0, threeCy0;      // 3指平移起始中心点
    private float   threePivotX0, threePivotY0; // 3指平移起始 pivot
    private int     prevPointerCount = 0;

    // ── 信息标签 ──────────────────────────────────────────────────────────────
    private TextView statusLbl, infoLbl, titleLbl;

    // ── 侧面板（网格/骨骼列表） ───────────────────────────────────────────────
    private FrameLayout sidePanel;
    private boolean     sidePanelOpen = false;

    // 网格数据（显示用）
    private GltfParser.ParseResult gltfResult;
    private XpsParser.ParseResult  xpsResult;

    // ── 渲染风格底部面板 ──────────────────────────────────────────────────────
    private View         stylePanel;
    private boolean      stylePanelOpen = false;

    private ExecutorService executor = Executors.newSingleThreadExecutor();

    // ─────────────────────────────────────────────────────────────────────────
    private static boolean isGltf(String n) {
        return n.endsWith(".glb") || n.endsWith(".gltf");
    }
    private static boolean isXps(String n) {
        return n.endsWith(".xps") || n.endsWith(".mesh") || n.endsWith(".mesh.ascii");
    }

    // ═══════════════════════════════════════════════════════════════════════════
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        filePath = getIntent() != null ? getIntent().getStringExtra("path") : null;
        if (filePath == null) { finish(); return; }
        file = new File(filePath);

        buildUI();
        loadModel();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // UI 构建
    // ══════════════════════════════════════════════════════════════════════════
    private void buildUI() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0F0F11"));
        setContentView(root);

        root.addView(buildToolbar());

        FrameLayout frame = new FrameLayout(this);
        root.addView(frame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // GL Surface
        glView = new GLSurfaceView(this);
        glView.setEGLContextClientVersion(2);
        renderer = new Model3DRenderer();
        glView.setRenderer(renderer);
        glView.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        glView.setOnTouchListener(this::onGLTouch);
        frame.addView(glView, matchParent());

        // 加载遮罩
        LinearLayout loadingOverlay = new LinearLayout(this);
        loadingOverlay.setOrientation(LinearLayout.VERTICAL);
        loadingOverlay.setGravity(Gravity.CENTER);
        loadingOverlay.setBackgroundColor(Color.parseColor("#BB0F0F11"));
        loadingOverlay.setTag("loading");
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminate(true);
        loadingOverlay.addView(pb);
        statusLbl = new TextView(this);
        statusLbl.setText("正在解析模型...");
        statusLbl.setTextColor(Color.WHITE);
        statusLbl.setTextSize(14);
        statusLbl.setPadding(dp(16), dp(8), dp(16), 0);
        statusLbl.setGravity(Gravity.CENTER);
        loadingOverlay.addView(statusLbl);
        frame.addView(loadingOverlay, matchParent());

        // 左下信息标签
        infoLbl = new TextView(this);
        infoLbl.setTextColor(Color.parseColor("#AAAAAA"));
        infoLbl.setTextSize(10.5f);
        infoLbl.setBackgroundColor(Color.parseColor("#88000000"));
        infoLbl.setPadding(dp(8), dp(4), dp(8), dp(4));
        infoLbl.setVisibility(View.GONE);
        FrameLayout.LayoutParams infoLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        infoLp.gravity = Gravity.BOTTOM | Gravity.START;
        infoLp.setMargins(dp(8), 0, 0, dp(8));
        frame.addView(infoLbl, infoLp);

        // 侧面板（网格/骨骼列表）
        sidePanel = buildSidePanel();
        sidePanel.setVisibility(View.GONE);
        FrameLayout.LayoutParams sideLp = new FrameLayout.LayoutParams(dp(230), ViewGroup.LayoutParams.MATCH_PARENT);
        sideLp.gravity = Gravity.END;
        frame.addView(sidePanel, sideLp);

        // 渲染风格底部面板
        stylePanel = buildStylePanel();
        stylePanel.setVisibility(View.GONE);
        FrameLayout.LayoutParams styleLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        styleLp.gravity = Gravity.BOTTOM;
        frame.addView(stylePanel, styleLp);
    }

    // ── 顶部工具栏 ────────────────────────────────────────────────────────────
    private View buildToolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Color.parseColor("#1A1A2E"));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, dp(2), 0);
        bar.setMinimumHeight(dp(52));

        Button back = iconBtn("←");
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(50), dp(52)));

        // 标题列
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleLbl = new TextView(this);
        titleLbl.setText(file.getName());
        titleLbl.setTextSize(14); titleLbl.setTextColor(Color.WHITE);
        titleLbl.setSingleLine(true); titleLbl.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        titleCol.addView(titleLbl);
        TextView sub = new TextView(this);
        sub.setTag("format_sub"); sub.setTextSize(10.5f);
        sub.setTextColor(Color.parseColor("#888888"));
        titleCol.addView(sub);
        bar.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 工具按钮
        String[][] btns = {
            {"↺","reset"}, {"⋯","wire"}, {"⟲","auto"},
            {"⊞","grid"}, {"✨","style"}, {"ℹ","info"}, {"⋮","more"}
        };
        for (String[] item : btns) {
            Button b = iconBtn(item[0]);
            b.setTag(item[1]);
            b.setOnClickListener(this::onToolbarAction);
            bar.addView(b, new LinearLayout.LayoutParams(dp(42), dp(44)));
        }
        return bar;
    }

    // ── 侧面板（网格/骨骼） ───────────────────────────────────────────────────
    private FrameLayout buildSidePanel() {
        FrameLayout fp = new FrameLayout(this);
        fp.setBackgroundColor(Color.parseColor("#EE1A1A2E"));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        fp.addView(panel, matchParent());

        // Tab 行
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        for (String[] tab : new String[][]{ {"🧩 网格", "meshes"}, {"🦴 骨骼", "bones"} }) {
            Button b = new Button(this);
            b.setText(tab[0]); b.setTextSize(12.5f);
            b.setTextColor(Color.parseColor("#C8B8FF"));
            b.setBackgroundColor(Color.TRANSPARENT);
            b.setTag(tab[1]);
            b.setOnClickListener(v -> switchInfoTab((String) v.getTag()));
            tabs.addView(b, new LinearLayout.LayoutParams(0, dp(42), 1f));
        }
        panel.addView(tabs);

        // 分隔线
        View div = new View(this); div.setBackgroundColor(Color.parseColor("#33FFFFFF"));
        panel.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));

        // 内容滚动区
        ScrollView sv = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setTag("info_content");
        sv.addView(content);
        panel.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 关闭按钮
        Button closeBtn = new Button(this);
        closeBtn.setText("✕ 关闭");
        closeBtn.setTextSize(12.5f); closeBtn.setTextColor(Color.WHITE);
        closeBtn.setBackgroundColor(Color.parseColor("#33FFFFFF"));
        closeBtn.setOnClickListener(v -> toggleSidePanel());
        panel.addView(closeBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));

        return fp;
    }

    // ── 渲染风格底部面板（对应 GD 的 _build_style_panel）──────────────────────
    private View buildStylePanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(Color.parseColor("#EE1A1A2E"));
        panel.setPadding(dp(12), dp(8), dp(12), dp(12));

        // 标题行
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("✨  渲染风格");
        title.setTextSize(14); title.setTextColor(Color.WHITE);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleRow.addView(title);
        Button closeBtn = iconBtn("✕");
        closeBtn.setOnClickListener(v -> { stylePanel.setVisibility(View.GONE); stylePanelOpen = false; });
        titleRow.addView(closeBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
        panel.addView(titleRow);

        // 灯光滑条
        panel.addView(makeSlider("💡 主光强度",  0f, 3f, renderer.keyLightStr,
                v -> { renderer.keyLightStr  = v; }));
        panel.addView(makeSlider("🔆 补光强度",  0f, 2f, renderer.fillLightStr,
                v -> { renderer.fillLightStr = v; }));
        panel.addView(makeSlider("🌟 轮廓光强度",0f, 1.5f, renderer.rimLightStr,
                v -> { renderer.rimLightStr  = v; }));
        panel.addView(makeSlider("🌃 环境光",    0f, 3f, renderer.ambientStr,
                v -> { renderer.ambientStr   = v; }));
        panel.addView(makeSlider("💎 高光强度",  0f, 2f, renderer.specularStr,
                v -> { renderer.specularStr  = v; }));

        return panel;
    }

    /** 通用标签+滑条行 */
    private View makeSlider(String label, float min, float max, float cur,
                             SliderCallback cb) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));

        LinearLayout labelRow = new LinearLayout(this);
        labelRow.setOrientation(LinearLayout.HORIZONTAL);
        labelRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView lbl = new TextView(this);
        lbl.setText(label); lbl.setTextSize(12.5f); lbl.setTextColor(Color.WHITE);
        lbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        labelRow.addView(lbl);

        TextView valLbl = new TextView(this);
        valLbl.setText(String.format("%.2f", cur));
        valLbl.setTextSize(12f); valLbl.setTextColor(Color.parseColor("#D0BCFF"));
        valLbl.setMinWidth(dp(40)); valLbl.setGravity(Gravity.END);
        labelRow.addView(valLbl);
        row.addView(labelRow);

        SeekBar sb = new SeekBar(this);
        sb.setMax(100);
        sb.setProgress(Math.round((cur - min) / (max - min) * 100));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                float val = min + (max - min) * p / 100f;
                valLbl.setText(String.format("%.2f", val));
                cb.onValue(val);
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        row.addView(sb);
        return row;
    }

    interface SliderCallback { void onValue(float v); }

    // ══════════════════════════════════════════════════════════════════════════
    // 模型加载
    // ══════════════════════════════════════════════════════════════════════════
    private void loadModel() {
        String nameLower = file.getName().toLowerCase();
        executor.execute(() -> {
            List<Model3DRenderer.ParsedMesh> meshes = null;
            String info = "", error = null;
            String baseDir = file.getParent();

            if (isGltf(nameLower)) {
                GltfParser parser = new GltfParser();
                gltfResult = parser.parse(file);
                if (gltfResult.error != null) error = gltfResult.error;
                else {
                    meshes = gltfResult.meshes;
                    info = String.format("网格: %d  顶点: %,d  面: %,d",
                            meshes.size(), gltfResult.totalVertices, gltfResult.totalTriangles);
                }
            } else if (isXps(nameLower)) {
                XpsParser parser = new XpsParser();
                xpsResult = parser.parse(file);
                if (xpsResult.error != null) error = xpsResult.error;
                else {
                    meshes = xpsResult.meshes;
                    info = xpsResult.info;
                    // 为每个 XPS 网格加载贴图（XpsLoader.gd 同名搜索逻辑）
                    for (int i = 0; i < meshes.size(); i++) {
                        if (i < xpsResult.meshTextures.size()) {
                            String[] texFiles = xpsResult.meshTextures.get(i);
                            if (texFiles.length > 0 && !texFiles[0].isEmpty()) {
                                meshes.get(i).texturePath = texFiles[0];
                                meshes.get(i).loadTextureBitmap(baseDir); // 后台线程解码
                            }
                        }
                    }
                }
            } else {
                error = "不支持的格式: " + file.getName();
            }

            final List<Model3DRenderer.ParsedMesh> finalMeshes = meshes;
            final java.util.Map<Integer, byte[]> finalImageBytes =
                    (gltfResult != null) ? gltfResult.imageBytes : null;
            final String finalInfo = info, finalError = error;

            runOnUiThread(() -> {
                View loading = getWindow().getDecorView().findViewWithTag("loading");
                if (loading != null) loading.setVisibility(View.GONE);

                if (finalError != null) {
                    statusLbl.setText("❌ " + finalError);
                    if (loading != null) loading.setVisibility(View.VISIBLE);
                    return;
                }

                if (finalMeshes != null && !finalMeshes.isEmpty()) {
                    renderer.setMeshes(finalMeshes, finalImageBytes);
                    infoLbl.setText(finalInfo);
                    infoLbl.setVisibility(View.VISIBLE);

                    TextView sub = getWindow().getDecorView().findViewWithTag("format_sub");
                    if (sub != null) sub.setText(getFormatLabel(nameLower) + "  |  " + finalInfo);

                    populateInfoPanel();
                } else {
                    statusLbl.setText("❌ 未找到网格数据");
                    if (loading != null) loading.setVisibility(View.VISIBLE);
                }
            });
        });
    }

    private String getFormatLabel(String n) {
        if (n.endsWith(".glb"))        return "GLB";
        if (n.endsWith(".gltf"))       return "GLTF";
        if (n.endsWith(".xps"))        return "XPS (有头)";
        if (n.endsWith(".mesh.ascii")) return "XPS ASCII";
        if (n.endsWith(".mesh"))       return "XPS 二进制";
        return "3D Model";
    }

    // ══════════════════════════════════════════════════════════════════════════
    // 触控处理（1指旋转 / 2指捏合 / 3指平移）
    // 对应 XpsViewer.gd _input() 中的 3-finger pan 逻辑
    // ══════════════════════════════════════════════════════════════════════════
    private boolean onGLTouch(View v, MotionEvent e) {
        int count  = e.getPointerCount();
        int action = e.getActionMasked();

        // ── 3 指平移 ─────────────────────────────────────────────────────────
        if (count >= 3) {
            float cx = 0, cy = 0;
            for (int i = 0; i < 3; i++) { cx += e.getX(i); cy += e.getY(i); }
            cx /= 3f; cy /= 3f;

            if (action == MotionEvent.ACTION_POINTER_DOWN
                    || action == MotionEvent.ACTION_DOWN
                    || prevPointerCount < 3) {
                threeCx0 = cx; threeCy0 = cy;
                threePivotX0 = renderer.pivotX;
                threePivotY0 = renderer.pivotY;
            } else {
                float s = renderer.dist * 0.002f;
                renderer.pivotX = threePivotX0 - (cx - threeCx0) * s;
                renderer.pivotY = threePivotY0 + (cy - threeCy0) * s;
            }
            prevPointerCount = count;
            return true;
        }

        // ── 2 指捏合缩放 ─────────────────────────────────────────────────────
        if (count == 2) {
            float dx = e.getX(0) - e.getX(1), dy = e.getY(0) - e.getY(1);
            float curDist = (float) Math.sqrt(dx*dx + dy*dy);

            // FIX: 任何从非2指切换到2指时重新初始化（含 3→2 过渡）
            if (action == MotionEvent.ACTION_POINTER_DOWN
                    || action == MotionEvent.ACTION_DOWN
                    || prevPointerCount != 2) {
                pinchDist0    = curDist;
                pinchDistCam0 = renderer.dist;
            } else if (pinchDist0 > 1f) {
                // FIX: 只有 curDist 合理时才更新（防止手指重叠时除零）
                float scale = pinchDist0 / curDist;
                renderer.dist = Math.max(0.3f, Math.min(80f, pinchDistCam0 * scale));
            }
            prevPointerCount = 2;
            return true;
        }

        // ── 1 指旋转 ─────────────────────────────────────────────────────────
        float x = e.getX(), y = e.getY();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_UP: // FIX: 手指抬起时同步位置，防止旋转跳变
                lastX = x; lastY = y;
                prevPointerCount = count - (action == MotionEvent.ACTION_POINTER_UP ? 1 : 0);
                if (action == MotionEvent.ACTION_POINTER_UP && count == 2) {
                    // 从2指→1指：记录剩余手指位置
                    int remaining = e.getActionIndex() == 0 ? 1 : 0;
                    lastX = e.getX(remaining);
                    lastY = e.getY(remaining);
                    prevPointerCount = 1;
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (prevPointerCount == 1) {
                    float ddx = x - lastX, ddy = y - lastY;
                    // FIX: 防止单次 MOVE 超过 50dp（手指切换时可能有大跳跃）
                    float maxDelta = 50f * getResources().getDisplayMetrics().density;
                    if (Math.abs(ddx) < maxDelta && Math.abs(ddy) < maxDelta) {
                        renderer.yaw   += ddx * 0.45f;
                        renderer.pitch  = Math.max(-89f, Math.min(89f,
                                renderer.pitch - ddy * 0.45f));
                    }
                }
                lastX = x; lastY = y;
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                prevPointerCount = 0;
                break;
        }
        return true;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // 工具栏动作
    // ══════════════════════════════════════════════════════════════════════════
    private void onToolbarAction(View v) {
        String action = (String) v.getTag();
        switch (action) {
            case "reset":
                renderer.resetCamera();
                toast("已重置视角");
                break;
            case "wire":
                renderer.wireframe = !renderer.wireframe;
                ((Button)v).setTextColor(renderer.wireframe
                        ? Color.parseColor("#D0BCFF") : Color.WHITE);
                toast(renderer.wireframe ? "线框模式" : "实体模式");
                break;
            case "auto":
                renderer.autoRotate = !renderer.autoRotate;
                ((Button)v).setTextColor(renderer.autoRotate
                        ? Color.parseColor("#D0BCFF") : Color.WHITE);
                toast(renderer.autoRotate ? "自动旋转: 开" : "自动旋转: 关");
                break;
            case "grid":
                renderer.showGrid = !renderer.showGrid;
                ((Button)v).setTextColor(renderer.showGrid
                        ? Color.parseColor("#D0BCFF") : Color.WHITE);
                break;
            case "style":
                toggleStylePanel();
                ((Button)v).setTextColor(stylePanelOpen
                        ? Color.parseColor("#D0BCFF") : Color.WHITE);
                break;
            case "info":
                toggleSidePanel();
                break;
            case "more":
                showMoreMenu(v);
                break;
        }
    }

    private void toggleSidePanel() {
        sidePanelOpen = !sidePanelOpen;
        sidePanel.setVisibility(sidePanelOpen ? View.VISIBLE : View.GONE);
        if (sidePanelOpen && sidePanel.findViewWithTag("info_content") != null)
            switchInfoTab("meshes");
    }

    private void toggleStylePanel() {
        stylePanelOpen = !stylePanelOpen;
        if (stylePanelOpen) {
            // FIX: 重新构建滑条面板以反映当前 renderer 值
            rebuildStylePanel();
        }
        stylePanel.setVisibility(stylePanelOpen ? View.VISIBLE : View.GONE);
    }

    private void rebuildStylePanel() {
        // stylePanel 是 LinearLayout，清空并重新构建滑条
        if (!(stylePanel instanceof LinearLayout)) return;
        LinearLayout panel = (LinearLayout) stylePanel;
        // 保留第一个子 view（标题行），移除其余
        while (panel.getChildCount() > 1) panel.removeViewAt(panel.getChildCount() - 1);
        panel.addView(makeSlider("💡 主光强度",   0f, 3f,   renderer.keyLightStr,
                val -> renderer.keyLightStr   = val));
        panel.addView(makeSlider("🔆 补光强度",   0f, 2f,   renderer.fillLightStr,
                val -> renderer.fillLightStr  = val));
        panel.addView(makeSlider("🌟 轮廓光强度", 0f, 1.5f, renderer.rimLightStr,
                val -> renderer.rimLightStr   = val));
        panel.addView(makeSlider("🌃 环境光",     0f, 3f,   renderer.ambientStr,
                val -> renderer.ambientStr    = val));
        panel.addView(makeSlider("💎 高光强度",   0f, 2f,   renderer.specularStr,
                val -> renderer.specularStr   = val));
    }

    // ── 更多菜单 ──────────────────────────────────────────────────────────────
    private void showMoreMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 0, 0, "📐 视野角度 (FOV)");
        menu.getMenu().add(0, 1, 0, "🔍 近裁切面");
        menu.getMenu().add(0, 2, 0, "🎨 背景颜色");
        menu.getMenu().add(0, 3, 0, "⚡ 自动旋转速度");
        menu.getMenu().add(0, 4, 0, "📏 重置模型中心");
        menu.getMenu().add(0, 5, 0, "📋 复制模型信息");
        menu.getMenu().add(0, 6, 0, renderer.flipTextureV ? "🧵 贴图V翻转: 开" : "🧵 贴图V翻转: 关");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 0: showFovDialog(); break;
                case 1: showNearClipDialog(); break;
                case 2: showBgColorPicker(); break;
                case 3: showAutoRotSpeedDialog(); break;
                case 4:
                    renderer.pivotX = renderer.pivotY = renderer.pivotZ = 0;
                    toast("模型中心已重置");
                    break;
                case 5: copyModelInfo(); break;
                case 6:
                    renderer.flipTextureV = !renderer.flipTextureV;
                    toast(renderer.flipTextureV ? "贴图V翻转: 开" : "贴图V翻转: 关");
                    break;
            }
            return true;
        });
        menu.show();
    }

    // ── FOV 对话框 ────────────────────────────────────────────────────────────
    private void showFovDialog() {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(20), dp(12), dp(20), dp(8));
        TextView lbl = new TextView(this);
        lbl.setTextSize(13); lbl.setTextColor(Color.parseColor("#BBBBBB"));
        lbl.setText("当前: " + (int)renderer.fov + "°  (推荐: 35–70°)");
        ll.addView(lbl);
        SeekBar sb = new SeekBar(this); sb.setMax(100);
        sb.setProgress((int)((renderer.fov - 20) / 100f * 100));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                renderer.fov = 20 + p;
                lbl.setText("当前: " + (int)renderer.fov + "°  (推荐: 35–70°)");
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        ll.addView(sb);
        new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("📐 视野角度 (FOV)").setView(ll).setPositiveButton("确定", null).show();
    }

    // ── 近裁切面对话框 ────────────────────────────────────────────────────────
    private void showNearClipDialog() {
        String[] opts = {"0.0001 (超近)", "0.001 (默认)", "0.01", "0.1"};
        float[]  vals = {0.0001f, 0.001f, 0.01f, 0.1f};
        new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("🔍 近裁切面")
            .setItems(opts, (d, w) -> {
                renderer.nearClip = vals[w];
                toast("近裁切: " + opts[w]);
            }).show();
    }

    // ── 背景颜色选择 ──────────────────────────────────────────────────────────
    private void showBgColorPicker() {
        // 与 ModelViewerSettings.gd _setting_color presets 对应
        String[] labels = {"纯黑", "深黑 (默认)", "深蓝灰", "深靛蓝", "中灰", "浅灰", "浅白灰", "纯白"};
        int[]    colors  = {
            0xFF0A0A0C, 0xFF121214, 0xFF23262F, 0xFF333450,
            0xFF595960, 0xFF8C8C92, 0xFFD9DBE0, 0xFFFFFFFF
        };
        new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("🎨 背景颜色")
            .setItems(labels, (d, w) -> renderer.bgColor = colors[w])
            .show();
    }

    // ── 自动旋转速度 ──────────────────────────────────────────────────────────
    private void showAutoRotSpeedDialog() {
        LinearLayout ll = new LinearLayout(this); ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(20), dp(12), dp(20), dp(8));
        TextView lbl = new TextView(this); lbl.setTextSize(13); lbl.setTextColor(Color.parseColor("#BBBBBB"));
        lbl.setText("速度: " + (int)renderer.autoRotateSpeed + " °/s");
        ll.addView(lbl);
        SeekBar sb = new SeekBar(this); sb.setMax(100);
        sb.setProgress((int)((renderer.autoRotateSpeed - 5) / 115f * 100));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                renderer.autoRotateSpeed = 5 + p * 1.15f;
                lbl.setText("速度: " + (int)renderer.autoRotateSpeed + " °/s");
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        ll.addView(sb);
        new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("⚡ 自动旋转速度").setView(ll).setPositiveButton("确定", null).show();
    }

    private void copyModelInfo() {
        String info = infoLbl.getText().toString();
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(android.content.ClipData.newPlainText("model_info",
                "文件: " + file.getName() + "\n" + info));
        toast("已复制模型信息");
    }

    // ══════════════════════════════════════════════════════════════════════════
    // 侧面板内容（对应 XpsViewer.gd _build_mesh_panel / _build_bone_panel）
    // ══════════════════════════════════════════════════════════════════════════
    private void populateInfoPanel() {
        LinearLayout content = sidePanel.findViewWithTag("info_content");
        if (content != null) showMeshList(content);
    }

    private void switchInfoTab(String tab) {
        LinearLayout content = sidePanel.findViewWithTag("info_content");
        if (content == null) return;
        content.removeAllViews();
        if ("meshes".equals(tab)) showMeshList(content);
        else showBoneList(content);
    }

    /**
     * 网格列表：每行含可见性开关（眼睛图标）+ 选中高亮按钮
     * 对应 XpsViewer.gd _refresh_mesh_list() 的逻辑
     */
    private void showMeshList(LinearLayout content) {
        List<Model3DRenderer.ParsedMesh> list = getMeshList();
        if (list == null) return;

        for (int i = 0; i < list.size(); i++) {
            Model3DRenderer.ParsedMesh pm = list.get(i);
            final int idx = i;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(8), dp(6), dp(8), dp(6));
            row.setBackgroundColor(i % 2 == 0
                    ? Color.parseColor("#1A1A2E") : Color.parseColor("#16162A"));

            // 上行：颜色色块 + 名字 + 眼睛按钮
            LinearLayout topRow = new LinearLayout(this);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            // 颜色色块（点击可切换选中高亮）
            View swatch = new View(this);
            swatch.setBackgroundColor(Color.argb(255,
                    (int)(pm.colorR*255), (int)(pm.colorG*255), (int)(pm.colorB*255)));
            swatch.setOnClickListener(v -> {
                boolean cur = renderer.meshSelected.length > idx && renderer.meshSelected[idx];
                renderer.setMeshSelected(idx, !cur);
            });
            topRow.addView(swatch, new LinearLayout.LayoutParams(dp(12), dp(24)));

            TextView name = new TextView(this);
            name.setText("  " + pm.name);
            name.setTextColor(Color.WHITE); name.setTextSize(11.5f);
            name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            topRow.addView(name);

            // 眼睛按钮（切换可见性）
            Button eyeBtn = new Button(this);
            eyeBtn.setText("👁");
            eyeBtn.setTextSize(14); eyeBtn.setBackgroundColor(Color.TRANSPARENT);
            eyeBtn.setPadding(0, 0, 0, 0); eyeBtn.setMinWidth(0); eyeBtn.setMinimumWidth(0);
            boolean[] visRef = {renderer.meshVisible.length > idx && renderer.meshVisible[idx]};
            eyeBtn.setAlpha(visRef[0] ? 1f : 0.3f);
            eyeBtn.setOnClickListener(v -> {
                renderer.toggleMeshVisible(idx);
                visRef[0] = renderer.meshVisible.length > idx && renderer.meshVisible[idx];
                eyeBtn.setAlpha(visRef[0] ? 1f : 0.3f);
            });
            topRow.addView(eyeBtn, new LinearLayout.LayoutParams(dp(36), dp(36)));
            row.addView(topRow);

            // 下行：顶点/面数
            TextView meta = new TextView(this);
            meta.setText(String.format("  %,d 顶点  %,d 面",
                    pm.vertices.length / 3, pm.indices.length / 3));
            meta.setTextColor(Color.parseColor("#777777")); meta.setTextSize(10);
            row.addView(meta);

            // XPS 贴图文件名
            if (xpsResult != null && i < xpsResult.meshTextures.size()) {
                String[] texs = xpsResult.meshTextures.get(i);
                for (String tex : texs) {
                    if (!tex.isEmpty()) {
                        TextView texLbl = new TextView(this);
                        texLbl.setText("  🖼 " + new File(tex).getName());
                        texLbl.setTextColor(Color.parseColor("#80CBC4"));
                        texLbl.setTextSize(10); texLbl.setSingleLine(true);
                        texLbl.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                        row.addView(texLbl);
                    }
                }
            }

            // ── Alpha 滑条 ────────────────────────────────────────────────────
            LinearLayout alphaRow = new LinearLayout(this);
            alphaRow.setOrientation(LinearLayout.HORIZONTAL);
            alphaRow.setGravity(Gravity.CENTER_VERTICAL);
            alphaRow.setPadding(dp(2), dp(2), dp(2), 0);

            TextView alphaLbl = new TextView(this);
            alphaLbl.setText("α");
            alphaLbl.setTextSize(11f); alphaLbl.setTextColor(Color.parseColor("#AAAAAA"));
            alphaLbl.setMinWidth(dp(16));
            alphaRow.addView(alphaLbl);

            SeekBar alphaSb = new SeekBar(this);
            alphaSb.setMax(100);
            float initAlpha = (renderer.meshAlpha.length > idx) ? renderer.meshAlpha[idx] : 1f;
            alphaSb.setProgress(Math.round(initAlpha * 100));
            alphaSb.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            alphaRow.addView(alphaSb);

            TextView alphaVal = new TextView(this);
            alphaVal.setText(String.format("%.0f%%", initAlpha * 100));
            alphaVal.setTextSize(10f); alphaVal.setTextColor(Color.parseColor("#D0BCFF"));
            alphaVal.setMinWidth(dp(36)); alphaVal.setGravity(Gravity.END);
            alphaRow.addView(alphaVal);

            alphaSb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar sb, int p, boolean user) {
                    float a = p / 100f;
                    renderer.setMeshAlpha(idx, a);
                    alphaVal.setText(String.format("%.0f%%", a * 100));
                }
                public void onStartTrackingTouch(SeekBar sb) {}
                public void onStopTrackingTouch(SeekBar sb) {}
            });
            row.addView(alphaRow);

            content.addView(row);
        }
    }

    private void showBoneList(LinearLayout content) {
        List<XpsParser.BoneInfo> bones = xpsResult != null ? xpsResult.bones : new ArrayList<>();
        if (bones.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText(gltfResult != null ? "(GLTF 骨骼解析暂不支持)" : "(无骨骼数据)");
            tv.setTextColor(Color.parseColor("#888888"));
            tv.setPadding(dp(12), dp(16), dp(12), dp(16));
            content.addView(tv);
            return;
        }
        for (int i = 0; i < bones.size(); i++) {
            XpsParser.BoneInfo bone = bones.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setPadding(dp(8), dp(5), dp(8), dp(5));
            row.setBackgroundColor(i%2==0
                    ? Color.parseColor("#1A1A2E") : Color.parseColor("#16162A"));
            TextView tv = new TextView(this);
            String parent = bone.parentId < 0 ? "(根)" : "← " + (bone.parentId < bones.size()
                    ? bones.get(bone.parentId).name : "?");
            tv.setText(String.format("[%d] %s  %s", bone.id, bone.name, parent));
            tv.setTextColor(Color.parseColor("#C8B8FF")); tv.setTextSize(11);
            tv.setSingleLine(true); tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(tv);
            content.addView(row);
        }
    }

    private List<Model3DRenderer.ParsedMesh> getMeshList() {
        if (gltfResult != null) return gltfResult.meshes;
        if (xpsResult  != null) return xpsResult.meshes;
        return null;
    }

    // ── 工具方法 ──────────────────────────────────────────────────────────────
    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }

    private Button iconBtn(String t) {
        Button b = new Button(this); b.setText(t); b.setTextSize(17);
        b.setBackgroundColor(Color.TRANSPARENT); b.setTextColor(Color.WHITE);
        b.setPadding(0,0,0,0); b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    @Override protected void onResume()  { super.onResume();  glView.onResume();  }
    @Override protected void onPause()   { super.onPause();   glView.onPause();   }
    @Override protected void onDestroy() { super.onDestroy(); executor.shutdownNow(); }
}
