package com.suleiman.sfile;

import android.app.Activity;
import android.app.ProgressDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Storage analyzer: usage overview, per-category breakdown, largest files and
 * folders, duplicate candidates, empty folders and stale files. Read-only:
 * nothing here ever deletes anything.
 */
public class AnalyzerActivity extends Activity {

    private boolean light;
    private LinearLayout body;
    private TextView head;

    private static final long OLD_MS = 90L * 24 * 3600 * 1000;
    private static final long DUP_HASH_BYTES = 128 * 1024;
    private static final long DUP_MIN_SIZE = 1024 * 1024; // only files >= 1 MB
    private static final long SCAN_BUDGET_MS = 25000;

    static class Row {
        String label;
        String sub;
        long value;      // sort/weight value
        File target;     // null = not navigable
        boolean dir;
        int color;
        Row(String l, String s, long v, File t, boolean d) { label = l; sub = s; value = v; target = t; dir = d; color = 0; }
    }

    private final List<Row> largestFiles = new ArrayList<>();
    private final List<Row> largestFolders = new ArrayList<>();
    private final List<Row> dupGroups = new ArrayList<>();
    private final List<Row> emptyDirs = new ArrayList<>();
    private final List<Row> oldFiles = new ArrayList<>();
    private final Map<String, Long> categorySizes = new HashMap<>();
    private long walked = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        light = Theme.isLight(new SettingsStore(this).theme());

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.bg(light));

        head = new TextView(this);
        head.setText("Storage analyzer");
        head.setTextColor(Theme.fg(light)); head.setTextSize(20); head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setPadding(dp(16), dp(16), dp(16), dp(4));
        root.addView(head);

        TextView hint = new TextView(this);
        hint.setText("Tap a folder to open it in Sfile");
        hint.setTextColor(Theme.sub(light)); hint.setTextSize(12);
        hint.setPadding(dp(16), 0, dp(16), dp(8));
        root.addView(hint);

        ScrollView sv = new ScrollView(this);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), 0, dp(12), dp(16));
        sv.addView(body, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);

        final ProgressDialog pd = new ProgressDialog(this);
        pd.setMessage("Analyzing storage…");
        pd.setCancelable(false);
        pd.show();
        new Thread(() -> {
            File rootDir = Environment.getExternalStorageDirectory();
            walk(rootDir, 0, System.currentTimeMillis());
            runOnUiThread(() -> {
                try { pd.dismiss(); } catch (Throwable ignored) { }
                render(rootDir);
            });
        }).start();
    }

    // ---- scan ----------------------------------------------------------------

    private void walk(File dir, int depth, long deadline) {
        if (depth > 6 || System.currentTimeMillis() > deadline) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        boolean anyKid = false;
        for (File k : kids) {
            String n = k.getName();
            if (n.startsWith(".")) continue;
            anyKid = true;
            if (k.isDirectory()) {
                walk(k, depth + 1, deadline);
            } else {
                long sz = k.length();
                categorize(n.toLowerCase(Locale.US), sz);
                if (largestFiles.size() < 40 || sz > smallest(largestFiles)) {
                    largestFiles.add(new Row(n, pathLabel(k) + "  •  " + humanSize(sz), sz, k, false));
                }
                long age = System.currentTimeMillis() - k.lastModified();
                if (age > OLD_MS && sz > 512 * 1024) {
                    oldFiles.add(new Row(n, pathLabel(k) + "  •  " + humanSize(sz) + "  •  untouched " + days(age), sz, k, false));
                }
                walked += sz;
            }
        }
        if (!anyKid && depth > 0 && !dir.getName().startsWith(".")) {
            emptyDirs.add(new Row(dir.getName(), pathLabel(dir), 0, dir, true));
        }
    }

    private void categorize(String name, long sz) {
        String cat = null;
        if (name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") || name.endsWith(".webp")
                || name.endsWith(".gif") || name.endsWith(".bmp") || name.endsWith(".heic")) cat = "Images";
        else if (name.endsWith(".mp3") || name.endsWith(".m4a") || name.endsWith(".wav") || name.endsWith(".ogg")
                || name.endsWith(".flac") || name.endsWith(".aac") || name.endsWith(".opus")) cat = "Audio";
        else if (name.endsWith(".mp4") || name.endsWith(".mkv") || name.endsWith(".webm") || name.endsWith(".avi")
                || name.endsWith(".mov") || name.endsWith(".3gp")) cat = "Videos";
        else if (name.endsWith(".pdf") || name.endsWith(".doc") || name.endsWith(".docx") || name.endsWith(".txt")
                || name.endsWith(".md") || name.endsWith(".xls") || name.endsWith(".xlsx") || name.endsWith(".ppt")
                || name.endsWith(".pptx") || name.endsWith(".csv") || name.endsWith(".rtf")) cat = "Documents";
        else if (name.endsWith(".apk") || name.endsWith(".apks") || name.endsWith(".xapk")) cat = "Apps";
        else if (name.endsWith(".zip") || name.endsWith(".rar") || name.endsWith(".7z") || name.endsWith(".tar")
                || name.endsWith(".gz")) cat = "Archives";
        else cat = "Other";
        Long cur = categorySizes.get(cat);
        categorySizes.put(cat, (cur == null ? 0 : cur) + sz);
    }

    private long smallest(List<Row> rows) {
        long min = Long.MAX_VALUE;
        for (Row r : rows) if (r.value < min) min = r.value;
        return min;
    }

    private String pathLabel(File f) {
        String root = Environment.getExternalStorageDirectory().getAbsolutePath();
        String p = f.getAbsolutePath();
        return p.startsWith(root) ? p.substring(root.length() + 1) : p;
    }

    private String days(long ms) {
        long d = ms / (24L * 3600 * 1000);
        if (d < 1) return "today";
        return d + " day" + (d == 1 ? "" : "s") + " ago";
    }

    // ---- render ----------------------------------------------------------------

    private void render(File rootDir) {
        long total = totalBytes(rootDir);
        long free = freeBytes(rootDir);
        long used = total > free ? total - free : 0;
        int pct = total > 0 ? (int) (used * 100 / total) : 0;

        body.removeAllViews();

        // usage hero
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setBackground(Theme.hero(this, light));
        hero.setPadding(dp(14), dp(14), dp(14), dp(12));
        TextView t1 = new TextView(this);
        t1.setText("USED  " + humanSize(used) + "  /  " + humanSize(total) + "   (" + pct + "%)");
        t1.setTextColor(Theme.fg(light)); t1.setTextSize(14); t1.setTypeface(Typeface.DEFAULT_BOLD);
        TextView t2 = new TextView(this);
        t2.setText("Available: " + humanSize(free));
        t2.setTextColor(Theme.sub(light)); t2.setTextSize(12);
        t2.setPadding(0, dp(4), 0, dp(10));
        hero.addView(t1); hero.addView(t2);
        // bar
        android.view.View bar = analyzerBar(pct);
        hero.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)));
        body.addView(hero);
        body.addView(spacer(10));

        // category breakdown (of walked files)
        addSection("By category (files Sfile can see)");
        long catTotal = 0;
        for (Long v : categorySizes.values()) catTotal += v;
        List<Map.Entry<String, Long>> cats = new ArrayList<>(categorySizes.entrySet());
        Collections.sort(cats, (a, b) -> Long.compare(b.getValue(), a.getValue()));
        int[] palette = {0xFF3E93FF, 0xFFFBA214, 0xFF43D9A3, 0xFFA78BFA, 0xFF7FD4FF, 0xFFFF7B72, 0xFF8DA2C8};
        int ci = 0;
        for (Map.Entry<String, Long> c : cats) {
            int share = catTotal > 0 ? (int) (c.getValue() * 100 / catTotal) : 0;
            Row r = new Row(c.getKey(), humanSize(c.getValue()) + "  •  " + share + "% of scanned files", c.getValue(),
                    new File(rootDir, ""), false);
            r.color = palette[ci++ % palette.length];
            body.addView(breakdownRow(r, catTotal));
        }
        body.addView(spacer(12));

        // largest folders (walked top level)
        addSection("Largest folders (top level)");
        File[] top = rootDir.listFiles();
        List<FileSize> fs = new ArrayList<>();
        if (top != null) {
            for (File f : top) {
                if (f.getName().startsWith(".")) continue;
                if (f.isDirectory()) fs.add(new FileSize(f, folderSize(f, 0)));
            }
        }
        Collections.sort(fs, (a, b) -> Long.compare(b.size, a.size));
        int n = Math.min(fs.size(), 10);
        for (int i = 0; i < n; i++) {
            FileSize r = fs.get(i);
            addNavRow(r.f.getName() + "/", humanSize(r.size), r.f);
        }
        body.addView(spacer(12));

        // largest files
        addSection("Largest files");
        Collections.sort(largestFiles, (a, b) -> Long.compare(b.value, a.value));
        for (int i = 0; i < Math.min(largestFiles.size(), 15); i++) {
            Row r = largestFiles.get(i);
            addNavRow(r.label, r.sub, r.target);
        }
        body.addView(spacer(12));

        // duplicate candidates (hash-based)
        addSection("Duplicate candidates");
        if (dupGroups.isEmpty()) findDuplicates();
        if (dupGroups.isEmpty()) {
            body.addView(noteRow("No duplicate files found among files over " + humanSize(DUP_MIN_SIZE) + "."));
        } else {
            for (int i = 0; i < Math.min(dupGroups.size(), 12); i++) {
                Row r = dupGroups.get(i);
                body.addView(noteRow(r.label + (r.sub.isEmpty() ? "" : "\n" + r.sub)));
            }
        }
        body.addView(spacer(12));

        // empty folders
        addSection("Empty folders");
        if (emptyDirs.isEmpty()) {
            body.addView(noteRow("None found."));
        } else {
            Collections.sort(emptyDirs, Comparator.comparing(r -> r.label));
            for (int i = 0; i < Math.min(emptyDirs.size(), 15); i++) {
                Row r = emptyDirs.get(i);
                addNavRow(r.label, r.sub, r.target);
            }
            if (emptyDirs.size() > 15) body.addView(noteRow("…and " + (emptyDirs.size() - 15) + " more."));
        }
        body.addView(spacer(12));

        // old files
        addSection("Old files (90+ days, over 512 KB)");
        if (oldFiles.isEmpty()) {
            body.addView(noteRow("Nothing stale found."));
        } else {
            Collections.sort(oldFiles, (a, b) -> Long.compare(b.value, a.value));
            for (int i = 0; i < Math.min(oldFiles.size(), 15); i++) {
                Row r = oldFiles.get(i);
                addNavRow(r.label, r.sub, r.target);
            }
            if (oldFiles.size() > 15) body.addView(noteRow("…and " + (oldFiles.size() - 15) + " more."));
        }
        body.addView(spacer(4));
        body.addView(noteRow("Sfile never deletes anything automatically."));
    }

    private void addSection(String s) {
        TextView t = new TextView(this);
        t.setText(s.toUpperCase(Locale.US));
        t.setTextColor(Theme.accent2(light)); t.setTextSize(11); t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLetterSpacing(0.12f);
        t.setPadding(dp(6), dp(12), dp(4), dp(6));
        body.addView(t);
    }

    private LinearLayout noteRow(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Theme.sub(light)); t.setTextSize(12);
        t.setPadding(dp(8), dp(2), dp(8), dp(2));
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.addView(t);
        return l;
    }

    /** Category bar: colored share of the scanned total. */
    private LinearLayout breakdownRow(Row r, long catTotal) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(8), dp(6), dp(8), dp(6));

        LinearLayout head2 = new LinearLayout(this);
        head2.setOrientation(LinearLayout.HORIZONTAL);
        head2.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(this);
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        d.setColor(r.color);
        dot.setBackground(d);
        head2.addView(dot, new LinearLayout.LayoutParams(dp(10), dp(10)));
        TextView name = new TextView(this);
        name.setText(r.label);
        name.setTextColor(Theme.fg(light)); name.setTextSize(14); name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setPadding(dp(8), 0, 0, 0);
        head2.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView val = new TextView(this);
        val.setText(r.sub);
        val.setTextColor(Theme.sub(light)); val.setTextSize(12);
        head2.addView(val);
        row.addView(head2);

        View share = new View(this);
        android.graphics.drawable.GradientDrawable sd = new android.graphics.drawable.GradientDrawable();
        sd.setCornerRadius(dp(4));
        sd.setColor(r.color);
        share.setBackground(sd);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(6), Math.max(0.02f, (float) ((double) r.value / Math.max(1, catTotal))));
        slp.topMargin = dp(5);
        LinearLayout barRow = new LinearLayout(this);
        barRow.setOrientation(LinearLayout.HORIZONTAL);
        barRow.addView(share, slp);
        View rest = new View(this);
        rest.setBackgroundColor(Color.TRANSPARENT);
        barRow.addView(rest, new LinearLayout.LayoutParams(0, dp(6), Math.max(0.01f, 1f - (float) ((double) r.value / Math.max(1, catTotal)))));
        row.addView(barRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /** Tappable row: folders/files open in the main browser. */
    private void addNavRow(String title, String sub, final File target) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setClickable(target != null);
        row.setPadding(dp(8), dp(8), dp(8), dp(8));
        TextView t = new TextView(this);
        t.setText(title); t.setTextColor(Theme.fg(light)); t.setTextSize(14); t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        TextView s = new TextView(this);
        s.setText(sub); s.setTextColor(Theme.sub(light)); s.setTextSize(11); s.setSingleLine(true);
        s.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        s.setPadding(0, dp(2), 0, 0);
        row.addView(t); row.addView(s);
        row.setBackground(Theme.box(this, Theme.card(light), 12, Theme.line(light), 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        row.setLayoutParams(lp);
        if (target != null) {
            row.setOnClickListener(v -> {
                Intent i = new Intent(this, MainActivity.class);
                i.setAction(Intent.ACTION_MAIN);
                i.putExtra("open_path", target.getAbsolutePath());
                i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(i);
                finish();
            });
        }
        body.addView(row);
    }

    /** Duplicate detection: group by size, then hash the first 128 KB. */
    private void findDuplicates() {
        // index largest files by size
        Map<Long, List<File>> bySize = new HashMap<>();
        for (Row r : largestFiles) {
            if (r.target == null || r.value < DUP_MIN_SIZE) continue;
            List<File> l = bySize.get(r.value);
            if (l == null) { l = new ArrayList<>(); bySize.put(r.value, l); }
            l.add(r.target);
        }
        Map<String, List<File>> byHash = new HashMap<>();
        for (Map.Entry<Long, List<File>> e : bySize.entrySet()) {
            if (e.getValue().size() < 2) continue;
            for (File f : e.getValue()) {
                String h = headHash(f);
                if (h == null) continue;
                List<File> l = byHash.get(h);
                if (l == null) { l = new ArrayList<>(); byHash.put(h, l); }
                l.add(f);
            }
        }
        for (Map.Entry<String, List<File>> e : byHash.entrySet()) {
            if (e.getValue().size() < 2) continue;
            StringBuilder sb = new StringBuilder();
            long wasted = 0;
            for (File f : e.getValue()) {
                if (sb.length() > 0) sb.append("\n");
                sb.append("• ").append(pathLabel(f)).append("  (").append(humanSize(f.length())).append(")");
                wasted += f.length();
            }
            wasted -= e.getValue().get(0).length();
            dupGroups.add(new Row(e.getValue().get(0).getName() + " ×" + e.getValue().size()
                            + "  —  " + humanSize(wasted) + " recoverable", sb.toString(), 0, null, false));
        }
    }

    private String headHash(File f) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (java.io.InputStream in = new java.io.FileInputStream(f)) {
                byte[] buf = new byte[64 * 1024];
                long left = DUP_HASH_BYTES;
                int n;
                while (left > 0 && (n = in.read(buf, 0, (int) Math.min(buf.length, left))) > 0) {
                    md.update(buf, 0, n);
                    left -= n;
                }
            }
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    // ---- small helpers -------------------------------------------------------

    private View analyzerBar(int pct) {
        final int p = Math.max(0, Math.min(100, pct));
        return new View(this) {
            @Override protected void onDraw(android.graphics.Canvas c) {
                float w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;
                float r = h / 2f;
                android.graphics.Paint track = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                track.setColor(Theme.barBg(light));
                c.drawRoundRect(0, 0, w, h, r, r, track);
                android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                fill.setShader(new android.graphics.LinearGradient(0, 0, w, 0,
                        Theme.accentFor("blue", light)[0], Theme.accentFor("blue", light)[1], android.graphics.Shader.TileMode.CLAMP));
                float fw = Math.max(h, w * p / 100f);
                c.drawRoundRect(0, 0, fw, h, r, r, fill);
            }
        };
    }

    private TextView spacer(int dpv) {
        TextView t = new TextView(this);
        t.setTextSize(4);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(dpv));
        t.setLayoutParams(lp);
        return t;
    }

    private int dp(int v) { return Theme.dp(this, v); }

    static class FileSize { File f; long size; FileSize(File f, long s) { this.f = f; this.size = s; } }

    private long folderSize(File f, int depth) {
        if (f == null || !f.exists() || depth > 4) return 0;
        if (f.isFile()) return f.length();
        long sum = 0;
        File[] kids = f.listFiles();
        if (kids == null) return 0;
        for (File k : kids) { sum += folderSize(k, depth + 1); if (sum > 5L * 1024 * 1024 * 1024) break; }
        return sum;
    }

    private long totalBytes(File f) { try { StatFs s = new StatFs(f.getAbsolutePath()); return s.getTotalBytes(); } catch (Exception e) { return 0; } }
    private long freeBytes(File f) { try { StatFs s = new StatFs(f.getAbsolutePath()); return s.getAvailableBytes(); } catch (Exception e) { return 0; } }

    private static String humanSize(long b) {
        if (b < 0) return "—";
        if (b < 1024) return b + " B";
        double v = b;
        String[] u = {"KB", "MB", "GB", "TB"};
        int i = -1;
        while (v >= 1024 && i < u.length - 1) { v /= 1024; i++; }
        return String.format(Locale.US, "%.1f %s", v, u[i < 0 ? 0 : i]);
    }
}
