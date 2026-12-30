package com.filemanager.utils;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;

import com.filemanager.services.TermuxCommandResultService;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class TermuxCommandBridge {

    public static final String TERMUX_PACKAGE = "com.termux";
    public static final String TERMUX_NIGHTLY_PACKAGE = "com.termux.nightly";
    public static final String RUN_COMMAND_SERVICE = ".app.RunCommandService";
    public static final String ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND";
    public static final String EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH";
    public static final String EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS";
    public static final String EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR";
    public static final String EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND";
    public static final String EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT";
    public static final String EXTRA_COMMAND_LABEL = "com.termux.RUN_COMMAND_LABEL";
    public static final String EXTRA_RESULT_BUNDLE = "com.termux.EXTRA_PLUGIN_RESULT_BUNDLE";
    public static final String EXTRA_STDOUT = "stdout";
    public static final String EXTRA_STDERR = "stderr";
    public static final String EXTRA_EXIT_CODE = "exitCode";
    public static final String EXTRA_ERR = "err";
    public static final String EXTRA_ERRMSG = "errmsg";
    public static final String EXTRA_STDOUT_ALT = "com.termux.plugin.result.stdout";
    public static final String EXTRA_STDERR_ALT = "com.termux.plugin.result.stderr";
    public static final String EXTRA_EXIT_CODE_ALT = "com.termux.plugin.result.exitCode";
    public static final String EXTRA_ERR_ALT = "com.termux.plugin.result.err";
    public static final String EXTRA_ERRMSG_ALT = "com.termux.plugin.result.errmsg";
    public static final String EXTRA_EXECUTION_ID = "execution_id";

    private static final AtomicInteger NEXT_ID = new AtomicInteger(1000);
    private static final ConcurrentHashMap<Integer, CommandCallback> CALLBACKS = new ConcurrentHashMap<>();

    public interface CommandCallback {
        void onResult(Bundle resultBundle);
    }

    public static int nextExecutionId() {
        return NEXT_ID.getAndIncrement();
    }

    public static PendingIntent register(Context context, int executionId, CommandCallback callback) {
        CALLBACKS.put(executionId, callback);
        Intent resultIntent = new Intent(context, TermuxCommandResultService.class);
        resultIntent.putExtra(EXTRA_EXECUTION_ID, executionId);
        int flags = PendingIntent.FLAG_ONE_SHOT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            flags |= PendingIntent.FLAG_MUTABLE;
        }
        return PendingIntent.getService(context, executionId, resultIntent, flags);
    }

    public static void deliverResult(int executionId, Bundle resultBundle) {
        CommandCallback callback = CALLBACKS.remove(executionId);
        if (callback != null) {
            callback.onResult(resultBundle);
        }
    }
}
