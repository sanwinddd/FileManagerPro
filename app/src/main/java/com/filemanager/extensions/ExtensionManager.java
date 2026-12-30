package com.filemanager.extensions;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.filemanager.utils.FileUtils;
import com.filemanager.utils.Prefs;
import com.google.gson.*;
import com.google.gson.reflect.TypeToken;

import org.json.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * ExtensionManager — Java插件系统 (对应 Godot ExtensionManager.gd)
 * 支持: 30+ 钩子 | 80+ API | 上下文菜单注册 | 工具栏注册 | 文件处理器 | 定时器
 */
public class ExtensionManager {

    private static ExtensionManager instance;
    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Gson gson = new Gson();

    // Extension registry
    private final List<Extension> extensions = new ArrayList<>();
    // Hook listeners: hookName -> [ExtensionHook]
    private final Map<String, List<ExtensionHook>> hooks = new HashMap<>();
    // Context menu extra items registered by extensions
    private final List<ContextMenuItem> contextMenuItems = new ArrayList<>();
    // Toolbar buttons registered by extensions
    private final List<ToolbarItem> toolbarItems = new ArrayList<>();
    // File handlers registered by extensions
    private final List<FileHandlerItem> fileHandlers = new ArrayList<>();
    // Extension output log
    private final List<LogEntry> logBuffer = new ArrayList<>();
    // Extension settings cache: extId -> {key -> value}
    private final Map<String, Map<String, Object>> settingsCache = new HashMap<>();
    // JavaScript runtimes: extId -> hidden WebView runtime
    private final Map<String, WebView> jsRuntimes = new HashMap<>();
    // Extension pages registered by scripts
    private final List<ExtensionPage> extensionPages = new ArrayList<>();
    // Timers: timerId -> {runnable, intervalMs}
    private final Map<String, ScheduledFuture<?>> timers = new HashMap<>();
    private final ScheduledExecutorService timerExecutor = Executors.newScheduledThreadPool(4);
    // Broadcast bus: channel -> list of listeners
    private final Map<String, List<BroadcastListener>> broadcastListeners = new HashMap<>();
    // In-memory key-value cache: key -> CacheEntry
    private final Map<String, CacheEntry> cache = new HashMap<>();

    // Tick timer (every 5 seconds)
    private static final long TICK_MS = 5000;
    private long tickElapsed = 0;
    private long lastTickTime = 0;

    // Directories
    private File extensionsDir;
    private File settingsDir;

    // Global observer (for UI updates)
    private ExtensionObserver observer;
    private ExtensionHost host;

    // ── Hook names ─────────────────────────────────────────────────────────────
    public static final String HOOK_FILE_OPEN        = "on_file_open";
    public static final String HOOK_FILE_SAVE        = "on_file_save";
    public static final String HOOK_FILE_CREATED     = "on_file_created";
    public static final String HOOK_FILE_DELETED     = "on_file_deleted";
    public static final String HOOK_FILE_RENAMED     = "on_file_renamed";
    public static final String HOOK_FILE_COPY        = "on_file_copy";
    public static final String HOOK_FILE_MOVE        = "on_file_move";
    public static final String HOOK_FILE_PASTE       = "on_file_paste";
    public static final String HOOK_FILE_SHARED      = "on_file_shared";
    public static final String HOOK_FILE_PROPERTIES  = "on_file_properties";
    public static final String HOOK_ARCHIVE_CREATED  = "on_archive_created";
    public static final String HOOK_DIR_CHANGE       = "on_dir_change";
    public static final String HOOK_DIR_RELOAD       = "on_dir_reload";
    public static final String HOOK_SEARCH           = "on_search";
    public static final String HOOK_SEARCH_RESULTS   = "on_search_results";
    public static final String HOOK_SELECTION_CHANGED= "on_selection_changed";
    public static final String HOOK_VIEW_MODE_CHANGED= "on_view_mode_changed";
    public static final String HOOK_CONTEXT_MENU     = "on_context_menu";
    public static final String HOOK_TOOL_MENU_OPEN   = "on_tool_menu_open";
    public static final String HOOK_APP_READY        = "on_app_ready";
    public static final String HOOK_APP_PAUSE        = "on_app_pause";
    public static final String HOOK_APP_RESUME       = "on_app_resume";
    public static final String HOOK_APP_STOP         = "on_app_stop";
    public static final String HOOK_APP_DESTROY      = "on_app_destroy";
    public static final String HOOK_PERIODIC_TICK    = "on_periodic_tick";
    public static final String HOOK_THEME_CHANGED    = "on_theme_changed";
    public static final String HOOK_EDITOR_READY     = "on_editor_ready";
    public static final String HOOK_EDITOR_CLOSED    = "on_editor_closed";
    public static final String HOOK_EDITOR_SAVED     = "on_editor_saved";
    public static final String HOOK_TERMINAL_CMD     = "on_terminal_command";
    public static final String HOOK_OPEN_3D          = "on_open_3d_viewer";
    public static final String HOOK_SORT_CHANGED     = "on_sort_changed";
    public static final String HOOK_BROADCAST        = "on_broadcast";
    public static final String HOOK_EXT_INSTALLED    = "on_extension_installed";
    public static final String HOOK_EXT_UNINSTALLED  = "on_extension_uninstalled";

    // ══════════════════════════════════════════════════════════════════════════
    // SINGLETON
    // ══════════════════════════════════════════════════════════════════════════
    private ExtensionManager(Context ctx) {
        this.appContext = ctx.getApplicationContext();
        ensureDirs();
        loadManifest();
        installBundledExtensionsIfNeeded();
        loadEnabledExtensions();
        startTickTimer();
    }

    public static synchronized ExtensionManager getInstance(Context ctx) {
        if (instance == null) instance = new ExtensionManager(ctx);
        return instance;
    }

    public void setObserver(ExtensionObserver obs) { this.observer = obs; }
    public void setHost(ExtensionHost host) { this.host = host; }

    // ── Directory setup ────────────────────────────────────────────────────────
    private void ensureDirs() {
        extensionsDir = new File(appContext.getFilesDir(), "extensions");
        settingsDir   = new File(appContext.getFilesDir(), "extensions/settings");
        extensionsDir.mkdirs();
        settingsDir.mkdirs();
    }

