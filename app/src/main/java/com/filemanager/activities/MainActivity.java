package com.filemanager.activities;

import android.Manifest;
import android.content.*;
import android.content.pm.*;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import androidx.core.view.GravityCompat;
import android.widget.*;

import androidx.activity.result.*;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.FragmentTransaction;

import com.filemanager.R;
import com.filemanager.activities.BrowserActivity;
import com.filemanager.activities.EnvManagerActivity;
import com.filemanager.activities.GameEditorActivity;
import com.filemanager.activities.MediaPlayerActivity;
import com.filemanager.activities.OnlinePlatformActivity;
import com.filemanager.activities.ExtensionPanelActivity;
import com.filemanager.activities.PixelEditorActivity;
import com.filemanager.activities.SettingsActivity;
import com.filemanager.fragments.*;
import com.filemanager.extensions.ExtensionManager;
import com.filemanager.utils.*;

public class MainActivity extends AppCompatActivity
        implements FileManagerFragment.Callback, SidebarFragment.SidebarCallback {

    private DrawerLayout drawerLayout;
    private FileManagerFragment fileFragment;
    private SidebarFragment sidebarFragment;
    private TextView titleLbl;
    private LinearLayout bottomTabBar;
    private View[] tabViews;
    private Button fabButton;
    private int currentTab = 0;

    private ActivityResultLauncher<Intent> permissionLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        applyTheme();

        // Permission launcher
        permissionLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> checkAndInit());

        buildLayout();
        checkAndInit();
    }

    private void applyTheme() {
        getWindow().setStatusBarColor(ThemeManager.colorTopBar(this));
        getWindow().getDecorView().setBackgroundColor(ThemeManager.colorSurface(this));
    }

    // ══════════════════════════════════════════════════════════════════════════
    // LAYOUT
    // ══════════════════════════════════════════════════════════════════════════
    private void buildLayout() {
        // Root DrawerLayout
        drawerLayout = new DrawerLayout(this);
        drawerLayout.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(drawerLayout);

        // Main content
        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setLayoutParams(new DrawerLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        drawerLayout.addView(main);

        // File fragment container
        FrameLayout container = new FrameLayout(this);
        container.setId(R.id.fragment_container);
        main.addView(container, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom tab bar
        main.addView(buildBottomTabBar());

        // FAB overlay
        FrameLayout fabOverlay = new FrameLayout(this);
        fabOverlay.setLayoutParams(new DrawerLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        fabOverlay.setClickable(false);
        drawerLayout.addView(fabOverlay);
        buildFab(fabOverlay);

        // Sidebar drawer
        LinearLayout drawerView = new LinearLayout(this);
        DrawerLayout.LayoutParams dlp = new DrawerLayout.LayoutParams(
                dp(280), ViewGroup.LayoutParams.MATCH_PARENT);
        dlp.gravity = GravityCompat.START;
        drawerView.setLayoutParams(dlp);
        drawerView.setId(R.id.drawer_content);
        drawerView.setClickable(true);
        drawerView.setFocusable(true);
        drawerLayout.addView(drawerView);
        drawerView.bringToFront();
    }

    private View buildBottomTabBar() {
        Context c = this;
        bottomTabBar = new LinearLayout(c);
        bottomTabBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomTabBar.setBackgroundColor(ThemeManager.colorTopBar(c));
        bottomTabBar.setMinimumHeight(dp(60));

        String[] tabs  = {"📂 本地", "🔖 书签", "🕐 历史", "🔧 工具"};
        tabViews = new View[tabs.length];

        for (int i = 0; i < tabs.length; i++) {
            final int idx = i;
            LinearLayout tab = new LinearLayout(c);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER);
            tab.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            tab.setOnClickListener(v -> switchTab(idx));

            TextView tv = new TextView(c);
            tv.setText(tabs[i]);
            tv.setTextSize(12);
            tv.setGravity(Gravity.CENTER);
            tab.addView(tv);

            // Active indicator
            View indicator = new View(c);
            indicator.setBackgroundColor(ThemeManager.colorPrimary(c));
            indicator.setVisibility(i == 0 ? View.VISIBLE : View.GONE);
            tab.addView(indicator, new LinearLayout.LayoutParams(dp(32), dp(3)));

            tabViews[i] = indicator;
            bottomTabBar.addView(tab);
        }
        return bottomTabBar;
    }

    private void buildFab(FrameLayout parent) {
        fabButton = new Button(this);
        fabButton.setText("+");
        fabButton.setTextSize(26);
        fabButton.setTextColor(ThemeManager.colorSurface(this));
        int sz = dp(56);
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(sz, sz);
        flp.gravity = Gravity.BOTTOM | Gravity.END;
        flp.bottomMargin = dp(76);
        flp.rightMargin = dp(16);
        fabButton.setLayoutParams(flp);
        fabButton.setBackgroundColor(ThemeManager.colorPrimary(this));
        fabButton.setElevation(dp(8));
        fabButton.setOnClickListener(v -> {
            if (fileFragment != null) showFabMenu(fabButton);
        });
        parent.addView(fabButton);
    }

    private void showFabMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 0, 0, "📁 新建文件夹");
        menu.getMenu().add(0, 1, 0, "📄 新建文件");
        menu.getMenu().add(0, 2, 0, "📌 粘贴");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 0: fileFragment.onItemClick(null, -999); break; // placeholder — handled in fragment
                case 1: break;
                case 2: break;
            }
            return true;
        });
        menu.show();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // TABS
    // ══════════════════════════════════════════════════════════════════════════
    private void switchTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < tabViews.length; i++) {
            tabViews[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
        }
        switch (idx) {
            case 0: // Local — main file fragment already shown
                break;
            case 1: // Bookmarks
                showBookmarkPicker();
                break;
            case 2: // History
                showHistoryPicker();
                break;
            case 3: // Tools
                showToolsMenu();
                break;
        }
    }

    private void showBookmarkPicker() {
        java.util.List<String> bks = Prefs.getBookmarks(this);
        if (bks.isEmpty()) { toast("暂无收藏夹"); return; }
        String[] arr = bks.toArray(new String[0]);
        new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("🔖 收藏夹")
            .setItems(arr, (d, w) -> { if (fileFragment != null) fileFragment.navigateTo(arr[w], true); })
            .setNegativeButton("取消", null).show();
    }

    private void showHistoryPicker() {
        java.util.List<String> hist = Prefs.getRecentPaths(this);
        if (hist.isEmpty()) { toast("暂无历史记录"); return; }
        String[] arr = hist.subList(0, Math.min(20, hist.size())).toArray(new String[0]);
        new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("🕐 最近访问")
            .setItems(arr, (d, w) -> { if (fileFragment != null) fileFragment.navigateTo(arr[w], true); })
            .setNegativeButton("取消", null).show();
    }

    private void showToolsMenu() {
        String[] tools = {"💻 终端", "📊 存储分析", "🤖 AI 助手", "🔧 Hex 编辑器", "🎨 像素画编辑器", "🌐 在线平台", "🌏 浏览器", "🎮 游戏编辑器", "🔧 运行环境", "🧩 扩展系统", "⚙️ 设置"};
        new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("🔧 工具")
            .setItems(tools, (d, w) -> {
                switch (w) {
                    case 0: startActivity(new Intent(this, TerminalActivity.class)); break;
                    case 1: startActivity(new Intent(this, StorageAnalyzerActivity.class)); break;
                    case 2: startActivity(new Intent(this, AIAssistantActivity.class)); break;
                    case 3: startActivity(new Intent(this, HexEditorActivity.class)); break;
                    case 4: startActivity(new Intent(this, PixelEditorActivity.class)); break;
                    case 5: startActivity(new Intent(this, OnlinePlatformActivity.class)); break;
                    case 6: startActivity(new Intent(this, BrowserActivity.class)); break;
                    case 7: startActivity(new Intent(this, GameEditorActivity.class)); break;
                    case 8: startActivity(new Intent(this, EnvManagerActivity.class)); break;
                    case 9: startActivity(new Intent(this, ExtensionPanelActivity.class)); break;
                    case 10: startActivity(new Intent(this, SettingsActivity.class)); break;
                }
            })
            .setNegativeButton("取消", null).show();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // PERMISSIONS & INIT
    // ══════════════════════════════════════════════════════════════════════════
    private void checkAndInit() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                new androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("需要存储权限")
                    .setMessage("此应用需要访问所有文件的权限才能作为文件管理器使用。\n\n请在设置中授予\"管理所有文件\"权限。")
                    .setPositiveButton("前往设置", (d, w) -> {
                        Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:" + getPackageName()));
                        permissionLauncher.launch(intent);
                    })
                    .setNegativeButton("忽略(功能受限)", (d, w) -> initFragments())
                    .setCancelable(false).show();
                return;
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE}, 100);
                return;
            }
        }
        initFragments();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        initFragments();
    }

    private void initFragments() {
        String startPath = Prefs.getLastPath(this);

        // File fragment
        fileFragment = FileManagerFragment.newInstance(startPath);
        fileFragment.setCallback(this);

        // Sidebar fragment
        sidebarFragment = new SidebarFragment();
        sidebarFragment.setCallback(this);

        FragmentTransaction ft = getSupportFragmentManager().beginTransaction();
        ft.replace(R.id.fragment_container, fileFragment);
        ft.replace(R.id.drawer_content, sidebarFragment);
        ft.commitAllowingStateLoss();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // CALLBACKS
    // ══════════════════════════════════════════════════════════════════════════
    @Override public void onPathChanged(String path) {
        if (sidebarFragment != null) sidebarFragment.setCurrentPath(path);
    }

    @Override public void onSelectionChanged(int count) {
        if (fabButton != null) {
            fabButton.setVisibility(count > 0 ? View.GONE : View.VISIBLE);
        }
    }

    @Override public void onRequestSidebar() {
        if (drawerLayout.isDrawerOpen(GravityCompat.START))
            drawerLayout.closeDrawer(GravityCompat.START);
        else
            drawerLayout.openDrawer(GravityCompat.START);
    }

    @Override public void onNavigate(String path) {
        drawerLayout.closeDrawer(GravityCompat.START);
        if (fileFragment != null) fileFragment.navigateTo(path, true);
    }

    // ══════════════════════════════════════════════════════════════════════════
    // BACK PRESS
    // ══════════════════════════════════════════════════════════════════════════
    @Override
    public void onBackPressed() {
        if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
            drawerLayout.closeDrawer(GravityCompat.START);
            return;
        }
        if (fileFragment != null && fileFragment.onBackPressed()) return;
        super.onBackPressed();
    }

    @Override protected void onResume() {
        super.onResume();
        ExtensionManager.getInstance(this).fireHook(ExtensionManager.HOOK_APP_RESUME);
    }

    @Override protected void onPause() {
        ExtensionManager.getInstance(this).fireHook(ExtensionManager.HOOK_APP_PAUSE);
        super.onPause();
    }

    @Override protected void onStop() {
        ExtensionManager.getInstance(this).fireHook(ExtensionManager.HOOK_APP_STOP);
        super.onStop();
    }

    @Override protected void onDestroy() {
        ExtensionManager.getInstance(this).fireHook(ExtensionManager.HOOK_APP_DESTROY);
        super.onDestroy();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private int dp(int val) {
        return Math.round(val * getResources().getDisplayMetrics().density);
    }
}
