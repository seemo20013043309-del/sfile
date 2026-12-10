package com.suleiman.sfile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Photo viewer styled after Google Photos: black stage, top bar with back +
 * date/time and an overflow menu, swipe to move through the folder, a pill
 * button above the bottom bar, and an icon bottom bar (Share / Delete / Info).
 */
public class ImageViewerActivity extends Activity {

    private final List<File> siblings = new ArrayList<>();
    private int index = 0;
    private ImageView image;
    private TextView titleView, timeView, counterView;
    private Matrix matrix = new Matrix();
    private float scale = 1f, lastX, lastY;
    private ScaleGestureDetector scaler;
    private GestureDetector gestures;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTheme(android.R.style.Theme_DeviceDefault_NoActionBar);
        String path = getIntent().getStringExtra("path");
        if (path == null) { finish(); return; }
        File start = new File(path);
        collectSiblings(start);
        if (siblings.isEmpty()) { finish(); return; }
        buildUi();
        show(index);
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void collectSiblings(File start) {
        File dir = start.getParentFile();
        if (dir != null) {
            File[] all = dir.listFiles();
            if (all != null) {
                for (File f : all) {
                    if (f.isFile() && isImage(f.getName())) siblings.add(f);
                }
                siblings.sort(Comparator.comparing(File::lastModified).reversed());
            }
        }
        index = siblings.indexOf(start);
        if (index < 0) { siblings.add(0, start); index = 0; }
    }

    private boolean isImage(String n) {
        n = n.toLowerCase(Locale.US);
        return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp")
                || n.endsWith(".gif") || n.endsWith(".bmp") || n.endsWith(".heic") || n.endsWith(".heif");
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        // ---- top bar: back, date + time, overflow ---------------------------------
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(10), dp(6), dp(10));
        root.addView(bar);

        TextView back = iconBtn("\u2190");
        back.setOnClickListener(v -> finish());
        bar.addView(back);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titles.setPadding(dp(8), 0, dp(8), 0);
        titleView = new TextView(this);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(18);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setSingleLine(true);
        titles.addView(titleView);
        timeView = new TextView(this);
        timeView.setTextColor(0xFF9AA0A6);
        timeView.setTextSize(12);
        timeView.setSingleLine(true);
        titles.addView(timeView);
        bar.addView(titles);

        TextView more = iconBtn("\u22EE");
        more.setOnClickListener(v -> showMenu());
        bar.addView(more);

        counterView = new TextView(this);
        counterView.setTextColor(0xFF80868B);
        counterView.setTextSize(11);
        counterView.setPadding(dp(16), 0, dp(16), dp(4));
        root.addView(counterView);