    private void installBundledExtensionsIfNeeded() {
        File marker = new File(extensionsDir, ".bundled_v3");
        if (marker.exists()) return;
        try {
            String[] names = appContext.getAssets().list("extensions");
            if (names == null) return;
            for (String name : names) {
                if (!name.endsWith(".js")) continue;
                File dest = new File(extensionsDir, name);
                try (InputStream in = appContext.getAssets().open("extensions/" + name);
                     OutputStream out = new FileOutputStream(dest)) {
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
                }
                String script = FileUtils.readText(dest);
                ExtensionMeta meta = parseMetaFromScript(script);
                Extension existing = findExt(meta.id);
                if (existing == null) {
                    extensions.add(new Extension(meta.id, meta.name, meta.version,
                            meta.description, meta.author, meta.icon, dest.getName(), true, meta.settingsSchemaJson));
                } else {
                    existing.name = meta.name;
                    existing.version = meta.version;
                    existing.description = meta.description;
                    existing.author = meta.author;
                    existing.icon = meta.icon;
                    existing.file = dest.getName();
                    existing.settingsSchemaJson = meta.settingsSchemaJson;
                }
            }
            FileUtils.writeText(marker, "ok");
            saveManifest();
        } catch (Exception e) {
            log("system", "导入内置扩展失败: " + e.getMessage(), "#FF5555");
        }
    }

