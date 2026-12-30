package com.filemanager.activities;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.*;
import android.os.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.utils.*;

import java.io.File;
import java.io.FileInputStream;
import java.util.concurrent.TimeUnit;

public class MediaPlayerActivity extends AppCompatActivity {

    private String filePath;
    private File file;
    private boolean isVideo;

    private TextureView videoTexture;
    private Surface videoOutputSurface;
    private MediaPlayer mediaPlayer;
    private View toolbarView;
    private View controlsView;

    // UI
    private TextView titleLbl, timeLbl, totalLbl;
    private SeekBar seekBar;
    private Button playPauseBtn;
    private ProgressBar loadingBar;
    private Handler uiHandler = new Handler(Looper.getMainLooper());
    private Runnable seekUpdater;
    private boolean isSeeking = false;
    private boolean isPrepared = false;
    private boolean shouldResumeOnPrepared = true;
    private float playbackSpeed = 1.0f;
    private FileInputStream mediaInputStream;
    private boolean surfaceReady = false;
    private boolean mediaStarted = false;
    private int pendingSeekPosition = 0;
    private int videoWidth = 0;
    private int videoHeight = 0;
    private Button orientationBtn;
    private Button fullscreenBtn;
    private boolean isFullscreen = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        filePath = getIntent().getStringExtra("path");
        if (filePath == null) { finish(); return; }
        file = new File(filePath);
        String ext = file.getName().toLowerCase();
        isVideo = ext.matches(".*\\.(mp4|mkv|avi|mov|webm|3gp|flv|wmv|m4v)$");
        if (savedInstanceState != null) {
            pendingSeekPosition = savedInstanceState.getInt("position", 0);
            shouldResumeOnPrepared = savedInstanceState.getBoolean("playWhenReady", true);
            playbackSpeed = savedInstanceState.getFloat("speed", 1.0f);
        }
        buildUI();
        if (!isVideo) startMedia();
    }

    private void buildUI() {
        Context c = this;
        LinearLayout rootLayout = new LinearLayout(c);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setBackgroundColor(Color.BLACK);
        setContentView(rootLayout);

        toolbarView = buildToolbar();
        rootLayout.addView(toolbarView);

        if (isVideo) {
            FrameLayout videoFrame = new FrameLayout(c);
            videoFrame.setBackgroundColor(Color.BLACK);
            videoTexture = new TextureView(c);
            videoTexture.setOpaque(true);
            videoTexture.setClickable(true);
            videoTexture.setOnClickListener(v -> {
                if (isFullscreen) {
                    setFullscreen(false);
                } else {
                    togglePlayPause();
                }
            });
            videoTexture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override
                public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                    if (videoOutputSurface != null) {
                        try { videoOutputSurface.release(); } catch (Exception ignored) {}
                    }
                    videoOutputSurface = new Surface(surface);
                    surfaceReady = true;
                    if (!mediaStarted && mediaPlayer == null) {
                        startMedia();
                    } else if (mediaPlayer != null) {
                        mediaPlayer.setSurface(videoOutputSurface);
                    }
                }

                @Override
                public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                    applyVideoTransform();
                }

                @Override
                public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                    surfaceReady = false;
                    return false;
                }

                @Override
                public void onSurfaceTextureUpdated(SurfaceTexture surface) {
                }
            });
            videoFrame.addView(videoTexture, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            rootLayout.addView(videoFrame, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            // Audio album art placeholder
            FrameLayout artFrame = new FrameLayout(c);
            artFrame.setBackgroundColor(Color.parseColor("#1A1A2E"));
            rootLayout.addView(artFrame, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            TextView artIcon = new TextView(c);
            artIcon.setText("🎵");
            artIcon.setTextSize(80);
            artIcon.setGravity(Gravity.CENTER);
            artFrame.addView(artIcon, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            TextView fileInfo = new TextView(c);
            fileInfo.setText(file.getName() + "\n" + formatSize(file.length()));
            fileInfo.setTextSize(14);
            fileInfo.setTextColor(Color.parseColor("#AAAAAA"));
            fileInfo.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            fileInfo.setPadding(0, 0, 0, dp(16));
            artFrame.addView(fileInfo, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        // Loading indicator
        loadingBar = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        loadingBar.setIndeterminate(true);
        rootLayout.addView(loadingBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));

        // Controls panel
        controlsView = buildControls();
        rootLayout.addView(controlsView);
        updateOrientationButton();
        applyFullscreenMode();
    }

    private View buildToolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Color.parseColor("#1A1A1A"));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, dp(8), 0);
        bar.setMinimumHeight(dp(52));

        Button back = iconBtn("←");
        back.setTextColor(Color.WHITE);
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(52), dp(52)));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        titleLbl = new TextView(this);
        titleLbl.setText(file.getName());
        titleLbl.setTextSize(15);
        titleLbl.setTextColor(Color.WHITE);
        titleLbl.setSingleLine(true);
        titleLbl.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        col.addView(titleLbl);
        TextView sub = new TextView(this);
        sub.setText((isVideo ? "📹 视频" : "🎵 音频") + "  |  " + formatSize(file.length()));
        sub.setTextSize(11);
        sub.setTextColor(Color.parseColor("#AAAAAA"));
        col.addView(sub);
        bar.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (isVideo) {
            orientationBtn = iconBtn("LAND");
            orientationBtn.setTextSize(12);
            orientationBtn.setContentDescription("Switch to landscape");
            orientationBtn.setOnClickListener(v -> toggleVideoOrientation());
            bar.addView(orientationBtn, new LinearLayout.LayoutParams(dp(64), dp(52)));

            fullscreenBtn = iconBtn("FULL");
            fullscreenBtn.setTextSize(12);
            fullscreenBtn.setContentDescription("Enter fullscreen");
            fullscreenBtn.setOnClickListener(v -> setFullscreen(!isFullscreen));
            bar.addView(fullscreenBtn, new LinearLayout.LayoutParams(dp(64), dp(52)));
        }

        return bar;
    }

    private View buildControls() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(Color.parseColor("#1A1A1A"));
        panel.setPadding(dp(12), dp(8), dp(12), dp(16));

        // Time display
        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeLbl = new TextView(this);
        timeLbl.setText("0:00");
        timeLbl.setTextSize(12);
        timeLbl.setTextColor(Color.parseColor("#AAAAAA"));
        timeRow.addView(timeLbl);
        View spacer = new View(this);
        timeRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        totalLbl = new TextView(this);
        totalLbl.setText("0:00");
        totalLbl.setTextSize(12);
        totalLbl.setTextColor(Color.parseColor("#AAAAAA"));
        timeRow.addView(totalLbl);
        panel.addView(timeRow);

        // Seek bar
        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setProgressBackgroundTintList(
                android.content.res.ColorStateList.valueOf(Color.parseColor("#444444")));
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                if (fromUser) {
                    int duration = getDuration();
                    if (duration > 0) seekTo((int)(progress / 1000.0 * duration));
                }
            }
            public void onStartTrackingTouch(SeekBar s) { isSeeking = true; }
            public void onStopTrackingTouch(SeekBar s)   { isSeeking = false; }
        });
        panel.addView(seekBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Playback controls
        LinearLayout ctrlRow = new LinearLayout(this);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setGravity(Gravity.CENTER);
        ctrlRow.setPadding(0, dp(8), 0, 0);

        Button rw = mediaBtn("⏮", dp(56));
        rw.setOnClickListener(v -> seekTo(Math.max(0, getCurrentPosition() - 10000)));
        ctrlRow.addView(rw);

        playPauseBtn = mediaBtn("⏸", dp(64));
        playPauseBtn.setTextSize(30);
        playPauseBtn.setOnClickListener(v -> togglePlayPause());
        ctrlRow.addView(playPauseBtn);

        Button ff = mediaBtn("⏭", dp(56));
        ff.setOnClickListener(v -> seekTo(Math.min(getDuration(), getCurrentPosition() + 10000)));
        ctrlRow.addView(ff);

        panel.addView(ctrlRow);

        // Speed selector
        LinearLayout speedRow = new LinearLayout(this);
        speedRow.setOrientation(LinearLayout.HORIZONTAL);
        speedRow.setGravity(Gravity.CENTER);
        speedRow.setPadding(0, dp(8), 0, 0);
        float[] speeds = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
        for (float spd : speeds) {
            Button b = new Button(this);
            b.setText(spd + "x");
            b.setTextSize(12);
            b.setTextColor(spd == 1.0f ? Color.parseColor("#D0BCFF") : Color.parseColor("#888888"));
            b.setBackgroundColor(Color.TRANSPARENT);
            b.setMinWidth(0); b.setMinimumWidth(0);
            b.setPadding(dp(8), dp(4), dp(8), dp(4));
            final float s = spd;
            b.setOnClickListener(v -> {
                setPlaybackSpeed(s);
                for (int i = 0; i < speedRow.getChildCount(); i++) {
                    Button ch = (Button) speedRow.getChildAt(i);
                    ch.setTextColor(Color.parseColor("#888888"));
                }
                b.setTextColor(Color.parseColor("#D0BCFF"));
            });
            speedRow.addView(b);
        }
        panel.addView(speedRow);

        return panel;
    }

    // ── Media control ─────────────────────────────────────────────────────────
    private void startMedia() {
        if (isVideo && !surfaceReady) return;
        if (mediaPlayer != null) return;
        if (mediaInputStream != null) {
            try { mediaInputStream.close(); } catch (Exception ignored) {}
            mediaInputStream = null;
        }
        isPrepared = false;
        mediaStarted = true;
        mediaPlayer = new MediaPlayer();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                mediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(isVideo ? AudioAttributes.CONTENT_TYPE_MOVIE : AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build());
            } else {
                mediaPlayer.setAudioStreamType(AudioManager.STREAM_MUSIC);
            }
            if (isVideo && videoOutputSurface != null) mediaPlayer.setSurface(videoOutputSurface);
            mediaInputStream = new FileInputStream(file);
            mediaPlayer.setDataSource(mediaInputStream.getFD());
            mediaPlayer.setScreenOnWhilePlaying(isVideo);
            mediaPlayer.setOnVideoSizeChangedListener((mp, width, height) -> {
                videoWidth = width;
                videoHeight = height;
                applyVideoTransform();
            });
            mediaPlayer.setOnPreparedListener(mp -> {
                isPrepared = true;
                loadingBar.setVisibility(View.GONE);
                totalLbl.setText(formatTime(mp.getDuration()));
                videoWidth = mp.getVideoWidth();
                videoHeight = mp.getVideoHeight();
                applyVideoTransform();
                applyPlaybackSpeed();
                if (pendingSeekPosition > 0) {
                    mp.seekTo(Math.min(pendingSeekPosition, mp.getDuration()));
                    pendingSeekPosition = 0;
                }
                if (shouldResumeOnPrepared) {
                    startPlayback();
                } else {
                    playPauseBtn.setText("▶");
                }
            });
            mediaPlayer.setOnCompletionListener(mp -> {
                shouldResumeOnPrepared = false;
                playPauseBtn.setText("▶");
                stopSeekUpdater();
                seekBar.setProgress(seekBar.getMax());
            });
            mediaPlayer.setOnErrorListener((mp, what, extra) -> {
                loadingBar.setVisibility(View.GONE);
                isPrepared = false;
                Toast.makeText(this,
                        (isVideo ? "视频" : "音频") + "播放失败 (" + what + "/" + extra + ")",
                        Toast.LENGTH_SHORT).show();
                playPauseBtn.setText("▶");
                stopSeekUpdater();
                return true;
            });
            mediaPlayer.prepareAsync();
        } catch (Exception e) {
            loadingBar.setVisibility(View.GONE);
            mediaStarted = false;
            isPrepared = false;
            if (mediaPlayer != null) {
                try { mediaPlayer.release(); } catch (Exception ignored) {}
                mediaPlayer = null;
            }
            Toast.makeText(this, "无法打开文件: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void togglePlayPause() {
        if (mediaPlayer == null) return;
        if (!isPrepared) {
            shouldResumeOnPrepared = true;
            return;
        }
        if (mediaPlayer.isPlaying()) {
            mediaPlayer.pause();
            shouldResumeOnPrepared = false;
            playPauseBtn.setText("▶");
            stopSeekUpdater();
        } else {
            startPlayback();
        }
    }

    private void seekTo(int ms) {
        if (mediaPlayer != null && isPrepared) mediaPlayer.seekTo(ms);
    }

    private int getCurrentPosition() {
        if (mediaPlayer != null) { try { return mediaPlayer.getCurrentPosition(); } catch (Exception e) {} }
        return 0;
    }

    private int getDuration() {
        if (mediaPlayer != null) { try { return mediaPlayer.getDuration(); } catch (Exception e) {} }
        return 0;
    }

    private void setPlaybackSpeed(float speed) {
        playbackSpeed = speed;
        applyPlaybackSpeed();
    }

    private void startSeekUpdater() {
        seekUpdater = new Runnable() {
            @Override public void run() {
                if (!isSeeking) {
                    int pos = getCurrentPosition();
                    int dur = getDuration();
                    timeLbl.setText(formatTime(pos));
                    if (dur > 0) seekBar.setProgress((int)(pos * 1000L / dur));
                }
                uiHandler.postDelayed(this, 500);
            }
        };
        uiHandler.post(seekUpdater);
    }

    private void stopSeekUpdater() {
        if (seekUpdater != null) uiHandler.removeCallbacks(seekUpdater);
    }

    private void startPlayback() {
        if (mediaPlayer == null || !isPrepared) return;
        shouldResumeOnPrepared = true;
        mediaPlayer.start();
        playPauseBtn.setText("⏸");
        startSeekUpdater();
    }

    private void applyPlaybackSpeed() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && mediaPlayer != null && isPrepared) {
            try {
                PlaybackParams params = mediaPlayer.getPlaybackParams();
                params.setSpeed(playbackSpeed);
                mediaPlayer.setPlaybackParams(params);
            } catch (Exception ignored) {}
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────
    private void toggleVideoOrientation() {
        if (!isVideo) return;
        if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        }
    }

    private void updateOrientationButton() {
        if (orientationBtn == null) return;
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        orientationBtn.setText(landscape ? "PORT" : "LAND");
        orientationBtn.setContentDescription(landscape ? "Switch to portrait" : "Switch to landscape");
    }

    private void setFullscreen(boolean fullscreen) {
        if (!isVideo) return;
        if (fullscreen && !isPrepared) return;
        isFullscreen = fullscreen;
        applyFullscreenMode();
        if (videoTexture != null) videoTexture.post(this::applyVideoTransform);
    }

    private void applyFullscreenMode() {
        if (!isVideo) return;
        int chromeVisibility = isFullscreen ? View.GONE : View.VISIBLE;
        if (toolbarView != null) toolbarView.setVisibility(chromeVisibility);
        if (controlsView != null) controlsView.setVisibility(chromeVisibility);
        if (loadingBar != null && isFullscreen) loadingBar.setVisibility(View.GONE);

        if (fullscreenBtn != null) {
            fullscreenBtn.setText(isFullscreen ? "EXIT" : "FULL");
            fullscreenBtn.setContentDescription(isFullscreen ? "Exit fullscreen" : "Enter fullscreen");
        }

        View decor = getWindow().getDecorView();
        if (isFullscreen) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            decor.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }
    }

    private void applyVideoTransform() {
        if (videoTexture == null) return;
        int viewWidth = videoTexture.getWidth();
        int viewHeight = videoTexture.getHeight();
        if (viewWidth <= 0 || viewHeight <= 0 || videoWidth <= 0 || videoHeight <= 0) return;

        float fitScale = Math.min(viewWidth / (float) videoWidth, viewHeight / (float) videoHeight);
        float scaleX = (videoWidth * fitScale) / viewWidth;
        float scaleY = (videoHeight * fitScale) / viewHeight;
        Matrix matrix = new Matrix();
        matrix.setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f);
        videoTexture.setTransform(matrix);
    }

    private String formatTime(int ms) {
        long s = TimeUnit.MILLISECONDS.toSeconds(ms);
        return String.format("%d:%02d", s / 60, s % 60);
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024*1024) return String.format("%.1f KB", bytes/1024.0);
        return String.format("%.1f MB", bytes/(1024.0*1024));
    }

    private Button iconBtn(String t) {
        Button b = new Button(this); b.setText(t); b.setTextSize(18);
        b.setBackgroundColor(Color.TRANSPARENT); b.setTextColor(Color.WHITE);
        b.setPadding(0,0,0,0); b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }

    private Button mediaBtn(String t, int size) {
        Button b = new Button(this); b.setText(t); b.setTextSize(24);
        b.setBackgroundColor(Color.TRANSPARENT); b.setTextColor(Color.WHITE);
        b.setPadding(0,0,0,0); b.setMinWidth(0); b.setMinimumWidth(0);
        return b;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("position", getCurrentPosition());
        outState.putBoolean("playWhenReady", mediaPlayer != null && isPrepared && mediaPlayer.isPlaying());
        outState.putFloat("speed", playbackSpeed);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateOrientationButton();
        applyFullscreenMode();
        if (videoTexture != null) videoTexture.post(this::applyVideoTransform);
    }

    @Override
    public void onBackPressed() {
        if (isFullscreen) {
            setFullscreen(false);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (isFullscreen) setFullscreen(false);
        super.onDestroy();
        stopSeekUpdater();
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) mediaPlayer.stop();
            } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
        if (mediaInputStream != null) {
            try { mediaInputStream.close(); } catch (Exception ignored) {}
            mediaInputStream = null;
        }
        if (videoOutputSurface != null) {
            try { videoOutputSurface.release(); } catch (Exception ignored) {}
            videoOutputSurface = null;
        }
        mediaStarted = false;
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isFullscreen) setFullscreen(false);
        if (mediaPlayer != null && mediaPlayer.isPlaying()) {
            mediaPlayer.pause();
            playPauseBtn.setText("▶");
        }
        stopSeekUpdater();
    }
}
