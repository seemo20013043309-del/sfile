package com.suleiman.sfile;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.io.File;
import java.util.Locale;

/** In-app audio player (MediaPlayer + seek bar) and video player (VideoView). */
public class MediaActivity extends Activity {

    private File file;
    private boolean video;
    private MediaPlayer player;
    private VideoView videoView;
    private SeekBar seek;
    private TextView time, state;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean seeking = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTheme(android.R.style.Theme_DeviceDefault_NoActionBar);
        String path = getIntent().getStringExtra("path");
        file = path == null ? null : new File(path);
        if (file == null || !file.exists()) { finish(); return; }
        String n = file.getName().toLowerCase(Locale.US);
        video = n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".webm") || n.endsWith(".avi")
                || n.endsWith(".mov") || n.endsWith(".3gp") || n.endsWith(".m4v") || n.endsWith(".ts");
        if (video) buildVideo(); else buildAudio();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private Uri uri() { return FileContentProvider.uriFor(file); }

    // ------------------------------------------------------------------ video

    private void buildVideo() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        videoView = new VideoView(this);
        videoView.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        MediaController mc = new MediaController(this);
        mc.setAnchorView(videoView);
        videoView.setMediaController(mc);
        videoView.setVideoURI(uri());
        videoView.setOnPreparedListener(mp -> {
            mp.setLooping(false);
            videoView.start();
        });
        videoView.setOnErrorListener((mp, what, extra) -> {
            Toast.makeText(this, "This video codec is not supported here", Toast.LENGTH_LONG).show();
            return true;
        });
        root.addView(videoView);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(10), dp(8), dp(10), dp(8));
        TextView title = new TextView(this);
        title.setText(file.getName());
        title.setTextColor(Theme.fg(false));
        title.setTextSize(12);
        title.setSingleLine(true);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(title);
        bar.addView(btn("Open with…", v -> openWith()));
        root.addView(bar);

        setContentView(root);
    }

    // ------------------------------------------------------------------ audio

    private void buildAudio() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.bg(false));
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(18), dp(28), dp(18), dp(18));

        TextView art = new TextView(this);
        art.setText("🎵");
        art.setTextSize(72);
        art.setGravity(Gravity.CENTER);
        root.addView(art);

        TextView title = new TextView(this);
        title.setText(file.getName());
        title.setTextColor(Theme.fg(false));
        title.setTextSize(18);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(10), 0, dp(2));
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText(Mime.humanSize(file.length()) + "  •  " + file.getParent());
        sub.setTextColor(Theme.sub(false));
        sub.setTextSize(11);
        sub.setGravity(Gravity.CENTER);
        sub.setSingleLine(true);
        root.addView(sub);

        seek = new SeekBar(this);
        seek.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        seek.setPadding(0, dp(20), 0, 0);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser && player != null) player.seekTo(p);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar s) { seeking = false; }
        });
        root.addView(seek);

        time = new TextView(this);
        time.setTextColor(Theme.sub(false));
        time.setTextSize(11);
        time.setGravity(Gravity.CENTER);
        root.addView(time);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, dp(16), 0, 0);
        controls.addView(btn("⏮", v -> seekBy(-10000)));
        controls.addView(btn("⏯", v -> toggle()));
        controls.addView(btn("⏭", v -> seekBy(10000)));
        root.addView(controls);

        state = new TextView(this);
        state.setTextColor(Theme.accent(false));
        state.setTextSize(12);
        state.setGravity(Gravity.CENTER);
        state.setPadding(0, dp(12), 0, 0);
        root.addView(state);

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER);
        bottom.setPadding(0, dp(24), 0, 0);
        bottom.addView(btn("Open with…", v -> openWith()));
        root.addView(bottom);

        setContentView(root);

        player = new MediaPlayer();
        try {
            player.setDataSource(this, uri());
            player.setOnPreparedListener(mp -> {
                seek.setMax(Math.max(mp.getDuration(), 1));
                mp.start();
                state.setText("Playing");
                tick();
            });
            player.setOnCompletionListener(mp -> state.setText("Finished"));
            player.setOnErrorListener((mp, what, extra) -> { state.setText("Cannot play this file"); return true; });
            player.prepareAsync();
        } catch (Exception e) {
            state.setText("Cannot play: " + e.getMessage());
        }
    }

    private void tick() {
        if (player == null) return;
        try {
            if (!seeking) seek.setProgress(player.getCurrentPosition());
            time.setText(fmt(player.getCurrentPosition()) + "  /  " + fmt(player.getDuration()));
        } catch (Exception ignored) { }
        ui.postDelayed(this::tick, 500);
    }

    private String fmt(int ms) {
        if (ms <= 0) return "0:00";
        int s = ms / 1000;
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private void toggle() {
        if (player == null) return;
        try {
            if (player.isPlaying()) { player.pause(); state.setText("Paused"); }
            else { player.start(); state.setText("Playing"); }
        } catch (Exception ignored) { }
    }

    private void seekBy(int ms) {
        if (player == null) return;
        try { player.seekTo(Math.max(0, Math.min(player.getDuration(), player.getCurrentPosition() + ms))); }
        catch (Exception ignored) { }
    }

    private TextView btn(String label, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(Color.WHITE);
        t.setTextSize(22);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(10), dp(16), dp(10));
        t.setOnClickListener(l);
        return t;
    }

    private void openWith() {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri(), Mime.typeOf(file));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(Intent.createChooser(i, "Open with")); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "No app for that format", Toast.LENGTH_SHORT).show(); }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (player != null) { try { player.pause(); } catch (Exception ignored) {} }
        if (videoView != null) { try { videoView.pause(); } catch (Exception ignored) {} }
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (player != null) { try { player.release(); } catch (Exception ignored) {} player = null; }
        if (videoView != null) { try { videoView.stopPlayback(); } catch (Exception ignored) {} }
        super.onDestroy();
    }
}