    // ── Manifest ───────────────────────────────────────────────────────────────
    private void loadManifest() {
        File manifest = new File(extensionsDir, "manifest.json");
        if (!manifest.exists()) { saveManifest(); return; }
        try {
            String json = FileUtils.readText(manifest);
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                Extension ext = new Extension(
                    obj.getString("id"),
                    obj.getString("name"),
                    obj.optString("version","1.0"),
                    obj.optString("description",""),
                    obj.optString("author",""),
                    obj.optString("icon","🧩"),
                    obj.optString("file",""),
                    obj.optBoolean("enabled", true),
                    obj.optString("settingsSchema", "[]")
                );
                extensions.add(ext);
            }
        } catch (Exception e) {
            log("system", "加载 manifest 失败: " + e.getMessage(), "#FF5555");
        }
    }

    private void saveManifest() {
        try {
            JSONArray arr = new JSONArray();
            for (Extension ext : extensions) {
                JSONObject obj = new JSONObject();
                obj.put("id", ext.id); obj.put("name", ext.name);
                obj.put("version", ext.version); obj.put("description", ext.description);
                obj.put("author", ext.author); obj.put("icon", ext.icon);
                obj.put("file", ext.file); obj.put("enabled", ext.enabled);
                obj.put("settingsSchema", ext.settingsSchemaJson);
                arr.put(obj);
            }
            FileUtils.writeText(new File(extensionsDir, "manifest.json"), arr.toString(2));
        } catch (Exception e) {
            log("system", "保存 manifest 失败: " + e.getMessage(), "#FF5555");
        }
    }

    private void loadEnabledExtensions() {
        for (Extension ext : new ArrayList<>(extensions)) {
            if (ext.enabled) loadExtensionFile(ext);
        }
        fireHook(HOOK_APP_READY);
    }

    // ══════════════════════════════════════════════════════════════════════════
    // EXTENSION LIFECYCLE
    // ══════════════════════════════════════════════════════════════════════════
    public List<Extension> getExtensions() { return Collections.unmodifiableList(extensions); }

    /** Install a new extension from a .js file */
    public void installExtension(File sourceFile, InstallCallback callback) {
        executor.execute(() -> {
            try {
                // Read script to extract metadata
                String script = FileUtils.readText(sourceFile);
                ExtensionMeta meta = parseMetaFromScript(script);

                // Copy to extensions dir
                File dest = new File(extensionsDir, meta.id + ".js");
                FileUtils.copyFile(sourceFile, dest);

                Extension ext = new Extension(meta.id, meta.name, meta.version,
                        meta.description, meta.author, meta.icon, dest.getName(), true, meta.settingsSchemaJson);
                synchronized (extensions) {
                    removeExtensionRecords(meta.id);
                    extensions.add(ext);
                }
                saveManifest();
                loadExtensionHooks(ext, script);
                fireHook(HOOK_EXT_INSTALLED, ext.id);

                mainHandler.post(() -> {
                    if (observer != null) observer.onExtensionsChanged();
                    if (callback != null) callback.onSuccess(ext);
                    log("system", "✅ 已安装扩展: " + ext.name, "#6DD58C");
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (callback != null) callback.onError(e.getMessage());
                    log("system", "❌ 安装失败: " + e.getMessage(), "#FF5555");
                });
            }
        });
    }

    /** Toggle extension enabled/disabled */
    public void setEnabled(String extId, boolean enabled) {
        synchronized (extensions) {
            for (Extension ext : extensions) {
                if (ext.id.equals(extId)) {
                    ext.enabled = enabled;
                    if (enabled) loadExtensionFile(ext);
                    else         unloadExtension(extId);
                    break;
                }
            }
        }
        saveManifest();
        if (observer != null) observer.onExtensionsChanged();
    }

    /** Remove an extension */
    public void removeExtension(String extId) {
        synchronized (extensions) {
            extensions.removeIf(e -> e.id.equals(extId));
            File f = new File(extensionsDir, extId + ".js");
            if (f.exists()) f.delete();
        }
        unloadExtension(extId);
        saveManifest();
        fireHook(HOOK_EXT_UNINSTALLED, extId);
        if (observer != null) observer.onExtensionsChanged();
    }

    private void loadExtensionFile(Extension ext) {
        try {
            File f = new File(extensionsDir, ext.file);
            if (!f.exists()) return;
            String script = FileUtils.readText(f);
            ExtensionMeta meta = parseMetaFromScript(script);
            if (meta.settingsSchemaJson != null && !"[]".equals(meta.settingsSchemaJson)) {
                ext.settingsSchemaJson = meta.settingsSchemaJson;
                saveManifest();
            }
            loadExtensionHooks(ext, script);
            log(ext.id, "扩展已启用", "#6DD58C");
        } catch (Exception e) {
            log(ext.id, "加载失败: " + e.getMessage(), "#FF5555");
        }
    }

    private void loadExtensionHooks(Extension ext, String script) {
        unloadExtension(ext.id);
        // Parse hook declarations from script comments: // @hook on_file_open
        for (String line : script.split("\n")) {
            line = line.trim();
            if (line.startsWith("// @hook ")) {
                String hookName = line.substring(9).trim();
                registerHookInternal(ext.id, hookName, script);
            }
            // Also detect function on_xxx declarations
            if (line.startsWith("function on_") || line.startsWith("on_")) {
                int paren = line.indexOf('(');
                if (paren > 0) {
                    String fname = line.startsWith("function ") ? line.substring(9, paren) : line.substring(0, paren);
                    if (isHookName(fname)) registerHookInternal(ext.id, fname, script);
                }
            }
        }
        startJsRuntime(ext, script);
    }

    private void registerHookInternal(String extId, String hookName, String script) {
        hooks.computeIfAbsent(hookName, k -> new ArrayList<>())
             .removeIf(h -> h.extId.equals(extId));
        hooks.computeIfAbsent(hookName, k -> new ArrayList<>())
             .add(new ExtensionHook(extId, hookName, script));
    }

    private void unloadExtension(String extId) {
        for (List<ExtensionHook> list : hooks.values()) list.removeIf(h -> h.extId.equals(extId));
        contextMenuItems.removeIf(i -> i.extId.equals(extId));
        toolbarItems.removeIf(i -> i.extId.equals(extId));
        fileHandlers.removeIf(i -> i.extId.equals(extId));
        extensionPages.removeIf(i -> i.extId.equals(extId));
        for (Iterator<Map.Entry<String, ScheduledFuture<?>>> it = timers.entrySet().iterator(); it.hasNext();) {
            Map.Entry<String, ScheduledFuture<?>> entry = it.next();
            if (entry.getKey().startsWith(extId + "_")) {
                if (!entry.getValue().isDone()) entry.getValue().cancel(false);
                it.remove();
            }
        }
        WebView runtime = jsRuntimes.remove(extId);
        if (runtime != null) mainHandler.post(runtime::destroy);
    }

    private void removeExtensionRecords(String extId) {
        extensions.removeIf(e -> e.id.equals(extId));
        unloadExtension(extId);
    }

    private boolean isHookName(String name) {
        return name.startsWith("on_file_") || name.startsWith("on_dir_") ||
               name.startsWith("on_app_") || name.startsWith("on_editor_") ||
               name.startsWith("on_terminal_") || name.startsWith("on_selection_") ||
               name.startsWith("on_context_") || name.startsWith("on_search") ||
               name.startsWith("on_view_") || name.startsWith("on_tool_") ||
               name.startsWith("on_periodic_") || name.startsWith("on_theme_") ||
               name.startsWith("on_broadcast") || name.startsWith("on_sort_") ||
               name.startsWith("on_archive_") ||
               name.startsWith("on_open_3d");
    }

    // ── Metadata parser ────────────────────────────────────────────────────────
    private ExtensionMeta parseMetaFromScript(String script) {
        ExtensionMeta meta = new ExtensionMeta();
        // Look for JSON comment block: /* { "name": "...", ... } */
        int start = findJsonMetaCommentStart(script);
        int end = start >= 0 ? script.indexOf("*/", start) : -1;
        if (start >= 0 && end > start) {
            try {
                String json = script.substring(start+2, end).trim();
                JSONObject obj = new JSONObject(json);
                meta.id          = obj.optString("id", "ext_" + System.currentTimeMillis());
                meta.name        = obj.optString("name", "Unknown Extension");
                meta.version     = obj.optString("version", "1.0");
                meta.description = obj.optString("description", "");
                meta.author      = obj.optString("author", "");
                meta.icon        = obj.optString("icon", "🧩");
                meta.settingsSchemaJson = obj.optJSONArray("settings") != null
                        ? obj.optJSONArray("settings").toString()
                        : obj.optString("settingsSchema", "[]");
                return meta;
            } catch (Exception ignored) {}
        }
        // Fallback: extract from comments
        meta.id = "ext_" + System.currentTimeMillis();
        for (String line : script.split("\n")) {
            line = line.trim();
            if (line.startsWith("// @name "))        meta.name = line.substring(9).trim();
            else if (line.startsWith("// @version ")) meta.version = line.substring(12).trim();
            else if (line.startsWith("// @author "))  meta.author = line.substring(10).trim();
            else if (line.startsWith("// @desc "))    meta.description = line.substring(9).trim();
            else if (line.startsWith("// @id "))      meta.id = line.substring(7).trim();
            else if (line.startsWith("// @icon "))    meta.icon = line.substring(9).trim();
        }
        if (meta.name.isEmpty()) meta.name = "Extension_" + meta.id.substring(0, 6);
        return meta;
    }

    private int findJsonMetaCommentStart(String script) {
        int start = script.indexOf("/*");
        while (start >= 0) {
            int end = script.indexOf("*/", start + 2);
            if (end > start && script.substring(start + 2, end).trim().startsWith("{")) {
                return start;
            }
            start = script.indexOf("/*", start + 2);
        }
        return -1;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // HOOK FIRING
    // ══════════════════════════════════════════════════════════════════════════
    public void fireHook(String hookName, Object... args) {
        List<ExtensionHook> hookList = hooks.get(hookName);
        if (hookList == null || hookList.isEmpty()) return;
        for (ExtensionHook hook : new ArrayList<>(hookList)) {
            Extension ext = findExt(hook.extId);
            if (ext == null || !ext.enabled) continue;
            executor.execute(() -> {
                try {
                    executeHook(hook, args);
                } catch (Exception e) {
                    log(hook.extId, "钩子 " + hookName + " 执行错误: " + e.getMessage(), "#FF5555");
                }
            });
        }
    }

    /** Execute hook - interprets basic JS-like extension scripts via Rhino (if available) or fallback */
    private void executeHook(ExtensionHook hook, Object... args) {
        log(hook.extId, "🔔 " + hook.hookName + "(" + argsToString(args) + ")", "#80CBC4");
        executeJsFunction(hook.extId, hook.hookName, args);
    }

    private void startJsRuntime(Extension ext, String script) {
        mainHandler.post(() -> {
            try {
                WebView runtime = new WebView(appContext);
                runtime.getSettings().setJavaScriptEnabled(true);
                runtime.addJavascriptInterface(new JsApiBridge(ext.id), "ExtNative");
                runtime.setWebViewClient(new WebViewClient() {
                    @Override public void onPageFinished(WebView view, String url) {
                        jsRuntimes.put(ext.id, view);
                        executeJsFunction(ext.id, "on_extension_enabled");
                    }
                });
                runtime.loadDataWithBaseURL("file://" + extensionsDir.getAbsolutePath() + "/",
                        "<!doctype html><html><body><script>"
                                + buildJsShim(ext.id)
                                + "\n</script><script>\n"
                                + script
                                + "\n</script></body></html>",
                        "text/html", "UTF-8", null);
            } catch (Exception e) {
                log(ext.id, "JS 运行环境启动失败: " + e.getMessage(), "#FF5555");
            }
        });
    }

    private String buildJsShim(String extId) {
        return "var __extId=" + gson.toJson(extId) + ";"
                + "var __callbacks={};var __cbSeq=1;"
                + "function __cb(fn){if(typeof fn==='function'){var id='cb_'+(__cbSeq++);__callbacks[id]=fn;return id;}return fn||'';}"
                + "function __call(id,args){if(__callbacks[id]){return __callbacks[id].apply(null,args||[]);}if(typeof window[id]==='function'){return window[id].apply(null,args||[]);}return null;}"
                + "var ExtAPI={"
                + "read_file:function(p){return ExtNative.read_file(p);},"
                + "write_file:function(p,t){return ExtNative.write_file(p,String(t));},"
                + "list_dir:function(p){try{return JSON.parse(ExtNative.list_dir(p));}catch(e){return[];}},"
                + "file_exists:function(p){return ExtNative.file_exists(p);},"
                + "delete_file:function(p){return ExtNative.delete_file(p);},"
                + "make_dir:function(p){return ExtNative.make_dir(p);},"
                + "file_size:function(p){return ExtNative.file_size(p);},"
                + "file_ext:function(p){return ExtNative.file_ext(p);},"
                + "is_dir:function(p){return ExtNative.is_dir(p);},"
                + "last_modified:function(p){return ExtNative.last_modified(p);},"
                + "abs_path:function(p){return ExtNative.abs_path(p);},"
                + "dir_size:function(p){return ExtNative.dir_size(p);},"
                + "format_size:function(n){return ExtNative.format_size(Number(n||0));},"
                + "file_info:function(p){try{return JSON.parse(ExtNative.file_info(p));}catch(e){return{};}},"
                + "search_files:function(dir,q,recursive,limit){try{return JSON.parse(ExtNative.search_files(dir,q,!!recursive,Number(limit||0)));}catch(e){return[];}},"
                + "file_name:function(p){return ExtNative.file_name(p);},"
                + "parent_dir:function(p){return ExtNative.parent_dir(p);},"
                + "copy_file:function(a,b){return ExtNative.copy_file(a,b);},"
                + "move_file:function(a,b){return ExtNative.move_file(a,b);},"
                + "get_storage_root:function(){return ExtNative.get_storage_root();},"
                + "get_app_info:function(){try{return JSON.parse(ExtNative.get_app_info());}catch(e){return{};}},"
                + "show_toast:function(m,d){ExtNative.show_toast(String(m),Number(d||1.5));},"
                + "show_dialog:function(t,m){ExtNative.show_dialog(String(t),String(m));},"
                + "log:function(id,t,c){ExtNative.log(id||__extId,String(t),c||'#E6E1E5');},"
                + "register_context_menu:function(label,handler,cond){ExtNative.register_context_menu(String(label),__cb(handler),__cb(cond));},"
                + "register_toolbar:function(label,icon,handler){ExtNative.register_toolbar(String(label),String(icon||''),__cb(handler));},"
                + "register_file_handler:function(exts,handler){ExtNative.register_file_handler(JSON.stringify(exts||[]),__cb(handler));},"
                + "register_page:function(title,render){ExtNative.register_page(String(title),__cb(render));},"
                + "open_page:function(){ExtNative.open_page();},"
                + "navigate:function(p){ExtNative.navigate(String(p));},"
                + "get_setting:function(id,k,d){var v=ExtNative.get_setting(id||__extId,String(k),JSON.stringify(d));try{return JSON.parse(v);}catch(e){return v;}},"
                + "set_setting:function(id,k,v){ExtNative.set_setting(id||__extId,String(k),JSON.stringify(v));},"
                + "get_settings_schema:function(id){try{return JSON.parse(ExtNative.get_settings_schema(id||__extId));}catch(e){return[];}},"
                + "cache_set:function(k,v,ttl){ExtNative.cache_set(String(k),JSON.stringify(v),Number(ttl||-1));},"
                + "cache_get:function(k){var v=ExtNative.cache_get(String(k));try{return JSON.parse(v);}catch(e){return v;}},"
                + "cache_clear:function(k){ExtNative.cache_clear(String(k));},"
                + "broadcast:function(ch,data){ExtNative.broadcast(String(ch),JSON.stringify(data));},"
                + "subscribe:function(ch,cb){ExtNative.subscribe(String(ch),__cb(cb));},"
                + "http_get:function(url,cb){ExtNative.http_get(String(url),__cb(cb));},"
                + "http_post:function(url,body,cb){ExtNative.http_post(String(url),String(body),__cb(cb));},"
                + "set_timer:function(ms,cb){return ExtNative.set_timer(Number(ms),__cb(cb));},"
                + "clear_timer:function(id){ExtNative.clear_timer(String(id));}"
                + "};";
    }

    private void executeJsFunction(String extId, String functionName, Object... args) {
        WebView runtime = jsRuntimes.get(extId);
        if (runtime == null) return;
        String js = "try{if(typeof " + functionName + "==='function'){"
                + functionName + ".apply(null," + gson.toJson(args) + ");"
                + "}}catch(e){ExtNative.log(" + gson.toJson(extId) + ",'JS错误: '+e.message,'#FF5555');}";
        mainHandler.post(() -> runtime.evaluateJavascript(js, null));
    }

    private void callJsCallback(String extId, String callbackId, Object... args) {
        WebView runtime = jsRuntimes.get(extId);
        if (runtime == null || callbackId == null || callbackId.isEmpty()) return;
        String js = "try{__call(" + gson.toJson(callbackId) + "," + gson.toJson(args) + ");}"
                + "catch(e){ExtNative.log(" + gson.toJson(extId) + ",'回调错误: '+e.message,'#FF5555');}";
        mainHandler.post(() -> runtime.evaluateJavascript(js, null));
    }

    private String argsToString(Object[] args) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < args.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(args[i] != null ? args[i].toString() : "null");
        }
        return sb.toString();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // EXTENSION API (callable from extension scripts)
    // ══════════════════════════════════════════════════════════════════════════

    // ── File API ──────────────────────────────────────────────────────────────
    public String api_read_file(String path) {
        try { return FileUtils.readText(new File(path)); }
        catch (Exception e) { return ""; }
    }

    public boolean api_write_file(String path, String content) {
        try { FileUtils.writeText(new File(path), content); return true; }
        catch (Exception e) { return false; }
    }

    public String[] api_list_dir(String path) {
        File dir = new File(path);
        String[] files = dir.list();
        return files != null ? files : new String[0];
    }

    public boolean api_file_exists(String path) { return new File(path).exists(); }
    public boolean api_delete_file(String path) { return FileUtils.deleteRecursive(new File(path)); }
    public boolean api_make_dir(String path)    { return new File(path).mkdirs(); }
    public long    api_file_size(String path)   { return new File(path).length(); }
    public String  api_file_name(String path)   { return new File(path).getName(); }
    public String  api_parent_dir(String path)  { return new File(path).getParent(); }
    public boolean api_copy_file(String src, String dst) { return FileUtils.copyFile(new File(src), new File(dst)); }
    public boolean api_move_file(String src, String dst) { return FileUtils.moveFile(new File(src), new File(dst)); }
    public String  api_file_ext(String path) {
        String name = new File(path).getName();
        int dot = name.lastIndexOf('.');
        return dot >= 0 && dot < name.length() - 1 ? name.substring(dot + 1) : "";
    }
    public boolean api_is_dir(String path) { return new File(path).isDirectory(); }
    public long    api_last_modified(String path) { return new File(path).lastModified(); }
    public String  api_abs_path(String path) { return new File(path).getAbsolutePath(); }
    public long    api_dir_size(String path) { return FileUtils.dirSize(new File(path)); }
    public String  api_format_size(long size) { return com.filemanager.models.FileItem.formatSizeStatic(size); }
    public String  api_file_info(String path) {
        File f = new File(path);
        try {
            JSONObject obj = new JSONObject();
            obj.put("path", f.getAbsolutePath());
            obj.put("name", f.getName());
            obj.put("parent", f.getParent());
            obj.put("exists", f.exists());
            obj.put("is_dir", f.isDirectory());
            obj.put("size", f.isDirectory() ? FileUtils.dirSize(f) : f.length());
            obj.put("last_modified", f.lastModified());
            obj.put("extension", api_file_ext(path));
            obj.put("mime", FileUtils.getMimeType(f));
            return obj.toString();
        } catch (Exception e) { return "{}"; }
    }
    public String api_search_files(String dir, String query, boolean recursive, int limit) {
        try {
            JSONArray arr = new JSONArray();
            List<File> files = FileUtils.searchFiles(new File(dir), query, recursive);
            int max = limit <= 0 ? files.size() : Math.min(limit, files.size());
            for (int i = 0; i < max; i++) arr.put(files.get(i).getAbsolutePath());
            return arr.toString();
        } catch (Exception e) { return "[]"; }
    }

    // ── UI API ────────────────────────────────────────────────────────────────
    public void api_show_toast(String msg, float duration) {
        mainHandler.post(() -> {
            if (observer != null) observer.onShowToast(msg, (int)(duration * 1000));
            else android.widget.Toast.makeText(appContext, msg,
                    duration > 2 ? android.widget.Toast.LENGTH_LONG : android.widget.Toast.LENGTH_SHORT).show();
        });
    }

    public void api_log(String extId, String text, String color) {
        log(extId, text, color);
    }

    public void api_show_dialog(String title, String message) {
        mainHandler.post(() -> {
            if (observer != null) observer.onShowDialog(title, message);
            else android.widget.Toast.makeText(appContext, title + ": " + message, android.widget.Toast.LENGTH_LONG).show();
        });
    }

    // ── Registration API ──────────────────────────────────────────────────────
    public void api_register_context_menu_item(String extId, String label,
                                                ContextMenuCallback callback,
                                                ContextMenuCondition condition) {
        contextMenuItems.removeIf(i -> i.extId.equals(extId) && i.label.equals(label));
        contextMenuItems.add(new ContextMenuItem(extId, label, callback, condition));
        if (observer != null) observer.onContextMenuChanged();
    }

    public void api_register_toolbar_button(String extId, String label, String icon,
                                             Runnable callback) {
        toolbarItems.removeIf(i -> i.extId.equals(extId) && i.label.equals(label));
        toolbarItems.add(new ToolbarItem(extId, label, icon, callback));
        if (observer != null) observer.onToolbarChanged();
    }

    public void api_register_file_handler(String extId, String[] extensions,
                                           FileHandlerCallback callback) {
        fileHandlers.add(new FileHandlerItem(extId, extensions, callback));
    }

    public List<ContextMenuItem> getContextMenuItems() { return Collections.unmodifiableList(contextMenuItems); }
    public List<ToolbarItem>     getToolbarItems()     { return Collections.unmodifiableList(toolbarItems); }
    public List<FileHandlerItem> getFileHandlers()     { return Collections.unmodifiableList(fileHandlers); }
    public List<ExtensionPage>   getExtensionPages()   { return Collections.unmodifiableList(extensionPages); }

    // ── Settings API ──────────────────────────────────────────────────────────
    public Object api_get_setting(String extId, String key, Object defaultVal) {
        Map<String, Object> settings = loadExtSettings(extId);
        return settings.getOrDefault(key, defaultVal);
    }

    public void api_set_setting(String extId, String key, Object value) {
        Map<String, Object> settings = loadExtSettings(extId);
        settings.put(key, value);
        saveExtSettings(extId, settings);
    }

    public Map<String, Object> getSettingsSnapshot(String extId) {
        return new HashMap<>(loadExtSettings(extId));
    }

    public String getSettingsSchemaJson(String extId) {
        Extension ext = findExt(extId);
        return ext == null ? "[]" : ext.settingsSchemaJson;
    }

    public String api_get_settings_schema(String extId) {
        return getSettingsSchemaJson(extId);
    }

    private Map<String, Object> loadExtSettings(String extId) {
        if (settingsCache.containsKey(extId)) return settingsCache.get(extId);
        Map<String, Object> settings = new HashMap<>();
        File f = new File(settingsDir, extId + ".json");
        if (f.exists()) {
            try {
                String json = FileUtils.readText(f);
                settings = gson.fromJson(json, new TypeToken<Map<String, Object>>(){}.getType());
                if (settings == null) settings = new HashMap<>();
            } catch (Exception ignored) {}
        }
        settingsCache.put(extId, settings);
        return settings;
    }

    private void saveExtSettings(String extId, Map<String, Object> settings) {
        settingsCache.put(extId, settings);
        try { FileUtils.writeText(new File(settingsDir, extId + ".json"), gson.toJson(settings)); }
        catch (Exception ignored) {}
    }

    // ── Network API ───────────────────────────────────────────────────────────
    public void api_http_get(String url, HttpCallback callback) {
        executor.execute(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(15000); conn.setReadTimeout(30000);
                int code = conn.getResponseCode();
                InputStream is = code < 400 ? conn.getInputStream() : conn.getErrorStream();
                StringBuilder sb = new StringBuilder();
                try (java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line; while ((line = br.readLine()) != null) sb.append(line);
                }
                mainHandler.post(() -> callback.onSuccess(code, sb.toString()));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage()));
            }
        });
    }

    public void api_http_post(String url, String body, HttpCallback callback) {
        executor.execute(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(15000); conn.setReadTimeout(30000);
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setDoOutput(true);
                conn.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
                int code = conn.getResponseCode();
                InputStream is = code < 400 ? conn.getInputStream() : conn.getErrorStream();
                StringBuilder sb = new StringBuilder();
                try (java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line; while ((line = br.readLine()) != null) sb.append(line);
                }
                mainHandler.post(() -> callback.onSuccess(code, sb.toString()));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onError(e.getMessage()));
            }
        });
    }

    // ── Timer API ─────────────────────────────────────────────────────────────
    public String api_set_timer(String extId, long intervalMs, Runnable callback) {
        String timerId = extId + "_timer_" + System.currentTimeMillis();
        ScheduledFuture<?> future = timerExecutor.scheduleAtFixedRate(
            () -> mainHandler.post(callback), intervalMs, intervalMs, TimeUnit.MILLISECONDS);
        timers.put(timerId, future);
        return timerId;
    }

    public void api_clear_timer(String timerId) {
        ScheduledFuture<?> f = timers.remove(timerId);
        if (f != null) f.cancel(false);
    }

    // ── Cache API ─────────────────────────────────────────────────────────────
    public void api_cache_set(String key, Object value, long ttlMs) {
        cache.put(key, new CacheEntry(value, ttlMs < 0 ? -1 : System.currentTimeMillis() + ttlMs));
    }

    public Object api_cache_get(String key) {
        CacheEntry entry = cache.get(key);
        if (entry == null) return null;
        if (entry.expiresAt >= 0 && System.currentTimeMillis() > entry.expiresAt) {
            cache.remove(key); return null;
        }
        return entry.value;
    }

    public void api_cache_clear(String key) { cache.remove(key); }

    // ── Broadcast bus ──────────────────────────────────────────────────────────
    public void api_broadcast(String channel, Object data) {
        List<BroadcastListener> listeners = broadcastListeners.get(channel);
        if (listeners != null) for (BroadcastListener l : new ArrayList<>(listeners)) l.onBroadcast(channel, data);
        fireHook(HOOK_BROADCAST, channel, data);
    }

    public void api_subscribe_broadcast(String extId, String channel, BroadcastListener listener) {
        broadcastListeners.computeIfAbsent(channel, k -> new ArrayList<>()).add(listener);
    }

    public void openExtensionPage(String extId) {
        if (host != null) host.onOpenExtensionPage(extId);
        else if (observer != null) observer.onOpenExtensionPage(extId);
    }

    public void renderExtensionPage(String extId, PageRenderCallback callback) {
        ExtensionPage page = null;
        for (ExtensionPage p : extensionPages) {
            if (p.extId.equals(extId)) { page = p; break; }
        }
        Extension ext = findExt(extId);
        if (page == null || page.renderCallbackId == null || page.renderCallbackId.isEmpty()) {
            String name = ext != null ? ext.name : extId;
            String desc = ext != null ? ext.description : "扩展未注册自定义界面";
            // Return JSON so ExtensionPageActivity renders it as native UI
            String json = "{\"sections\":[{\"type\":\"info\",\"title\":"
                    + gson.toJson(name) + ",\"desc\":" + gson.toJson(desc) + "}]}";
            callback.onRendered(json);
            return;
        }
        WebView runtime = jsRuntimes.get(extId);
        if (runtime == null) {
            String json = "{\"sections\":[{\"type\":\"info\",\"title\":\"运行环境未就绪\","
                    + "\"desc\":\"扩展 JS 运行时尚未初始化，请稍后重试\"}]}";
            callback.onRendered(json);
            return;
        }
        final ExtensionPage finalPage = page;
        // FIX: JSON.stringify(r) so objects like {sections:[...]} are preserved as strings
        String js = "(function(){try{var r=__call(" + gson.toJson(finalPage.renderCallbackId) + ",[]);"
                + "if(r==null||r===undefined) return '';"
                + "if(typeof r==='object') return JSON.stringify(r);"
                + "return String(r);"
                + "}catch(e){return JSON.stringify({sections:[{type:'info',title:'渲染失败',desc:e.message}]});}})();";
        mainHandler.post(() -> runtime.evaluateJavascript(js, value -> {
            // evaluateJavascript wraps string results in quotes; unwrap them
            String raw;
            try { raw = gson.fromJson(value, String.class); }
            catch (Exception e) { raw = value; }
            callback.onRendered(raw == null ? "" : raw);
        }));
    }

    /**
     * 在扩展的隐藏 JS 运行环境中调用一个函数，结果以 JSON 字符串形式通过 callback 返回。
     * 供 ExtensionPageActivity 的 PageBridge 使用，实现独立界面与扩展逻辑的双向通信。
     */
    public void callPageFunction(String extId, String fnName, String argsJson, Consumer<String> callback) {
        WebView runtime = jsRuntimes.get(extId);
        if (runtime == null) { callback.accept("null"); return; }
        String safeArgs = (argsJson == null || argsJson.trim().isEmpty()) ? "[]" : argsJson;
        // 查找顺序：window[fn] → __callbacks[fn] → eval(fn)（处理 const/let 定义的函数）
        String js = "(function(){try{"
                + "var fn=window[" + gson.toJson(fnName) + "]"
                + "  ||__callbacks[" + gson.toJson(fnName) + "]"
                + "  ||(typeof eval==='function'?eval(" + gson.toJson(fnName) + "):null);"
                + "if(typeof fn==='function'){"
                + "  var r=fn.apply(null," + safeArgs + ");"
                + "  return r===undefined||r===null?null:JSON.stringify(r);"
                + "}"
                + "return JSON.stringify({__error:'函数未找到: '+" + gson.toJson(fnName) + "});"
                + "}catch(e){return JSON.stringify({__error:e.message});}})();";
        mainHandler.post(() -> runtime.evaluateJavascript(js, value -> {
            callback.accept(value == null ? "null" : value);
        }));
    }

    private String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ── Tick timer ────────────────────────────────────────────────────────────
    private void startTickTimer() {
        lastTickTime = System.currentTimeMillis();
        timerExecutor.scheduleAtFixedRate(() -> {
            long now = System.currentTimeMillis();
            tickElapsed += (now - lastTickTime) / 1000.0;
            lastTickTime = now;
            final float elapsed = (float) tickElapsed;
            mainHandler.post(() -> fireHook(HOOK_PERIODIC_TICK, elapsed));
        }, TICK_MS, TICK_MS, TimeUnit.MILLISECONDS);
    }

    // ── Logging ────────────────────────────────────────────────────────────────
    public void log(String extId, String text, String color) {
        LogEntry entry = new LogEntry(extId, text, color, new Date());
        synchronized (logBuffer) {
            logBuffer.add(entry);
            if (logBuffer.size() > 500) logBuffer.remove(0);
        }
        mainHandler.post(() -> { if (observer != null) observer.onLog(entry); });
    }

    public List<LogEntry> getLog() {
        synchronized (logBuffer) { return new ArrayList<>(logBuffer); }
    }

    // ── Helpers ────────────────────────────────────────────────────────────────
    private Extension findExt(String id) {
        for (Extension ext : extensions) if (ext.id.equals(id)) return ext;
        return null;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // DATA MODELS
    // ══════════════════════════════════════════════════════════════════════════
    public static class Extension {
        public String id, name, version, description, author, icon, file, settingsSchemaJson;
        public boolean enabled;
        Extension(String id, String name, String version, String description,
                  String author, String icon, String file, boolean enabled, String settingsSchemaJson) {
            this.id=id; this.name=name; this.version=version; this.description=description;
            this.author=author; this.icon=icon; this.file=file; this.enabled=enabled;
            this.settingsSchemaJson = settingsSchemaJson == null || settingsSchemaJson.isEmpty() ? "[]" : settingsSchemaJson;
        }
    }

    static class ExtensionHook {
        String extId, hookName, script;
        ExtensionHook(String e, String h, String s) { extId=e; hookName=h; script=s; }
    }

    static class ExtensionMeta {
        String id="", name="", version="1.0", description="", author="", icon="🧩";
        String settingsSchemaJson = "[]";
    }

    public static class LogEntry {
        public final String extId, text, color;
        public final Date timestamp;
        LogEntry(String e, String t, String c, Date d) { extId=e; text=t; color=c; timestamp=d; }
    }

    public static class ContextMenuItem {
        public final String extId, label;
        public final ContextMenuCallback callback;
        public final ContextMenuCondition condition;
        ContextMenuItem(String e, String l, ContextMenuCallback cb, ContextMenuCondition cond) {
            extId=e; label=l; callback=cb; condition=cond;
        }
    }

    public static class ToolbarItem {
        public final String extId, label, icon;
        public final Runnable callback;
        ToolbarItem(String e, String l, String i, Runnable r) { extId=e; label=l; icon=i; callback=r; }
    }

    public static class FileHandlerItem {
        public final String extId;
        public final String[] extensions;
        public final FileHandlerCallback callback;
        FileHandlerItem(String e, String[] ext, FileHandlerCallback c) { extId=e; extensions=ext; callback=c; }
    }

    public static class ExtensionPage {
        public final String extId, title, renderCallbackId;
        ExtensionPage(String e, String t, String r) { extId=e; title=t; renderCallbackId=r; }
    }

    static class CacheEntry {
        Object value; long expiresAt;
        CacheEntry(Object v, long e) { value=v; expiresAt=e; }
    }

    static class BroadcastListenerRef {
        String extId; BroadcastListener listener;
        BroadcastListenerRef(String e, BroadcastListener l) { extId=e; listener=l; }
    }

    // ── Interfaces ─────────────────────────────────────────────────────────────
    public interface ExtensionObserver {
        void onExtensionsChanged();
        void onShowToast(String msg, int durationMs);
        void onShowDialog(String title, String message);
        void onLog(LogEntry entry);
        void onContextMenuChanged();
        void onToolbarChanged();
        void onOpenExtensionPage(String extId);
    }

    public interface ExtensionHost {
        void onNavigate(String path);
        void onOpenExtensionPage(String extId);
    }

    public interface InstallCallback {
        void onSuccess(Extension ext);
        void onError(String error);
    }

    public interface ContextMenuCallback   { void onSelected(String path, boolean isDir); }
    public interface ContextMenuCondition  { boolean check(String path, boolean isDir); }
    public interface FileHandlerCallback   { void onHandle(String path); }
    public interface HttpCallback          { void onSuccess(int code, String body); void onError(String msg); }
    public interface BroadcastListener     { void onBroadcast(String channel, Object data); }
    public interface PageRenderCallback    { void onRendered(String html); }

    private class JsApiBridge {
        private final String extId;

        JsApiBridge(String extId) { this.extId = extId; }

        @JavascriptInterface public String read_file(String path) { return api_read_file(path); }
        @JavascriptInterface public boolean write_file(String path, String content) { return api_write_file(path, content); }
        @JavascriptInterface public String list_dir(String path) { return gson.toJson(api_list_dir(path)); }
        @JavascriptInterface public boolean file_exists(String path) { return api_file_exists(path); }
        @JavascriptInterface public boolean delete_file(String path) { return api_delete_file(path); }
        @JavascriptInterface public boolean make_dir(String path) { return api_make_dir(path); }
        @JavascriptInterface public long file_size(String path) { return api_file_size(path); }
        @JavascriptInterface public String file_ext(String path) { return api_file_ext(path); }
        @JavascriptInterface public boolean is_dir(String path) { return api_is_dir(path); }
        @JavascriptInterface public long last_modified(String path) { return api_last_modified(path); }
        @JavascriptInterface public String abs_path(String path) { return api_abs_path(path); }
        @JavascriptInterface public long dir_size(String path) { return api_dir_size(path); }
        @JavascriptInterface public String format_size(double size) { return api_format_size((long) size); }
        @JavascriptInterface public String file_info(String path) { return api_file_info(path); }
        @JavascriptInterface public String search_files(String dir, String query, boolean recursive, double limit) {
            return api_search_files(dir, query, recursive, (int) limit);
        }
        @JavascriptInterface public String file_name(String path) { return api_file_name(path); }
        @JavascriptInterface public String parent_dir(String path) { return api_parent_dir(path); }
        @JavascriptInterface public boolean copy_file(String src, String dst) { return api_copy_file(src, dst); }
        @JavascriptInterface public boolean move_file(String src, String dst) { return api_move_file(src, dst); }
        @JavascriptInterface public String get_storage_root() { return FileUtils.getStorageRoot(); }
        @JavascriptInterface public String get_app_info() {
            try {
                JSONObject obj = new JSONObject();
                obj.put("package", appContext.getPackageName());
                obj.put("api", android.os.Build.VERSION.SDK_INT);
                obj.put("android", android.os.Build.VERSION.RELEASE);
                obj.put("manufacturer", android.os.Build.MANUFACTURER);
                obj.put("model", android.os.Build.MODEL);
                return obj.toString();
            } catch (Exception e) { return "{}"; }
        }

        @JavascriptInterface public void show_toast(String msg, double duration) { api_show_toast(msg, (float) duration); }
        @JavascriptInterface public void show_dialog(String title, String message) { api_show_dialog(title, message); }
        @JavascriptInterface public void log(String id, String text, String color) { api_log(id == null || id.isEmpty() ? extId : id, text, color); }

        @JavascriptInterface public void register_context_menu(String label, String handlerId, String conditionId) {
            api_register_context_menu_item(extId, label,
                    (path, isDir) -> callJsCallback(extId, handlerId, path, isDir),
                    (path, isDir) -> true);
        }

        @JavascriptInterface public void register_toolbar(String label, String icon, String handlerId) {
            api_register_toolbar_button(extId, label, icon, () -> callJsCallback(extId, handlerId));
        }

        @JavascriptInterface public void register_file_handler(String extensionsJson, String handlerId) {
            String[] exts;
            try { exts = gson.fromJson(extensionsJson, String[].class); }
            catch (Exception e) { exts = new String[0]; }
            api_register_file_handler(extId, exts, path -> callJsCallback(extId, handlerId, path));
        }

        @JavascriptInterface public void register_page(String title, String renderCallbackId) {
            extensionPages.removeIf(p -> p.extId.equals(extId));
            extensionPages.add(new ExtensionPage(extId, title, renderCallbackId));
            if (observer != null) observer.onExtensionsChanged();
        }

        @JavascriptInterface public void open_page() { openExtensionPage(extId); }

        @JavascriptInterface public void navigate(String path) {
            mainHandler.post(() -> {
                if (host != null) host.onNavigate(path);
                else api_show_toast("当前界面不支持跳转: " + path, 1.5f);
            });
        }

        @JavascriptInterface public String get_setting(String id, String key, String defaultJson) {
            Object defaultVal;
            try { defaultVal = gson.fromJson(defaultJson, Object.class); }
            catch (Exception e) { defaultVal = defaultJson; }
            return gson.toJson(api_get_setting(id == null || id.isEmpty() ? extId : id, key, defaultVal));
        }

        @JavascriptInterface public void set_setting(String id, String key, String valueJson) {
            Object value;
            try { value = gson.fromJson(valueJson, Object.class); }
            catch (Exception e) { value = valueJson; }
            api_set_setting(id == null || id.isEmpty() ? extId : id, key, value);
        }
        @JavascriptInterface public String get_settings_schema(String id) {
            return api_get_settings_schema(id == null || id.isEmpty() ? extId : id);
        }

        @JavascriptInterface public void cache_set(String key, String valueJson, double ttlMs) {
            Object value;
            try { value = gson.fromJson(valueJson, Object.class); }
            catch (Exception e) { value = valueJson; }
            api_cache_set(extId + ":" + key, value, (long) ttlMs);
        }

        @JavascriptInterface public String cache_get(String key) { return gson.toJson(api_cache_get(extId + ":" + key)); }
        @JavascriptInterface public void cache_clear(String key) { api_cache_clear(extId + ":" + key); }

        @JavascriptInterface public void broadcast(String channel, String dataJson) {
            Object data;
            try { data = gson.fromJson(dataJson, Object.class); }
            catch (Exception e) { data = dataJson; }
            api_broadcast(channel, data);
        }

        @JavascriptInterface public void subscribe(String channel, String callbackId) {
            api_subscribe_broadcast(extId, channel, (ch, data) -> callJsCallback(extId, callbackId, ch, data));
        }

        @JavascriptInterface public void http_get(String url, String callbackId) {
            api_http_get(url, new HttpCallback() {
                public void onSuccess(int code, String body) { callJsCallback(extId, callbackId, code, body); }
                public void onError(String msg) { callJsCallback(extId, callbackId, 0, msg); }
            });
        }

        @JavascriptInterface public void http_post(String url, String body, String callbackId) {
            api_http_post(url, body, new HttpCallback() {
                public void onSuccess(int code, String response) { callJsCallback(extId, callbackId, code, response); }
                public void onError(String msg) { callJsCallback(extId, callbackId, 0, msg); }
            });
        }

        @JavascriptInterface public String set_timer(double intervalMs, String callbackId) {
            return api_set_timer(extId, (long) intervalMs, () -> callJsCallback(extId, callbackId));
        }

        @JavascriptInterface public void clear_timer(String timerId) { api_clear_timer(timerId); }
    }

    public void shutdown() { executor.shutdownNow(); timerExecutor.shutdownNow(); }
}
