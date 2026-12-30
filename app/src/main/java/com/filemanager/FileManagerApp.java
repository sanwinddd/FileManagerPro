package com.filemanager;

import android.app.Application;
import android.content.Context;

import com.filemanager.extensions.ExtensionManager;
import com.filemanager.utils.ThemeManager;

public class FileManagerApp extends Application {

    private static FileManagerApp instance;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        // Pre-initialize ExtensionManager
        ExtensionManager.getInstance(this);
    }

    public static FileManagerApp getInstance() {
        return instance;
    }

    public static Context getAppContext() {
        return instance.getApplicationContext();
    }
}
