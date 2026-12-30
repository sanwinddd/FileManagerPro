package com.filemanager.utils;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.util.ArrayList;
import java.util.List;

public class Prefs {
    private static final String NAME = "fm_prefs";

    public static SharedPreferences get(Context ctx) {
        return ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static List<String> getBookmarks(Context ctx) {
        String json = get(ctx).getString("bookmarks", "[]");
        return new Gson().fromJson(json, new TypeToken<List<String>>(){}.getType());
    }

    public static void saveBookmarks(Context ctx, List<String> bookmarks) {
        get(ctx).edit().putString("bookmarks", new Gson().toJson(bookmarks)).apply();
    }

    public static void addBookmark(Context ctx, String path) {
        List<String> bk = getBookmarks(ctx);
        if (!bk.contains(path) && bk.size() < 30) {
            bk.add(path);
            saveBookmarks(ctx, bk);
        }
    }

    public static void removeBookmark(Context ctx, String path) {
        List<String> bk = getBookmarks(ctx);
        bk.remove(path);
        saveBookmarks(ctx, bk);
    }

    public static List<String> getRecentPaths(Context ctx) {
        String json = get(ctx).getString("recents", "[]");
        return new Gson().fromJson(json, new TypeToken<List<String>>(){}.getType());
    }

    public static void addRecentPath(Context ctx, String path) {
        List<String> recents = getRecentPaths(ctx);
        recents.remove(path);
        recents.add(0, path);
        if (recents.size() > 50) recents = recents.subList(0, 50);
        get(ctx).edit().putString("recents", new Gson().toJson(recents)).apply();
    }

    public static String getLastPath(Context ctx) {
        return get(ctx).getString("last_path", FileUtils.getStorageRoot());
    }

    public static void saveLastPath(Context ctx, String path) {
        get(ctx).edit().putString("last_path", path).apply();
    }

    public static boolean getShowHidden(Context ctx) {
        return get(ctx).getBoolean("show_hidden", false);
    }

    public static void setShowHidden(Context ctx, boolean val) {
        get(ctx).edit().putBoolean("show_hidden", val).apply();
    }

    public static int getSortMode(Context ctx) {
        return get(ctx).getInt("sort_mode", 0); // 0=name 1=size 2=type 3=date
    }

    public static void setSortMode(Context ctx, int mode) {
        get(ctx).edit().putInt("sort_mode", mode).apply();
    }

    public static boolean getSortAscending(Context ctx) {
        return get(ctx).getBoolean("sort_asc", true);
    }

    public static void setSortAscending(Context ctx, boolean asc) {
        get(ctx).edit().putBoolean("sort_asc", asc).apply();
    }

    public static int getViewMode(Context ctx) {
        return get(ctx).getInt("view_mode", 0); // 0=list 1=grid 2=detail
    }

    public static void setViewMode(Context ctx, int mode) {
        get(ctx).edit().putInt("view_mode", mode).apply();
    }

    // AI keys
    public static String getAIKey(Context ctx, String provider) {
        return get(ctx).getString("ai_key_" + provider, "");
    }

    public static void setAIKey(Context ctx, String provider, String key) {
        get(ctx).edit().putString("ai_key_" + provider, key).apply();
    }

    public static String getAIModel(Context ctx) {
        return get(ctx).getString("ai_model", "deepseek-chat");
    }

    public static void setAIModel(Context ctx, String model) {
        get(ctx).edit().putString("ai_model", model).apply();
    }
}
