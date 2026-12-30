package com.filemanager.utils;

import android.animation.*;
import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;

import java.util.LinkedList;
import java.util.Queue;

/**
 * ToastManager — Material Design Snackbar-style queue toast
 * 对应 Godot AppManager 的全局 Toast 系统
 */
public class ToastManager {

    private static ToastManager instance;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Queue<ToastItem> queue = new LinkedList<>();
    private boolean showing = false;

    private ViewGroup rootView;
    private TextView toastView;
    private boolean attached = false;

    private ToastManager() {}

    public static ToastManager getInstance() {
        if (instance == null) instance = new ToastManager();
        return instance;
    }

    /** Attach to an activity's root view. Must be called from Activity.onCreate(). */
    public void attach(ViewGroup root) {
        this.rootView = root;
        buildToastView(root.getContext());
        attached = true;
    }

    /** Detach (call from Activity.onDestroy()) */
    public void detach() {
        attached = false;
        queue.clear();
        showing = false;
        if (toastView != null && toastView.getParent() != null) {
            try { rootView.removeView(toastView); } catch (Exception ignored) {}
        }
    }

    private void buildToastView(Context ctx) {
        toastView = new TextView(ctx);
        toastView.setTextSize(13);
        toastView.setTextColor(Color.WHITE);
        toastView.setBackgroundColor(Color.parseColor("#CC1C1B1F"));
        int pad = dp(ctx, 14);
        toastView.setPadding(pad * 2, pad, pad * 2, pad);
        toastView.setGravity(Gravity.CENTER);
        toastView.setSingleLine(false);
        toastView.setMaxLines(3);
        toastView.setVisibility(View.GONE);
        toastView.setAlpha(0f);
        toastView.setElevation(dp(ctx, 8));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = dp(ctx, 80);
        lp.leftMargin   = dp(ctx, 32);
        lp.rightMargin  = dp(ctx, 32);

        try {
            if (rootView instanceof FrameLayout) {
                ((FrameLayout) rootView).addView(toastView, lp);
            } else {
                // Wrap if needed - just add to first FrameLayout found
                rootView.addView(toastView, lp);
            }
        } catch (Exception e) {
            // Fallback: don't attach, use system toast
        }
    }

    /** Show a toast message */
    public void show(Context ctx, String message, int durationMs) {
        if (!attached || toastView == null) {
            // Fallback to system toast
            handler.post(() -> Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show());
            return;
        }
        queue.add(new ToastItem(message, durationMs));
        if (!showing) processNext();
    }

    /** Convenience: show with default duration (2s) */
    public static void show(Context ctx, ViewGroup root, String message) {
        getInstance().attach(root);
        getInstance().show(ctx, message, 2000);
    }

    private void processNext() {
        if (queue.isEmpty()) { showing = false; return; }
        showing = true;
        ToastItem item = queue.poll();
        if (item == null) { showing = false; return; }

        handler.post(() -> {
            if (!attached || toastView == null) return;
            toastView.setText(item.message);
            toastView.setVisibility(View.VISIBLE);

            // Fade in
            ObjectAnimator fadeIn = ObjectAnimator.ofFloat(toastView, "alpha", 0f, 1f);
            fadeIn.setDuration(200);
            fadeIn.start();

            // Schedule fade out + next
            handler.postDelayed(() -> {
                ObjectAnimator fadeOut = ObjectAnimator.ofFloat(toastView, "alpha", 1f, 0f);
                fadeOut.setDuration(300);
                fadeOut.addListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        if (toastView != null) toastView.setVisibility(View.GONE);
                        handler.postDelayed(() -> processNext(), 100);
                    }
                });
                fadeOut.start();
            }, item.durationMs);
        });
    }

    // ── Stack-based convenience for Activities ─────────────────────────────────
    private static final ThreadLocal<Context> lastCtx = new ThreadLocal<>();

    /** Quick static show — uses system Toast as fallback */
    public static void show(Context ctx, String message) {
        handler().post(() -> Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show());
    }

    private static Handler handler() { return getInstance().handler; }

    private static int dp(Context ctx, int val) {
        return Math.round(val * ctx.getResources().getDisplayMetrics().density);
    }

    static class ToastItem {
        final String message;
        final int durationMs;
        ToastItem(String m, int d) { message = m; durationMs = d; }
    }
}
