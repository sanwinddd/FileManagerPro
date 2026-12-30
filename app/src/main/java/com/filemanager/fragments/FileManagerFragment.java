package com.filemanager.fragments;
import com.filemanager.utils.FileUtils;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.*;

import com.filemanager.activities.*;
import com.filemanager.adapters.FileAdapter;
import com.filemanager.extensions.ExtensionManager;
import com.filemanager.models.FileItem;
import com.filemanager.utils.*;

import java.io.File;
import java.util.*;
import java.util.concurrent.*;

public class FileManagerFragment extends Fragment implements FileAdapter.Listener {

    public interface Callback {
        void onPathChanged(String path);
        void onSelectionChanged(int count);
        void onRequestSidebar();
    }

    // ── UI ────────────────────────────────────────────────────────────────────
    private LinearLayout rootLayout;
    private LinearLayout topBar, pathBar, searchRow, selBar;
    private TextView titleLbl, selCountLbl, statusLbl;
    private ScrollView breadcrumbScroll;
    private LinearLayout breadcrumbContainer;
    private EditText pathEdit;
    private RecyclerView recycler;
    private TextView emptyLbl;
    private Button fabBtn;

    // ── State ─────────────────────────────────────────────────────────────────
    private String currentPath;
    private List<FileItem> allEntries = new ArrayList<>();
    private List<FileItem> displayedEntries = new ArrayList<>();
    private final Deque<String> backStack  = new ArrayDeque<>();
    private final Deque<String> fwdStack   = new ArrayDeque<>();
    private FileAdapter adapter;
    private boolean isSelectMode = false;
    private boolean searchActive = false;
    private File clipboard = null;
    private boolean clipIsCut = false;
    private ExtensionManager extManager;

    private Callback callback;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    public static FileManagerFragment newInstance(String path) {
        FileManagerFragment f = new FileManagerFragment();
        Bundle args = new Bundle();
        args.putString("path", path);
        f.setArguments(args);
        return f;
    }

