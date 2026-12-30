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

public class PixelEditorActivity extends AppCompatActivity {

    // ── Constants ──────────────────────────────────────────────────────────────
    private static final int MAX_UNDO   = 40;
    private static final int MAX_LAYERS = 8;
    private static final int MAX_FRAMES = 99;
    private static final int MAX_CANVAS_PIXELS = 262144;
    private static final long MAX_PROJECT_MEMORY_BYTES = 24L * 1024L * 1024L;
    private static final float MIN_ZOOM = 1f, MAX_ZOOM = 64f;

    // Default 32-color palette
    private static final int[] PALETTE_DEFAULT = {
        0xFF000000, 0xFFFFFFFF, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFF00, 0xFFFF00FF, 0xFF00FFFF,
        0xFFFF8800, 0xFFFF4488, 0xFF8800FF, 0xFF00FF88, 0xFF884400, 0xFF448800, 0xFF004488, 0xFF884488,
        0xFF222222, 0xFF444444, 0xFF666666, 0xFF888888, 0xFFAAAAAA, 0xFFCCCCCC, 0xFFDDDDDD, 0xFFEEEEEE,
        0xFFFF6666, 0xFF66FF66, 0xFF6666FF, 0xFFFFFF66, 0xFFFF66FF, 0xFF66FFFF, 0xFFFFAA66, 0xFFAA66FF,
    };

    enum Tool { PENCIL, ERASER, FILL, EYEDROP, LINE, RECT, ELLIPSE, COLOR_REPLACE, PAN }

    // ── Canvas state ───────────────────────────────────────────────────────────
    private int canvasW = 32, canvasH = 32;

    // layers[layerIdx][frameIdx] = int[] pixels (ARGB)
    private List<LayerData> layers = new ArrayList<>();
    private int activeLayer = 0;

    // frames
    private int currentFrame = 0;
    private int frameCount   = 1;
    private boolean animPlaying = false;
    private int animFps = 8;

    // Undo/redo: each entry = snapshot of current frame's layers
    private Deque<List<int[]>> undoStack = new ArrayDeque<>();
    private Deque<List<int[]>> redoStack = new ArrayDeque<>();

    // ── Tool state ─────────────────────────────────────────────────────────────
    private Tool currentTool    = Tool.PENCIL;
    private int  primaryColor   = 0xFFFFFFFF;
    private int  secondaryColor = 0xFF000000;
    private int  brushSize      = 1;
    private boolean symX = false, symY = false;
    private boolean fillShape = false;

    // Shape preview
    private int  shapeStartX = -1, shapeStartY = -1;
    private boolean inShapeDraw = false;
    private List<int[]> previewPixels = new ArrayList<>(); // {x, y, color}

    // ── Viewport ───────────────────────────────────────────────────────────────
    private float zoom      = 8f;
    private float panX      = 0f, panY = 0f;
    private boolean panning = false;
    private float panStartX, panStartY, panOriginX, panOriginY;

    // ── UI ─────────────────────────────────────────────────────────────────────
    private CanvasView canvasView;
    private TextView statusLbl, zoomLbl;
    private LinearLayout layerPanel, frameStrip, toolPanel;
    private View colorPrimary, colorSecondary;
    private GridLayout paletteGrid;
    private List<Integer> palette = new ArrayList<>();
    private String filePath = "";
    private boolean showGrid = true;
    private boolean compactLayout = false;