        // ---- the photo -------------------------------------------------------------
        image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.MATRIX);
        image.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        scaler = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                float f = d.getScaleFactor();
                scale = Math.max(1f, Math.min(8f, scale * f));
                matrix.setScale(scale, scale, d.getFocusX(), d.getFocusY());
                image.setImageMatrix(matrix);
                return true;
            }
        });
        gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (scale > 1.05f || e1 == null || e2 == null) return false;
                float dx = e2.getX() - e1.getX(), dy = e2.getY() - e1.getY();
                if (Math.abs(dx) > Math.abs(dy) * 1.4f && Math.abs(dx) > dp(70)) {
                    step(dx < 0 ? 1 : -1);
                    return true;
                }
                if (dy > dp(90) && Math.abs(dy) > Math.abs(dx) * 1.4f) { finish(); return true; }
                return false;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (scale > 1.05f) { fitNow(); }
                else {
                    scale = 2.5f;
                    matrix.setScale(scale, scale, e.getX(), e.getY());
                    image.setImageMatrix(matrix);
                }
                return true;
            }
        });

        image.setOnTouchListener((v, ev) -> {
            scaler.onTouchEvent(ev);
            gestures.onTouchEvent(ev);
            if (ev.getPointerCount() == 1 && scale > 1.05f) {
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) { lastX = ev.getX(); lastY = ev.getY(); }
                else if (ev.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    float dx = ev.getX() - lastX, dy = ev.getY() - lastY;
                    lastX = ev.getX(); lastY = ev.getY();
                    matrix.postTranslate(dx, dy);
                    image.setImageMatrix(matrix);
                }
            }
            return true;
        });

        root.addView(image);

        // ---- pill button, the Lens-style chip --------------------------------------
        LinearLayout pillWrap = new LinearLayout(this);
        pillWrap.setGravity(Gravity.CENTER);
        pillWrap.setPadding(0, dp(2), 0, dp(6));
        TextView pill = new TextView(this);
        pill.setText("Open with\u2026");
        pill.setTextColor(Color.WHITE);
        pill.setTextSize(14);
        pill.setTypeface(Typeface.DEFAULT_BOLD);
        pill.setPadding(dp(22), dp(10), dp(22), dp(10));
        GradientPill bg = new GradientPill(0xE6202124);
        pill.setBackground(bg);
        pill.setOnClickListener(v -> openWith());
        pillWrap.addView(pill);
        root.addView(pillWrap);

        // ---- bottom bar: Share / Delete / Info -------------------------------------
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(8), dp(6), dp(8), dp(14));
        bottom.addView(bottomBtn("\uD83D\uDCE4", "Share", v -> shareCurrent()), row());
        bottom.addView(bottomBtn("\uD83D\uDDD1", "Delete", v -> deleteCurrent()), row());
        bottom.addView(bottomBtn("\u2139", "Info", v -> showInfo()), row());
        root.addView(bottom);

        setContentView(root);
    }

    private LinearLayout.LayoutParams row() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    /** Rounded pill background without needing a drawable XML. */
    private static class GradientPill extends android.graphics.drawable.GradientDrawable {
        GradientPill(int color) {
            setColor(color);
            setCornerRadius(64);
        }
    }

    private TextView iconBtn(String glyph) {
        TextView t = new TextView(this);
        t.setText(glyph);
        t.setTextColor(Color.WHITE);
        t.setTextSize(22);
        t.setGravity(Gravity.CENTER);
        t.setMinWidth(dp(44));
        t.setMinHeight(dp(44));
        t.setPadding(dp(8), dp(4), dp(8), dp(4));
        return t;
    }

    private View bottomBtn(String glyph, String label, View.OnClickListener l) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setOnClickListener(l);
        col.setPadding(dp(4), dp(2), dp(4), dp(2));
        TextView g = new TextView(this);
        g.setText(glyph);
        g.setTextColor(Color.WHITE);
        g.setTextSize(20);
        g.setGravity(Gravity.CENTER);
        col.addView(g);
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(0xFFBDC1C6);
        t.setTextSize(11);
        t.setGravity(Gravity.CENTER);
        col.addView(t);
        return col;
    }

    private void showMenu() {
        final File f = siblings.get(index);
        final String[] items = { "Open with\u2026", "Details" };
        new AlertDialog.Builder(this).setTitle(f.getName()).setItems(items, (d, w) -> {
            if (w == 0) openWith(); else showInfo();
        }).show();
    }

    private void step(int d) {
        if (siblings.isEmpty()) return;
        index = (index + d + siblings.size()) % siblings.size();
        show(index);
    }

    private void show(int i) {
        final File f = siblings.get(i);
        image.setImageBitmap(null);
        new Thread(() -> {
            final Bitmap bmp = decode(f, 2048);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (bmp == null) {
                    Toast.makeText(this, "Cannot decode this image", Toast.LENGTH_SHORT).show();
                    siblings.remove(i);
                    if (siblings.isEmpty()) { finish(); return; }
                    int next = Math.min(i, siblings.size() - 1);
                    index = next;
                    show(next);
                    return;
                }
                image.setImageBitmap(bmp);
                scale = 1f;
                fit();
                titleView.setText(dateLabel(f.lastModified()));
                timeView.setText(new SimpleDateFormat("HH:mm", Locale.US).format(new Date(f.lastModified())));
                counterView.setText(f.getName() + "  \u2022  " + (i + 1) + "/" + siblings.size());
            });
        }).start();
    }

    private String dateLabel(long ms) {
        Calendar c = Calendar.getInstance();
        Calendar t = Calendar.getInstance();
        t.setTimeInMillis(ms);
        if (sameDay(c, t)) return "Today";
        c.add(Calendar.DAY_OF_MONTH, -1);
        if (sameDay(c, t)) return "Yesterday";
        return new SimpleDateFormat("d MMM yyyy", Locale.US).format(new Date(ms));
    }

    private boolean sameDay(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    private void fit() { image.post(this::fitNow); }

    private void fitNow() {
        if (image.getDrawable() == null) return;
        int vw = image.getWidth(), vh = image.getHeight();
        int bw = image.getDrawable().getIntrinsicWidth(), bh = image.getDrawable().getIntrinsicHeight();
        if (vw <= 0 || vh <= 0 || bw <= 0 || bh <= 0) return;
        float s = Math.min((float) vw / bw, (float) vh / bh);
        matrix = new Matrix();
        matrix.postScale(s, s);
        matrix.postTranslate((vw - bw * s) / 2f, (vh - bh * s) / 2f);
        scale = 1f;
        image.setImageMatrix(matrix);
    }

    private Bitmap decode(File f, int maxDim) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int sample = 1;
            int longest = Math.max(o.outWidth, o.outHeight);
            while (longest / sample > maxDim) sample *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), d);
        } catch (Throwable t) { return null; }
    }

    // ---- bottom bar actions --------------------------------------------------------

    private void shareCurrent() {
        File f = siblings.get(index);
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(Mime.typeOf(f));
        i.putExtra(Intent.EXTRA_STREAM, FileContentProvider.uriFor(f));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(Intent.createChooser(i, "Share " + f.getName())); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "No app to share with", Toast.LENGTH_SHORT).show(); }
    }

    private void deleteCurrent() {
        final File f = siblings.get(index);
        new AlertDialog.Builder(this).setTitle("Move to Recycle Bin")
                .setMessage("Move \"" + f.getName() + "\" to Recycle Bin?")
                .setPositiveButton("Move", (d, w) -> {
                    new Thread(() -> {
                        final boolean ok = trash(f);
                        runOnUiThread(() -> {
                            if (!ok) { Toast.makeText(this, "Could not move to Recycle Bin", Toast.LENGTH_SHORT).show(); return; }
                            Toast.makeText(this, "Moved to Recycle Bin", Toast.LENGTH_SHORT).show();
                            siblings.remove(index);
                            if (siblings.isEmpty()) { finish(); return; }
                            if (index >= siblings.size()) index = siblings.size() - 1;
                            show(index);
                        });
                    }).start();
                })
                .setNegativeButton("Cancel", null).show();
    }

    /** Same Recycle Bin convention the main app uses: trash + .meta/<name>.path sidecar. */
    private boolean trash(File f) {
        try {
            File t = new File(getExternalFilesDir(null), "trash");
            File metaDir = new File(t, ".meta");
            t.mkdirs(); metaDir.mkdirs();
            File dst = new File(t, System.currentTimeMillis() + "_" + f.getName());
            File meta = new File(metaDir, dst.getName() + ".path");
            FileWriter w = new FileWriter(meta);
            w.write(f.getAbsolutePath());
            w.close();
            if (f.renameTo(dst)) return true;
            boolean ok = copyRecursive(f, dst) && deleteRecursive(f);
            if (!ok) meta.delete();
            return ok;
        } catch (Exception e) { return false; }
    }

    private boolean copyRecursive(File src, File dst) {
        try {
            if (src.isDirectory()) {
                dst.mkdirs();
                File[] kids = src.listFiles();
                if (kids != null) for (File k : kids) if (!copyRecursive(k, new File(dst, k.getName()))) return false;
                return true;
            }
            InputStream in = new FileInputStream(src);
            OutputStream out = new FileOutputStream(dst);
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close(); out.close();
            return true;
        } catch (Exception e) { return false; }
    }

    private boolean deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) if (!deleteRecursive(k)) return false;
        }
        return f.delete();
    }

    private void showInfo() {
        File f = siblings.get(index);
        String msg = "Name: " + f.getName()
                + "\nPath: " + f.getParent()
                + "\nSize: " + Mime.humanSize(f.length())
                + "\nModified: " + dateLabel(f.lastModified()) + " "
                + new SimpleDateFormat("d MMM yyyy HH:mm", Locale.US).format(new Date(f.lastModified()))
                + "\nImage: " + (index + 1) + " of " + siblings.size();
        new AlertDialog.Builder(this).setTitle("Details").setMessage(msg)
                .setPositiveButton("OK", null).show();
    }

    private void openWith() {
        File f = siblings.get(index);
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(FileContentProvider.uriFor(f), Mime.typeOf(f));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(Intent.createChooser(i, "Open " + f.getName())); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "No app for that format", Toast.LENGTH_SHORT).show(); }
    }
}