    public void setCallback(Callback cb) { this.callback = cb; }

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inf, @Nullable ViewGroup container, @Nullable Bundle state) {
        currentPath = getArguments() != null ? getArguments().getString("path", FileUtils.getStorageRoot()) : FileUtils.getStorageRoot();
        extManager = ExtensionManager.getInstance(requireContext());
        extManager.setHost(new ExtensionManager.ExtensionHost() {
            public void onNavigate(String path) { navigateTo(path, true); }
            public void onOpenExtensionPage(String extId) {
                Intent i = new Intent(requireContext(), ExtensionPageActivity.class);
                i.putExtra("ext_id", extId);
                startActivity(i);
            }
        });
        buildUI();
        navigateTo(currentPath, false);
        return rootLayout;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // UI BUILD
    // ══════════════════════════════════════════════════════════════════════════
    private void buildUI() {
        Context c = requireContext();
        rootLayout = new LinearLayout(c);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setBackgroundColor(ThemeManager.colorSurface(c));

        rootLayout.addView(buildTopBar());
        rootLayout.addView(buildPathBar());
        rootLayout.addView(buildSearchRow());
        rootLayout.addView(buildFileList());
        rootLayout.addView(buildStatusBar());
        buildSelectionBar();
        buildFab();
    }

    private View buildTopBar() {
        Context c = requireContext();
        topBar = new LinearLayout(c);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setBackgroundColor(ThemeManager.colorTopBar(c));
        topBar.setPadding(0, 0, dp(4), 0);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setMinimumHeight(dp(58));

        // Hamburger / back-in-select
        Button hamburger = iconBtn("☰", 22);
        hamburger.setOnClickListener(v -> {
            if (isSelectMode) exitSelectModeInternal();
            else if (callback != null) callback.onRequestSidebar();
        });
        topBar.addView(hamburger, lp(dp(52), dp(52)));

        // Title
        titleLbl = new TextView(c);
        titleLbl.setText("文件管理器");
        titleLbl.setTextSize(18);
        titleLbl.setTextColor(ThemeManager.colorOnSurface(c));
        titleLbl.setSingleLine(true);
        titleLbl.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.gravity = Gravity.CENTER_VERTICAL;
        topBar.addView(titleLbl, tlp);

        Button searchBtn = iconBtn("🔍", 20);
        searchBtn.setOnClickListener(v -> toggleSearch());
        topBar.addView(searchBtn, lp(dp(48), dp(48)));

        Button viewBtn = iconBtn("≡", 22);
        viewBtn.setOnClickListener(v -> cycleViewMode());
        topBar.addView(viewBtn, lp(dp(48), dp(48)));

        Button sortBtn = iconBtn("↕", 22);
        sortBtn.setOnClickListener(v -> showSortMenu(sortBtn));
        topBar.addView(sortBtn, lp(dp(48), dp(48)));

        Button moreBtn = iconBtn("⋮", 24);
        moreBtn.setOnClickListener(v -> showOverflowMenu(moreBtn));
        topBar.addView(moreBtn, lp(dp(48), dp(48)));

        return topBar;
    }

    private View buildPathBar() {
        Context c = requireContext();
        pathBar = new LinearLayout(c);
        pathBar.setOrientation(LinearLayout.HORIZONTAL);
        pathBar.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        pathBar.setMinimumHeight(dp(44));
        pathBar.setGravity(Gravity.CENTER_VERTICAL);
        pathBar.setPadding(dp(4), 0, dp(4), 0);

        Button backBtn = iconBtn("◀", 18);
        backBtn.setOnClickListener(v -> goBack());
        pathBar.addView(backBtn, lp(dp(42), dp(42)));

        Button fwdBtn = iconBtn("▶", 18);
        fwdBtn.setOnClickListener(v -> goForward());
        pathBar.addView(fwdBtn, lp(dp(42), dp(42)));

        Button upBtn = iconBtn("↑", 20);
        upBtn.setOnClickListener(v -> goUp());
        pathBar.addView(upBtn, lp(dp(42), dp(42)));

        // Breadcrumb scroll
        breadcrumbScroll = new ScrollView(c);
        breadcrumbScroll.setHorizontalScrollBarEnabled(false);
        // Actually use HorizontalScrollView
        HorizontalScrollView hsv = new HorizontalScrollView(c);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setFillViewport(true);
        breadcrumbContainer = new LinearLayout(c);
        breadcrumbContainer.setOrientation(LinearLayout.HORIZONTAL);
        breadcrumbContainer.setGravity(Gravity.CENTER_VERTICAL);
        breadcrumbContainer.setPadding(dp(4), 0, dp(4), 0);
        hsv.addView(breadcrumbContainer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams hsvLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        pathBar.addView(hsv, hsvLp);

        pathEdit = new EditText(c);
        pathEdit.setVisibility(View.GONE);
        pathEdit.setTextColor(ThemeManager.colorOnSurface(c));
        pathEdit.setTextSize(13);
        pathEdit.setSingleLine(true);
        pathEdit.setOnEditorActionListener((v, action, event) -> {
            navigateTo(pathEdit.getText().toString().trim(), true);
            pathEdit.setVisibility(View.GONE);
            breadcrumbContainer.getRootView().setVisibility(View.VISIBLE);
            return true;
        });
        pathBar.addView(pathEdit, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        Button pathModeBtn = iconBtn("✏️", 16);
        pathModeBtn.setOnClickListener(v -> togglePathEditMode());
        pathBar.addView(pathModeBtn, lp(dp(40), dp(40)));

        return pathBar;
    }

    private View buildSearchRow() {
        Context c = requireContext();
        searchRow = new LinearLayout(c);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setVisibility(View.GONE);
        searchRow.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        searchRow.setPadding(dp(8), dp(4), dp(8), dp(4));
        searchRow.setGravity(Gravity.CENTER_VERTICAL);

        EditText searchBar = new EditText(c);
        searchBar.setHint("搜索...");
        searchBar.setTextColor(ThemeManager.colorOnSurface(c));
        searchBar.setHintTextColor(ThemeManager.colorOnSurfaceVariant(c));
        searchBar.setTextSize(14);
        searchBar.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c2, int a) {}
            public void onTextChanged(CharSequence s, int st, int b, int c2) { filterSearch(s.toString()); }
            public void afterTextChanged(Editable s) {}
        });
        searchRow.addView(searchBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        CheckBox deepCb = new CheckBox(c);
        deepCb.setText("深度");
        deepCb.setTextColor(ThemeManager.colorOnSurface(c));
        deepCb.setOnCheckedChangeListener((btn, checked) -> {
            if (!TextUtils.isEmpty(searchBar.getText())) filterSearch(searchBar.getText().toString());
        });
        searchRow.addView(deepCb);

        Button closeSearch = iconBtn("✕", 16);
        closeSearch.setOnClickListener(v -> { searchRow.setVisibility(View.GONE); searchActive = false; reload(); });
        searchRow.addView(closeSearch, lp(dp(40), dp(40)));

        return searchRow;
    }

    private View buildFileList() {
        Context c = requireContext();
        FrameLayout frame = new FrameLayout(c);
        frame.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        emptyLbl = new TextView(c);
        emptyLbl.setText("此目录为空");
        emptyLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(c));
        emptyLbl.setGravity(Gravity.CENTER);
        emptyLbl.setTextSize(16);
        emptyLbl.setVisibility(View.GONE);
        frame.addView(emptyLbl, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        recycler = new RecyclerView(c);
        recycler.setLayoutManager(new LinearLayoutManager(c));
        adapter = new FileAdapter(c);
        adapter.setListener(this);
        recycler.setAdapter(adapter);
        frame.addView(recycler, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return frame;
    }

    private View buildStatusBar() {
        Context c = requireContext();
        statusLbl = new TextView(c);
        statusLbl.setTextSize(12);
        statusLbl.setTextColor(ThemeManager.colorOnSurfaceVariant(c));
        statusLbl.setPadding(dp(12), dp(4), dp(12), dp(4));
        statusLbl.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        return statusLbl;
    }

    private void buildSelectionBar() {
        Context c = requireContext();
        selBar = new LinearLayout(c);
        selBar.setOrientation(LinearLayout.HORIZONTAL);
        selBar.setBackgroundColor(ThemeManager.colorPrimaryContainer(c));
        selBar.setGravity(Gravity.CENTER_VERTICAL);
        selBar.setPadding(dp(8), 0, dp(8), 0);
        selBar.setMinimumHeight(dp(52));
        selBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        rootLayout.addView(selBar, barLp);

        selCountLbl = new TextView(c);
        selCountLbl.setText("0 项已选");
        selCountLbl.setTextColor(ThemeManager.colorPrimary(c));
        selCountLbl.setTextSize(14);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        selBar.addView(selCountLbl, slp);

        for (String[] btn : new String[][]{{"复制","copy"},{"剪切","cut"},{"删除","del"},{"更多","more"}}) {
            Button b = new Button(c);
            b.setText(btn[0]);
            b.setTag(btn[1]);
            b.setTextSize(13);
            b.setTextColor(ThemeManager.colorPrimary(c));
            b.setBackgroundColor(Color.TRANSPARENT);
            b.setOnClickListener(v -> onSelAction((String) v.getTag()));
            selBar.addView(b);
        }
    }

    private void buildFab() {
        Context c = requireContext();
        fabBtn = new Button(c);
        fabBtn.setText("+");
        fabBtn.setTextSize(26);
        fabBtn.setTextColor(ThemeManager.colorSurface(c));
        fabBtn.setBackgroundColor(ThemeManager.colorPrimary(c));
        int sz = dp(56);
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(sz, sz);
        flp.gravity = Gravity.BOTTOM | Gravity.END;
        flp.bottomMargin = dp(80);
        flp.rightMargin = dp(16);
        // We need a FrameLayout parent — re-wrap
        FrameLayout wrapper = new FrameLayout(c);
        wrapper.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Add FAB as overlay — add to activity window instead via callback
        fabBtn.setOnClickListener(v -> showNewMenu(fabBtn));
    }

    // ══════════════════════════════════════════════════════════════════════════
    // NAVIGATION
    // ══════════════════════════════════════════════════════════════════════════
    public void navigateTo(String path, boolean addToHistory) {
        File dir = new File(path);
        if (!dir.exists() || !dir.isDirectory()) {
            toast("路径不存在: " + path);
            return;
        }
        if (addToHistory && currentPath != null && !currentPath.equals(path)) {
            backStack.push(currentPath);
            fwdStack.clear();
        }
        currentPath = path;
        Prefs.addRecentPath(requireContext(), path);
        Prefs.saveLastPath(requireContext(), path);
        if (callback != null) callback.onPathChanged(path);
        if (extManager != null) extManager.fireHook(ExtensionManager.HOOK_DIR_CHANGE, path);
        updateBreadcrumb();
        reload();
    }

    private void goBack() {
        if (!backStack.isEmpty()) {
            fwdStack.push(currentPath);
            navigateTo(backStack.pop(), false);
        }
    }

    private void goForward() {
        if (!fwdStack.isEmpty()) navigateTo(fwdStack.pop(), false);
    }

    private void goUp() {
        File f = new File(currentPath);
        if (f.getParentFile() != null) navigateTo(f.getParent(), true);
    }

    public boolean onBackPressed() {
        if (isSelectMode) { exitSelectModeInternal(); return true; }
        if (searchActive) { toggleSearch(); return true; }
        if (!backStack.isEmpty()) { goBack(); return true; }
        return false;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // RELOAD / SORT / FILTER
    // ══════════════════════════════════════════════════════════════════════════
    private void reload() {
        executor.execute(() -> {
            List<File> files = FileUtils.listFiles(currentPath, Prefs.getShowHidden(requireContext()));
            List<FileItem> items = new ArrayList<>();
            for (File f : files) items.add(new FileItem(f));
            sortItems(items);
            new Handler(Looper.getMainLooper()).post(() -> {
                allEntries = items;
                displayedEntries = new ArrayList<>(items);
                adapter.setItems(displayedEntries);
                updateStatus();
                emptyLbl.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                recycler.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
                if (extManager != null) extManager.fireHook(ExtensionManager.HOOK_DIR_RELOAD, currentPath, items.size());
            });
        });
    }

    private void sortItems(List<FileItem> items) {
        int mode = Prefs.getSortMode(requireContext());
        boolean asc = Prefs.getSortAscending(requireContext());
        if (extManager != null) extManager.fireHook(ExtensionManager.HOOK_SORT_CHANGED, mode, asc);
        items.sort((a, b) -> {
            // Folders first
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            int cmp;
            switch (mode) {
                case 1: cmp = Long.compare(a.getSize(), b.getSize()); break;
                case 2: cmp = a.getExtension().compareTo(b.getExtension()); break;
                case 3: cmp = Long.compare(a.getLastModified(), b.getLastModified()); break;
                default: cmp = a.getName().compareToIgnoreCase(b.getName());
            }
            return asc ? cmp : -cmp;
        });
    }

    private void filterSearch(String query) {
        if (extManager != null && !query.isEmpty()) {
            extManager.fireHook(ExtensionManager.HOOK_SEARCH, query, currentPath);
        }
        if (query.isEmpty()) { displayedEntries = new ArrayList<>(allEntries); adapter.setItems(displayedEntries); return; }
        List<FileItem> filtered = new ArrayList<>();
        for (FileItem fi : allEntries) {
            if (fi.getName().toLowerCase().contains(query.toLowerCase())) filtered.add(fi);
        }
        adapter.setItems(filtered);
        if (extManager != null) extManager.fireHook(ExtensionManager.HOOK_SEARCH_RESULTS, query, filtered.size());
    }

    private void updateBreadcrumb() {
        breadcrumbContainer.removeAllViews();
        Context c = requireContext();
        String[] parts = currentPath.split("/");
        StringBuilder sb = new StringBuilder();
        // Root
        Button root = crumbBtn("/");
        root.setOnClickListener(v -> navigateTo("/", true));
        breadcrumbContainer.addView(root);
        for (String part : parts) {
            if (part.isEmpty()) continue;
            sb.append("/").append(part);
            String segment = sb.toString();
            TextView sep = new TextView(c);
            sep.setText(" › ");
            sep.setTextColor(ThemeManager.colorOnSurfaceVariant(c));
            sep.setTextSize(13);
            breadcrumbContainer.addView(sep);
            Button btn = crumbBtn(part);
            btn.setOnClickListener(v -> navigateTo(segment, true));
            breadcrumbContainer.addView(btn);
        }
    }

    private Button crumbBtn(String text) {
        Button b = new Button(requireContext());
        b.setText(text);
        b.setTextSize(13);
        b.setTextColor(ThemeManager.colorPrimary(requireContext()));
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setPadding(dp(4), 0, dp(4), 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    private void updateStatus() {
        int count = displayedEntries.size();
        int files = 0, dirs = 0;
        for (FileItem fi : displayedEntries) { if (fi.isDirectory()) dirs++; else files++; }
        statusLbl.setText(dirs + " 文件夹, " + files + " 文件  共 " + count + " 项");
    }

    // ══════════════════════════════════════════════════════════════════════════
    // ITEM CLICK
    // ══════════════════════════════════════════════════════════════════════════
    @Override
    public void onItemClick(FileItem item, int pos) {
        if (isSelectMode) {
            item.setSelected(!item.isSelected());
            adapter.notifyItemChanged(pos);
            updateSelBar();
            return;
        }
        if (item.isDirectory()) {
            navigateTo(item.getPath(), true);
        } else {
            openFile(item);
        }
    }

    @Override
    public void onItemLongClick(FileItem item, int pos) {
        if (!isSelectMode) enterSelectMode();
        item.setSelected(true);
        adapter.notifyItemChanged(pos);
        updateSelBar();
    }

    private void openFile(FileItem item) {
        Context c = requireContext();
        String ext = item.getExtension().toLowerCase();
        if (extManager != null) {
            extManager.fireHook(ExtensionManager.HOOK_FILE_OPEN, item.getPath());
            for (ExtensionManager.FileHandlerItem handler : extManager.getFileHandlers()) {
                for (String hExt : handler.extensions) {
                    if (ext.equalsIgnoreCase(hExt.replace(".", ""))) {
                        handler.callback.onHandle(item.getPath());
                        return;
                    }
                }
            }
        }
        if (item.getType() == FileItem.FileType.MODEL3D) {
            if (isSupportedModelExtension(ext)) {
                Intent i = new Intent(c, ModelViewerActivity.class);
                i.putExtra("path", item.getPath());
                startActivity(i);
            } else {
                toast("模型查看器暂不支持 ." + ext + " 格式");
            }
        } else if (FileUtils.isTextFile(item.getFile())) {
            Intent i = new Intent(c, CodeEditorActivity.class);
            i.putExtra("path", item.getPath());
            startActivity(i);
        } else if (item.getType() == FileItem.FileType.IMAGE) {
            Intent i = new Intent(c, ImageViewerActivity.class);
            i.putExtra("path", item.getPath());
            startActivity(i);
        } else if (ext.equals("so") || ext.equals("elf") || ext.equals("o") || ext.equals("dex")) {
            Intent i = new Intent(c, ElfViewerActivity.class);
            i.putExtra("path", item.getPath());
            startActivity(i);
        } else if (ext.equals("pixproj")) {
            Intent i = new Intent(c, PixelEditorActivity.class);
            i.putExtra("path", item.getPath());
            startActivity(i);
        } else if (item.getType() == FileItem.FileType.BINARY) {
            Intent i = new Intent(c, HexEditorActivity.class);
            i.putExtra("path", item.getPath());
            startActivity(i);
        } else if (ext.equals("apk")) {
            Intent i = new Intent(c, ApkToolActivity.class);
            i.putExtra("path", item.getPath());
            startActivity(i);
        } else if (ext.equals("zip") || ext.equals("jar") || ext.equals("aar")) {
            Intent i = new Intent(c, ZipToolActivity.class);
            i.putExtra("path", item.getPath());
            startActivity(i);
        } else if (item.getType() == FileItem.FileType.VIDEO || item.getType() == FileItem.FileType.AUDIO) {
            Intent i = new Intent(c, MediaPlayerActivity.class);
            i.putExtra("path", item.getPath());
            startActivity(i);
        } else if (ext.equals("html") || ext.equals("htm")) {
            Intent i = new Intent(c, BrowserActivity.class);
            i.putExtra("url", "file://" + item.getPath());
            startActivity(i);
        } else if (ext.equals("so") || ext.equals("elf") || ext.equals("o") || ext.equals("dex")) {
            Intent i = new Intent(c, ElfViewerActivity.class);
            i.putExtra("path", item.getPath());
            startActivity(i);
        } else {
            try {
                startActivity(FileUtils.openFileIntent(c, item.getFile()));
            } catch (Exception e) {
                Intent i = new Intent(c, HexEditorActivity.class);
                i.putExtra("path", item.getPath());
                startActivity(i);
                toast("已使用 Hex 编辑器打开");
            }
        }
    }

    private boolean isSupportedModelExtension(String ext) {
        switch (ext) {
            case "glb":
            case "gltf":
            case "xps":
            case "mesh":
            case "ascii":
                return true;
            default:
                return false;
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // CONTEXT MENU (long press)
    // ══════════════════════════════════════════════════════════════════════════
    private void showContextMenu(FileItem item) {
        PopupMenu menu = new PopupMenu(requireContext(), recycler);
        menu.getMenu().add(0, 0, 0, "📂 打开");
        menu.getMenu().add(0, 1, 0, "📋 复制");
        menu.getMenu().add(0, 2, 0, "✂️ 剪切");
        menu.getMenu().add(0, 3, 0, "✏️ 重命名");
        menu.getMenu().add(0, 4, 0, "🗑️ 删除");
        menu.getMenu().add(0, 5, 0, "ℹ️ 属性");
        if (!item.isDirectory()) {
            menu.getMenu().add(0, 6, 0, "🔗 分享");
            menu.getMenu().add(0, 7, 0, "🔬 Hex 查看");
            menu.getMenu().add(0, 8, 0, "💻 代码编辑器打开");
            menu.getMenu().add(0, 9, 0, "⚙️ Hex 编辑器打开");
        }
        List<ExtensionManager.ContextMenuItem> extItems = getAvailableExtensionItems(item);
        final int extBase = 1000;
        for (int i = 0; i < extItems.size(); i++) {
            menu.getMenu().add(0, extBase + i, 0, "🧩 " + extItems.get(i).label);
        }
        menu.setOnMenuItemClickListener(menuItem -> {
            int id = menuItem.getItemId();
            if (id >= extBase && id < extBase + extItems.size()) {
                runExtensionItem(extItems.get(id - extBase), item);
                return true;
            }
            switch (id) {
                case 0: openFile(item); break;
                case 1: clipboard = item.getFile(); clipIsCut = false; toast("已复制"); break;
                case 2: clipboard = item.getFile(); clipIsCut = true;  toast("已剪切"); break;
                case 3: showRenameDialog(item); break;
                case 4: confirmDelete(Collections.singletonList(item)); break;
                case 5: showProperties(item); break;
                case 6: shareFile(item); break;
                case 7: {
                    Intent i = new Intent(requireContext(), HexEditorActivity.class);
                    i.putExtra("path", item.getPath()); startActivity(i); break;
                }
                case 8: openWithCodeEditor(item); break;
                case 9: openWithHexEditor(item); break;
            }
            return true;
        });
        menu.show();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // FILE OPERATIONS
    // ══════════════════════════════════════════════════════════════════════════
    private void paste() {
        if (clipboard == null) { toast("剪贴板为空"); return; }
        executor.execute(() -> {
            File dst = new File(currentPath, clipboard.getName());
            String srcPath = clipboard.getAbsolutePath();
            boolean wasCut = clipIsCut;
            boolean ok = clipIsCut ? FileUtils.moveFile(clipboard, dst) : FileUtils.copyFile(clipboard, dst);
            if (ok && clipIsCut) clipboard = null;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (ok && extManager != null) {
                    extManager.fireHook(wasCut ? ExtensionManager.HOOK_FILE_MOVE : ExtensionManager.HOOK_FILE_COPY,
                            srcPath, dst.getAbsolutePath());
                    extManager.fireHook(ExtensionManager.HOOK_FILE_PASTE, currentPath, dst.getAbsolutePath());
                }
                toast(ok ? "操作成功" : "操作失败"); reload();
            });
        });
    }

    private void confirmDelete(List<FileItem> items) {
        new AlertDialog.Builder(requireContext())
            .setTitle("确认删除")
            .setMessage("删除 " + items.size() + " 个项目？此操作不可撤销。")
            .setPositiveButton("删除", (d, w) -> {
                executor.execute(() -> {
                    List<String> deleted = new ArrayList<>();
                    for (FileItem fi : items) {
                        String path = fi.getPath();
                        if (FileUtils.deleteRecursive(fi.getFile())) deleted.add(path);
                    }
                    new Handler(Looper.getMainLooper()).post(() -> {
                        if (extManager != null) for (String path : deleted) extManager.fireHook(ExtensionManager.HOOK_FILE_DELETED, path);
                        toast("已删除"); reload(); exitSelectModeInternal();
                    });
                });
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void showRenameDialog(FileItem item) {
        EditText et = new EditText(requireContext());
        et.setText(item.getName());
        et.selectAll();
        new AlertDialog.Builder(requireContext())
            .setTitle("重命名")
            .setView(et)
            .setPositiveButton("确定", (d, w) -> {
                String newName = et.getText().toString().trim();
                if (newName.isEmpty()) return;
                File newFile = new File(item.getFile().getParent(), newName);
                String oldPath = item.getPath();
                if (item.getFile().renameTo(newFile)) {
                    if (extManager != null) extManager.fireHook(ExtensionManager.HOOK_FILE_RENAMED, oldPath, newFile.getAbsolutePath());
                    toast("已重命名"); reload();
                }
                else toast("重命名失败");
            })
            .setNegativeButton("取消", null).show();
    }

    private void showNewMenu(View anchor) {
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        menu.getMenu().add(0, 0, 0, "📁 新建文件夹");
        menu.getMenu().add(0, 1, 0, "📄 新建文件");
        menu.getMenu().add(0, 2, 0, "📌 粘贴");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 0: showCreateDialog(true);  break;
                case 1: showCreateDialog(false); break;
                case 2: paste(); break;
            }
            return true;
        });
        menu.show();
    }

    private void showCreateDialog(boolean isDir) {
        EditText et = new EditText(requireContext());
        et.setHint(isDir ? "文件夹名称" : "文件名称");
        new AlertDialog.Builder(requireContext())
            .setTitle(isDir ? "新建文件夹" : "新建文件")
            .setView(et)
            .setPositiveButton("创建", (d, w) -> {
                String name = et.getText().toString().trim();
                if (name.isEmpty()) return;
                File f = new File(currentPath, name);
                boolean ok = isDir ? f.mkdirs() : createFile(f);
                if (ok) {
                    if (extManager != null) extManager.fireHook(ExtensionManager.HOOK_FILE_CREATED, f.getAbsolutePath());
                    toast("已创建"); reload();
                }
                else toast("创建失败");
            })
            .setNegativeButton("取消", null).show();
    }

    private boolean createFile(File f) {
        try { return f.createNewFile(); } catch (Exception e) { return false; }
    }

    private void showProperties(FileItem item) {
        if (extManager != null) extManager.fireHook(ExtensionManager.HOOK_FILE_PROPERTIES, item.getPath());
        android.content.Intent i = new android.content.Intent(requireContext(),
            com.filemanager.activities.FilePropertiesActivity.class);
        i.putExtra("path", item.getPath());
        startActivity(i);
    }



    private void shareFile(FileItem item) {
        try {
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType(FileUtils.getMimeType(item.getFile()));
            android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(
                    requireContext(), requireContext().getPackageName() + ".provider", item.getFile());
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, "分享文件"));
            if (extManager != null) extManager.fireHook(ExtensionManager.HOOK_FILE_SHARED, item.getPath());
        } catch (Exception e) { toast("分享失败"); }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // SELECTION MODE
    // ══════════════════════════════════════════════════════════════════════════
    private void enterSelectMode() {
        isSelectMode = true;
        selBar.setVisibility(View.VISIBLE);
        // Show checkboxes
        for (FileItem fi : displayedEntries) {
            View cb = recycler.findViewWithTag("check");
            if (cb != null) cb.setVisibility(View.VISIBLE);
        }
        adapter.setSelectionMode(true);
        updateSelBar();
    }

    private void exitSelectModeInternal() {
        isSelectMode = false;
        if (selBar != null) selBar.setVisibility(View.GONE);
        adapter.clearSelect();
        adapter.setSelectionMode(false);
        if (callback != null) callback.onSelectionChanged(0);
    }

    private void updateSelBar() {
        int count = adapter.selectedCount();
        selCountLbl.setText(count + " 项已选");
        if (callback != null) callback.onSelectionChanged(count);
        if (extManager != null) {
            List<String> paths = new ArrayList<>();
            for (FileItem fi : adapter.getSelectedItems()) paths.add(fi.getPath());
            extManager.fireHook(ExtensionManager.HOOK_SELECTION_CHANGED, (Object) paths.toArray(new String[0]));
        }
    }

    private void onSelAction(String action) {
        List<FileItem> sel = adapter.getSelectedItems();
        if (sel.isEmpty()) { toast("未选择任何项目"); return; }
        switch (action) {
            case "copy": clipboard = sel.get(0).getFile(); clipIsCut = false; toast("已复制 " + sel.size() + " 项"); exitSelectModeInternal(); break;
            case "cut":  clipboard = sel.get(0).getFile(); clipIsCut = true;  toast("已剪切 " + sel.size() + " 项"); exitSelectModeInternal(); break;
            case "del":  confirmDelete(sel); break;
            case "more": showBatchMoreMenu(sel); break;
        }
    }

    private void showBatchMoreMenu(List<FileItem> sel) {
        PopupMenu menu = new PopupMenu(requireContext(), selBar);
        menu.getMenu().add(0, 0, 0, "✅ 全选");
        menu.getMenu().add(0, 1, 0, "📦 压缩为ZIP");
        menu.getMenu().add(0, 2, 0, "ℹ️ 属性");
        menu.getMenu().add(0, 3, 0, "🧩 扩展");
        menu.getMenu().add(0, 4, 0, "💻 代码编辑器打开");
        menu.getMenu().add(0, 5, 0, "⚙️ Hex 编辑器打开");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 0: adapter.selectAll(); updateSelBar(); break;
                case 1: batchZip(sel); break;
                case 2: showSelectedProperties(sel); break;
                case 3: showSelectedExtensions(sel); break;
                case 4: showSelectedCodeEditor(sel); break;
                case 5: showSelectedHexEditor(sel); break;
            }
            return true;
        });
        menu.show();
    }

    private void showSelectedProperties(List<FileItem> sel) {
        if (sel.size() != 1) {
            toast("属性仅支持单个项目查看");
            return;
        }
        showProperties(sel.get(0));
    }

    private void showSelectedExtensions(List<FileItem> sel) {
        FileItem item = sel.get(0);
        List<ExtensionManager.ContextMenuItem> available = new ArrayList<>();
        for (ExtensionManager.ContextMenuItem extItem : getAvailableExtensionItems(item)) available.add(extItem);
        if (available.isEmpty()) {
            toast("没有可用于当前项目的扩展功能");
            return;
        }
        PopupMenu menu = new PopupMenu(requireContext(), selBar);
        for (int i = 0; i < available.size(); i++) {
            ExtensionManager.ContextMenuItem extItem = available.get(i);
            menu.getMenu().add(0, i, 0, "🧩 " + extItem.label);
        }
        menu.setOnMenuItemClickListener(menuItem -> {
            int idx = menuItem.getItemId();
            if (idx >= 0 && idx < available.size()) {
                for (FileItem selected : sel) {
                    runExtensionItem(available.get(idx), selected);
                }
            }
            return true;
        });
        menu.show();
    }

    private List<ExtensionManager.ContextMenuItem> getAvailableExtensionItems(FileItem item) {
        List<ExtensionManager.ContextMenuItem> available = new ArrayList<>();
        if (extManager == null || item == null) return available;
        extManager.fireHook(ExtensionManager.HOOK_CONTEXT_MENU, item.getPath(), item.isDirectory());
        for (ExtensionManager.ContextMenuItem extItem : extManager.getContextMenuItems()) {
            try {
                if (extItem.condition == null || extItem.condition.check(item.getPath(), item.isDirectory())) {
                    available.add(extItem);
                }
            } catch (Exception ignored) {}
        }
        return available;
    }

    private void runExtensionItem(ExtensionManager.ContextMenuItem extItem, FileItem item) {
        try {
            extItem.callback.onSelected(item.getPath(), item.isDirectory());
        } catch (Exception e) {
            toast("扩展执行失败");
        }
    }

    private void showSelectedCodeEditor(List<FileItem> sel) {
        if (sel.size() != 1) {
            toast("代码编辑器当前仅支持单个项目");
            return;
        }
        openWithCodeEditor(sel.get(0));
    }

    private void showSelectedHexEditor(List<FileItem> sel) {
        if (sel.size() != 1) {
            toast("Hex 编辑器当前仅支持单个项目");
            return;
        }
        openWithHexEditor(sel.get(0));
    }

    private void openWithCodeEditor(FileItem item) {
        if (item == null || item.isDirectory()) {
            toast("文件夹不能使用代码编辑器打开");
            return;
        }
        Intent i = new Intent(requireContext(), CodeEditorActivity.class);
        i.putExtra("path", item.getPath());
        startActivity(i);
    }

    private void openWithHexEditor(FileItem item) {
        if (item == null || item.isDirectory()) {
            toast("文件夹不能使用 Hex 编辑器打开");
            return;
        }
        Intent i = new Intent(requireContext(), HexEditorActivity.class);
        i.putExtra("path", item.getPath());
        startActivity(i);
    }

    private void batchZip(List<FileItem> sel) {
        EditText et = new EditText(requireContext());
        et.setHint("archive.zip");
        new AlertDialog.Builder(requireContext())
            .setTitle("压缩文件名")
            .setView(et)
            .setPositiveButton("压缩", (d, w) -> {
                String name = et.getText().toString().trim();
                if (name.isEmpty()) name = "archive.zip";
                final String fname = name.endsWith(".zip") ? name : name + ".zip";
                File dest = new File(currentPath, fname);
                List<File> files = new ArrayList<>();
                for (FileItem fi : sel) files.add(fi.getFile());
                executor.execute(() -> {
                    try {
                        FileUtils.createZip(files, dest, currentPath);
                        new Handler(Looper.getMainLooper()).post(() -> {
                            if (extManager != null) extManager.fireHook(ExtensionManager.HOOK_ARCHIVE_CREATED, dest.getAbsolutePath(), files.size());
                            toast("压缩完成: " + fname); reload(); exitSelectModeInternal();
                        });
                    } catch (Exception e) {
                        new Handler(Looper.getMainLooper()).post(() -> toast("压缩失败: " + e.getMessage()));
                    }
                });
            })
            .setNegativeButton("取消", null).show();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // OVERFLOW MENU
    // ══════════════════════════════════════════════════════════════════════════
    private void showSortMenu(View anchor) {
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        menu.getMenu().add(0, 0, 0, "按名称");
        menu.getMenu().add(0, 1, 0, "按大小");
        menu.getMenu().add(0, 2, 0, "按类型");
        menu.getMenu().add(0, 3, 0, "按时间");
        menu.getMenu().add(0, 10, 0, Prefs.getSortAscending(requireContext()) ? "✓ 升序" : "升序");
        menu.getMenu().add(0, 11, 0, "显示隐藏文件");
        menu.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id < 10) { Prefs.setSortMode(requireContext(), id); reload(); }
            else if (id == 10) { Prefs.setSortAscending(requireContext(), !Prefs.getSortAscending(requireContext())); reload(); }
            else if (id == 11) { Prefs.setShowHidden(requireContext(), !Prefs.getShowHidden(requireContext())); reload(); }
            return true;
        });
        menu.show();
    }

    private void showOverflowMenu(View anchor) {
        if (extManager != null) extManager.fireHook(ExtensionManager.HOOK_TOOL_MENU_OPEN, currentPath);
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        menu.getMenu().add(0, 0, 0, "📁 新建文件夹");
        menu.getMenu().add(0, 1, 0, "📄 新建文件");
        menu.getMenu().add(0, 2, 0, "✅ 全选");
        menu.getMenu().add(0, 3, 0, "📌 粘贴");
        menu.getMenu().add(0, 4, 0, "💾 存储信息");
        menu.getMenu().add(0, 5, 0, "🔖 收藏此目录");
        menu.getMenu().add(0, 6, 0, "🌗 切换主题");
        menu.getMenu().add(0, 7, 0, "⚙️ 设置");
        menu.getMenu().add(0, 8, 0, "🧩 扩展系统");
        List<ExtensionManager.ToolbarItem> toolbarItems = extManager != null
                ? new ArrayList<>(extManager.getToolbarItems()) : new ArrayList<>();
        List<ExtensionManager.ExtensionPage> pages = extManager != null
                ? new ArrayList<>(extManager.getExtensionPages()) : new ArrayList<>();
        toolbarItems.removeIf(item -> isDuplicatePageShortcut(item, pages));
        int toolbarBase = 2000;
        int pageBase = 3000;
        for (int i = 0; i < toolbarItems.size(); i++) {
            ExtensionManager.ToolbarItem tb = toolbarItems.get(i);
            menu.getMenu().add(0, toolbarBase + i, 0, "🧩 " + (tb.icon == null ? "" : tb.icon + " ") + tb.label);
        }
        for (int i = 0; i < pages.size(); i++) {
            menu.getMenu().add(0, pageBase + i, 0, "🖥️ " + pages.get(i).title);
        }
        menu.setOnMenuItemClickListener(item -> {
            Context c = requireContext();
            int id = item.getItemId();
            if (id >= toolbarBase && id < toolbarBase + toolbarItems.size()) {
                toolbarItems.get(id - toolbarBase).callback.run();
                return true;
            }
            if (id >= pageBase && id < pageBase + pages.size()) {
                Intent i = new Intent(c, ExtensionPageActivity.class);
                i.putExtra("ext_id", pages.get(id - pageBase).extId);
                startActivity(i);
                return true;
            }
            switch (id) {
                case 0: showCreateDialog(true);  break;
                case 1: showCreateDialog(false); break;
                case 2: enterSelectMode(); adapter.selectAll(); updateSelBar(); break;
                case 3: paste(); break;
                case 4: startActivity(new Intent(c, StorageAnalyzerActivity.class)); break;
                case 5: Prefs.addBookmark(c, currentPath); toast("已收藏"); break;
                case 6: ThemeManager.toggle(c); requireActivity().recreate(); break;
                case 7: startActivity(new Intent(c, com.filemanager.activities.SettingsActivity.class)); break;
                case 8: startActivity(new Intent(c, com.filemanager.activities.ExtensionPanelActivity.class)); break;
            }
            return true;
        });
        menu.show();
    }

    private boolean isDuplicatePageShortcut(ExtensionManager.ToolbarItem item,
                                            List<ExtensionManager.ExtensionPage> pages) {
        if (item == null || item.extId == null) return false;
        for (ExtensionManager.ExtensionPage page : pages) {
            if (!item.extId.equals(page.extId)) continue;
            String label = normalizeExtensionMenuText(item.label);
            String title = normalizeExtensionMenuText(page.title);
            if (label.isEmpty() || title.isEmpty()) return false;
            if (label.equals(title) || label.contains(title) || title.contains(label)) return true;
            if (label.contains("打开") && (label.contains("界面") || label.contains("页面"))) return true;
            if (label.contains("查看") && title.length() >= 2 && label.contains(title.substring(0, 2))) return true;
        }
        return false;
    }

    private String normalizeExtensionMenuText(String text) {
        return text == null ? "" : text.replaceAll("[^\\p{IsHan}A-Za-z0-9]", "");
    }

    // ══════════════════════════════════════════════════════════════════════════
    // HELPERS
    // ══════════════════════════════════════════════════════════════════════════
    private void toggleSearch() {
        // Quick picker: local search or global search
        if (!searchActive) {
            new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle("搜索")
                .setItems(new String[]{"🔍 当前目录搜索", "🌐 全局搜索"}, (d, w) -> {
                    if (w == 0) {
                        searchActive = true;
                        searchRow.setVisibility(View.VISIBLE);
                    } else {
                        android.content.Intent i = new android.content.Intent(requireContext(),
                            com.filemanager.activities.GlobalSearchActivity.class);
                        i.putExtra("root", currentPath);
                        startActivity(i);
                    }
                })
                .show();
        } else {
            searchActive = false;
            searchRow.setVisibility(View.GONE);
            reload();
        }
    }

    private void togglePathEditMode() {
        boolean editing = pathEdit.getVisibility() == View.VISIBLE;
        if (editing) {
            pathEdit.setVisibility(View.GONE);
            breadcrumbContainer.setVisibility(View.VISIBLE);
        } else {
            pathEdit.setText(currentPath);
            pathEdit.setVisibility(View.VISIBLE);
            breadcrumbContainer.setVisibility(View.GONE);
            pathEdit.requestFocus();
        }
    }

    private void cycleViewMode() {
        int mode = (Prefs.getViewMode(requireContext()) + 1) % 3;
        Prefs.setViewMode(requireContext(), mode);
        adapter.setViewMode(mode);
        if (extManager != null) extManager.fireHook(ExtensionManager.HOOK_VIEW_MODE_CHANGED, mode);
        if (mode == FileAdapter.MODE_GRID)
            recycler.setLayoutManager(new GridLayoutManager(requireContext(), 4));
        else
            recycler.setLayoutManager(new LinearLayoutManager(requireContext()));
    }

    private Button iconBtn(String text, int sizeSp) {
        Button b = new Button(requireContext());
        b.setText(text);
        b.setTextSize(sizeSp);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setTextColor(ThemeManager.colorOnSurface(requireContext()));
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    private void toast(String msg) {
        Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show();
    }

    private int dp(int val) {
        return Math.round(val * getResources().getDisplayMetrics().density);
    }

    private LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    public String getCurrentPath()   { return currentPath; }
    public void refreshDir()         { reload(); }
    public java.util.List<com.filemanager.models.FileItem> getSelectedItems() { return adapter.getSelectedItems(); }
    public void exitSelectMode() { exitSelectModeInternal(); }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (extManager != null) extManager.setHost(null);
        executor.shutdownNow();
    }
}