    // ── Pinch zoom ─────────────────────────────────────────────────────────────
    private float pinchDist0 = 0f;
    private float pinchZoom0 = 0f;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        filePath = getIntent() != null ? getIntent().getStringExtra("path") : null;
        if (filePath == null) filePath = "";
        for (int c : PALETTE_DEFAULT) palette.add(c);
        initLayers();
        buildUI();
        if (!filePath.isEmpty()) loadProject(filePath);
        else centerCanvas();
    }

    // ── Data init ──────────────────────────────────────────────────────────────
    private void initLayers() {
        layers.clear();
        LayerData layer = new LayerData("Layer 1", canvasW, canvasH, frameCount);
        layers.add(layer);
        activeLayer = 0;
    }

    private void initLayer(LayerData ld) { layers.add(ld); }

    // ══════════════════════════════════════════════════════════════════════════
    // UI BUILD
    // ══════════════════════════════════════════════════════════════════════════
    private void buildUI() {
        // Hide the default ActionBar to avoid double toolbar / blank gap at top
        if (getSupportActionBar() != null) getSupportActionBar().hide();

        Context c = this;
        compactLayout = isCompactLayout();
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.colorSurface(c));
        setContentView(root);

        // MATCH_PARENT width is required for all direct children of a vertical
        // LinearLayout — without it they default to WRAP_CONTENT and break
        // weight-based height distribution for the center canvas row.
        LinearLayout.LayoutParams fullWidth =
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        root.addView(buildToolbar(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
        root.addView(buildToolRow(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        // Shared editor panels
        layerPanel = buildLayerPanel();
        layerPanel.setVisibility(View.GONE);
        canvasView = new CanvasView(c);
        canvasView.setClickable(true);
        canvasView.setFocusable(true);
        canvasView.setFocusableInTouchMode(true);
        canvasView.setWillNotDraw(false);
        canvasView.setMinimumWidth(dp(220));
        canvasView.setMinimumHeight(dp(220));

        FrameLayout canvasHost = new FrameLayout(c);
        canvasHost.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        canvasHost.setPadding(dp(8), dp(8), dp(8), dp(8));
        canvasHost.addView(canvasView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View colorPanel = buildColorPanel();
        View framePanel = buildFrameStrip();

        if (compactLayout) {
            LinearLayout center = new LinearLayout(c);
            center.setOrientation(LinearLayout.VERTICAL);
            root.addView(center, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            LinearLayout canvasRow = new LinearLayout(c);
            canvasRow.setOrientation(LinearLayout.HORIZONTAL);
            center.addView(canvasRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            canvasRow.addView(layerPanel, new LinearLayout.LayoutParams(
                    dp(140), ViewGroup.LayoutParams.MATCH_PARENT));
            canvasRow.addView(canvasHost, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

            center.addView(colorPanel, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            LinearLayout center = new LinearLayout(c);
            center.setOrientation(LinearLayout.HORIZONTAL);
            root.addView(center, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            center.addView(layerPanel, new LinearLayout.LayoutParams(
                    dp(140), ViewGroup.LayoutParams.MATCH_PARENT));
            center.addView(canvasHost, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            center.addView(colorPanel, new LinearLayout.LayoutParams(
                    dp(112), ViewGroup.LayoutParams.MATCH_PARENT));
        }

        root.addView(framePanel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(buildStatusBar(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.post(() -> {
            centerCanvas();
            canvasView.invalidate();
        });
    }

    private View buildToolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorTopBar(this));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, dp(4), 0);
        bar.setMinimumHeight(0);

        Button back = iconBtn("←");
        back.setOnClickListener(v -> confirmClose());
        bar.addView(back, lp(dp(52), dp(52)));

        HorizontalScrollView actionScroll = new HorizontalScrollView(this);
        actionScroll.setHorizontalScrollBarEnabled(false);
        actionScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        actionScroll.setFillViewport(false);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("🎨 像素画编辑器");
        title.setTextSize(16);
        title.setTextColor(ThemeManager.colorOnSurface(this));
        title.setSingleLine(true);
        title.setPadding(dp(4), 0, dp(8), 0);
        actionRow.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        for (String[] item : new String[][]{{"💾", "save"}, {"📁", "open"}, {"📤", "export"}, {"↩", "undo"}, {"↪", "redo"}}) {
            Button b = iconBtn(item[0]);
            b.setTag(item[1]);
            b.setOnClickListener(v -> onToolbarAction((String) v.getTag()));
            actionRow.addView(b, lp(dp(40), dp(40)));
        }

        Button layers = new Button(this);
        layers.setText("图层");
        layers.setTextSize(12);
        layers.setTextColor(ThemeManager.colorPrimary(this));
        layers.setBackgroundColor(Color.TRANSPARENT);
        layers.setOnClickListener(v -> toggleLayerPanel());
        layers.setMinWidth(0);
        layers.setMinimumWidth(0);
        layers.setPadding(dp(6), 0, dp(6), 0);
        actionRow.addView(layers, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));

        actionScroll.addView(actionRow, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        bar.addView(actionScroll, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        Button more = iconBtn("⋮");
        more.setOnClickListener(v -> showMoreMenu(more));
        bar.addView(more, lp(dp(44), dp(44)));
        return bar;
    }

    private View buildToolRow() {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setFillViewport(true);
        hsv.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        hsv.setPadding(0, 0, 0, 0);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(2), dp(4), dp(2));

        Object[][] tools = {
            {"✏️", Tool.PENCIL, "铅笔"},
            {"⬜", Tool.ERASER, "橡皮"},
            {"🪣", Tool.FILL,   "填充"},
            {"💉", Tool.EYEDROP,"吸色"},
            {"╱",  Tool.LINE,   "直线"},
            {"▭",  Tool.RECT,   "矩形"},
            {"⬭",  Tool.ELLIPSE,"椭圆"},
            {"🎨", Tool.COLOR_REPLACE, "替换色"},
            {"✋", Tool.PAN,    "平移"},
        };
        for (Object[] t : tools) {
            Button b = new Button(this);
            b.setText((String) t[0]);
            b.setTextSize(18);
            b.setTag(t[1]);
            b.setBackgroundColor(currentTool == t[1]
                    ? ThemeManager.colorPrimaryContainer(this) : Color.TRANSPARENT);
            b.setTextColor(ThemeManager.colorOnSurface(this));
            b.setPadding(dp(4), 0, dp(4), 0);
            b.setMinWidth(0); b.setMinimumWidth(0);
            final String tooltip = (String) t[2];
            b.setOnClickListener(v -> {
                currentTool = (Tool) v.getTag();
                updateToolHighlight(row);
                canvasView.invalidate();
                statusLbl.setText("工具: " + tooltip);
            });
            row.addView(b, lp(dp(44), dp(44)));
        }

        // Brush size
        row.addView(makeSep());
        Button bsMinus = txtBtn("B-"); bsMinus.setOnClickListener(v -> { brushSize = Math.max(1, brushSize-1); updateStatus(); });
        Button bsPlus  = txtBtn("B+"); bsPlus.setOnClickListener(v  -> { brushSize = Math.min(16,brushSize+1); updateStatus(); });
        row.addView(bsMinus, lp(dp(40), dp(44)));
        row.addView(bsPlus,  lp(dp(40), dp(44)));

        // Symmetry
        Button sx = txtBtn("↔"); sx.setOnClickListener(v -> { symX = !symX; sx.setBackgroundColor(symX ? ThemeManager.colorPrimaryContainer(this) : Color.TRANSPARENT); });
        Button sy = txtBtn("↕"); sy.setOnClickListener(v -> { symY = !symY; sy.setBackgroundColor(symY ? ThemeManager.colorPrimaryContainer(this) : Color.TRANSPARENT); });
        row.addView(sx, lp(dp(40), dp(44)));
        row.addView(sy, lp(dp(40), dp(44)));

        // Zoom
        row.addView(makeSep());
        Button zm = txtBtn("Z-"); zm.setOnClickListener(v -> { zoom = Math.max(MIN_ZOOM, zoom/2); canvasView.invalidate(); updateStatus(); });
        Button zp = txtBtn("Z+"); zp.setOnClickListener(v -> { zoom = Math.min(MAX_ZOOM, zoom*2); canvasView.invalidate(); updateStatus(); });
        row.addView(zm, lp(dp(40), dp(44)));
        row.addView(zp, lp(dp(40), dp(44)));

        hsv.addView(row);
        return hsv;
    }

    private LinearLayout buildColorPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(compactLayout ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        panel.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        panel.setPadding(dp(4), dp(4), dp(4), dp(4));
        panel.setGravity(compactLayout ? Gravity.CENTER_VERTICAL : Gravity.CENTER_HORIZONTAL);

        // Primary / Secondary swatches
        LinearLayout swatches = new LinearLayout(this);
        swatches.setOrientation(LinearLayout.VERTICAL);
        swatches.setPadding(0, 0, compactLayout ? dp(8) : 0, compactLayout ? 0 : dp(4));

        colorPrimary = new View(this);
        colorPrimary.setBackgroundColor(primaryColor);
        colorPrimary.setOnClickListener(v -> pickColor(true));
        swatches.addView(colorPrimary, lp(dp(24), dp(24)));

        colorSecondary = new View(this);
        colorSecondary.setBackgroundColor(secondaryColor);
        colorSecondary.setOnClickListener(v -> pickColor(false));
        swatches.addView(colorSecondary, lp(dp(16), dp(16)));

        Button swapColors = txtBtn("SWAP");
        swapColors.setTextSize(9);
        swapColors.setOnClickListener(v -> swapPrimarySecondaryColors());
        swatches.addView(swapColors, new LinearLayout.LayoutParams(dp(48), dp(28)));

        panel.addView(swatches);

        // Palette grid
        ViewGroup paletteScroller = compactLayout ? new HorizontalScrollView(this) : new ScrollView(this);
        if (paletteScroller instanceof HorizontalScrollView) {
            ((HorizontalScrollView) paletteScroller).setHorizontalScrollBarEnabled(true);
        } else if (paletteScroller instanceof ScrollView) {
            ((ScrollView) paletteScroller).setVerticalScrollBarEnabled(true);
        }
        paletteGrid = new GridLayout(this);
        refreshPaletteGrid();
        paletteScroller.addView(paletteGrid, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(paletteScroller, new LinearLayout.LayoutParams(
                compactLayout ? 0 : ViewGroup.LayoutParams.MATCH_PARENT,
                compactLayout ? dp(66) : 0,
                1f));

        // Add custom color
        Button addColor = txtBtn("+色");
        addColor.setTextSize(10);
        addColor.setOnClickListener(v -> addCustomColor());
        panel.addView(addColor, new LinearLayout.LayoutParams(
                compactLayout ? dp(48) : ViewGroup.LayoutParams.MATCH_PARENT,
                compactLayout ? dp(48) : dp(32)));

        return panel;
    }

    private LinearLayout buildLayerPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        panel.setPadding(dp(4), dp(4), dp(4), dp(4));

        TextView title = new TextView(this);
        title.setText("图层");
        title.setTextSize(13);
        title.setTextColor(ThemeManager.colorPrimary(this));
        title.setTypeface(null, Typeface.BOLD);
        panel.addView(title);

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setTag("layer_list");
        sv.addView(list);
        panel.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        Button addLayer = txtBtn("+ 新图层");
        addLayer.setTextSize(11);
        addLayer.setOnClickListener(v -> addLayer());
        panel.addView(addLayer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));

        refreshLayerList(list);
        return panel;
    }

    private View buildFrameStrip() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setPadding(dp(8), dp(4), dp(8), dp(4));

        TextView lbl = new TextView(this);
        lbl.setText("动画帧:");
        lbl.setTextSize(12);
        lbl.setTextColor(ThemeManager.colorOnSurface(this));
        controls.addView(lbl);

        Button addFrame = txtBtn("+帧");
        addFrame.setTextSize(11);
        addFrame.setOnClickListener(v -> addFrame());
        controls.addView(addFrame, lp(dp(48), dp(36)));

        Button delFrame = txtBtn("-帧");
        delFrame.setTextSize(11);
        delFrame.setOnClickListener(v -> deleteFrame());
        controls.addView(delFrame, lp(dp(48), dp(36)));

        Button playBtn = txtBtn("▶");
        playBtn.setOnClickListener(v -> toggleAnimation(playBtn));
        controls.addView(playBtn, lp(dp(36), dp(36)));

        TextView fpsLbl = new TextView(this);
        fpsLbl.setText("FPS: " + animFps);
        fpsLbl.setTextSize(11);
        fpsLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        fpsLbl.setPadding(dp(8), 0, 0, 0);
        controls.addView(fpsLbl);

        Button fpsUp = txtBtn("+"); fpsUp.setOnClickListener(v  -> { animFps = Math.min(30, animFps+1); fpsLbl.setText("FPS: "+animFps); });
        Button fpsDn = txtBtn("-"); fpsDn.setOnClickListener(v  -> { animFps = Math.max(1,  animFps-1); fpsLbl.setText("FPS: "+animFps); });
        controls.addView(fpsDn, lp(dp(28), dp(28)));
        controls.addView(fpsUp, lp(dp(28), dp(28)));

        outer.addView(controls);

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        frameStrip = new LinearLayout(this);
        frameStrip.setOrientation(LinearLayout.HORIZONTAL);
        frameStrip.setPadding(dp(4), dp(2), dp(4), dp(4));
        hsv.addView(frameStrip);
        outer.addView(hsv);
        refreshFrameStrip();
        return outer;
    }

    private View buildStatusBar() {
        statusLbl = new TextView(this);
        statusLbl.setTextSize(12);
        statusLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        statusLbl.setBackgroundColor(ThemeManager.colorSurface(this));
        statusLbl.setPadding(dp(8), dp(4), dp(8), dp(4));
        updateStatus();
        return statusLbl;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // CANVAS VIEW
    // ══════════════════════════════════════════════════════════════════════════
    class CanvasView extends View {
        private Paint pixPaint  = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Paint gridPaint = new Paint();
        private Paint previewPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Paint stagePaint = new Paint();
        private Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float lastX, lastY;
        private boolean drawing = false;

        CanvasView(Context ctx) {
            super(ctx);
            gridPaint.setColor(Color.parseColor("#333333"));
            gridPaint.setStrokeWidth(0.5f);
            previewPaint.setAlpha(160);
            stagePaint.setColor(ThemeManager.colorSurface(ctx));
            borderPaint.setColor(0xFF5A5A68);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(dp(2));
            hintPaint.setColor(0xFFB8B8C8);
            hintPaint.setTextAlign(Paint.Align.CENTER);
            hintPaint.setTextSize(dp(14));
        }

        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawRect(0, 0, getWidth(), getHeight(), stagePaint);
            // Checkerboard background
            drawCheckerboard(canvas);
            // Composite pixels
            int[] composite = composite();
            int startX = Math.max(0, (int) Math.floor((-panX) / zoom));
            int startY = Math.max(0, (int) Math.floor((-panY) / zoom));
            int endX = Math.min(canvasW, (int) Math.ceil((getWidth() - panX) / zoom));
            int endY = Math.min(canvasH, (int) Math.ceil((getHeight() - panY) / zoom));
            for (int py = startY; py < endY; py++) {
                for (int px = startX; px < endX; px++) {
                    int color = composite[py * canvasW + px];
                    if ((color >>> 24) == 0) continue;
                    pixPaint.setColor(color);
                    canvas.drawRect(
                        panX + px * zoom, panY + py * zoom,
                        panX + (px+1)*zoom, panY + (py+1)*zoom,
                        pixPaint);
                }
            }
            // Preview pixels (shape tool)
            previewPaint.setColor(primaryColor);
            for (int[] pt : previewPixels) {
                canvas.drawRect(
                    panX + pt[0]*zoom, panY + pt[1]*zoom,
                    panX + (pt[0]+1)*zoom, panY + (pt[1]+1)*zoom,
                    previewPaint);
            }
            // Grid
            if (showGrid && zoom >= 4) drawGrid(canvas);
            canvas.drawRect(panX, panY, panX + canvasW * zoom, panY + canvasH * zoom, borderPaint);
            if (isCanvasEmpty()) {
                canvas.drawText("在这里开始绘制", panX + (canvasW * zoom) / 2f,
                        panY + canvasH * zoom + dp(24), hintPaint);
            }
        }

        private void drawCheckerboard(Canvas c) {
            Paint pa = new Paint(); pa.setColor(0xFFCCCCCC);
            Paint pb = new Paint(); pb.setColor(0xFF888888);
            int sz = Math.max(2, (int)(zoom / 2));
            int maxW = Math.round(canvasW * zoom);
            int maxH = Math.round(canvasH * zoom);
            int startPx = Math.max(0, ((int) Math.floor(-panX / sz)) * sz);
            int startPy = Math.max(0, ((int) Math.floor(-panY / sz)) * sz);
            int endPx = Math.min(maxW, ((int) Math.ceil((getWidth() - panX) / sz)) * sz);
            int endPy = Math.min(maxH, ((int) Math.ceil((getHeight() - panY) / sz)) * sz);
            for (int py = startPy; py < endPy; py += sz) {
                for (int px = startPx; px < endPx; px += sz) {
                    boolean dark = ((px / sz) + (py / sz)) % 2 == 1;
                    c.drawRect(panX+px, panY+py, panX+px+sz, panY+py+sz, dark ? pb : pa);
                }
            }
        }

        private void drawGrid(Canvas c) {
            int startX = Math.max(0, (int) Math.floor((-panX) / zoom));
            int startY = Math.max(0, (int) Math.floor((-panY) / zoom));
            int endX = Math.min(canvasW, (int) Math.ceil((getWidth() - panX) / zoom));
            int endY = Math.min(canvasH, (int) Math.ceil((getHeight() - panY) / zoom));
            for (int px = startX; px <= endX; px++)
                c.drawLine(panX + px*zoom, panY, panX + px*zoom, panY + canvasH*zoom, gridPaint);
            for (int py = startY; py <= endY; py++)
                c.drawLine(panX, panY + py*zoom, panX + canvasW*zoom, panY + py*zoom, gridPaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            getParent().requestDisallowInterceptTouchEvent(true);
            int action = e.getActionMasked();
            if (e.getPointerCount() >= 2) {
                handlePinch(e);
                return true;
            }
            float tx = e.getX(), ty = e.getY();
            int px = (int)((tx - panX) / zoom);
            int py = (int)((ty - panY) / zoom);
            boolean inCanvas = px >= 0 && px < canvasW && py >= 0 && py < canvasH;

            switch (action) {
                case MotionEvent.ACTION_DOWN:
                    if (currentTool == Tool.PAN) {
                        panning = true; panStartX = tx; panStartY = ty;
                        panOriginX = panX; panOriginY = panY;
                    } else if (inCanvas) {
                        drawing = true;
                        lastX = tx; lastY = ty;
                        pushUndo();
                        PixelEditorActivity.this.drawAt(px, py, true);
                    }
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (panning) {
                        panX = panOriginX + (tx - panStartX);
                        panY = panOriginY + (ty - panStartY);
                        invalidate();
                    } else if (drawing) {
                        // Interpolate from last touch point to current to avoid gaps
                        int lpx = (int)((lastX - panX) / zoom);
                        int lpy = (int)((lastY - panY) / zoom);
                        PixelEditorActivity.this.drawLine(lpx, lpy, px, py);
                        lastX = tx; lastY = ty;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    panning = false; drawing = false;
                    if (inShapeDraw) finishShape(px, py);
                    performClick();
                    break;
                case MotionEvent.ACTION_CANCEL:
                    // Cancel: discard shape preview without committing
                    panning = false; drawing = false;
                    if (inShapeDraw) {
                        inShapeDraw = false;
                        previewPixels.clear();
                        invalidate();
                    }
                    break;
            }
            return true;
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w > 0 && h > 0) {
                centerCanvas();
            }
        }

        private void handlePinch(MotionEvent e) {
            if (e.getPointerCount() < 2) return;
            float dx = e.getX(0) - e.getX(1);
            float dy = e.getY(0) - e.getY(1);
            float dist = (float) Math.sqrt(dx*dx + dy*dy);
            if (e.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
                pinchDist0 = dist; pinchZoom0 = zoom;
                // Cancel any ongoing draw/shape when pinch starts
                drawing = false; panning = false;
                if (inShapeDraw) { inShapeDraw = false; previewPixels.clear(); invalidate(); }
            } else {
                zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, pinchZoom0 * dist / Math.max(1f, pinchDist0)));
                invalidate(); updateStatus();
            }
        }
    }

    // ── Drawing ────────────────────────────────────────────────────────────────
    private void drawAt(int px, int py, boolean first) {
        int[] pixels = getActivePixels();
        if (pixels == null) return;
        switch (currentTool) {
            case PENCIL: paintBrush(pixels, px, py, primaryColor); break;
            case ERASER: paintBrush(pixels, px, py, 0x00000000); break;
            case FILL:   floodFill(pixels, px, py, primaryColor); break;
            case EYEDROP:
                if (inBounds(px, py)) {
                    int[] comp = composite();
                    primaryColor = comp[py * canvasW + px];
                    updateColorSwatches();
                }
                return;
            case COLOR_REPLACE: replaceColor(pixels, pixels[py*canvasW+px], primaryColor); break;
            case LINE: case RECT: case ELLIPSE:
                if (first) { shapeStartX = px; shapeStartY = py; inShapeDraw = true; }
                else        { previewShape(px, py); }
                canvasView.invalidate();
                return;
        }
        canvasView.invalidate();
    }

    // Interpolates between two canvas coordinates so fast strokes have no gaps
    private void drawLine(int x0, int y0, int x1, int y1) {
        int dx = Math.abs(x1-x0), sx = x0<x1?1:-1;
        int dy = -Math.abs(y1-y0), sy = y0<y1?1:-1;
        int err = dx+dy;
        while (true) {
            drawAt(x0, y0, false);
            if (x0==x1 && y0==y1) break;
            int e2 = 2*err;
            if (e2 >= dy) { err += dy; x0 += sx; }
            if (e2 <= dx) { err += dx; y0 += sy; }
        }
    }

    private void paintBrush(int[] pixels, int cx, int cy, int color) {
        for (int dy = -(brushSize-1)/2; dy <= brushSize/2; dy++)
            for (int dx = -(brushSize-1)/2; dx <= brushSize/2; dx++) {
                setPixel(pixels, cx+dx, cy+dy, color);
                if (symX) setPixel(pixels, canvasW-1-(cx+dx), cy+dy, color);
                if (symY) setPixel(pixels, cx+dx, canvasH-1-(cy+dy), color);
                if (symX && symY) setPixel(pixels, canvasW-1-(cx+dx), canvasH-1-(cy+dy), color);
            }
    }

    private void setPixel(int[] pixels, int x, int y, int color) {
        if (inBounds(x, y)) pixels[y * canvasW + x] = color;
    }

    private void floodFill(int[] pixels, int sx, int sy, int newColor) {
        if (!inBounds(sx, sy)) return;
        int oldColor = pixels[sy * canvasW + sx];
        if (oldColor == newColor) return;
        Queue<int[]> q = new LinkedList<>();
        q.add(new int[]{sx, sy});
        while (!q.isEmpty()) {
            int[] pt = q.poll();
            int x = pt[0], y = pt[1];
            if (!inBounds(x, y) || pixels[y*canvasW+x] != oldColor) continue;
            pixels[y*canvasW+x] = newColor;
            q.add(new int[]{x+1,y}); q.add(new int[]{x-1,y});
            q.add(new int[]{x,y+1}); q.add(new int[]{x,y-1});
        }
    }

    private void replaceColor(int[] pixels, int from, int to) {
        for (int i = 0; i < pixels.length; i++) if (pixels[i] == from) pixels[i] = to;
    }

    // ── Shape tools ────────────────────────────────────────────────────────────
    private void previewShape(int ex, int ey) {
        previewPixels.clear();
        switch (currentTool) {
            case LINE:    bresenham(shapeStartX, shapeStartY, ex, ey, previewPixels); break;
            case RECT:    previewRect(shapeStartX, shapeStartY, ex, ey); break;
            case ELLIPSE: previewEllipse(shapeStartX, shapeStartY, ex, ey); break;
        }
    }

    private void finishShape(int ex, int ey) {
        int[] pixels = getActivePixels();
        if (pixels == null) { inShapeDraw = false; previewPixels.clear(); return; }
        previewShape(ex, ey);
        for (int[] pt : previewPixels) setPixel(pixels, pt[0], pt[1], primaryColor);
        previewPixels.clear();
        inShapeDraw = false;
        canvasView.invalidate();
    }

    private void bresenham(int x0, int y0, int x1, int y1, List<int[]> pts) {
        int dx = Math.abs(x1-x0), sx = x0<x1?1:-1;
        int dy = -Math.abs(y1-y0), sy = y0<y1?1:-1;
        int err = dx+dy;
        while (true) {
            pts.add(new int[]{x0,y0});
            if (x0==x1 && y0==y1) break;
            int e2 = 2*err;
            if (e2 >= dy) { err += dy; x0 += sx; }
            if (e2 <= dx) { err += dx; y0 += sy; }
        }
    }

    private void previewRect(int x0, int y0, int x1, int y1) {
        int minX=Math.min(x0,x1), maxX=Math.max(x0,x1);
        int minY=Math.min(y0,y1), maxY=Math.max(y0,y1);
        if (fillShape) {
            for (int y=minY; y<=maxY; y++) for (int x=minX; x<=maxX; x++) previewPixels.add(new int[]{x,y});
        } else {
            for (int x=minX; x<=maxX; x++) { previewPixels.add(new int[]{x,minY}); previewPixels.add(new int[]{x,maxY}); }
            for (int y=minY+1; y<maxY; y++) { previewPixels.add(new int[]{minX,y}); previewPixels.add(new int[]{maxX,y}); }
        }
    }

    private void previewEllipse(int x0, int y0, int x1, int y1) {
        int cx = (x0+x1)/2, cy = (y0+y1)/2;
        float a = Math.abs(x1-x0)/2f, b = Math.abs(y1-y0)/2f;
        if (a < 0.5f || b < 0.5f) { previewPixels.add(new int[]{cx,cy}); return; }
        for (float t = 0; t < 2*Math.PI; t += 0.02f) {
            int px = Math.round(cx + a*(float)Math.cos(t));
            int py = Math.round(cy + b*(float)Math.sin(t));
            if (inBounds(px,py)) {
                boolean dup = false;
                for (int[] p : previewPixels) if (p[0]==px && p[1]==py) { dup=true; break; }
                if (!dup) previewPixels.add(new int[]{px,py});
            }
        }
    }

    // ── Composite ──────────────────────────────────────────────────────────────
    private int[] composite() {
        int[] comp = new int[canvasW * canvasH];
        for (LayerData ld : layers) {
            if (!ld.visible) continue;
            int[] pixels = ld.getPixels(currentFrame);
            for (int i = 0; i < pixels.length; i++) {
                int src = pixels[i];
                if ((src >>> 24) == 0) continue;
                comp[i] = alphaBlend(comp[i], src, ld.opacity);
            }
        }
        return comp;
    }

    private int alphaBlend(int bg, int fg, float alpha) {
        int fa = (int)(((fg >>> 24) & 0xFF) * alpha);
        int fr = (fg >> 16) & 0xFF, fg2 = (fg >> 8) & 0xFF, fb = fg & 0xFF;
        int ba = (bg >>> 24) & 0xFF, br = (bg >> 16) & 0xFF, bg2 = (bg >> 8) & 0xFF, bb = bg & 0xFF;
        int outA = fa + ba * (255-fa) / 255;
        if (outA == 0) return 0;
        int outR = (fr*fa + br*ba*(255-fa)/255) / outA;
        int outG = (fg2*fa + bg2*ba*(255-fa)/255) / outA;
        int outB = (fb*fa + bb*ba*(255-fa)/255) / outA;
        return (outA << 24) | (outR << 16) | (outG << 8) | outB;
    }

    // ── Undo/Redo ──────────────────────────────────────────────────────────────
    private void pushUndo() {
        List<int[]> snapshot = new ArrayList<>();
        for (LayerData ld : layers) snapshot.add(Arrays.copyOf(ld.getPixels(currentFrame), canvasW*canvasH));
        undoStack.push(snapshot);
        if (undoStack.size() > MAX_UNDO) {
            while (undoStack.size() > MAX_UNDO) {
                undoStack.removeLast();
            }
        }
        redoStack.clear();
    }

    private void undo() {
        if (undoStack.isEmpty()) return;
        List<int[]> cur = new ArrayList<>();
        for (LayerData ld : layers) cur.add(Arrays.copyOf(ld.getPixels(currentFrame), canvasW*canvasH));
        redoStack.push(cur);
        List<int[]> prev = undoStack.pop();
        for (int i = 0; i < Math.min(prev.size(), layers.size()); i++)
            layers.get(i).setPixels(currentFrame, prev.get(i));
        canvasView.invalidate();
    }

    private void refreshPaletteGrid() {
        if (paletteGrid == null) return;
        paletteGrid.removeAllViews();
        final int rows = compactLayout ? 2 : Math.max(1, (palette.size() + 2) / 3);
        final int columns = compactLayout ? Math.max(1, (palette.size() + 1) / 2) : 3;
        final int cellSize = compactLayout ? dp(28) : dp(30);
        paletteGrid.setRowCount(rows);
        paletteGrid.setColumnCount(columns);

        for (int i = 0; i < palette.size(); i++) {
            int col = palette.get(i);
            View cell = new View(this);
            cell.setBackgroundColor(col);
            final int fc = col;
            cell.setOnClickListener(v  -> {
                primaryColor = fc;
                updateColorSwatches();
            });
            cell.setOnLongClickListener(v -> {
                secondaryColor = fc;
                updateColorSwatches();
                return true;
            });
            int row = compactLayout ? i % rows : i / columns;
            int column = compactLayout ? i / rows : i % columns;
            GridLayout.LayoutParams glp = new GridLayout.LayoutParams(
                    GridLayout.spec(row), GridLayout.spec(column));
            glp.width = cellSize;
            glp.height = cellSize;
            glp.setMargins(dp(2), dp(2), dp(2), dp(2));
            paletteGrid.addView(cell, glp);
        }
    }

    private void updateColorSwatches() {
        if (colorPrimary != null) colorPrimary.setBackgroundColor(primaryColor);
        if (colorSecondary != null) colorSecondary.setBackgroundColor(secondaryColor);
        if (canvasView != null) canvasView.invalidate();
    }

    private void swapPrimarySecondaryColors() {
        int oldPrimary = primaryColor;
        primaryColor = secondaryColor;
        secondaryColor = oldPrimary;
        updateColorSwatches();
        updateStatus();
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        List<int[]> cur = new ArrayList<>();
        for (LayerData ld : layers) cur.add(Arrays.copyOf(ld.getPixels(currentFrame), canvasW*canvasH));
        undoStack.push(cur);
        List<int[]> next = redoStack.pop();
        for (int i = 0; i < Math.min(next.size(), layers.size()); i++)
            layers.get(i).setPixels(currentFrame, next.get(i));
        canvasView.invalidate();
    }

    // ── Layers ─────────────────────────────────────────────────────────────────
    private void addLayer() {
        if (layers.size() >= MAX_LAYERS) { toast("最多支持 " + MAX_LAYERS + " 个图层"); return; }
        LayerData ld = new LayerData("Layer " + (layers.size()+1), canvasW, canvasH, frameCount);
        layers.add(ld);
        activeLayer = layers.size()-1;
        LinearLayout list = layerPanel.findViewWithTag("layer_list");
        if (list != null) refreshLayerList(list);
    }

    private void refreshLayerList(LinearLayout list) {
        list.removeAllViews();
        for (int i = layers.size()-1; i >= 0; i--) {
            LayerData ld = layers.get(i);
            final int idx = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(4), dp(4), dp(4), dp(4));
            row.setBackgroundColor(i == activeLayer
                    ? ThemeManager.colorPrimaryContainer(this) : Color.TRANSPARENT);
            row.setOnClickListener(v -> { activeLayer = idx; refreshLayerList(list); canvasView.invalidate(); });

            Button vis = new Button(this);
            vis.setText(ld.visible ? "👁" : "🚫");
            vis.setTextSize(13); vis.setBackgroundColor(Color.TRANSPARENT);
            vis.setMinWidth(0); vis.setMinimumWidth(0); vis.setPadding(0,0,0,0);
            vis.setOnClickListener(v -> { ld.visible = !ld.visible; refreshLayerList(list); canvasView.invalidate(); });
            row.addView(vis, lp(dp(28), dp(28)));

            TextView name = new TextView(this);
            name.setText(ld.name);
            name.setTextSize(12);
            name.setTextColor(ThemeManager.colorOnSurface(this));
            row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            list.addView(row);
        }
    }

    private void toggleLayerPanel() {
        layerPanel.setVisibility(layerPanel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
    }

    // ── Frames ─────────────────────────────────────────────────────────────────
    private void addFrame() {
        if (frameCount >= MAX_FRAMES) { toast("最多 " + MAX_FRAMES + " 帧"); return; }
        frameCount++;
        // Duplicate current frame pixels into new frame for all layers
        for (LayerData ld : layers) {
            int[] copy = Arrays.copyOf(ld.getPixels(currentFrame), canvasW*canvasH);
            ld.addFrame(copy);
        }
        currentFrame = frameCount - 1;
        refreshFrameStrip(); canvasView.invalidate(); updateStatus();
    }

    private void deleteFrame() {
        if (frameCount <= 1) { toast("至少保留 1 帧"); return; }
        for (LayerData ld : layers) ld.removeFrame(currentFrame);
        frameCount--;
        if (currentFrame >= frameCount) currentFrame = frameCount-1;
        refreshFrameStrip(); canvasView.invalidate(); updateStatus();
    }

    private void refreshFrameStrip() {
        frameStrip.removeAllViews();
        for (int i = 0; i < frameCount; i++) {
            final int fi = i;
            Button b = new Button(this);
            b.setText(String.valueOf(i+1));
            b.setTextSize(13);
            b.setBackgroundColor(i == currentFrame
                    ? ThemeManager.colorPrimaryContainer(this) : Color.TRANSPARENT);
            b.setTextColor(i == currentFrame
                    ? ThemeManager.colorPrimary(this) : ThemeManager.colorOnSurface(this));
            b.setOnClickListener(v -> { currentFrame = fi; refreshFrameStrip(); canvasView.invalidate(); updateStatus(); });
            LinearLayout.LayoutParams flp = lp(dp(36), dp(36));
            flp.setMargins(dp(2), 0, dp(2), 0);
            frameStrip.addView(b, flp);
        }
    }

    private Handler animHandler = new Handler(Looper.getMainLooper());
    private Runnable animRunnable;

    private void toggleAnimation(Button btn) {
        animPlaying = !animPlaying;
        btn.setText(animPlaying ? "⏸" : "▶");
        if (animPlaying) {
            animRunnable = new Runnable() {
                @Override public void run() {
                    currentFrame = (currentFrame + 1) % frameCount;
                    refreshFrameStrip(); canvasView.invalidate();
                    if (animPlaying) animHandler.postDelayed(this, 1000 / animFps);
                }
            };
            animHandler.postDelayed(animRunnable, 1000 / animFps);
        } else {
            animHandler.removeCallbacks(animRunnable);
        }
    }

    // ── File I/O ───────────────────────────────────────────────────────────────
    private void saveProject(String path) {
        try {
            File outFile = new File(path);
            File parent = outFile.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            JSONObject root = new JSONObject();
            root.put("w", canvasW); root.put("h", canvasH);
            root.put("frames", frameCount); root.put("fps", animFps);
            JSONArray jLayers = new JSONArray();
            for (LayerData ld : layers) {
                JSONObject jl = new JSONObject();
                jl.put("name", ld.name); jl.put("visible", ld.visible); jl.put("opacity", ld.opacity);
                JSONArray jFrames = new JSONArray();
                for (int f = 0; f < frameCount; f++) {
                    int[] px = ld.getPixels(f);
                    JSONArray row = new JSONArray();
                    for (int p : px) row.put(p);
                    jFrames.put(row);
                }
                jl.put("frames", jFrames);
                jLayers.put(jl);
            }
            root.put("layers", jLayers);
            FileUtils.writeText(outFile, root.toString());
            toast("项目已保存: " + outFile.getName());
        } catch (Exception e) { toast("保存失败: " + e.getMessage()); }
    }

    private void loadProject(String path) {
        try {
            String json = FileUtils.readText(new File(path));
            JSONObject root = new JSONObject(json);
            canvasW = root.getInt("w"); canvasH = root.getInt("h");
            frameCount = root.getInt("frames"); animFps = root.getInt("fps");
            filePath = path;
            layers.clear();
            JSONArray jLayers = root.getJSONArray("layers");
            for (int li = 0; li < jLayers.length(); li++) {
                JSONObject jl = jLayers.getJSONObject(li);
                LayerData ld = new LayerData(jl.getString("name"), canvasW, canvasH, frameCount);
                ld.visible = jl.optBoolean("visible", true);
                ld.opacity = (float) jl.optDouble("opacity", 1.0);
                JSONArray jFrames = jl.getJSONArray("frames");
                for (int f = 0; f < jFrames.length(); f++) {
                    JSONArray row = jFrames.getJSONArray(f);
                    int[] px = new int[row.length()];
                    for (int p = 0; p < row.length(); p++) px[p] = row.getInt(p);
                    ld.setPixels(f, px);
                }
                layers.add(ld);
            }
            if (layers.isEmpty()) {
                initLayers();
            }
            currentFrame = 0;
            activeLayer = Math.min(activeLayer, layers.size() - 1);
            LinearLayout list = layerPanel.findViewWithTag("layer_list");
            if (list != null) refreshLayerList(list);
            refreshFrameStrip();
            centerCanvas();
            canvasView.invalidate(); updateStatus();
            toast("项目已加载: " + new File(path).getName());
        } catch (Exception e) { toast("加载失败: " + e.getMessage()); }
    }

    private void exportPng() {
        int[] comp = composite();
        Bitmap bmp = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888);
        bmp.setPixels(comp, 0, canvasW, 0, 0, canvasW, canvasH);
        // Scale up for visibility
        Bitmap scaled = Bitmap.createScaledBitmap(bmp, canvasW*4, canvasH*4, false);
        String outPath = (filePath.isEmpty()
                ? android.os.Environment.getExternalStorageDirectory() + "/pixel_export.png"
                : filePath.replace(".pixproj", ".png"));
        try {
            File outFile = new File(outPath);
            File parent = outFile.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
            scaled.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
            toast("已导出: " + outPath);
        } catch (Exception e) { toast("导出失败: " + e.getMessage()); }
    }

    // ── Color picker ───────────────────────────────────────────────────────────
    private void pickColor(boolean isPrimary) {
        EditText et = new EditText(this);
        et.setHint("#RRGGBBAA 或 #RRGGBB");
        et.setText(String.format("#%08X", isPrimary ? primaryColor : secondaryColor));
        new AlertDialog.Builder(this)
            .setTitle(isPrimary ? "选择主色" : "选择辅色")
            .setView(et)
            .setPositiveButton("确定", (d,w) -> {
                try {
                    String hex = et.getText().toString().trim();
                    if (!hex.startsWith("#")) hex = "#" + hex;
                    int col;
                    if (hex.length() == 9) {
                        long parsed = Long.parseLong(hex.substring(1), 16);
                        col = (int) parsed;
                    } else {
                        col = Color.parseColor(hex);
                    }
                    if (isPrimary) primaryColor = col;
                    else           secondaryColor = col;
                    updateColorSwatches();
                } catch (Exception ex) { toast("无效颜色"); }
            })
            .setNegativeButton("取消", null).show();
    }

    private void addCustomColor() {
        EditText et = new EditText(this);
        et.setHint("#RRGGBB");
        new AlertDialog.Builder(this)
            .setTitle("添加自定义颜色")
            .setView(et)
            .setPositiveButton("添加", (d,w) -> {
                try {
                    int col = Color.parseColor(et.getText().toString().trim());
                    palette.add(col);
                    refreshPaletteGrid();
                    toast("颜色已添加");
                } catch (Exception e) { toast("无效颜色"); }
            })
            .setNegativeButton("取消", null).show();
    }

    // ── Canvas resize ──────────────────────────────────────────────────────────
    private void showResizeDialog() {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.HORIZONTAL); ll.setPadding(dp(16),dp(8),dp(16),dp(8));
        EditText w = new EditText(this); w.setHint("宽"); w.setText(String.valueOf(canvasW));
        EditText h = new EditText(this); h.setHint("高"); h.setText(String.valueOf(canvasH));
        ll.addView(w, new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        TextView x = new TextView(this); x.setText("  ×  "); ll.addView(x);
        ll.addView(h, new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        new AlertDialog.Builder(this)
            .setTitle("调整画布大小")
            .setView(ll)
            .setPositiveButton("确定", (d,ww) -> {
                try {
                    int nw = Integer.parseInt(w.getText().toString().trim());
                    int nh = Integer.parseInt(h.getText().toString().trim());
                    if (nw < 1||nh < 1) { toast("尺寸必须大于 0"); return; }
                    if (!canResizeTo(nw, nh)) return;
                    resizeCanvas(nw, nh);
                } catch (Exception e) { toast("无效尺寸"); }
            })
            .setNegativeButton("取消", null).show();
    }

    private void resizeCanvas(int nw, int nh) {
        for (LayerData ld : layers) {
            for (int f = 0; f < frameCount; f++) {
                int[] old = ld.getPixels(f);
                int[] next = new int[nw*nh];
                for (int y = 0; y < Math.min(nh, canvasH); y++)
                    for (int x = 0; x < Math.min(nw, canvasW); x++)
                        next[y*nw+x] = old[y*canvasW+x];
                ld.setPixels(f, next);
            }
            ld.setSize(nw, nh);
        }
        canvasW = nw; canvasH = nh;
        undoStack.clear();
        redoStack.clear();
        fitZoomToCanvas();
        centerCanvas(); canvasView.invalidate(); updateStatus();
    }

    // ── Helpers ────────────────────────────────────────────────────────────────
    private void centerCanvas() {
        if (canvasView.getWidth() > 0 && canvasView.getHeight() > 0) {
            float contentW = canvasW * zoom;
            float contentH = canvasH * zoom;
            panX = (canvasView.getWidth()  - contentW) / 2f;
            panY = (canvasView.getHeight() - contentH) / 2f;
            canvasView.invalidate();
        } else {
            // canvasView.post() is unreliable before the first layout pass;
            // ViewTreeObserver fires after the view tree is fully measured and laid out.
            canvasView.getViewTreeObserver().addOnGlobalLayoutListener(
                    new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                        @Override public void onGlobalLayout() {
                            canvasView.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                            centerCanvas();
                        }
                    });
        }
    }

    private int[] getActivePixels() {
        if (activeLayer < 0 || activeLayer >= layers.size()) return null;
        return layers.get(activeLayer).getPixels(currentFrame);
    }

    private boolean inBounds(int x, int y) { return x>=0 && x<canvasW && y>=0 && y<canvasH; }
    private boolean canResizeTo(int w, int h) {
        long pixelCount = (long) w * h;
        if (pixelCount > MAX_CANVAS_PIXELS) {
            toast("画布过大，最大支持约 " + (int) Math.sqrt(MAX_CANVAS_PIXELS) + "x" + (int) Math.sqrt(MAX_CANVAS_PIXELS));
            return false;
        }
        long estimatedBytes = estimateProjectMemoryBytes(w, h);
        if (estimatedBytes > MAX_PROJECT_MEMORY_BYTES) {
            toast("当前图层/帧数量下尺寸过大，可能导致卡死");
            return false;
        }
        return true;
    }
    private boolean isCanvasEmpty() {
        for (LayerData layer : layers) {
            for (int frame = 0; frame < Math.min(frameCount, layer.frames.size()); frame++) {
                int[] pixels = layer.getPixels(frame);
                for (int pixel : pixels) {
                    if ((pixel >>> 24) != 0) return false;
                }
            }
        }
        return true;
    }
    private long estimateProjectMemoryBytes(int w, int h) {
        long pixelsPerFrame = (long) w * h;
        long layerFrameCount = (long) Math.max(1, layers.size()) * Math.max(1, frameCount);
        return pixelsPerFrame * 4L * layerFrameCount;
    }
    private void fitZoomToCanvas() {
        if (canvasView == null || canvasView.getWidth() <= 0 || canvasView.getHeight() <= 0) return;
        float availableW = Math.max(1f, canvasView.getWidth() - dp(24));
        float availableH = Math.max(1f, canvasView.getHeight() - dp(24));
        float fit = Math.min(availableW / Math.max(1, canvasW), availableH / Math.max(1, canvasH));
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, fit));
    }

    private void updateStatus() {
        statusLbl.setText(String.format("画布 %d×%d  |  帧 %d/%d  |  图层 %d/%d  |  工具 %s  |  画笔 %d  |  缩放 %.0fx",
            canvasW, canvasH, currentFrame+1, frameCount, activeLayer+1, layers.size(),
            currentTool.name(), brushSize, zoom));
    }

    private void updateToolHighlight(LinearLayout row) {
        for (int i = 0; i < row.getChildCount(); i++) {
            View v = row.getChildAt(i);
            if (v instanceof Button && v.getTag() instanceof Tool) {
                v.setBackgroundColor(v.getTag() == currentTool
                        ? ThemeManager.colorPrimaryContainer(this) : Color.TRANSPARENT);
            }
        }
    }

    private void onToolbarAction(String action) {
        switch (action) {
            case "save":   showSaveDialog(); break;
            case "open":   showOpenDialog(); break;
            case "export": exportPng(); break;
            case "undo":   undo(); break;
            case "redo":   redo(); break;
        }
    }

    private void showSaveDialog() {
        String defaultPath = filePath.isEmpty()
                ? android.os.Environment.getExternalStorageDirectory() + "/untitled.pixproj"
                : filePath;
        EditText et = new EditText(this); et.setText(defaultPath);
        new AlertDialog.Builder(this)
            .setTitle("保存项目").setView(et)
            .setPositiveButton("保存", (d,w) -> { filePath = et.getText().toString().trim(); saveProject(filePath); })
            .setNegativeButton("取消", null).show();
    }

    private void showOpenDialog() {
        EditText et = new EditText(this);
        et.setHint(".pixproj 文件路径");
        if (!filePath.isEmpty()) et.setText(filePath);
        new AlertDialog.Builder(this)
            .setTitle("打开项目").setView(et)
            .setPositiveButton("打开", (d,w) -> loadProject(et.getText().toString().trim()))
            .setNegativeButton("取消", null).show();
    }

    private void showMoreMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0,0,0,"📐 调整画布大小");
        menu.getMenu().add(0,1,0,"🔲 显示/隐藏网格");
        menu.getMenu().add(0,2,0,"⬜ 填充形状");
        menu.getMenu().add(0,3,0,"🗑️ 清空当前图层");
        menu.getMenu().add(0,4,0,"📋 复制帧");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 0: showResizeDialog(); break;
                case 1:
                    showGrid = !showGrid;
                    canvasView.invalidate();
                    toast("网格: " + (showGrid ? "显示" : "隐藏"));
                    break;
                case 2: fillShape = !fillShape; toast("填充形状: " + (fillShape?"开":"关")); break;
                case 3: {
                    int[] px = getActivePixels();
                    if (px != null) { pushUndo(); Arrays.fill(px, 0); canvasView.invalidate(); }
                } break;
                case 4:
                    addFrame();
                    break;
            }
            return true;
        });
        menu.show();
    }

    private void confirmClose() {
        new AlertDialog.Builder(this)
            .setTitle("退出编辑器")
            .setMessage("是否保存项目再退出？")
            .setPositiveButton("保存", (d,w) -> {
                String targetPath = filePath.isEmpty()
                        ? android.os.Environment.getExternalStorageDirectory() + "/untitled.pixproj"
                        : filePath;
                filePath = targetPath;
                saveProject(targetPath);
                finish();
            })
            .setNegativeButton("不保存", (d,w) -> finish())
            .setNeutralButton("取消", null).show();
    }

    private Button iconBtn(String t) { Button b=new Button(this);b.setText(t);b.setTextSize(18);b.setBackgroundColor(Color.TRANSPARENT);b.setTextColor(ThemeManager.colorOnSurface(this));b.setPadding(0,0,0,0);b.setMinWidth(0);b.setMinimumWidth(0);return b; }
    private Button txtBtn(String t)  { Button b=new Button(this);b.setText(t);b.setTextSize(13);b.setBackgroundColor(Color.TRANSPARENT);b.setTextColor(ThemeManager.colorOnSurface(this));b.setPadding(dp(4),0,dp(4),0);b.setMinWidth(0);b.setMinimumWidth(0);return b; }
    private View makeSep()           { View v=new View(this);v.setBackgroundColor(ThemeManager.colorDivider(this));v.setLayoutParams(new LinearLayout.LayoutParams(dp(1), dp(28)));return v; }
    private void toast(String m)     { Toast.makeText(this,m,Toast.LENGTH_SHORT).show(); }
    private int dp(int v)            { return Math.round(v*getResources().getDisplayMetrics().density); }
    private LinearLayout.LayoutParams lp(int w,int h) { return new LinearLayout.LayoutParams(w,h); }
    private boolean isCompactLayout() {
        android.content.res.Configuration cfg = getResources().getConfiguration();
        return cfg.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
                || cfg.smallestScreenWidthDp < 600;
    }

    // ── Helpers import ─────────────────────────────────────────────────────────
    private static String formatSize(long b) { return b<1024?b+" B":b<1048576?String.format("%.1f KB",b/1024f):String.format("%.1f MB",b/1048576f); }
    private static void writeText(File f, String t) throws Exception { try(FileOutputStream o=new FileOutputStream(f)){o.write(t.getBytes("UTF-8"));} }
    private static String readText(File f) throws Exception { StringBuilder sb=new StringBuilder(); try(BufferedReader br=new BufferedReader(new InputStreamReader(new FileInputStream(f),"UTF-8"))){String l;while((l=br.readLine())!=null)sb.append(l).append('\n');} return sb.toString(); }

    @Override protected void onDestroy() { super.onDestroy(); animHandler.removeCallbacksAndMessages(null); }

    // ══════════════════════════════════════════════════════════════════════════
    // LAYER DATA MODEL
    // ══════════════════════════════════════════════════════════════════════════
    static class LayerData {
        String  name;
        boolean visible = true;
        float   opacity = 1f;
        private List<int[]> frames = new ArrayList<>();
        private int w, h;

        LayerData(String name, int w, int h, int frameCount) {
            this.name = name; this.w = w; this.h = h;
            for (int i = 0; i < frameCount; i++) frames.add(new int[w*h]);
        }

        int[] getPixels(int frame) {
            if (frame < 0 || frame >= frames.size()) return new int[w*h];
            return frames.get(frame);
        }
        void setPixels(int frame, int[] px) {
            while (frames.size() <= frame) frames.add(new int[w*h]);
            frames.set(frame, px);
        }
        void addFrame(int[] px) { frames.add(px); }
        void removeFrame(int frame) { if (frame < frames.size()) frames.remove(frame); }
        void setSize(int w, int h) { this.w = w; this.h = h; }
    }
}
