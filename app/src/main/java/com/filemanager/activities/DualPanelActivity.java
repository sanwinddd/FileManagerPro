package com.filemanager.activities;
import com.filemanager.utils.FileUtils;

import android.content.Context;
import android.graphics.Color;
import android.os.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.FragmentTransaction;

import com.filemanager.R;
import com.filemanager.fragments.FileManagerFragment;
import com.filemanager.utils.*;

/**
 * DualPanelActivity — 双面板文件管理器
 * 对应 Godot FilePanel 的双面板模式
 */
public class DualPanelActivity extends AppCompatActivity
        implements FileManagerFragment.Callback {

    private FileManagerFragment leftPanel, rightPanel;
    private View divider;
    private boolean dividerDragging = false;
    private int dividerStartX, leftStartWidth;
    private LinearLayout panelsContainer;
    private TextView leftPathBar, rightPathBar;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUI();
        initPanels();
    }

    private void buildUI() {
        Context c = this;
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.colorSurface(c));
        setContentView(root);

        // Top bar
        root.addView(buildToolbar());

        // Path bars
        LinearLayout pathRow = new LinearLayout(c);
        pathRow.setOrientation(LinearLayout.HORIZONTAL);
        pathRow.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));

        leftPathBar = new TextView(c);
        leftPathBar.setText("← 左面板");
        leftPathBar.setTextSize(12);
        leftPathBar.setTextColor(ThemeManager.colorOnSurface(c));
        leftPathBar.setPadding(dp(12), dp(4), dp(8), dp(4));
        leftPathBar.setSingleLine(true);
        leftPathBar.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        pathRow.addView(leftPathBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View vDiv = new View(c);
        vDiv.setBackgroundColor(ThemeManager.colorDivider(c));
        pathRow.addView(vDiv, new LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT));

        rightPathBar = new TextView(c);
        rightPathBar.setText("→ 右面板");
        rightPathBar.setTextSize(12);
        rightPathBar.setTextColor(ThemeManager.colorOnSurface(c));
        rightPathBar.setPadding(dp(8), dp(4), dp(12), dp(4));
        rightPathBar.setSingleLine(true);
        rightPathBar.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        pathRow.addView(rightPathBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        root.addView(pathRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(28)));

        // Dual panels
        panelsContainer = new LinearLayout(c);
        panelsContainer.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(panelsContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Left panel container
        FrameLayout leftContainer = new FrameLayout(c);
        leftContainer.setId(R.id.left_panel);
        panelsContainer.addView(leftContainer, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        // Draggable divider
        divider = buildDivider();
        panelsContainer.addView(divider, new LinearLayout.LayoutParams(dp(6), ViewGroup.LayoutParams.MATCH_PARENT));

        // Right panel container
        FrameLayout rightContainer = new FrameLayout(c);
        rightContainer.setId(R.id.right_panel);
        panelsContainer.addView(rightContainer, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
    }

    private View buildToolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorTopBar(this));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, dp(8), 0);
        bar.setMinimumHeight(dp(52));

        Button back = new Button(this);
        back.setText("←"); back.setTextSize(18);
        back.setBackgroundColor(Color.TRANSPARENT);
        back.setTextColor(ThemeManager.colorOnSurface(this));
        back.setMinWidth(0); back.setMinimumWidth(0);
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(52), dp(52)));

        TextView title = new TextView(this);
        title.setText("📂 双面板文件管理器");
        title.setTextSize(17); title.setTextColor(ThemeManager.colorOnSurface(this));
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button swapBtn = new Button(this);
        swapBtn.setText("⇄ 互换"); swapBtn.setTextSize(12);
        swapBtn.setTextColor(ThemeManager.colorPrimary(this));
        swapBtn.setBackgroundColor(Color.TRANSPARENT);
        swapBtn.setOnClickListener(v -> swapPanels());
        bar.addView(swapBtn);

        Button copyBtn = new Button(this);
        copyBtn.setText("→ 复制到右侧"); copyBtn.setTextSize(12);
        copyBtn.setTextColor(ThemeManager.colorPrimary(this));
        copyBtn.setBackgroundColor(Color.TRANSPARENT);
        copyBtn.setOnClickListener(v -> copySelectedToOtherPanel(true));
        bar.addView(copyBtn);

        Button moveBtn = new Button(this);
        moveBtn.setText("移动→"); moveBtn.setTextSize(12);
        moveBtn.setTextColor(ThemeManager.colorPrimary(this));
        moveBtn.setBackgroundColor(Color.TRANSPARENT);
        moveBtn.setOnClickListener(v -> copySelectedToOtherPanel(false));
        bar.addView(moveBtn);

        return bar;
    }

    private View buildDivider() {
        View div = new View(this);
        div.setBackgroundColor(ThemeManager.colorDivider(this));
        div.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        dividerDragging = true;
                        dividerStartX = (int) e.getRawX();
                        View lc = panelsContainer.getChildAt(0);
                        leftStartWidth = lc != null ? lc.getWidth() : 0;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (dividerDragging) {
                            int delta = (int) e.getRawX() - dividerStartX;
                            int total = panelsContainer.getWidth() - dp(6);
                            int newLeft = Math.max(dp(120), Math.min(total - dp(120), leftStartWidth + delta));
                            int newRight = total - newLeft;

                            View leftV = panelsContainer.getChildAt(0);
                            View rightV = panelsContainer.getChildAt(2);
                            if (leftV != null && rightV != null) {
                                ViewGroup.LayoutParams llp = leftV.getLayoutParams();
                                ViewGroup.LayoutParams rlp = rightV.getLayoutParams();
                                if (llp instanceof LinearLayout.LayoutParams)
                                    ((LinearLayout.LayoutParams)llp).weight = 0;
                                if (rlp instanceof LinearLayout.LayoutParams)
                                    ((LinearLayout.LayoutParams)rlp).weight = 0;
                                llp.width = newLeft;
                                rlp.width = newRight;
                                leftV.setLayoutParams(llp);
                                rightV.setLayoutParams(rlp);
                            }
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                        dividerDragging = false;
                        break;
                }
                return true;
            }
        });
        return div;
    }

    private void initPanels() {
        String startPath = Prefs.getLastPath(this);

        leftPanel = FileManagerFragment.newInstance(startPath);
        leftPanel.setCallback(this);

        rightPanel = FileManagerFragment.newInstance(startPath);
        rightPanel.setCallback(this);

        FragmentTransaction ft = getSupportFragmentManager().beginTransaction();
        ft.replace(R.id.left_panel, leftPanel);
        ft.replace(R.id.right_panel, rightPanel);
        ft.commitAllowingStateLoss();
    }

    private void swapPanels() {
        if (leftPanel == null || rightPanel == null) return;
        String leftPath  = leftPanel.getCurrentPath();
        String rightPath = rightPanel.getCurrentPath();
        leftPanel.navigateTo(rightPath, false);
        rightPanel.navigateTo(leftPath, false);
        Toast.makeText(this, "已互换面板路径", Toast.LENGTH_SHORT).show();
    }

    private void copySelectedToOtherPanel(boolean copy) {
        if (leftPanel == null || rightPanel == null) return;
        java.util.List<com.filemanager.models.FileItem> selected = leftPanel.getSelectedItems();
        if (selected.isEmpty()) {
            Toast.makeText(this, "请先在左面板选择文件", Toast.LENGTH_SHORT).show();
            return;
        }
        String destPath = rightPanel.getCurrentPath();
        new Thread(() -> {
            int success = 0;
            for (com.filemanager.models.FileItem fi : selected) {
                java.io.File dest = new java.io.File(destPath, fi.getName());
                boolean ok = copy
                        ? FileUtils.copyFile(fi.getFile(), dest)
                        : FileUtils.moveFile(fi.getFile(), dest);
                if (ok) success++;
            }
            final int s = success;
            runOnUiThread(() -> {
                Toast.makeText(this, (copy ? "复制" : "移动") + " " + s + " 个文件完成", Toast.LENGTH_SHORT).show();
                rightPanel.refreshDir();
                if (!copy) leftPanel.refreshDir();
                leftPanel.exitSelectMode();
            });
        }).start();
    }

    // ── FileManagerFragment.Callback ──────────────────────────────────────────
    @Override
    public void onPathChanged(String path) {
        // Determine which panel changed
        if (leftPanel != null && path.equals(leftPanel.getCurrentPath()))
            leftPathBar.setText(path);
        else if (rightPanel != null && path.equals(rightPanel.getCurrentPath()))
            rightPathBar.setText(path);
    }

    @Override public void onSelectionChanged(int count) {}
    @Override public void onRequestSidebar() {}

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
