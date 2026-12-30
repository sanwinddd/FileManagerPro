package com.filemanager.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

public class ThemeManager {
    private static final String PREF_NAME = "theme_prefs";
    private static final String KEY_DARK = "dark_mode";

    public static boolean isDarkMode(Context ctx) {
        return ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                  .getBoolean(KEY_DARK, true);
    }

    public static void setDarkMode(Context ctx, boolean dark) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
           .edit().putBoolean(KEY_DARK, dark).apply();
    }

    public static void toggle(Context ctx) {
        setDarkMode(ctx, !isDarkMode(ctx));
    }

    // MD3 color tokens — dark / light
    public static int colorSurface(Context ctx) {
        return isDarkMode(ctx) ? Color.parseColor("#1C1B1F") : Color.parseColor("#FFFBFE");
    }
    public static int colorSurfaceVariant(Context ctx) {
        return isDarkMode(ctx) ? Color.parseColor("#2B2930") : Color.parseColor("#F2EFF4");
    }
    public static int colorOnSurface(Context ctx) {
        return isDarkMode(ctx) ? Color.parseColor("#E6E1E5") : Color.parseColor("#1C1B1F");
    }
    public static int colorOnSurfaceVariant(Context ctx) {
        return isDarkMode(ctx) ? Color.parseColor("#CAC4D0") : Color.parseColor("#49454F");
    }
    public static int colorPrimary(Context ctx) {
        return isDarkMode(ctx) ? Color.parseColor("#D0BCFF") : Color.parseColor("#6750A4");
    }
    public static int colorPrimaryContainer(Context ctx) {
        return isDarkMode(ctx) ? Color.parseColor("#4F378B") : Color.parseColor("#EADDFF");
    }
    public static int colorSecondary(Context ctx) {
        return isDarkMode(ctx) ? Color.parseColor("#CCC2DC") : Color.parseColor("#625B71");
    }
    public static int colorTopBar(Context ctx) {
        return isDarkMode(ctx) ? Color.parseColor("#211F26") : Color.parseColor("#FFFBFE");
    }
    public static int colorDivider(Context ctx) {
        return isDarkMode(ctx) ? Color.parseColor("#49454F") : Color.parseColor("#CAC4D0");
    }

    // File type colors
    public static int fileColor(Context ctx, com.filemanager.models.FileItem.FileType type) {
        switch (type) {
            case FOLDER:  return isDarkMode(ctx) ? Color.parseColor("#7DD3FC") : Color.parseColor("#0284C7");
            case IMAGE:   return isDarkMode(ctx) ? Color.parseColor("#86EFAC") : Color.parseColor("#16A34A");
            case VIDEO:   return isDarkMode(ctx) ? Color.parseColor("#FCA5A5") : Color.parseColor("#DC2626");
            case AUDIO:   return isDarkMode(ctx) ? Color.parseColor("#FCD34D") : Color.parseColor("#D97706");
            case ARCHIVE: return isDarkMode(ctx) ? Color.parseColor("#FDBA74") : Color.parseColor("#EA580C");
            case APK:     return isDarkMode(ctx) ? Color.parseColor("#C4B5FD") : Color.parseColor("#7C3AED");
            case CODE:    return isDarkMode(ctx) ? Color.parseColor("#6EE7B7") : Color.parseColor("#059669");
            case PDF:     return isDarkMode(ctx) ? Color.parseColor("#FCA5A5") : Color.parseColor("#B91C1C");
            case MODEL3D: return isDarkMode(ctx) ? Color.parseColor("#F0A000") : Color.parseColor("#B45309");
            case BINARY:  return isDarkMode(ctx) ? Color.parseColor("#94A3B8") : Color.parseColor("#475569");
            default:      return isDarkMode(ctx) ? Color.parseColor("#E6E1E5") : Color.parseColor("#49454F");
        }
    }
}
