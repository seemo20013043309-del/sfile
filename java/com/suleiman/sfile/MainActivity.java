package com.suleiman.sfile;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.animation.ValueAnimator;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {

    private SettingsStore store;
    private File currentDir;
    private final List<File> items = new ArrayList<>();
    private FileAdapter adapter;

    private FrameLayout content;
    private LinearLayout homeView;
    private LinearLayout browserView;

    private TextView titleView;
    private TextView storageView;
    private TextView pathView;
    private TextView footer;
    private ListView list;
    private LinearLayout navBar;
    private LinearLayout clipboardBar;
    private TextView clipboardLabel;
    private Button clipPasteBtn;
    private Button clipToBtn;
    private LinearLayout selectionBar;
    private TextView selectionLabel;
    private GridView grid;
    private Button gridToggleBtn;
    private HorizontalScrollView crumbBar;
    private LinearLayout crumbInner;
    private LinearLayout emptyView;
    private boolean gridMode = false;
    private int skeletonCount = 0;
    private final java.util.Set<String> thumbLoading = new HashSet<>();

    private int sortMode = 0;
    private boolean searching = false;
    private String searchQuery = null;

    /** Clipboard: any number of items, cut or copy, kept in prefs so it survives restarts. */
    private final List<File> clipFiles = new ArrayList<>();
    private boolean clipCut;
    /** Multi-select mode driven from the list itself. */
    private boolean selectionMode = false;
    private final Set<String> selected = new HashSet<>();
    private final java.util.ArrayDeque<File> installQueue = new java.util.ArrayDeque<>();
    private Button installSelBtn;
    /**
     * App icons decoded from .apk files, keyed by absolute path. Small bitmaps in a bounded
     * cache: a folder with hundreds of APKs would otherwise hold hundreds of full-size
     * launcher drawables and run the app out of memory.
     */
    private final LruCache<String, android.graphics.Bitmap> apkIcons = new LruCache<String, android.graphics.Bitmap>(iconCacheKb()) {
        @Override protected int sizeOf(String key, android.graphics.Bitmap b) {
            return b == null ? 0 : b.getByteCount() / 1024;
        }
    };
    private static int iconCacheKb() {
        long max = Runtime.getRuntime().maxMemory() / 1024L;
        return (int) Math.max(4096L, Math.min(16384L, max / 10L));
    }
    /** Decoded image thumbnails, same bounded-cache discipline as apkIcons. */
    private final LruCache<String, android.graphics.Bitmap> thumbs = new LruCache<String, android.graphics.Bitmap>(iconCacheKb() / 2) {
        @Override protected int sizeOf(String key, android.graphics.Bitmap b) {
            return b == null ? 0 : b.getByteCount() / 1024;
        }
    };
    private final Map<String, String> apkLabels = new HashMap<>();
    /** Two threads are plenty to read icons while the list stays responsive. */
    private final java.util.concurrent.ExecutorService iconPool =
            java.util.concurrent.Executors.newFixedThreadPool(2);

    private boolean inHome = true;
    private boolean virtualView = false;
    private String appliedTheme = null;

    private HttpShareServer shareServer;
    private static final int REQ_FILES = 1001;

    // theme colors
    private int C_BG, C_CARD, C_FG, C_SUB, C_ACCENT, C_ACCENT2, C_PATH;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        store = new SettingsStore(this);
        appliedTheme = store.theme();
        applyTheme();
        CrashLog.install(this);
        super.onCreate(savedInstanceState);
        resolveColors();
        buildUi();
        restoreClipboard();
        showHome();
        handleOpenPath(getIntent());
        if (!hasStorageAccess()) askStorageAccess();
    }

    /** Bring back a copy/cut the user left pending, dropping paths that no longer exist. */
    private void restoreClipboard() {
        clipFiles.clear();
        String saved = store.clipPaths();
        if (saved != null) {
            for (String line : saved.split("\n")) {
                String p = line.trim();
                if (p.isEmpty()) continue;
                File f = new File(p);
                if (f.exists()) clipFiles.add(f);
            }
        }
        clipCut = store.clipCut() && !clipFiles.isEmpty();
        if (clipFiles.isEmpty()) store.clearClipboard();
        updateClipboardBar();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOpenPath(intent);
    }

    /** MainActivity started with "open_path" (e.g. after extracting an archive) jumps there. */
    private void handleOpenPath(Intent intent) {
        if (intent == null) return;
        String p = intent.getStringExtra("open_path");
        if (p == null) return;
        intent.removeExtra("open_path");
        File dir = new File(p);
        if (dir.isDirectory()) load(dir);
        else if (dir.exists()) { load(dir.getParentFile()); }
        else toast("That folder is gone");
    }

    private void applyTheme() {
        String t = store.theme();
        if ("light".equals(t)) setTheme(android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        else setTheme(android.R.style.Theme_DeviceDefault_NoActionBar);
    }

    private void resolveColors() {
        boolean l = Theme.isLight(store.theme());
        int[] acc = Theme.accentFor(store.accent(), l);
        C_BG = Theme.bg(l); C_CARD = Theme.card(l); C_FG = Theme.fg(l);
        C_SUB = Theme.sub(l); C_ACCENT = acc[l ? 0 : 1]; C_ACCENT2 = Theme.accent2(l);
        C_PATH = Theme.path(l);
    }

    private int dp(int v) {
        float scale = store != null ? Theme.densityScale(store.density()) : 1f;
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v * scale, getResources().getDisplayMetrics()));
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        // top bar: the logo itself, then the wordmark
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(14), dp(10), dp(10), dp(2));
        ImageView logo = new ImageView(this);
        int logoId = getResources().getIdentifier("logo", "drawable", getPackageName());
        if (logoId != 0) {
            logo.setImageResource(logoId);
        } else {
            logo.setImageResource(android.R.drawable.sym_def_app_icon);
        }
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        logoLp.rightMargin = dp(10);
        top.addView(logo, logoLp);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleView = new TextView(this);
        titleView.setText("Sfile");
        titleView.setTextColor(C_FG);
        titleView.setTextSize(21);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titles.addView(titleView);
        TextView tagline = new TextView(this);
        tagline.setText("files, clean and quick");
        tagline.setTextColor(C_ACCENT2);
        tagline.setTextSize(10);
        titles.addView(tagline);
        top.addView(titles);
        Button settingsBtn = smallBtn("⚙", v -> startActivity(new Intent(this, SettingsActivity.class)));
        top.addView(settingsBtn);
        root.addView(top);

        storageView = new TextView(this);
        storageView.setTextColor(C_SUB);
        storageView.setTextSize(12);
        storageView.setPadding(dp(14), 0, dp(14), dp(8));
        root.addView(storageView);

        content = new FrameLayout(this);
        content.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(content);

        buildHome();
        buildBrowser();

        footer = new TextView(this);
        footer.setTextColor(C_SUB);
        footer.setTextSize(11);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(6), 0, dp(8));
        root.addView(footer);

        setContentView(root);
    }

    private Button smallBtn(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label); b.setAllCaps(false); b.setTextSize(15);
        b.setTextColor(C_ACCENT);
        boolean l2 = Theme.isLight(store.theme());
        b.setBackground(Theme.pill(this, Theme.card2(l2), Theme.line(l2)));
        b.setMinWidth(0); b.setMinimumWidth(0); b.setPadding(dp(14), dp(2), dp(14), dp(2));
        b.setOnClickListener(l);
        return b;
    }

    private Button btn(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label); b.setAllCaps(false); b.setTextSize(12);
        b.setTextColor(C_FG);
        boolean l2 = Theme.isLight(store.theme());
        b.setBackground(Theme.pill(this, Theme.card(l2), Theme.line(l2)));
        b.setMinWidth(0); b.setMinimumWidth(0); b.setPadding(dp(13), dp(2), dp(13), dp(2));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
        lp.rightMargin = dp(6); b.setLayoutParams(lp);
        return b;
    }

    // --------------------------------------------------------------- HOME

    private void buildHome() {
        ScrollView sv = new ScrollView(this);
        homeView = new LinearLayout(this);
        homeView.setOrientation(LinearLayout.VERTICAL);
        homeView.setPadding(dp(12), dp(4), dp(12), dp(16));
        sv.addView(homeView);
        sv.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(sv);
    }

    private void showHome() {
        inHome = true;
        virtualView = false;
        currentDir = null;
        if (selectionMode) setSelectionMode(false);
        homeView.removeAllViews();
        titleView.setText("Sfile");
        refreshStorageHeader(Environment.getExternalStorageDirectory());

        // ---- hero: storage overview ------------------------------------------
        StatFs stat = null;
        try { stat = new StatFs(Environment.getExternalStorageDirectory().getAbsolutePath()); } catch (Exception ignored) {}
        long total = stat != null ? stat.getTotalBytes() : 0;
        long free = stat != null ? stat.getAvailableBytes() : 0;
        long used = total > free ? total - free : 0;
        int pct = total > 0 ? (int) (used * 100 / total) : 0;

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setBackground(Theme.hero(this, Theme.isLight(store.theme())));
        hero.setPadding(dp(16), dp(16), dp(16), dp(14));
        hero.setElevation(dp(3));
        hero.setClickable(true);
        hero.setOnClickListener(v -> load(Environment.getExternalStorageDirectory()));
        hero.setOnLongClickListener(v -> { showAnalyzer(); return true; });
        Theme.press(hero);
        LinearLayout heroHead = new LinearLayout(this);
        heroHead.setOrientation(LinearLayout.HORIZONTAL);
        heroHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView heroTitle = new TextView(this);
        heroTitle.setText("MAIN STORAGE");
        heroTitle.setTextColor(C_SUB); heroTitle.setTextSize(11);
        heroTitle.setAllCaps(true); heroTitle.setLetterSpacing(0.12f);
        heroTitle.setTypeface(Typeface.DEFAULT_BOLD);
        heroHead.addView(heroTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView heroPct = new TextView(this);
        heroPct.setText(pct + "%");
        heroPct.setTextColor(C_FG); heroPct.setTextSize(24); heroPct.setTypeface(Typeface.DEFAULT_BOLD);
        heroHead.addView(heroPct);
        hero.addView(heroHead);
        TextView heroNums = new TextView(this);
        heroNums.setTextColor(C_FG); heroNums.setTextSize(14);
        heroNums.setText(humanSize(used) + " used  •  " + humanSize(free) + " free");
        heroNums.setPadding(0, dp(2), 0, dp(12));
        hero.addView(heroNums);
        hero.addView(storageBar(pct), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)));
        TextView heroHint = new TextView(this);
        heroHint.setText("Tap to browse  •  long-press for details");
        heroHint.setTextColor(C_SUB); heroHint.setTextSize(11);
        heroHint.setPadding(0, dp(10), 0, 0);
        hero.addView(heroHint);
        homeView.addView(hero);
        storageView.setVisibility(View.GONE);

        // ---- categories --------------------------------------------------------
        addSectionLabel("Categories");
        LinearLayout grid = new LinearLayout(this); grid.setOrientation(LinearLayout.VERTICAL);
        grid.addView(catRow(
                cat("🖼", "Images", "Pictures & photos", "amber", () -> openCategory("images")),
                cat("🎵", "Audio", "Music & sounds", "violet", () -> openCategory("audio"))));
        grid.addView(catRow(
                cat("🎬", "Videos", "Movies & clips", "blue", () -> openCategory("video")),
                cat("📄", "Documents", "Docs & sheets", "mint", () -> openCategory("docs"))));
        grid.addView(catRow(
                cat("📦", "Apps", "Installed & APKs", "ice", () -> openCategory("apk")),
                cat("⬇", "Downloads", "From the internet", "blue", () -> load(new File(Environment.getExternalStorageDirectory(), "Download")))));
        grid.addView(catRow(
                cat("🕒", "New files", "Recently changed", "mint", () -> showRecent()),
                cat("🗑", "Recycle Bin", "Restore or erase", "amber", () -> openRecycleBin())));
                grid.addView(catRow(
                cat("\ud83d\udcca", "Analyzer", "What eats your space", "violet", () -> showAnalyzer()),
                cat("\ud83c\udf10", "Access from PC", "Share over Wi-Fi", "ice", () -> showShareServerDialog())));
        grid.addView(catRow(
                cat("\ud83d\udda5", "Remote", "SFTP, FTP, SMB, WebDAV", "ice", () -> showRemoteManager()),
                cat("\u2601", "Cloud", "Connect cloud drives", "blue", () -> showCloud())));
        homeView.addView(grid);

        // ---- bookmarks ---------------------------------------------------------
        List<String> bms = bookmarks();
        addSectionLabel("Bookmarks");
        if (bms.isEmpty()) {
            LinearLayout empty = cardBox();
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(12), dp(22), dp(12), dp(22));
            TextView big = new TextView(this); big.setText("📁"); big.setTextSize(30); big.setGravity(Gravity.CENTER);
            TextView msg = new TextView(this);
            msg.setText("No bookmarks yet\nLong-press any folder and pick “Add bookmark”");
            msg.setTextColor(C_SUB); msg.setTextSize(12); msg.setGravity(Gravity.CENTER);
            msg.setPadding(0, dp(8), 0, 0);
            empty.addView(big); empty.addView(msg);
            homeView.addView(empty);
        } else {
            HorizontalScrollView bmsScroll = new HorizontalScrollView(this);
            bmsScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout bmRow = new LinearLayout(this); bmRow.setOrientation(LinearLayout.HORIZONTAL);
            bmRow.setPadding(dp(2), dp(2), dp(2), dp(2));
            for (final String p : bms) {
                File bf = new File(p);
                TextView t = new TextView(this);
                String nm = bf.getName().isEmpty() ? p : bf.getName();
                t.setText("📁  " + nm);
                t.setTextColor(C_FG); t.setTextSize(13);
                t.setBackground(Theme.pill(this, C_CARD, Theme.line(Theme.isLight(store.theme()))));
                t.setPadding(dp(12), dp(8), dp(12), dp(8));
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                tlp.rightMargin = dp(6);
                t.setLayoutParams(tlp);
                t.setClickable(true);
                t.setOnClickListener(v -> { File f = new File(p); if (f.isDirectory()) load(f); else toast("Folder not found"); });
                t.setOnLongClickListener(v -> { confirmRemoveBookmark(p); return true; });
                Theme.press(t);
                bmRow.addView(t);
            }
            bmsScroll.addView(bmRow);
            homeView.addView(bmsScroll);
        }

        // ---- quick access ------------------------------------------------------
        addSectionLabel("Quick access");
        LinearLayout tools = cardBox();
        int shown = 0;
        for (String p : store.recentDirs().split("\n")) {
            if (shown >= 3) break;
            String t = p.trim();
            if (t.isEmpty() || !new File(t).isDirectory()) continue;
            File rf = new File(t);
            addToolRow(tools, "🕒", rf.getName().isEmpty() ? t : rf.getName(), "Recent folder", v -> load(rf));
            shown++;
        }
        addToolRow(tools, "📁", "Internal storage", "Browse all files", v -> load(Environment.getExternalStorageDirectory()));
        addToolRow(tools, "⚙", "Settings", "Theme, accent, density, recycle bin…", v -> startActivity(new Intent(this, SettingsActivity.class)));
        addToolRow(tools, "ℹ", "About Sfile", "Version " + getVersionName(), v -> showAbout());
        homeView.addView(tools);

        footer.setText("Sfile • made by Suleiman");
        if (browserView != null) browserView.setVisibility(View.GONE);
        homeView.setVisibility(View.VISIBLE);
    }

    private void addSectionLabel(String s) {
        TextView t = new TextView(this); t.setText(s); t.setTextColor(C_ACCENT2); t.setTextSize(11);
        t.setAllCaps(true); t.setLetterSpacing(0.12f);
        t.setTypeface(Typeface.DEFAULT_BOLD); t.setPadding(dp(6), dp(16), dp(4), dp(6)); homeView.addView(t);
    }

    private LinearLayout cardBox() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        boolean light = Theme.isLight(store.theme());
        l.setBackground(Theme.box(this, C_CARD, 16, Theme.line(light), 1));
        l.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6); l.setLayoutParams(lp);
        return l;
    }

    /** Accent → amber storage bar (the logo's two colors), animated on first show. */
    private View storageBar(final int pct) {
        final boolean light = Theme.isLight(store.theme());
        return new View(this) {
            private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private float shown = 0f;
            {
                ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
                a.setDuration(700);
                a.setStartDelay(120);
                a.addUpdateListener(anim -> { shown = (float) anim.getAnimatedValue(); invalidate(); });
                a.start();
            }
            @Override protected void onDraw(android.graphics.Canvas c) {
                float w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;
                float r = h / 2f;
                track.setColor(Theme.barBg(light));
                c.drawRoundRect(0, 0, w, h, r, r, track);
                float target = Math.min(100, pct) / 100f * shown;
                if (target > 0.005f) {
                    float fw = Math.max(h, w * target);
                    fillPaint.setShader(new LinearGradient(0, 0, w, 0, C_ACCENT, C_ACCENT2, Shader.TileMode.CLAMP));
                    c.drawRoundRect(0, 0, fw, h, r, r, fillPaint);
                }
            }
        };
    }

    private LinearLayout catRow(View a, View b) {
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8); row.setLayoutParams(lp);
        row.addView(a); row.addView(b);
        return row;
    }

    private View cat(String icon, String title, String sub, String accentKey, final Runnable action) {
        boolean light = Theme.isLight(store.theme());
        int[] acc = Theme.accentFor(accentKey, light);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Theme.box(this, C_CARD, 16, Theme.line(light), 1));
        c.setPadding(dp(12), dp(12), dp(12), dp(12));
        c.setElevation(dp(2));
        c.setClickable(true); c.setOnClickListener(v -> action.run());
        Theme.press(c);
        LinearLayout chip = new LinearLayout(this);
        android.graphics.drawable.GradientDrawable chipBg = new android.graphics.drawable.GradientDrawable();
        chipBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        chipBg.setCornerRadius(dp(12));
        chipBg.setColor(Theme.alpha(acc[1], 0x2E));
        chip.setBackground(chipBg);
        chip.setGravity(Gravity.CENTER);
        TextView ic = new TextView(this); ic.setText(icon); ic.setTextSize(17); ic.setGravity(Gravity.CENTER);
        chip.addView(ic, new LinearLayout.LayoutParams(dp(34), dp(34)));
        c.addView(chip, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView t = new TextView(this); t.setText(title); t.setTextColor(C_FG); t.setTextSize(14);
        t.setTypeface(Typeface.DEFAULT_BOLD); t.setPadding(0, dp(9), 0, 0);
        TextView sub2 = new TextView(this); sub2.setText(sub); sub2.setTextColor(C_SUB); sub2.setTextSize(11); sub2.setPadding(0, dp(1), 0, 0);
        c.addView(t); c.addView(sub2);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = dp(8); lp.bottomMargin = dp(8); c.setLayoutParams(lp);
        return c;
    }

    private void addToolRow(LinearLayout box, String icon, String title, String desc, View.OnClickListener l) {
        LinearLayout r = new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(6), dp(10), dp(6), dp(10)); r.setClickable(true); r.setOnClickListener(l);
        Theme.press(r);
        android.graphics.drawable.GradientDrawable chipBg = new android.graphics.drawable.GradientDrawable();
        chipBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        chipBg.setCornerRadius(dp(10));
        chipBg.setColor(Theme.alpha(C_ACCENT, 0x26));
        TextView ic = new TextView(this); ic.setText(icon); ic.setTextSize(15); ic.setGravity(Gravity.CENTER);
        ic.setBackground(chipBg);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        icLp.rightMargin = dp(10);
        r.addView(ic, icLp);
        LinearLayout text = new LinearLayout(this); text.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this); t.setText(title); t.setTextColor(C_FG); t.setTextSize(14); t.setTypeface(Typeface.DEFAULT_BOLD);
        TextView d = new TextView(this); d.setText(desc); d.setTextColor(C_SUB); d.setTextSize(11);
        text.addView(t); text.addView(d);
        r.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(r);
    }

    private List<String> bookmarks() {
        List<String> out = new ArrayList<>();
        for (String p : store.bookmarks().split("\n")) { String t=p.trim(); if(!t.isEmpty()) out.add(t); }
        return out;
    }

    private void confirmRemoveBookmark(final String p) {
        new AlertDialog.Builder(this).setTitle("Remove bookmark?").setMessage(p)
                .setPositiveButton("Remove", (d,w)->{ store.removeBookmark(p); showHome(); })
                .setNegativeButton("Cancel", null).show();
    }

    // --------------------------------------------------------------- BROWSER

    private void buildBrowser() {
        browserView = new LinearLayout(this);
        browserView.setOrientation(LinearLayout.VERTICAL);
        browserView.setVisibility(View.GONE);
        browserView.setPadding(dp(10), 0, dp(10), 0);

        pathView = new TextView(this);
        pathView.setTextColor(C_PATH); pathView.setTextSize(13);
        pathView.setSingleLine(true); pathView.setEllipsize(TextUtils.TruncateAt.START);
        pathView.setPadding(dp(4), dp(4), dp(4), dp(6));
        pathView.setVisibility(View.GONE); // replaced by breadcrumb chips below
        browserView.addView(pathView);

        crumbBar = new HorizontalScrollView(this);
        crumbBar.setHorizontalScrollBarEnabled(false);
        crumbInner = new LinearLayout(this);
        crumbInner.setOrientation(LinearLayout.HORIZONTAL);
        crumbInner.setGravity(Gravity.CENTER_VERTICAL);
        crumbInner.setPadding(dp(2), dp(2), dp(2), dp(2));
        crumbBar.addView(crumbInner);
        browserView.addView(crumbBar);

        navBar = new LinearLayout(this); navBar.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView hs = new HorizontalScrollView(this); hs.setHorizontalScrollBarEnabled(false);
        hs.addView(navBar); browserView.addView(hs);

        navBar.addView(btn("⬆ Up", v -> goUp()));
        navBar.addView(btn("🏠 Home", v -> showHome()));
        navBar.addView(btn("⇅ Sort", v -> showSortDialog()));
        navBar.addView(btn("🔍 Find", v -> showSearchDialog()));
        navBar.addView(btn("📁 New", v -> showNewDialog()));
        gridMode = store.gridView();
        gridToggleBtn = btn(gridMode ? "☰" : "▦", v -> toggleGrid());
        navBar.addView(gridToggleBtn);
        navBar.addView(btn("⋯ More", v -> showMoreMenu()));

        // clipboard strip: what is waiting to be pasted, where it goes, and how to drop it
        clipboardBar = new LinearLayout(this);
        clipboardBar.setOrientation(LinearLayout.HORIZONTAL);
        clipboardBar.setGravity(Gravity.CENTER_VERTICAL);
        clipboardBar.setPadding(dp(8), dp(4), dp(6), dp(4));
        clipboardBar.setVisibility(View.GONE);
        clipboardLabel = new TextView(this);
        clipboardLabel.setTextSize(11);
        clipboardLabel.setTextColor(C_ACCENT);
        clipboardLabel.setSingleLine(true);
        clipboardLabel.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        clipboardBar.addView(clipboardLabel);
        clipPasteBtn = smallBtn("Paste here", v -> paste());
        clipboardBar.addView(clipPasteBtn);
        clipToBtn = smallBtn("Copy to…", v -> pickPasteTarget());
        clipboardBar.addView(clipToBtn);
        clipboardBar.addView(smallBtn("✕", v -> clearClipboard()));
        browserView.addView(clipboardBar);

        // selection strip: appears when rows are being picked (two rows of actions)
        selectionBar = new LinearLayout(this);
        selectionBar.setOrientation(LinearLayout.VERTICAL);
        selectionBar.setPadding(dp(8), dp(4), dp(6), dp(4));
        selectionBar.setVisibility(View.GONE);
        LinearLayout selRow1 = new LinearLayout(this);
        selRow1.setOrientation(LinearLayout.HORIZONTAL);
        selRow1.setGravity(Gravity.CENTER_VERTICAL);
        selectionLabel = new TextView(this);
        selectionLabel.setTextSize(11);
        selectionLabel.setTextColor(C_ACCENT2);
        selectionLabel.setSingleLine(true);
        selectionLabel.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        selRow1.addView(selectionLabel);
        selRow1.addView(smallBtn("Done", v -> setSelectionMode(false)));
        LinearLayout selRow2 = new LinearLayout(this);
        selRow2.setOrientation(LinearLayout.HORIZONTAL);
        selRow2.setGravity(Gravity.CENTER_VERTICAL);
        selRow2.addView(smallBtn("All", v -> selectAllOrNone()));
        selRow2.addView(smallBtn("Copy", v -> selectionCopy(false)));
        selRow2.addView(smallBtn("Cut", v -> selectionCopy(true)));
        selRow2.addView(smallBtn("Share", v -> shareSelected()));
        selRow2.addView(smallBtn("Zip", v -> { List<File> p = selectedFiles(); if (p.isEmpty()) toast("Nothing selected"); else showCompressDialog(p); }));
        installSelBtn = smallBtn("Install", v -> installSelected());
        selRow2.addView(installSelBtn);
        selRow2.addView(smallBtn("Del", v -> deleteSelected()));
        selectionBar.addView(selRow1);
        selectionBar.addView(selRow2);
        browserView.addView(selectionBar);

        list = new ListView(this);
        list.setDivider(null); list.setDividerHeight(0); list.setCacheColorHint(Color.TRANSPARENT);
        adapter = new FileAdapter();
        list.setAdapter(adapter);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lp.topMargin = dp(6); list.setLayoutParams(lp);
        list.setOnItemClickListener((p, v, pos, id) -> handleTap(items.get(pos)));
        list.setOnItemLongClickListener((p, v, pos, id) -> handleLong(items.get(pos)));
        browserView.addView(list);

        grid = new GridView(this);
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(dp(6)); grid.setVerticalSpacing(dp(6));
        grid.setPadding(dp(2), dp(8), dp(2), dp(8));
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> handleTap(items.get(pos)));
        grid.setOnItemLongClickListener((p, v, pos, id) -> handleLong(items.get(pos)));
        grid.setVisibility(View.GONE);
        browserView.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        emptyView = new LinearLayout(this);
        emptyView.setOrientation(LinearLayout.VERTICAL);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setVisibility(View.GONE);
        TextView e1 = new TextView(this); e1.setText("\ud83d\udcc2"); e1.setTextSize(34); e1.setGravity(Gravity.CENTER);
        TextView e2 = new TextView(this); e2.setText("Nothing here"); e2.setTextColor(C_FG); e2.setTextSize(15);
        e2.setTypeface(Typeface.DEFAULT_BOLD); e2.setGravity(Gravity.CENTER); e2.setPadding(0, dp(8), 0, 0);
        TextView e3 = new TextView(this); e3.setText("This folder is empty"); e3.setTextColor(C_SUB); e3.setTextSize(12); e3.setGravity(Gravity.CENTER);
        emptyView.addView(e1); emptyView.addView(e2); emptyView.addView(e3);
        browserView.addView(emptyView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        content.addView(browserView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        updateClipboardBar();
    }

    private void handleTap(File f) {
        if (skeletonCount > 0) return;
        if (selectionMode) { toggleSelect(f); return; }
        if (f.isDirectory()) load(f); else openFile(f);
    }

    private boolean handleLong(File f) {
        if (skeletonCount > 0) return true;
        if (selectionMode) { toggleSelect(f); return true; }
        showFileMenu(f);
        return true;
    }

    private void toggleGrid() {
        gridMode = !gridMode;
        store.setGridView(gridMode);
        if (gridToggleBtn != null) gridToggleBtn.setText(gridMode ? "\u2637" : "\u25a6");
        applyLayoutMode();
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    /** Show list, grid or the empty state, exactly one of them. */
    private void applyLayoutMode() {
        if (list == null || grid == null || emptyView == null) return;
        boolean empty = items.isEmpty() && skeletonCount == 0;
        list.setVisibility(!gridMode && !empty ? View.VISIBLE : View.GONE);
        grid.setVisibility(gridMode && !empty ? View.VISIBLE : View.GONE);
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
    }

    private void updateCrumbs(String titleOverride) {
        if (crumbInner == null) return;
        crumbInner.removeAllViews();
        if (titleOverride != null) { crumbInner.addView(crumb(titleOverride, null, true)); return; }
        if (currentDir == null) return;
        String root = Environment.getExternalStorageDirectory().getAbsolutePath();
        String p = currentDir.getAbsolutePath();
        if (!p.startsWith(root)) { crumbInner.addView(crumb(p, currentDir, true)); return; }
        crumbInner.addView(crumb("Home", Environment.getExternalStorageDirectory(), p.equals(root)));
        if (!p.equals(root)) {
            File acc = new File(root);
            for (String seg : p.substring(root.length()).split("/")) {
                if (seg.isEmpty()) continue;
                acc = new File(acc, seg);
                crumbInner.addView(crumb("\u203a", null, false));
                crumbInner.addView(crumb(seg, acc, acc.equals(currentDir)));
            }
        }
        crumbBar.post(() -> crumbBar.fullScroll(HorizontalScrollView.FOCUS_RIGHT));
    }

    private View crumb(String label, final File dir, boolean current) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(current ? 13 : 12);
        t.setTypeface(current ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        t.setTextColor(current ? C_FG : C_SUB);
        t.setSingleLine(true);
        t.setPadding(dp(dir == null ? 5 : 10), dp(3), dp(dir == null ? 5 : 10), dp(3));
        if (dir != null) {
            boolean light = Theme.isLight(store.theme());
            t.setBackground(Theme.pill(this, current ? Theme.card2(light) : 0, 0));
            t.setClickable(true);
            t.setOnClickListener(v -> load(dir));
            Theme.press(t);
        }
        return t;
    }

    private void showMoreMenu() {
        ArrayList<String> opts = new ArrayList<>();
        opts.add("Add bookmark (this folder)");
        opts.add("Refresh");
        opts.add(selectionMode ? "Clear selection" : "Select items");
        if (!clipFiles.isEmpty()) {
            opts.add("Paste here");
            opts.add("Paste to…");
            opts.add("Clear clipboard");
        }
        opts.add("Settings");
        opts.add("About");
        final String[] arr = opts.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("More").setItems(arr, (d,w)->{
            String a = arr[w];
            if (a.startsWith("Add bookmark")) { if (currentDir!=null){ store.addBookmark(currentDir.getAbsolutePath()); toast("Bookmarked"); } }
            else if ("Refresh".equals(a)) refresh();
            else if ("Select items".equals(a)) setSelectionMode(true);
            else if ("Clear selection".equals(a)) setSelectionMode(false);
            else if ("Paste here".equals(a)) paste();
            else if ("Paste to…".equals(a)) pickPasteTarget();
            else if ("Clear clipboard".equals(a)) clearClipboard();
            else if ("Settings".equals(a)) startActivity(new Intent(this, SettingsActivity.class));
            else if ("About".equals(a)) showAbout();
        }).show();
    }

    // ---------------------------------------------------------- NAV / LOAD

    private void load(File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) { toast("Cannot open that folder"); return; }
        inHome = false;
        homeView.setVisibility(View.GONE);
        browserView.setVisibility(View.VISIBLE);
        searching = false; searchQuery = null;
        currentDir = dir;
        store.addRecentDir(dir.getAbsolutePath());
        titleView.setText("Sfile");
        navBar.setVisibility(store.alwaysShowNav() ? View.VISIBLE : View.VISIBLE); // always visible for usability
        if (selectionMode) setSelectionMode(false);
        refresh();
    }

    private void refresh() {
        if (inHome || currentDir == null) { showHome(); return; }
        storageView.setVisibility(View.VISIBLE);
        items.clear();
        File[] all = currentDir.listFiles();
        if (all != null) {
            boolean showHidden = store.showHidden();
            for (File f : all) {
                if (!showHidden && f.getName().startsWith(".")) continue;
                items.add(f);
            }
        }
        sortItems();
        adapter.notifyDataSetChanged();
        pathView.setText(currentDir.getAbsolutePath());
        list.setSelection(0);
        refreshStorageHeader(currentDir);
        footer.setText(items.size() + " item" + (items.size()==1?"":"s") + (searching && searchQuery!=null ? "  •  search: "+searchQuery : ""));
        updateCrumbs(null);
        applyLayoutMode();
        updateClipboardBar();
        if (selectionMode) { selected.retainAll(itemPaths()); updateSelectionBar(); }
    }

    private void refreshStorageHeader(File ref) {
        try {
            StatFs st = new StatFs((ref!=null?ref:Environment.getExternalStorageDirectory()).getAbsolutePath());
            long free = st.getAvailableBytes(); long total = st.getTotalBytes();
            storageView.setText(humanSize(total-free) + " / " + humanSize(total) + " used  •  " + humanSize(free) + " free");
        } catch (Exception e) { storageView.setText(""); }
    }

    private void sortItems() {
        Collections.sort(items, (a,b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            switch (sortMode) {
                case 1: return b.getName().compareToIgnoreCase(a.getName());
                case 2: return Long.compare(b.lastModified(), a.lastModified());
                case 3: return Long.compare(a.lastModified(), b.lastModified());
                case 4: return Long.compare(b.length(), a.length());
                case 5: return Long.compare(a.length(), b.length());
                default: return a.getName().compareToIgnoreCase(b.getName());
            }
        });
    }

    private void goUp() {
        if (virtualView) { virtualView=false; searching=false; searchQuery=null; showHome(); return; }
        if (searching) { searching=false; searchQuery=null; refresh(); return; }
        if (inHome) { finish(); return; }
        File parent = currentDir != null ? currentDir.getParentFile() : null;
        if (parent != null && parent.canRead()) load(parent); else showHome();
    }

    // ---------------------------------------------------------- categories / recents

    private void openCategory(String kind) {
        showSkeletonList(kindTitle(kind));
        new Thread(() -> {
            List<File> found = mediaStoreScan(kind);
            if (found == null) {
                found = new ArrayList<>();
                parallelScan(Environment.getExternalStorageDirectory(), kind, found);
                Collections.sort(found, (a,b) -> Long.compare(b.lastModified(), a.lastModified()));
            }
            final List<File> res = found;
            runOnUiThread(() -> { skeletonCount = 0; showVirtualList(kindTitle(kind), res); });
        }).start();
    }

    /** Show a virtual list of skeleton placeholder rows while a scan runs. */
    private void showSkeletonList(String title) {
        inHome = false; searching = true; virtualView = true; searchQuery = title;
        homeView.setVisibility(View.GONE); browserView.setVisibility(View.VISIBLE);
        currentDir = Environment.getExternalStorageDirectory();
        skeletonCount = 8;
        items.clear();
        adapter.notifyDataSetChanged();
        pathView.setText(title);
        updateCrumbs(title);
        applyLayoutMode();
        footer.setText("Scanning\u2026");
    }

    /** Android's own media index: one DB query instead of walking the whole tree. */
    private List<File> mediaStoreScan(String kind) {
        String[] exts;
        switch (kind) {
            case "images": exts = new String[]{".jpg",".jpeg",".png",".webp",".gif",".bmp",".heic"}; break;
            case "audio":  exts = new String[]{".mp3",".m4a",".wav",".ogg",".flac",".aac",".opus"}; break;
            case "video":  exts = new String[]{".mp4",".mkv",".webm",".avi",".mov",".3gp"}; break;
            case "apk":    exts = new String[]{".apk",".apks",".xapk"}; break;
            case "docs":   exts = new String[]{".pdf",".doc",".docx",".txt",".md",".xls",".xlsx",".ppt",".pptx",".csv",".rtf",".html"}; break;
            default: return null;
        }
        try {
            StringBuilder sel = new StringBuilder();
            String[] args = new String[exts.length];
            for (int i = 0; i < exts.length; i++) {
                if (i > 0) sel.append(" OR ");
                sel.append("_data LIKE ?");
                args[i] = "%" + exts[i];
            }
            android.net.Uri uri = android.provider.MediaStore.Files.getContentUri("external");
            android.database.Cursor c = getContentResolver().query(uri,
                    new String[]{"_data", "date_modified"}, sel.toString(), args, "date_modified DESC");
            List<File> out = new ArrayList<>();
            if (c != null) {
                while (c.moveToNext() && out.size() < 800) {
                    String p = c.getString(0);
                    if (p == null) continue;
                    if (p.contains("/Android/data/") || p.contains("/Android/obb/")) continue;
                    String name = p.substring(p.lastIndexOf('/') + 1);
                    if (name.startsWith(".")) continue;
                    File f = new File(p);
                    if (f.isFile() && f.length() > 0) out.add(f);
                }
                c.close();
            }
            return out.isEmpty() ? null : out;
        } catch (Throwable t) { return null; }
    }

    /** Fallback walk, split across a small thread pool (top-level folders in parallel). */
    private void parallelScan(File root, String kind, List<File> out) {
        File[] top = root.listFiles();
        if (top == null) return;
        List<File> dirs = new ArrayList<>();
        for (File f : top) if (f.isDirectory() && !f.getName().startsWith(".")) dirs.add(f);
        if (dirs.isEmpty()) return;
        int n = Math.min(4, dirs.size());
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(n);
        final java.util.concurrent.atomic.AtomicInteger cap = new java.util.concurrent.atomic.AtomicInteger(800);
        List<java.util.concurrent.Future<List<File>>> fs = new ArrayList<>();
        for (final File d : dirs) {
            fs.add(pool.submit(() -> {
                List<File> local = new ArrayList<>();
                scanCategory(d, kind, local, 0, cap);
                return local;
            }));
        }
        for (java.util.concurrent.Future<List<File>> fu : fs) {
            try { out.addAll(fu.get()); }
            catch (Exception ignored) { }
        }
        pool.shutdown();
    }

    private String kindTitle(String k) {
        switch(k){ case "images": return "Images"; case "audio": return "Audio"; case "video": return "Videos"; case "docs": return "Documents"; case "apk": return "Apps (APK)"; default: return k; }
    }

    private void scanCategory(File dir, String kind, List<File> out, int depth,
                              java.util.concurrent.atomic.AtomicInteger cap) {
        if (depth > 8 || cap.get() <= 0) return;
        File[] kids = dir.listFiles(); if (kids == null) return;
        for (File f : kids) {
            if (cap.get() <= 0) return;
            if (f.getName().startsWith(".")) continue;
            if (f.isDirectory()) { scanCategory(f, kind, out, depth+1, cap); }
            else if (matchesKind(f, kind) && cap.getAndDecrement() > 0) { out.add(f); }
        }
    }

    private boolean matchesKind(File f, String kind) {
        String n = f.getName().toLowerCase(Locale.US);
        if ("images".equals(kind)) return ends(n,".jpg",".jpeg",".png",".webp",".gif",".bmp",".heic");
        if ("audio".equals(kind)) return ends(n,".mp3",".m4a",".wav",".ogg",".flac",".aac",".opus");
        if ("video".equals(kind)) return ends(n,".mp4",".mkv",".webm",".avi",".mov",".3gp");
        if ("apk".equals(kind)) return ends(n,".apk",".apks",".xapk");
        if ("docs".equals(kind)) return ends(n,".pdf",".doc",".docx",".txt",".md",".xls",".xlsx",".ppt",".pptx",".csv",".rtf",".html");
        return false;
    }
    private boolean ends(String n, String... exts){ for(String e:exts) if(n.endsWith(e)) return true; return false; }

    private void showRecent() {
        showSkeletonList("New files");
        new Thread(() -> {
            final List<File> found = new ArrayList<>();
            collectRecent(Environment.getExternalStorageDirectory(), found, 0);
            Collections.sort(found, (a,b) -> Long.compare(b.lastModified(), a.lastModified()));
            if (found.size() > 200) { List<File> trimmed = new ArrayList<>(found.subList(0,200)); found.clear(); found.addAll(trimmed); }
            runOnUiThread(() -> { skeletonCount = 0; showVirtualList("New files", found); });
        }).start();
    }

    private void collectRecent(File dir, List<File> out, int depth) {
        if (depth > 6 || out.size() > 1200) return;
        File[] kids = dir.listFiles(); if (kids == null) return;
        for (File f : kids) {
            if (f.getName().startsWith(".")) continue;
            if (f.isDirectory()) collectRecent(f, out, depth+1);
            else out.add(f);
        }
    }

    private void showVirtualList(String title, List<File> files) {
        inHome = false; searching = true; virtualView = true; searchQuery = title;
        homeView.setVisibility(View.GONE); browserView.setVisibility(View.VISIBLE);
        currentDir = Environment.getExternalStorageDirectory();
        items.clear(); items.addAll(files);
        adapter.notifyDataSetChanged();
        pathView.setText(title + "  (tap Up to go back)");
        updateCrumbs(title);
        applyLayoutMode();
        footer.setText(items.size() + " item" + (items.size()==1?"":"s"));
        refreshStorageHeader(Environment.getExternalStorageDirectory());
    }

    // ---------------------------------------------------------- storage analyzer

    private void showAnalyzer() {
        startActivity(new Intent(this, AnalyzerActivity.class));
    }

    private void showAnalyzerOld() {
        final ProgressDialog pd = busy("Analyzing storage…");
        new Thread(() -> {
            final File root = Environment.getExternalStorageDirectory();
            File[] kids = root.listFiles();
            final List<FileSize> rows = new ArrayList<>();
            if (kids != null) {
                for (File f : kids) {
                    if (f.getName().startsWith(".")) continue;
                    rows.add(new FileSize(f, folderSize(f, 0)));
                }
            }
            Collections.sort(rows, (a,b) -> Long.compare(b.size, a.size));
            final long total = totalBytes(root);
            final long free = freeBytes(root);
            runOnUiThread(() -> {
                dismiss(pd);
                StringBuilder sb = new StringBuilder();
                sb.append("Used: ").append(humanSize(total-free)).append(" / ").append(humanSize(total)).append("\n");
                sb.append("Free: ").append(humanSize(free)).append("\n\nTop folders in internal storage:\n\n");
                int n = Math.min(rows.size(), 15);
                for (int i=0;i<n;i++) {
                    FileSize r = rows.get(i);
                    sb.append("• ").append(r.f.getName()).append(r.f.isDirectory()?"/":"")
                      .append("  —  ").append(humanSize(r.size)).append("\n");
                }
                new AlertDialog.Builder(this).setTitle("Storage analyzer").setMessage(sb.toString())
                        .setPositiveButton("OK", null).show();
            });
        }).start();
    }

    static class FileSize { File f; long size; FileSize(File f,long s){this.f=f;this.size=s;} }
    private long folderSize(File f, int depth) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        if (depth > 4) return 0;
        long sum = 0; File[] kids = f.listFiles(); if (kids==null) return 0;
        for (File k : kids) { sum += folderSize(k, depth+1); if (sum > 5L*1024*1024*1024L) break; }
        return sum;
    }
    private long totalBytes(File f){ try { StatFs s=new StatFs(f.getAbsolutePath()); return s.getTotalBytes(); } catch(Exception e){ return 0; } }
    private long freeBytes(File f){ try { StatFs s=new StatFs(f.getAbsolutePath()); return s.getAvailableBytes(); } catch(Exception e){ return 0; } }

    // ---------------------------------------------------------- recycle bin

    private File trashDir() {
        File d = new File(getExternalFilesDir(null), "trash");
        if (!d.exists()) d.mkdirs();
        File meta = new File(d, ".meta"); if(!meta.exists()) meta.mkdirs();
        return d;
    }

    private void openRecycleBin() {
        File t = trashDir();
        // show files in trash (excluding .meta)
        inHome=false; searching=true; virtualView=true; searchQuery="Recycle Bin";
        homeView.setVisibility(View.GONE); browserView.setVisibility(View.VISIBLE);
        currentDir = t;
        items.clear();
        File[] kids = t.listFiles();
        if (kids != null) for (File f : kids) if (!f.getName().equals(".meta")) items.add(f);
        sortItems(); adapter.notifyDataSetChanged();
        pathView.setText("Recycle Bin  (long-press to restore/delete)");
        footer.setText(items.size() + " item" + (items.size()==1?"":"s") + "  •  More > (use Settings to empty)");
        refreshStorageHeader(Environment.getExternalStorageDirectory());
    }

    private void moveToTrash(final File f) {
        final Runnable doIt = () -> {
            final ProgressDialog pd = busy("Moving to Recycle Bin…");
            new Thread(() -> {
                boolean ok = moveToTrashNow(f);
                runOnUiThread(() -> { dismiss(pd); toast(ok?"Moved to Recycle Bin":"Could not move to Recycle Bin"); refresh(); });
            }).start();
        };
        if (store.confirmRecycle()) {
            new AlertDialog.Builder(this).setTitle("Move to Recycle Bin")
                    .setMessage("Move \"" + f.getName() + "\" to Recycle Bin?")
                    .setPositiveButton("Move", (d,w)-> doIt.run())
                    .setNegativeButton("Cancel", null).show();
        } else doIt.run();
    }

    private boolean moveToTrashNow(File f) {
        try {
            File t = trashDir();
            String base = f.getName();
            File dst = new File(t, System.currentTimeMillis() + "_" + base);
            // save original path in meta
            File meta = new File(new File(t, ".meta"), dst.getName() + ".path");
            writeText(meta, f.getAbsolutePath());
            if (f.renameTo(dst)) return true;
            boolean ok = copyRecursive(f, dst) && deleteRecursive(f);
            if (!ok) meta.delete();
            return ok;
        } catch (Exception e) { return false; }
    }

    private void restoreFromTrash(final File f) {
        File t = trashDir();
        File meta = new File(new File(t, ".meta"), f.getName() + ".path");
        String orig = readText(meta);
        File target;
        if (orig != null && !orig.trim().isEmpty()) target = new File(orig.trim());
        else target = new File(Environment.getExternalStorageDirectory(), stripTrashPrefix(f.getName()));
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        if (target.exists()) target = uniqueTarget(parent, target.getName());
        final File dest = target;
        final ProgressDialog pd = busy("Restoring…");
        new Thread(() -> {
            boolean ok = f.renameTo(dest) || (copyRecursive(f, dest) && deleteRecursive(f));
            if (ok) meta.delete();
            runOnUiThread(() -> { dismiss(pd); toast(ok?"Restored to "+dest.getParent():"Restore failed"); openRecycleBin(); });
        }).start();
    }

    private String stripTrashPrefix(String n) {
        int i = n.indexOf('_'); return (i>0 && i < 20) ? n.substring(i+1) : n;
    }
    private void writeText(File f, String s){ try(FileOutputStream o=new FileOutputStream(f)){o.write(s.getBytes("UTF-8"));}catch(Exception ignored){} }
    private String readText(File f){ try{ FileInputStream in=new FileInputStream(f); java.io.ByteArrayOutputStream b=new java.io.ByteArrayOutputStream(); byte[] buf=new byte[4096]; int n; while((n=in.read(buf))>0)b.write(buf,0,n); in.close(); return new String(b.toByteArray(),"UTF-8"); }catch(Exception e){ return null; } }

    // ---------------------------------------------------------- file ops

    /** Open in our own viewer when we have one, otherwise hand off to another app. */
    private void openFile(File f) {
        try {
            if (Mime.isArchive(f)) {
                Intent i = new Intent(this, ArchiveActivity.class);
                i.putExtra("path", f.getAbsolutePath());
                startActivity(i);
                return;
            }
            if (Mime.isPdf(f)) {
                Intent i = new Intent(this, PdfViewerActivity.class);
                i.putExtra("path", f.getAbsolutePath());
                startActivity(i);
                return;
            }
            if (Mime.isImage(f)) {
                Intent i = new Intent(this, ImageViewerActivity.class);
                i.putExtra("path", f.getAbsolutePath());
                startActivity(i);
                return;
            }
            if (Mime.isVideo(f) || Mime.isAudio(f)) {
                Intent i = new Intent(this, MediaActivity.class);
                i.putExtra("path", f.getAbsolutePath());
                startActivity(i);
                return;
            }
            if (Mime.isLegacyOffice(f)) { openWith(f); return; }
            if (Mime.isOffice(f) || Mime.isText(f)) {
                Intent i = new Intent(this, TextViewerActivity.class);
                i.putExtra("path", f.getAbsolutePath());
                startActivity(i);
                return;
            }
        } catch (Throwable t) {
            toast("In-app viewer failed: " + t.getMessage());
        }
        openWith(f);
    }

    /** Hand the file to whichever installed app handles it. */
    private void openWith(File f) {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(FileContentProvider.uriFor(f), Mime.typeOf(f));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(Intent.createChooser(i, "Open " + f.getName())); }
        catch (ActivityNotFoundException e) { toast("No app can open " + Mime.typeOf(f)); }
    }

    private void shareFile(File f) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(Mime.typeOf(f)); i.putExtra(Intent.EXTRA_STREAM, FileContentProvider.uriFor(f));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(Intent.createChooser(i, "Share " + f.getName())); }
        catch (ActivityNotFoundException e) { toast("Nothing to share with"); }
    }

    private void showFileMenu(final File f) {
        boolean inTrash = currentDir != null && currentDir.getAbsolutePath().equals(trashDir().getAbsolutePath());
        ArrayList<String> acts = new ArrayList<>();
        if (inTrash) { acts.add("Restore"); acts.add("Delete permanently"); acts.add("Details"); }
        else {
            acts.add(Mime.isArchive(f) ? "Open archive" : "Open");
            acts.add("Open with…");
            if (Mime.isArchive(f)) {
                acts.add("Extract here");
                acts.add("Extract to " + archiveFolderName(f) + "/");
            }
            acts.add("Compress to *.zip");
            acts.add("Compress to *.7z");
            acts.add("Compress…");
            acts.add("Select");
            acts.add("Copy");
            acts.add("Cut");
            acts.add("Copy to…");
            acts.add("Move to…");
            acts.add("Rename");
            acts.add("Delete"); acts.add("Share"); acts.add("Details"); acts.add("Copy path");
            if (f.isDirectory()) acts.add("Add bookmark");
        }
        final String[] actions = acts.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle(f.getName()).setItems(actions, (d, which) -> {
            String a = actions[which];
            if ("Open".equals(a) || "Open archive".equals(a)) { if (f.isDirectory()) load(f); else openFile(f); }
            else if ("Open with…".equals(a)) {
                if (f.isDirectory()) { toast("Only files can be opened elsewhere"); return; }
                openWith(f);
            }
            else if ("Extract here".equals(a)) extractArchive(f, currentDir, null);
            else if (a.startsWith("Extract to ")) extractArchive(f, new File(currentDir, archiveFolderName(f)), null);
            else if ("Compress to *.zip".equals(a)) compressQuick(Collections.singletonList(f), "zip");
            else if ("Compress to *.7z".equals(a)) compressQuick(Collections.singletonList(f), "7z");
            else if ("Compress…".equals(a)) showCompressDialog(Collections.singletonList(f));
            else if ("Select".equals(a)) { setSelectionMode(true); toggleSelect(f); }
            else if ("Copy".equals(a)) copyTargets(Collections.singletonList(f), false);
            else if ("Cut".equals(a)) copyTargets(Collections.singletonList(f), true);
            else if ("Copy to…".equals(a)) copyTo(f, false);
            else if ("Move to…".equals(a)) copyTo(f, true);
            else if ("Rename".equals(a)) showRenameDialog(f);
            else if ("Delete".equals(a)) confirmDelete(f);
            else if ("Share".equals(a)) shareFile(f);
            else if ("Details".equals(a)) showDetails(f);
            else if ("Copy path".equals(a)) copyToClipboard(f.getAbsolutePath());
            else if ("Add bookmark".equals(a)) { store.addBookmark(f.getAbsolutePath()); toast("Bookmarked"); }
            else if ("Restore".equals(a)) restoreFromTrash(f);
            else if ("Delete permanently".equals(a)) confirmDeletePermanent(f);
        }).show();
    }

    // ------------------------------------------------- compress / extract archives

    private static final String[] ARCH_LEVELS = {"No compression", "Fastest", "Fast", "Normal", "Maximum", "Ultra"};
    private static final int[] ARCH_LEVEL_VALUES = {0, 1, 3, 5, 7, 9};
    private static final String[] ARCH_SPLITS = {"No", "1 MB", "10 MB", "100 MB", "1 GB"};
    private static final long[] ARCH_SPLIT_VALUES = {0, 1L << 20, 10L << 20, 100L << 20, 1L << 30};

    private String archiveFolderName(File f) {
        String n = f.getName();
        String lower = n.toLowerCase(Locale.US);
        for (String s : new String[]{".tar.gz", ".tar.bz2", ".tar.xz", ".tgz", ".tar", ".zip", ".rar", ".7z", ".gz", ".bz2", ".xz"}) {
            if (lower.endsWith(s)) return n.substring(0, n.length() - s.length());
        }
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    private String defaultArchiveName(List<File> src, String fmt) {
        if (Archives.isSingleCompressor(fmt)) {
            if (src.size() == 1 && !src.get(0).isDirectory()) return src.get(0).getName() + "." + fmt;
            // several files or a folder: the engine tars first, so keep the .tar in the name
            File d = currentDir != null ? currentDir : Environment.getExternalStorageDirectory();
            return d.getName() + ".tar." + fmt;
        }
        if (src.size() == 1) {
            File f = src.get(0);
            if (f.isDirectory()) return f.getName() + "." + fmt;
            String n = f.getName();
            int dot = n.lastIndexOf('.');
            return (dot > 0 ? n.substring(0, dot) : n) + "." + fmt;
        }
        File d = currentDir != null ? currentDir : Environment.getExternalStorageDirectory();
        return d.getName() + "." + fmt;
    }

    private void extractArchive(final File f, final File target, final String password) {
        final ProgressDialog pd = busy("Extracting…");
        new Thread(() -> {
            // test the archive first: an encrypted one prompts before anything is written
            boolean enc = false;
            try { enc = Archives.isEncrypted(f); } catch (Throwable ignored) { }
            final boolean encDetected = enc;
            final Archives.Result r = Archives.extract(f, target, null, password);
            runOnUiThread(() -> {
                dismiss(pd);
                boolean needPw = false;
                for (String e : r.errors) {
                    String el = e.toLowerCase(Locale.US);
                    if (el.contains("passwordrequired") || el.contains("password") || el.contains("encrypted")) needPw = true;
                }
                if ((encDetected || needPw) && r.files == 0) {
                    askArchivePassword(f, target, password != null);
                    return;
                }
                if (r.files == 0 && r.dirs == 0 && r.failed > 0) {
                    toast("Extract failed: " + (r.errors.isEmpty() ? "error" : r.errors.get(0)));
                } else {
                    toast(r.summary());
                }
                refresh();
            });
        }).start();
    }

    private void askArchivePassword(final File f, final File target, final boolean retry) {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("Archive password");
        new AlertDialog.Builder(this).setTitle(retry ? "Wrong password" : "Password required")
                .setMessage(f.getName() + " is encrypted. Enter the password to extract.")
                .setView(input)
                .setPositiveButton("Extract", (d, w) -> extractArchive(f, target, input.getText().toString()))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void compressQuick(List<File> src, String fmt) {
        File dest = new File(currentDir != null ? currentDir : Environment.getExternalStorageDirectory(),
                defaultArchiveName(src, fmt));
        runCompress(src, dest, fmt, 5, null, 0, false);
    }

    /** One-shot flag: the compress dialog sets it when "separate archives" is checked. */
    private final java.util.concurrent.atomic.AtomicBoolean separateArchives = new java.util.concurrent.atomic.AtomicBoolean(false);
    /** Set by the progress dialog's Cancel; checked between files by the compress callback. */
    private final java.util.concurrent.atomic.AtomicBoolean compressCancelled = new java.util.concurrent.atomic.AtomicBoolean(false);

    private void runCompress(final List<File> src, final File dest, final String fmt, final int level,
                             final String password, final long split, final boolean deleteSource) {
        final ProgressDialog pd = busy("Compressing…");
        compressCancelled.set(false);
        pd.setCancelable(true);
        pd.setButton(DialogInterface.BUTTON_NEGATIVE, "Cancel", (d, w) -> compressCancelled.set(true));
        pd.setOnCancelListener(d -> compressCancelled.set(true));
        new Thread(() -> {
            int total = 0;
            String err = null;
            try {
                List<List<File>> batches = new ArrayList<>();
                if (src.size() > 1 && separateArchives.getAndSet(false)) {
                    for (File f : src) batches.add(Collections.singletonList(f));
                } else {
                    batches.add(src);
                }
                for (List<File> b : batches) {
                    File d = batches.size() == 1 ? dest
                            : new File(dest.getParentFile(), defaultArchiveName(b, fmt));
                    if (d.exists() && !d.delete()) throw new IOException("Cannot overwrite " + d.getName());
                    Archives.CompressOpts o = new Archives.CompressOpts();
                    o.format = fmt; o.level = level; o.password = password; o.splitBytes = split;
                    final ProgressDialog pdlg = pd;
                    total += Archives.compress(b, d, o, (filesDone, bytesDone) -> {
                        if (compressCancelled.get()) throw new RuntimeException("Cancelled");
                        runOnUiThread(() -> { if (pdlg.isShowing()) pdlg.setMessage("Compressing… " + filesDone + " files"); });
                    });
                    if (deleteSource) for (File f : b) deleteRecursive(f);
                }
            } catch (Throwable t) {
                err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            }
            if (compressCancelled.get()) {
                if (dest.exists() && !dest.getName().endsWith(".001")) dest.delete();
                File v1 = new File(dest.getParentFile(), dest.getName() + ".001");
                if (v1.exists()) for (File part : dest.getParentFile().listFiles(
                        (dir, n) -> n.startsWith(dest.getName() + "."))) part.delete();
            }
            final String e = err;
            final int done = total;
            runOnUiThread(() -> {
                dismiss(pd);
                if (compressCancelled.get()) toast("Compression cancelled");
                else if (e != null) toast("Compress failed: " + e);
                else toast("Archive created — " + done + " file" + (done == 1 ? "" : "s"));
                refresh();
            });
        }).start();
    }

    private void showCompressDialog(final List<File> src) {
        File dir = currentDir != null ? currentDir : Environment.getExternalStorageDirectory();
        ScrollView sc = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, pad, pad, pad);
        sc.addView(box);

        box.addView(fieldLabel("Archive:"));
        final EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setText(defaultArchiveName(src, "7z"));
        box.addView(name);

        box.addView(fieldLabel("Archive format:"));
        final Spinner fmt = new Spinner(this);
        fmt.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, Archives.COMPRESS_FORMATS));
        box.addView(fmt);

        box.addView(fieldLabel("Compression level:"));
        final Spinner level = new Spinner(this);
        level.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, ARCH_LEVELS));
        level.setSelection(3);
        box.addView(level);

        box.addView(fieldLabel("Split into volumes:"));
        final Spinner split = new Spinner(this);
        split.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, ARCH_SPLITS));
        box.addView(split);

        final LinearLayout encRow = new LinearLayout(this);
        encRow.setOrientation(LinearLayout.VERTICAL);
        encRow.addView(fieldLabel("Encryption:"));
        final Spinner enc = new Spinner(this);
        enc.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"None", "Data (AES-256)"}));
        encRow.addView(enc);
        encRow.addView(fieldLabel("Password:"));
        final EditText pw = new EditText(this);
        pw.setSingleLine(true);
        pw.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pw.setHint("Enter password");
        encRow.addView(pw);
        box.addView(encRow);

        final CheckBox delSrc = new CheckBox(this);
        delSrc.setText("Delete source files after compression");
        delSrc.setTextSize(13);
        box.addView(delSrc);

        final CheckBox sep = new CheckBox(this);
        sep.setText("Create separate archive for each file");
        sep.setTextSize(13);
        sep.setEnabled(src.size() > 1);
        if (src.size() <= 1) sep.setText("Create separate archive  (needs several files)");
        box.addView(sep);

        // encryption only exists in 7z; hide the row for other formats.
        // The name follows the format until the user edits it.
        final boolean[] nameEdited = {false};
        final boolean[] updatingName = {false};
        name.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { nameEdited[0] = !updatingName[0]; }
        });
        fmt.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                String f2 = Archives.COMPRESS_FORMATS[pos];
                encRow.setVisibility("7z".equals(f2) || "zip".equals(f2) ? View.VISIBLE : View.GONE);
                if (!nameEdited[0]) {
                    updatingName[0] = true;
                    name.setText(defaultArchiveName(src, f2));
                    updatingName[0] = false;
                }
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });

        new AlertDialog.Builder(this).setTitle("Create archive")
                .setView(sc)
                .setPositiveButton("OK", (d, w) -> {
                    String fmtSel = Archives.COMPRESS_FORMATS[(int) fmt.getSelectedItemId()];
                    int lvl = ARCH_LEVEL_VALUES[level.getSelectedItemPosition()];
                    String p = encRow.getVisibility() == View.VISIBLE ? pw.getText().toString() : null;
                    if (p != null && p.isEmpty()) p = null;
                    long sp = ARCH_SPLIT_VALUES[split.getSelectedItemPosition()];
                    String nm = name.getText().toString().trim();
                    if (nm.isEmpty()) { toast("Enter an archive name"); return; }
                    File dest = new File(dir, nm);
                    if (dest.exists()) { toast("A file with that name exists"); return; }
                    separateArchives.set(sep.isChecked());
                    runCompress(src, dest, fmtSel, lvl, p, sp, delSrc.isChecked());
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private TextView fieldLabel(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(C_SUB); t.setTextSize(11); t.setAllCaps(true); t.setLetterSpacing(0.08f);
        t.setPadding(0, dp(10), 0, dp(2));
        return t;
    }

    // -------------------------------------------------- clipboard / multi-select

    private void clearClipboard() {
        clipFiles.clear();
        clipCut = false;
        store.clearClipboard();
        updateClipboardBar();
        toast("Clipboard cleared");
    }

    private void updateClipboardBar() {
        if (clipboardBar == null) return;
        if (clipFiles.isEmpty()) {
            clipboardBar.setVisibility(View.GONE);
            return;
        }
        clipboardBar.setVisibility(View.VISIBLE);
        String what = clipFiles.size() == 1
                ? clipFiles.get(0).getName()
                : clipFiles.size() + " items";
        String verb = clipCut ? "cut" : "copied";
        String where = (inHome || currentDir == null) ? null : folderLabel(currentDir);
        clipboardLabel.setText("📋 " + what + " " + verb + (where != null ? " → " + where : ""));
        if (clipPasteBtn != null) clipPasteBtn.setText(where != null ? "Paste here" : "Paste…");
        if (clipToBtn != null) clipToBtn.setText(clipCut ? "Move to…" : "Copy to…");
    }

    /** Put files on the clipboard (no disk work yet) — paste does the moving/copying. */
    private void copyTargets(List<File> files, boolean cut) {
        clipFiles.clear();
        for (File f : files) if (f != null && f.exists()) clipFiles.add(f);
        clipCut = cut;
        StringBuilder sb = new StringBuilder();
        for (File f : clipFiles) {
            if (sb.length() > 0) sb.append("\n");
            sb.append(f.getAbsolutePath());
        }
        store.setClipboard(sb.toString(), clipCut);
        updateClipboardBar();
        if (clipFiles.size() == 1) toast(clipFiles.get(0).getName() + (cut ? " cut" : " copied"));
        else toast(clipFiles.size() + " items " + (cut ? "cut" : "copied"));
        setSelectionMode(false);
    }

    private void setSelectionMode(boolean on) {
        selectionMode = on;
        if (!on) selected.clear();
        if (selectionBar != null) selectionBar.setVisibility(on ? View.VISIBLE : View.GONE);
        updateSelectionBar();
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private void toggleSelect(File f) {
        String p = f.getAbsolutePath();
        if (!selected.remove(p)) selected.add(p);
        updateSelectionBar();
        adapter.notifyDataSetChanged();
    }

    private void updateSelectionBar() {
        if (selectionLabel == null) return;
        if (!selectionMode) return;
        selectionLabel.setText(selected.size() + " selected  •  tap rows to toggle");
        if (installSelBtn != null) {
            boolean hasApk = false;
            for (File f : selectedFiles()) if (f.getName().toLowerCase(Locale.US).endsWith(".apk")) { hasApk = true; break; }
            installSelBtn.setVisibility(hasApk ? View.VISIBLE : View.GONE);
        }
    }

    private List<File> selectedFiles() {
        List<File> out = new ArrayList<>();
        for (File f : items) if (selected.contains(f.getAbsolutePath())) out.add(f);
        return out;
    }

    private void selectionCopy(boolean cut) {
        List<File> picked = selectedFiles();
        if (picked.isEmpty()) { toast("Nothing selected"); return; }
        copyTargets(picked, cut);
    }

    /** Select everything in view, or clear the selection when everything is already picked. */
    private void selectAllOrNone() {
        if (selected.size() >= items.size() && !items.isEmpty()) {
            selected.clear();
        } else {
            for (File f : items) selected.add(f.getAbsolutePath());
        }
        updateSelectionBar();
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private void shareSelected() {
        List<File> picked = selectedFiles();
        if (picked.isEmpty()) { toast("Nothing selected"); return; }
        ArrayList<android.net.Uri> uris = new ArrayList<>();
        for (File f : picked) if (f.isFile()) uris.add(FileContentProvider.uriFor(f));
        if (uris.isEmpty()) { toast("Pick files (not folders) to share"); return; }
        Intent i = new Intent(Intent.ACTION_SEND_MULTIPLE);
        i.setType("*/*");
        i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(Intent.createChooser(i, "Share " + uris.size() + " file(s)")); }
        catch (ActivityNotFoundException e) { toast("Nothing to share with"); }
    }

    private void installSelected() {
        List<File> apks = new ArrayList<>();
        for (File f : selectedFiles()) if (f.getName().toLowerCase(Locale.US).endsWith(".apk")) apks.add(f);
        if (apks.isEmpty()) { toast("No APK in the selection"); return; }
        installQueue.clear();
        installQueue.addAll(apks);
        setSelectionMode(false);
        toast("Installing " + apks.size() + " APK(s) — confirm each one");
        startNextInstall();
    }

    private void startNextInstall() {
        File f = installQueue.poll();
        if (f == null) return;
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(FileContentProvider.uriFor(f), "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i); }
        catch (Exception e) { toast("Cannot start installer for " + f.getName()); startNextInstall(); }
    }

    private void showRenameDialog(final File f) {
        final EditText e = new EditText(this); e.setText(f.getName()); e.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this).setTitle("Rename").setView(e)
                .setPositiveButton("Rename", (d,w)->{
                    String name = e.getText().toString().trim();
                    if (name.isEmpty() || name.contains("/")) { toast("Invalid name"); return; }
                    File dst = new File(f.getParentFile(), name);
                    if (dst.exists()) { toast("That name already exists"); return; }
                    toast(f.renameTo(dst) ? "Renamed" : "Rename failed"); refresh();
                }).setNegativeButton("Cancel", null).show();
    }

    private void confirmDelete(final File f) {
        if (store.useRecycleBin()) { moveToTrash(f); return; }
        new AlertDialog.Builder(this).setTitle("Delete").setMessage("Delete " + f.getName() + (f.isDirectory()?" and everything inside it?":"?"))
                .setPositiveButton("Delete", (d,w)->{
                    final ProgressDialog pd = busy("Deleting…");
                    new Thread(()->{ final boolean ok = deleteRecursive(f); runOnUiThread(()->{ dismiss(pd); toast(ok?"Deleted":"Could not delete everything"); refresh(); }); }).start();
                }).setNegativeButton("Cancel", null).show();
    }

    private void confirmDeletePermanent(final File f) {
        new AlertDialog.Builder(this).setTitle("Delete permanently").setMessage("Delete " + f.getName() + " forever? This cannot be undone.")
                .setPositiveButton("Delete", (d,w)->{
                    final ProgressDialog pd = busy("Deleting…");
                    new Thread(()->{
                        File meta = new File(new File(trashDir(), ".meta"), f.getName()+".path");
                        final boolean ok = deleteRecursive(f); meta.delete();
                        runOnUiThread(()->{ dismiss(pd); toast(ok?"Deleted":"Could not delete"); openRecycleBin(); });
                    }).start();
                }).setNegativeButton("Cancel", null).show();
    }

    private void showDetails(File f) {
        StringBuilder sb = new StringBuilder();
        sb.append("Path: ").append(f.getAbsolutePath()).append("\n");
        sb.append("Type: ").append(f.isDirectory() ? "Folder" : Mime.typeOf(f)).append("\n");
        if (!f.isDirectory()) sb.append("Size: ").append(humanSize(f.length())).append(" (").append(f.length()).append(" bytes)\n");
        sb.append("Modified: ").append(formatDate(f.lastModified())).append("\n");
        sb.append("Readable: ").append(f.canRead()?"yes":"no").append("  Writable: ").append(f.canWrite()?"yes":"no").append("\n");
        if (f.isDirectory()) { File[] kids=f.listFiles(); sb.append("Contains: ").append(kids==null?"?":kids.length).append(" item(s)"); }
        new AlertDialog.Builder(this).setTitle(f.getName()).setMessage(sb.toString()).setPositiveButton("OK", null).show();
    }

    private void showNewDialog() {
        final String[] what = {"New folder", "New empty file"};
        new AlertDialog.Builder(this).setTitle("Create").setItems(what, (d,which)->{
            final EditText e = new EditText(this); e.setHint(which==0?"Folder name":"file.txt");
            new AlertDialog.Builder(this).setTitle(what[which]).setView(e)
                    .setPositiveButton("Create", (d2,w2)->{
                        String name = e.getText().toString().trim();
                        if (name.isEmpty() || name.contains("/")) { toast("Invalid name"); return; }
                        File f = new File(currentDir, name);
                        if (f.exists()) { toast("Already exists"); return; }
                        boolean ok;
                        if (which==0) ok = f.mkdir();
                        else { try { ok = f.createNewFile(); } catch (IOException ex){ ok=false; } }
                        toast(ok?"Created":"Could not create it"); refresh();
                    }).setNegativeButton("Cancel", null).show();
        }).show();
    }

    // ---------------------------------------------------------- paste / transfer

    private static final int POLICY_ASK = -1, POLICY_KEEP_BOTH = 0, POLICY_REPLACE = 1, POLICY_SKIP = 2;

    private void persistClipboard() {
        StringBuilder sb = new StringBuilder();
        for (File f : clipFiles) {
            if (sb.length() > 0) sb.append("\n");
            sb.append(f.getAbsolutePath());
        }
        store.setClipboard(sb.toString(), clipCut);
    }

    /** Paste whatever the clipboard holds into the folder on screen. */
    private void paste() {
        if (clipFiles.isEmpty()) { toast("Clipboard is empty"); return; }
        if (currentDir == null) { toast("Open a folder first"); return; }
        final File destDir = currentDir;
        final boolean cut = clipCut;
        List<File> work = new ArrayList<>();
        int skipped = 0;
        for (File src : new ArrayList<>(clipFiles)) {
            if (!src.exists()) { skipped++; continue; }
            if (cut && destDir.equals(src.getParentFile())) { skipped++; continue; }
            if (src.isDirectory() && isInsideOrSame(destDir, src)) { skipped++; continue; }
            work.add(src);
        }
        if (work.isEmpty()) {
            toast(cut ? "Those items are already in this folder" : "Nothing pasteable here");
            return;
        }
        if (skipped > 0) toast(skipped + " skipped (already here or inside itself)");
        runTransfer(destDir, work, cut, POLICY_ASK);
    }

    private void copyTo(File f, boolean move) {
        if (f == null || !f.exists()) { toast("That file is gone"); return; }
        showDestinationPickerFor(Collections.singletonList(f), move);
    }

    private void pickPasteTarget() {
        if (clipFiles.isEmpty()) { toast("Clipboard is empty"); return; }
        showDestinationPickerFor(new ArrayList<>(clipFiles), clipCut);
    }

    /** Folder chooser used by "Copy to…" / "Move to…": walk the tree, then transfer. */
    private void showDestinationPickerFor(final List<File> sources, final boolean move) {
        if (sources.isEmpty()) { toast("Nothing to transfer"); return; }
        File start = currentDir != null && currentDir.isDirectory()
                ? currentDir : Environment.getExternalStorageDirectory();
        /*
         * One array shared with the list: every folder tapped writes itself into here[0], so
         * "Use this folder" transfers to the folder the user is looking at. (It used to build a
         * fresh array on each tap, which the caller never saw — files then landed back in the
         * folder the dialog opened in.)
         */
        final File[] here = {start};
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(10), dp(14), 0);
        TextView pathLabel = new TextView(this);
        pathLabel.setTextSize(12);
        pathLabel.setTextColor(C_SUB);
        pathLabel.setSingleLine(true);
        pathLabel.setEllipsize(TextUtils.TruncateAt.START);
        ListView dirs = new ListView(this);
        box.addView(pathLabel);
        box.addView(dirs, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(280)));
        fillDirList(dirs, pathLabel, here);
        new AlertDialog.Builder(this)
                .setTitle((move ? "Move " : "Copy ") + (sources.size() == 1 ? sources.get(0).getName() : sources.size() + " items") + " to…")
                .setView(box)
                .setPositiveButton("Use this folder", (d, w) -> {
                    final File dest = here[0];
                    int skipped = 0;
                    List<File> work = new ArrayList<>();
                    for (File src : sources) {
                        if (!src.exists()) { skipped++; continue; }
                        if (move && dest.equals(src.getParentFile())) { skipped++; continue; }
                        if (src.isDirectory() && isInsideOrSame(dest, src)) { skipped++; continue; }
                        work.add(src);
                    }
                    if (skipped > 0) toast(skipped + " skipped (already there or inside itself)");
                    if (!work.isEmpty()) runTransfer(dest, work, move, POLICY_ASK);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void fillDirList(final ListView dirs, final TextView pathLabel, final File[] here) {
        pathLabel.setText(here[0].getAbsolutePath());
        final List<File> rows = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        File parent = here[0].getParentFile();
        rows.add(parent != null ? parent : here[0]);
        labels.add("⬆  .. one level up");
        File[] kids = here[0].listFiles();
        if (kids != null) {
            List<File> sub = new ArrayList<>();
            for (File k : kids) if (k.isDirectory()) sub.add(k);
            Collections.sort(sub, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            rows.addAll(sub);
            for (File d : sub) labels.add("📁  " + d.getName());
        }
        dirs.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, labels));
        dirs.setOnItemClickListener((p, v, pos, id) -> {
            here[0] = rows.get(pos);
            fillDirList(dirs, pathLabel, here);
        });
    }

    private boolean isInsideOrSame(File dir, File src) {
        try {
            String d = dir.getCanonicalPath();
            String s = src.getCanonicalPath();
            return d.equals(s) || d.startsWith(s + File.separator);
        } catch (Exception e) {
            return false;
        }
    }

    /** Live state of one copy/move run: written by the worker thread, read by the dialog. */
    private static final class Txn {
        final boolean move;
        long totalBytes, doneBytes;
        int totalFiles, doneFiles;
        int ok, failed, skipped;
        int index, count;
        volatile boolean cancelled;
        String error;
        Txn(boolean move) { this.move = move; }
    }

    /**
     * Progress dialog for a transfer: a real percentage from bytes moved, the item being worked
     * on, and a Cancel that actually stops the worker (then removes the half-copied item).
     */
    private final class TransferUi {
        final AlertDialog dialog;
        final TextView head, detail;
        final ProgressBar bar;
        final Button cancel;
        long lastPost;
        boolean closed;

        TransferUi(String title, final Txn t) {
            LinearLayout box = new LinearLayout(MainActivity.this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(22), dp(18), dp(22), 0);
            head = new TextView(MainActivity.this);
            head.setText(title);
            head.setTextSize(15);
            head.setTextColor(C_FG);
            head.setTypeface(Typeface.DEFAULT_BOLD);
            detail = new TextView(MainActivity.this);
            detail.setTextSize(12);
            detail.setTextColor(C_SUB);
            detail.setPadding(0, dp(6), 0, dp(14));
            detail.setSingleLine(true);
            detail.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            bar = new ProgressBar(MainActivity.this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            bar.setIndeterminate(true);
            box.addView(head);
            box.addView(detail);
            box.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)));
            dialog = new AlertDialog.Builder(MainActivity.this)
                    .setView(box)
                    .setNegativeButton("Cancel", null)
                    .setCancelable(false)
                    .create();
            dialog.show();
            cancel = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
            cancel.setOnClickListener(v -> {
                t.cancelled = true;
                cancel.setEnabled(false);
                detail.setText("Stopping…");
            });
        }

        /** Called from the worker thread; throttled so the UI thread is not flooded. */
        void post(final Txn t, final String label) {
            long now = System.currentTimeMillis();
            if (now - lastPost < 120) return;
            lastPost = now;
            final String line = label;
            runOnUiThread(() -> {
                if (closed) return;
                if (t.totalBytes > 0) {
                    int pct = (int) Math.min(1000, t.doneBytes * 1000 / t.totalBytes);
                    bar.setIndeterminate(false);
                    bar.setProgress(pct);
                    head.setText((t.move ? "Moving " : "Copying ") + t.index + " of " + t.count
                            + "  •  " + (pct / 10) + "%");
                } else {
                    head.setText(t.move ? "Moving " : "Copying ");
                }
                detail.setText(line + "  •  " + humanSize(t.doneBytes) + " / " + humanSize(t.totalBytes));
            });
        }

        void close() {
            closed = true;
            try { if (dialog.isShowing()) dialog.dismiss(); } catch (Exception ignored) { }
        }
    }

    /**
     * The one place files actually move: handles conflicts, real byte progress, cancellation,
     * cross-storage moves (rename, else copy+delete) and then trims the clipboard of what moved.
     */
    private void runTransfer(final File destDir, final List<File> sources, final boolean move, int policy) {
        if (destDir == null || sources.isEmpty()) return;
        if (policy == POLICY_ASK) {
            int conflicts = 0;
            for (File s : sources) if (new File(destDir, s.getName()).exists()) conflicts++;
            if (conflicts > 0) {
                String what = conflicts == 1 ? "1 item is" : conflicts + " items are";
                new AlertDialog.Builder(this)
                        .setTitle("Already in " + destDir.getName())
                        .setMessage(what + " already in this folder. Which way?")
                        .setPositiveButton("Keep both", (d, w) -> runTransfer(destDir, sources, move, POLICY_KEEP_BOTH))
                        .setNeutralButton("Replace", (d, w) -> runTransfer(destDir, sources, move, POLICY_REPLACE))
                        .setNegativeButton("Skip those", (d, w) -> runTransfer(destDir, sources, move, POLICY_SKIP))
                        .show();
                return;
            }
            policy = POLICY_KEEP_BOTH;
        }
        if (!destDir.isDirectory() && !destDir.mkdirs()) { toast("Cannot write to " + destDir.getName()); return; }
        final int pol = policy;
        final Txn t = new Txn(move);
        final List<File> work = new ArrayList<>();
        for (File s : sources) {
            if (s != null && s.exists()) work.add(s); else t.skipped++;
        }
        if (work.isEmpty()) { toast(move ? "Nothing to move" : "Nothing to copy"); return; }
        t.count = work.size();
        final TransferUi ui = new TransferUi(
                (move ? "Moving " : "Copying ") + (work.size() == 1 ? work.get(0).getName() : work.size() + " items"), t);
        new Thread(() -> {
            // 1. size everything first, so the bar is a real percentage from the start
            for (File s : work) {
                if (t.cancelled) break;
                measure(s, t, 0);
            }
            // 2. refuse to fill the disk silently
            boolean go = true;
            if (!t.cancelled && t.totalBytes > 0) {
                long free = freeBytes(destDir);
                if (free > 0 && t.totalBytes > free - (32L << 20)) go = askLowSpace(t.totalBytes, free);
            }
            // 3. the work
            if (go) {
                for (File src : work) {
                    if (t.cancelled) break;
                    t.index++;
                    ui.post(t, src.getName());
                    try {
                        transferOne(src, destDir, pol, t, ui);
                    } catch (Exception e) {
                        t.failed++;
                        if (t.error == null) t.error = src.getName() + ": " + reason(e);
                    }
                }
            }
            runOnUiThread(() -> finishTransfer(t, ui, move));
        }).start();
    }

    /** Copy or move one entry into destDir, honouring the conflict policy. */
    private void transferOne(File src, File destDir, int pol, Txn t, TransferUi ui) {
        File target = new File(destDir, src.getName());
        boolean same = sameFile(target, src);
        if (target.exists()) {
            if (pol == POLICY_SKIP) { t.skipped++; return; }
            if (pol == POLICY_REPLACE && !same) {
                // never delete when the "existing" file is the source itself: that is data loss
                if (!deleteRecursive(target)) {
                    t.failed++;
                    if (t.error == null) t.error = "Could not replace " + target.getName();
                    return;
                }
            } else {
                target = uniqueTarget(destDir, src.getName());
                same = false;
            }
        }
        if (t.cancelled) return;
        if (t.move && !same && src.renameTo(target)) {
            t.doneBytes += src.isFile() ? src.length() : 0;
            t.doneFiles++;
            t.ok++;
            return;
        }
        boolean copied = copyTree(src, target, t, ui, 0);
        if (t.cancelled) {
            deleteRecursive(target);   // never leave a half file behind
            return;
        }
        if (!copied) {
            deleteRecursive(target);
            t.failed++;
            return;
        }
        if (t.move && !deleteRecursive(src)) {
            t.failed++;
            if (t.error == null) t.error = "Copied, but could not delete the original " + src.getName();
            return;
        }
        t.ok++;
    }

    /** Byte-accurate recursive copy: timestamps are kept and every chunk checks for cancel. */
    private boolean copyTree(File src, File dst, Txn t, TransferUi ui, int depth) {
        if (t.cancelled || depth > 64) return false;
        if (src.isDirectory()) {
            if (!dst.exists() && !dst.mkdirs()) {
                if (t.error == null) t.error = "Cannot create " + dst.getName() + " (permission?)";
                return false;
            }
            File[] kids = src.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    if (t.cancelled) return false;
                    if (!copyTree(k, new File(dst, k.getName()), t, ui, depth + 1)) return false;
                }
            }
            dst.setLastModified(src.lastModified());
            return true;
        }
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            if (t.error == null) t.error = "Cannot create " + parent.getName() + " (permission?)";
            return false;
        }
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[256 * 1024];
            int n;
            long itemDone = 0;
            while ((n = in.read(buf)) > 0) {
                if (t.cancelled) return false;
                out.write(buf, 0, n);
                t.doneBytes += n;
                itemDone += n;
                ui.post(t, src.getName() + "  •  " + humanSize(itemDone) + " of " + humanSize(src.length()));
            }
            out.flush();
        } catch (Exception e) {
            if (t.error == null) t.error = src.getName() + ": " + reason(e);
            return false;
        }
        dst.setLastModified(src.lastModified());
        t.doneFiles++;
        return true;
    }

    private void measure(File f, Txn t, int depth) {
        if (t.cancelled || depth > 64) return;
        if (f.isFile()) { t.totalBytes += f.length(); t.totalFiles++; return; }
        File[] kids = f.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (t.cancelled) return;
            measure(k, t, depth + 1);
        }
    }

    private boolean sameFile(File a, File b) {
        try { return a.getCanonicalPath().equals(b.getCanonicalPath()); }
        catch (Exception e) { return a.getAbsolutePath().equals(b.getAbsolutePath()); }
    }

    private String reason(Exception e) {
        String m = e.getMessage();
        if (m == null || m.trim().isEmpty()) m = e.getClass().getSimpleName();
        if (m.contains("EACCES") || m.contains("Permission denied")) return "permission denied";
        if (m.contains("ENOSPC")) return "not enough space";
        return m.length() > 120 ? m.substring(0, 120) : m;
    }

    /** Blocks the worker until the user decides, so nothing is copied over a full disk. */
    private boolean askLowSpace(long need, long free) {
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        final boolean[] go = {false};
        runOnUiThread(() -> new AlertDialog.Builder(this)
                .setTitle("Not enough free space")
                .setMessage("This needs " + humanSize(need) + " but only " + humanSize(free)
                        + " is free.\n\nCopy anyway? Some files will fail.")
                .setPositiveButton("Copy anyway", (d, w) -> { go[0] = true; latch.countDown(); })
                .setNegativeButton("Cancel", (d, w) -> latch.countDown())
                .setOnCancelListener(d -> latch.countDown())
                .show());
        try { latch.await(180, java.util.concurrent.TimeUnit.SECONDS); }
        catch (InterruptedException ignored) { }
        return go[0];
    }

    private void finishTransfer(Txn t, TransferUi ui, boolean move) {
        ui.close();
        if (move) {
            List<File> left = new ArrayList<>();
            for (File f : clipFiles) if (f.exists()) left.add(f);
            boolean emptied = left.isEmpty();
            clipFiles.clear();
            clipFiles.addAll(left);
            if (emptied) { clipCut = false; store.clearClipboard(); }
            else persistClipboard();
            updateClipboardBar();
        }
        setSelectionMode(false);
        refresh();
        StringBuilder summary = new StringBuilder();
        if (t.cancelled) summary.append("Cancelled — ");
        summary.append(move ? "moved " : "copied ").append(t.ok);
        if (t.skipped > 0) summary.append(", ").append(t.skipped).append(" skipped");
        if (t.failed > 0) summary.append(", ").append(t.failed).append(" failed");
        if (t.failed > 0 || t.cancelled) {
            StringBuilder body = new StringBuilder(summary.toString());
            if (t.error != null) body.append("\n\n").append(t.error);
            if (t.cancelled) body.append("\n\nThe item being copied was removed.");
            new AlertDialog.Builder(this)
                    .setTitle(move ? "Move finished" : "Copy finished")
                    .setMessage(body.toString())
                    .setPositiveButton("OK", null)
                    .show();
        } else {
            toast(summary.toString());
        }
    }

    private File uniqueTarget(File dir, String name) {
        File f = new File(dir, name); if (!f.exists()) return f;
        String base=name, ext=""; int dot=name.lastIndexOf('.'); if (dot>0){ base=name.substring(0,dot); ext=name.substring(dot); }
        for (int i=1;i<1000;i++){ File c=new File(dir, base+" ("+i+")"+ext); if(!c.exists()) return c; }
        return new File(dir, base+"-"+System.currentTimeMillis()+ext);
    }

    /** Simple copy used by trash/restore paths, where no progress UI is wanted. */
    private boolean copyRecursive(File src, File dst) {
        try {
            if (src.isDirectory()) {
                if (!dst.exists() && !dst.mkdirs()) return false;
                File[] kids = src.listFiles();
                if (kids!=null) for (File k:kids) if(!copyRecursive(k, new File(dst,k.getName()))) return false;
                dst.setLastModified(src.lastModified());
                return true;
            }
            File parent = dst.getParentFile(); if (parent!=null && !parent.exists() && !parent.mkdirs()) return false;
            try (InputStream in=new FileInputStream(src); OutputStream out=new FileOutputStream(dst)) {
                byte[] buf=new byte[65536]; int n; while((n=in.read(buf))>0) out.write(buf,0,n);
            }
            dst.setLastModified(src.lastModified());
            return true;
        } catch (Exception e) { return false; }
    }

    private boolean deleteRecursive(File f) {
        if (f==null || !f.exists()) return true;
        if (f.isDirectory()) { File[] kids=f.listFiles(); if(kids!=null) for(File k:kids) if(!deleteRecursive(k)) return false; }
        return f.delete();
    }

    // selection: rows are toggled from the list; the selection strip does the work
    private void selectAll() {
        selected.clear();
        for (File f : items) selected.add(f.getAbsolutePath());
        setSelectionMode(true);
        updateSelectionBar();
        adapter.notifyDataSetChanged();
        toast(selected.size() + " selected");
    }
    private void deleteSelected() {
        final List<File> targets = selectedFiles();
        if (targets.isEmpty()) { toast("Nothing selected — long-press a row to start selecting"); return; }
        new AlertDialog.Builder(this).setTitle("Delete " + targets.size() + " item" + (targets.size()==1?"":"s"))
                .setMessage("Move " + (targets.size()==1 ? targets.get(0).getName() : targets.size() + " items")
                        + (store.useRecycleBin() ? " to the Recycle Bin?" : " away for good? This cannot be undone."))
                .setPositiveButton("Delete",(d,w)->{
                    final ProgressDialog pd=busy("Deleting…");
                    new Thread(()->{ int ok=0; for(File f:targets){ if(store.useRecycleBin()?moveToTrashNow(f):deleteRecursive(f)) ok++; } final int okc=ok;
                        runOnUiThread(()->{ dismiss(pd); setSelectionMode(false); toast("Deleted "+okc+"/"+targets.size()); refresh(); }); }).start();
                }).setNegativeButton("Cancel", null).show();
    }

    // ---------------------------------------------------------- search

    private void showSearchDialog() {
        final EditText e = new EditText(this); e.setHint("Part of a file name"); e.setInputType(InputType.TYPE_CLASS_TEXT);
        if (searchQuery != null) e.setText(searchQuery);
        new AlertDialog.Builder(this).setTitle("Search in " + (currentDir!=null?currentDir.getName():"storage"))
                .setView(e)
                .setPositiveButton("Search", (d,w)->{ String q=e.getText().toString().trim(); if(!q.isEmpty()) runSearch(currentDir!=null?currentDir:Environment.getExternalStorageDirectory(), q); })
                .setNeutralButton("Cancel", null).show();
    }

    private void runSearch(final File root, final String q) {
        final ProgressDialog pd = busy("Searching…");
        final List<File> found = new ArrayList<>();
        new Thread(() -> {
            ArrayDeque<File> queue = new ArrayDeque<>(); queue.add(root);
            String needle = q.toLowerCase(Locale.US); int visited=0;
            boolean showHidden = store.showHidden();
            while (!queue.isEmpty() && found.size() < 500 && visited < 60000) {
                File dir = queue.poll(); File[] kids = dir.listFiles(); if (kids==null) continue;
                for (File f : kids) {
                    if (!showHidden && f.getName().startsWith(".")) continue;
                    visited++;
                    if (f.getName().toLowerCase(Locale.US).contains(needle)) found.add(f);
                    if (f.isDirectory() && visited < 60000) queue.add(f);
                }
            }
            runOnUiThread(() -> {
                dismiss(pd); inHome=false; searching=true; searchQuery=q;
                homeView.setVisibility(View.GONE); browserView.setVisibility(View.VISIBLE);
                items.clear(); items.addAll(found); sortItems(); adapter.notifyDataSetChanged();
                pathView.setText("🔍 " + q + "  (" + found.size() + " found — Up to go back)");
                footer.setText(found.size() + " item" + (found.size()==1?"":"s"));
                if (found.isEmpty()) toast("Nothing found");
            });
        }).start();
    }

    private void showSortDialog() {
        final String[] modes = {"Name A → Z","Name Z → A","Newest first","Oldest first","Largest first","Smallest first"};
        new AlertDialog.Builder(this).setTitle("Sort by").setSingleChoiceItems(modes, sortMode, (d,which)->{ sortMode=which; d.dismiss(); sortItems(); adapter.notifyDataSetChanged(); }).show();
    }

    // ---------------------------------------------------------- network share

    private void showShareServerDialog() {
        if (shareServer != null && shareServer.isRunning()) {
            String url = "http://" + HttpShareServer.localIp() + ":" + shareServer.getPort() + "/" + shareServer.token() + "/";
            new AlertDialog.Builder(this).setTitle("Access from network").setMessage("Open this in a browser on the same Wi-Fi:\n\n"+url+"\n\nRead-only access to your storage.")
                    .setPositiveButton("Copy link", (d,w)->copyToClipboard(url))
                    .setNeutralButton("Stop", (d,w)->{ shareServer.stop(); shareServer=null; toast("Sharing stopped"); })
                    .setNegativeButton("Close", null).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Access from network")
                .setMessage("Start a read-only web page for your storage on this Wi-Fi. Anyone with the link can browse and download files.")
                .setPositiveButton("Start", (d,w)->startServer())
                .setNegativeButton("Cancel", null).show();
    }

    private void startServer() {
        try {
            if (shareServer == null) shareServer = new HttpShareServer(Environment.getExternalStorageDirectory(), HttpShareServer.makeToken(), 8787);
            int port = shareServer.start();
            String url = "http://" + HttpShareServer.localIp() + ":" + port + "/" + shareServer.token() + "/";
            new AlertDialog.Builder(this).setTitle("Sharing is on").setMessage(url+"\n\nOpen it in a browser on the same Wi-Fi.")
                    .setPositiveButton("Copy link", (d,w)->copyToClipboard(url))
                    .setNeutralButton("Stop", (d,w)->{ shareServer.stop(); shareServer=null; toast("Sharing stopped"); })
                    .setNegativeButton("Close", null).show();
        } catch (IOException e) { toast("Could not start server: " + e.getMessage()); }
    }

    // ---------------------------------------------------------- utils

    private void showAbout() {
        new AlertDialog.Builder(this).setTitle("About Sfile")
                .setMessage("Sfile\nVersion " + getVersionName() + " (" + getVersionCode() + ")\nPackage: com.suleiman.sfile\n\nA fast file manager for Android.\nFeatures: browse, search, copy/cut/paste, rename, delete, Recycle Bin, bookmarks, storage analyzer, categories, and Wi-Fi file sharing.\n\nMade by Suleiman.")
                .setPositiveButton("OK", null).show();
    }

    private String getVersionName(){ try { return getPackageManager().getPackageInfo(getPackageName(),0).versionName; } catch(Exception e){ return "1.0"; } }
    private int getVersionCode(){ try { if (Build.VERSION.SDK_INT>=28) return (int)getPackageManager().getPackageInfo(getPackageName(),0).getLongVersionCode(); return getPackageManager().getPackageInfo(getPackageName(),0).versionCode; } catch(Exception e){ return 1; } }

    private String humanSize(long bytes) {
        String unit = store.sizeUnit();
        if ("KB".equals(unit)) return String.format(Locale.US, "%.1f KB", bytes/1024.0);
        if ("MB".equals(unit)) return String.format(Locale.US, "%.1f MB", bytes/(1024.0*1024));
        if ("GB".equals(unit)) return String.format(Locale.US, "%.2f GB", bytes/(1024.0*1024*1024));
        return Mime.humanSize(bytes);
    }

    private String formatDate(long ms) {
        try { return new SimpleDateFormat(store.dateFormat(), Locale.getDefault()).format(new Date(ms)); }
        catch (Exception e) { return Mime.date(ms); }
    }

    private ProgressDialog busy(String msg){ ProgressDialog p=new ProgressDialog(this); p.setMessage(msg); p.setCancelable(false); p.show(); return p; }
    private void dismiss(ProgressDialog p){ try{ if(p!=null&&p.isShowing()) p.dismiss(); }catch(Exception ignored){} }
    private void toast(String s){ Toast.makeText(this,s,Toast.LENGTH_SHORT).show(); }

    /** A short name for a folder: "/storage/emulated/0" would otherwise just read as "0". */
    private String folderLabel(File d) {
        if (d == null) return "";
        String p = d.getAbsolutePath();
        if (p.equals(Environment.getExternalStorageDirectory().getAbsolutePath())) return "Internal storage";
        String n = d.getName();
        return n == null || n.isEmpty() ? p : n;
    }
    private void copyToClipboard(String s){ android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE); if(cm!=null){ cm.setPrimaryClip(ClipData.newPlainText("text", s)); toast("Copied"); } }

    // ---------------------------------------------------------- permissions

    private boolean hasStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void askStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            new AlertDialog.Builder(this).setTitle("Full storage access")
                    .setMessage("Sfile needs \"All files access\" to browse and manage your files.")
                    .setPositiveButton("Open settings", (d,w)->{
                        try { Intent i=new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:"+getPackageName())); startActivityForResult(i, REQ_FILES); }
                        catch (Exception e){ try { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); } catch(Exception e2){ toast("Grant it in Settings > Apps > Sfile"); } }
                    }).setNegativeButton("Later", null).show();
        } else {
            requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_FILES);
        }
    }

    @Override public void onRequestPermissionsResult(int req,String[] perms,int[] res){ super.onRequestPermissionsResult(req,perms,res); if(req==REQ_FILES) refresh(); }
    @Override protected void onActivityResult(int req,int res,Intent data){ super.onActivityResult(req,res,data); if(req==REQ_FILES) refresh(); }
    @Override protected void onResume(){
        super.onResume();
        if (!installQueue.isEmpty()) { startNextInstall(); return; }
        if (store==null) store=new SettingsStore(this);
        if (appliedTheme==null) appliedTheme = store.theme();
        if (!appliedTheme.equals(store.theme())) { recreate(); return; }
        resolveColors();
        if (inHome) showHome();
        else if (virtualView) { /* category/search list is still in memory; keep it */ }
        else refresh();
    }
    @Override public void onBackPressed(){
        if (virtualView) { virtualView=false; searching=false; searchQuery=null; showHome(); return; }
        if (searching) { searching=false; searchQuery=null; if (currentDir!=null && !inHome) refresh(); else showHome(); return; }
        if (!inHome) { File parent = currentDir!=null?currentDir.getParentFile():null; if (parent!=null && parent.canRead() && !currentDir.equals(Environment.getExternalStorageDirectory())) { load(parent); return; } showHome(); return; }
        super.onBackPressed();
    }
    @Override protected void onDestroy(){
        super.onDestroy();
        if (shareServer!=null) shareServer.stop();
        iconPool.shutdownNow();
    }

    // ---------------------------------------------------------- adapter

    // ---------------------------------------------------------- apk icons

    private final Set<String> apkLoading = new HashSet<>();
    /** Paths we already tried and couldn't read an icon from — don't retry. */
    private final Set<String> apkFailed = new HashSet<>();

    private boolean isApk(File f) {
        return f != null && f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".apk");
    }

    /** Decode the launcher icon + label straight out of the .apk, once, in the background. */
    private void loadApkIcon(final File apk, final ImageView view) {
        final String path = apk.getAbsolutePath();
        if (apkIcons.get(path) != null || apkFailed.contains(path) || apkLoading.contains(path)) return;
        // Cheap guard: unreadable or empty files are not worth handing to PackageManager.
        if (!apk.canRead() || apk.length() < 64) {
            apkFailed.add(path);
            return;
        }
        if (iconPool.isShutdown()) return;
        apkLoading.add(path);
        final int px = dp(40);
        Runnable job = () -> {
            android.graphics.Bitmap bmp = null;
            String label = null;
            boolean failed = false;
            try {
                PackageManager pm = getPackageManager();
                PackageInfo pi = pm.getPackageArchiveInfo(path, 0);
                if (pi != null && pi.applicationInfo != null) {
                    ApplicationInfo ai = pi.applicationInfo;
                    ai.sourceDir = path;
                    ai.publicSourceDir = path;
                    // Some broken APKs report icon=0 or throw from Resources; never let that crash the app.
                    Drawable icon = null;
                    try {
                        if (ai.icon != 0) icon = ai.loadIcon(pm);
                    } catch (Throwable ignored) {
                        icon = null;
                    }
                    // Fallback: a plain app icon rather than a broken resource.
                    if (icon == null) {
                        try { icon = pm.getDefaultActivityIcon(); } catch (Throwable ignored) { icon = null; }
                    }
                    // Shrink it now: small bitmaps keep the cache cheap for big folders.
                    bmp = toSmallBitmap(icon, px);
                    try {
                        CharSequence l = pm.getApplicationLabel(ai);
                        if (l != null) {
                            String s = l.toString().trim();
                            // getApplicationLabel falls back to the package/class name; keep only a real label.
                            if (!s.isEmpty() && !s.equals(ai.packageName)) label = s;
                        }
                    } catch (Throwable ignored) { }
                } else {
                    failed = true;
                }
            } catch (Throwable ignored) {
                failed = true;
            }
            final android.graphics.Bitmap got = bmp;
            final String lab = label;
            final boolean bad = failed && bmp == null;
            runOnUiThread(() -> {
                apkLoading.remove(path);
                if (got != null) {
                    apkIcons.put(path, got);
                } else if (bad) {
                    apkFailed.add(path);
                }
                if (lab != null && !lab.trim().isEmpty()) apkLabels.put(path, lab);
                // Only touch the view if it still represents this APK.
                try {
                    Object tag = view.getTag();
                    if (tag != null && path.equals(String.valueOf(tag)) && got != null) {
                        view.setImageBitmap(got);
                    }
                } catch (Throwable ignored) { }
                if (adapter != null) adapter.notifyDataSetChanged();
            });
        };
        try {
            iconPool.execute(job);
        } catch (Throwable t) {
            // Pool gone (activity finishing) or full: just show the generic icon.
            apkLoading.remove(path);
            apkFailed.add(path);
        }
    }

    /** Render any drawable (bitmap, vector, adaptive) into a small square bitmap. */
    private static android.graphics.Bitmap toSmallBitmap(Drawable d, int size) {
        if (d == null || size <= 0) return null;
        try {
            if (d instanceof android.graphics.drawable.BitmapDrawable) {
                android.graphics.Bitmap src = ((android.graphics.drawable.BitmapDrawable) d).getBitmap();
                if (src != null && !src.isRecycled()
                        && src.getWidth() > 0 && src.getHeight() > 0
                        && src.getWidth() <= size && src.getHeight() <= size) {
                    return src;
                }
            }
            android.graphics.Bitmap out = android.graphics.Bitmap.createBitmap(size, size,
                    android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(out);
            d.setBounds(0, 0, size, size);
            d.draw(c);
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private Set<String> itemPaths() {
        Set<String> out = new HashSet<>();
        for (File f : items) out.add(f.getAbsolutePath());
        return out;
    }

    private int selectionTint() {
        return "light".equals(store.theme())
                ? Theme.alpha(Theme.accent(true), 0x22)
                : Theme.alpha(Theme.accent(false), 0x33);
    }

    // ---------------------------------------------------------- adapter

    /** Small thumbnail for image files, decoded on the icon pool and cached. */
    private void loadThumb(final File f, final ImageView view, boolean large) {
        final String path = f.getAbsolutePath();
        if (thumbs.get(path) != null || thumbLoading.contains(path)) return;
        if (f.length() > 60 * 1024 * 1024) return; // ignore huge files
        if (iconPool.isShutdown()) return;
        thumbLoading.add(path);
        final int px = large ? dp(96) : dp(72);
        iconPool.execute(() -> {
            android.graphics.Bitmap bmp = null;
            try {
                java.io.InputStream in = new java.io.FileInputStream(f);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeStream(in, null, o);
                in.close();
                int sample = 1;
                int longest = Math.max(o.outWidth, o.outHeight);
                while (longest / sample > px) sample *= 2;
                BitmapFactory.Options d = new BitmapFactory.Options();
                d.inSampleSize = sample;
                in = new java.io.FileInputStream(f);
                bmp = BitmapFactory.decodeStream(in, null, d);
                in.close();
                if (bmp != null && Math.max(bmp.getWidth(), bmp.getHeight()) > px * 2) {
                    int w = bmp.getWidth(), h = bmp.getHeight();
                    bmp = android.graphics.Bitmap.createScaledBitmap(bmp, px, Math.max(1, px * h / Math.max(1, w)), true);
                }
            } catch (Throwable t) { bmp = null; }
            final android.graphics.Bitmap fb = bmp;
            thumbLoading.remove(path);
            if (fb != null) thumbs.put(path, fb);
            runOnUiThread(() -> {
                if (fb != null && path.equals(String.valueOf(view.getTag()))) {
                    view.setImageBitmap(fb);
                    view.setVisibility(View.VISIBLE);
                }
            });
        });
    }

    // ------------------------------------------------------- REMOTE / CLOUD

    private void showCloud() {
        new AlertDialog.Builder(this).setTitle("Cloud")
                .setMessage("No cloud provider is connected yet.\n\nCloud integrations land with their real sign-in and transfer support - nothing here is a placeholder. Remote servers (SFTP, FTP, SMB, WebDAV) are already available under Remote.")
                .setPositiveButton("OK", null)
                .setNeutralButton("Open Remote", (d, w) -> showRemoteManager())
                .show();
    }

    private void showRemoteManager() {
        final RemoteStore rs = new RemoteStore(this);
        final List<RemoteStore.Conn> conns = rs.all();
        List<String> labels = new ArrayList<>();
        labels.add("＋ Add connection");
        labels.add("🔍 Scan local network");
        for (RemoteStore.Conn c : conns) {
            labels.add(RemoteConnections.label(c.type) + "  " + c.name + "  —  " + c.displayHost());
        }
        new AlertDialog.Builder(this).setTitle("Remote storage")
                .setItems(labels.toArray(new String[0]), (d, w) -> {
                    if (w == 0) remoteEditDialog(rs, null);
                    else if (w == 1) remoteScanDialog(rs);
                    else remoteConnMenu(rs, conns.get(w - 2));
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void remoteConnMenu(final RemoteStore rs, final RemoteStore.Conn c) {
        boolean light = Theme.isLight(store.theme());
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(8), pad, dp(4));
        TextView info = new TextView(this);
        info.setText(RemoteConnections.label(c.type) + "  \u2022  " + c.displayHost()
                + "\nUser: " + (c.anonymous ? "anonymous" : (c.user.isEmpty() ? "(none)" : c.user)));
        info.setTextColor(C_SUB); info.setTextSize(13);
        info.setPadding(0, 0, 0, dp(10));
        box.addView(info);
        class Act {
            void add(String label, View.OnClickListener l) {
                TextView b = new TextView(MainActivity.this);
                b.setText(label); b.setTextColor(C_FG); b.setTextSize(15);
                b.setPadding(dp(10), dp(12), dp(10), dp(12));
                b.setClickable(true); b.setOnClickListener(l);
                b.setBackground(Theme.box(MainActivity.this, Theme.card2(light), 12, Theme.line(light), 1));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = dp(8);
                b.setLayoutParams(lp);
                box.addView(b);
            }
        }
        Act act = new Act();
        act.add("Open", v -> { android.app.Dialog dlg = (android.app.Dialog) box.getTag(); if (dlg != null) dlg.dismiss(); openRemote(c); });
        act.add("Test connection", v -> { android.app.Dialog dlg = (android.app.Dialog) box.getTag(); if (dlg != null) dlg.dismiss(); remoteTest(c, () -> { }); });
        act.add("Edit", v -> { android.app.Dialog dlg = (android.app.Dialog) box.getTag(); if (dlg != null) dlg.dismiss(); remoteEditDialog(rs, c); });
        act.add("Delete", v -> new AlertDialog.Builder(MainActivity.this).setTitle("Delete " + c.name + "?")
                .setMessage("The saved connection and its stored password will be removed.")
                .setPositiveButton("Delete", (d2, w2) -> { rs.delete(c.id); toast("Connection deleted"); })
                .setNegativeButton("Cancel", null).show());
        final android.app.AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(c.name)
                .setView(box)
                .setNegativeButton("Close", null)
                .show();
        box.setTag(dlg);
    }

    private void openRemote(RemoteStore.Conn c) {
        Intent i = new Intent(this, RemoteBrowserActivity.class);
        i.putExtra("conn_id", c.id);
        startActivity(i);
    }

    private void remoteTest(final RemoteStore.Conn c, final Runnable afterSave) {
        final ProgressDialog pd = busy("Testing " + c.displayHost() + "…");
        new Thread(() -> {
            RemoteClient cl = RemoteConnections.create(c);
            StringBuilder err = new StringBuilder();
            boolean ok = false;
            try { ok = cl.test(err); } finally { cl.close(); }
            final boolean fok = ok;
            final String ferr = err.toString();
            runOnUiThread(() -> {
                try { pd.dismiss(); } catch (Throwable ignored) { }
                new AlertDialog.Builder(this).setTitle(fok ? "Connection works" : "Connection failed")
                        .setMessage((fok ? "Connected to " + c.displayHost() + "\n" : "") + ferr)
                        .setPositiveButton("OK", (d, w) -> afterSave.run()).show();
            });
        }).start();
    }

    /** Add/edit dialog built from the fields each protocol needs. */
    private void remoteEditDialog(final RemoteStore rs, final RemoteStore.Conn existing) {
        final RemoteStore.Conn c = existing != null ? existing : new RemoteStore.Conn();
        final String[] types = {"FTP", "SFTP", "WebDAV", "SMB"};
        final String[] typeVals = {"ftp", "sftp", "webdav", "smb"};
        boolean light = Theme.isLight(store.theme());

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        box.setPadding(pad, dp(8), pad, 0);

        class Field {
            EditText et;
            LinearLayout row;
            Field(String label, String value, boolean password, String hint) {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                TextView t = new TextView(MainActivity.this);
                t.setText(label); t.setTextColor(C_SUB); t.setTextSize(11);
                t.setPadding(0, dp(10), 0, dp(2));
                et = new EditText(MainActivity.this);
                et.setText(value); et.setTextSize(14); et.setTextColor(C_FG);
                et.setSingleLine(true);
                if (hint != null) et.setHint(hint);
                if (password) et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                row.addView(t); row.addView(et);
                box.addView(row);
            }
        }
        TextView typeLabel = new TextView(this);
        typeLabel.setText("Type"); typeLabel.setTextColor(C_SUB); typeLabel.setTextSize(11);
        typeLabel.setPadding(0, dp(4), 0, dp(2));
        box.addView(typeLabel);
        final int[] typeIdx = new int[1];
        for (int i = 0; i < typeVals.length; i++) if (typeVals[i].equals(c.type)) typeIdx[0] = i;
        final android.widget.Spinner spinner = new android.widget.Spinner(this);
        android.widget.ArrayAdapter<String> sa = new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, types);
        spinner.setAdapter(sa);
        spinner.setSelection(typeIdx[0]);
        box.addView(spinner);

        final Field name = new Field("Name", c.name, false, "My server");
        final Field host = new Field("Server (IP or hostname)", c.host, false, "192.168.1.10");
        final Field port = new Field("Port (blank = default)", c.port > 0 ? String.valueOf(c.port) : "", false, "");
        final Field user = new Field("Username", c.user, false, "");
        final Field pass = new Field("Password", c.password, true, "");
        final Field path = new Field("Initial folder", c.path, false, "/");
        final Field key = new Field("Private key path (SFTP only)", c.keyPath, false, "/sdcard/keys/id_rsa");
        android.widget.CheckBox anon = new android.widget.CheckBox(this);
        anon.setText("Anonymous login"); anon.setTextColor(C_FG); anon.setTextSize(13);
        anon.setChecked(c.anonymous);
        box.addView(anon);
        key.row.setVisibility("sftp".equals(c.type) ? View.VISIBLE : View.GONE);

        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                key.row.setVisibility("sftp".equals(typeVals[pos]) ? View.VISIBLE : View.GONE);
                port.et.setHint(defaultPortHint(typeVals[pos]));
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) { }
        });

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.END);
        Button testBtn = smallBtn("Test", v -> {
            RemoteStore.Conn probe = gatherConn(c, spinner, types, typeVals, name, host, port, user, pass, path, key, anon);
            if (probe == null) return;
            remoteTest(probe, () -> { });
        });
        testBtn.setPadding(dp(10), dp(2), dp(10), dp(2));
        btnRow.addView(testBtn);
        box.addView(btnRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(box, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this)
                .setTitle(existing == null ? "Add remote location" : "Edit connection")
                .setView(scroll)
                .setPositiveButton("Save", (d, w) -> {
                    RemoteStore.Conn saved = gatherConn(c, spinner, types, typeVals, name, host, port, user, pass, path, key, anon);
                    if (saved == null) return;
                    rs.save(saved);
                    toast("Connection saved");
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private String defaultPortHint(String t) {
        if ("sftp".equals(t)) return "default 22";
        if ("webdav".equals(t)) return "default 80";
        if ("smb".equals(t)) return "default 445";
        return "default 21";
    }

    private RemoteStore.Conn gatherConn(RemoteStore.Conn c, android.widget.Spinner spinner, String[] types,
            String[] typeVals, Object name, Object host, Object port, Object user, Object pass, Object path, Object key, android.widget.CheckBox anon) {
        try {
            java.lang.reflect.Field f1 = name.getClass().getDeclaredField("et");
            f1.setAccessible(true);
            EditText eName = (EditText) f1.get(name);
            EditText eHost = (EditText) host.getClass().getDeclaredField("et").get(host);
            EditText ePort = (EditText) port.getClass().getDeclaredField("et").get(port);
            EditText eUser = (EditText) user.getClass().getDeclaredField("et").get(user);
            EditText ePass = (EditText) pass.getClass().getDeclaredField("et").get(pass);
            EditText ePath = (EditText) path.getClass().getDeclaredField("et").get(path);
            EditText eKey = (EditText) key.getClass().getDeclaredField("et").get(key);
            if (eHost.getText().toString().trim().isEmpty()) { toast("Server address is required"); return null; }
            c.name = eName.getText().toString().trim();
            if (c.name.isEmpty()) c.name = eHost.getText().toString().trim();
            c.type = typeVals[spinner.getSelectedItemPosition()];
            c.host = eHost.getText().toString().trim();
            String pt = ePort.getText().toString().trim();
            c.port = pt.isEmpty() ? 0 : Integer.parseInt(pt);
            if (c.port < 1 || c.port > 65535) { toast("Port must be 1-65535"); return null; }
            c.user = eUser.getText().toString().trim();
            c.password = ePass.getText().toString();
            c.path = ePath.getText().toString().trim();
            c.keyPath = eKey.getText().toString().trim();
            c.anonymous = anon.isChecked();
            return c;
        } catch (Throwable t) {
            toast("Could not read the form");
            return null;
        }
    }

    private void remoteScanDialog(final RemoteStore rs) {
        final ProgressDialog pd = busy("Scanning the local network…");
        new Thread(() -> {
            final RemoteConnections.ScanResult res = RemoteConnections.scanLocalNetwork();
            runOnUiThread(() -> {
                try { pd.dismiss(); } catch (Throwable ignored) { }
                List<String> labels = new ArrayList<>();
                final List<RemoteConnections.Found> found = new ArrayList<>();
                for (RemoteConnections.Found f : res.found) {
                    found.add(f);
                    labels.add(f.kind + "  —  " + f.ip + ":" + f.port);
                }
                if (found.isEmpty()) {
                    new AlertDialog.Builder(this).setTitle("Scan finished")
                            .setMessage("No file servers found on this Wi-Fi (scanned " + res.scanned + " addresses).\n\nYou can still add a connection by address.")
                            .setPositiveButton("Add by address", (d, w) -> remoteEditDialog(rs, null))
                            .setNegativeButton("Close", null).show();
                    return;
                }
                labels.add("＋ Add a different address");
                new AlertDialog.Builder(this).setTitle("Found on this network")
                        .setItems(labels.toArray(new String[0]), (d, w) -> {
                            if (w >= found.size()) { remoteEditDialog(rs, null); return; }
                            RemoteConnections.Found f = found.get(w);
                            RemoteStore.Conn c = new RemoteStore.Conn();
                            c.name = f.ip;
                            String k = f.kind.toLowerCase(Locale.US);
                            c.type = "webdav".equals(k) ? "webdav" : k;
                            c.host = f.ip;
                            c.port = f.port;
                            remoteEditDialog(rs, c);
                        })
                        .setNegativeButton("Close", null).show();
            });
        }).start();
    }

    private class FileAdapter extends BaseAdapter {
        @Override public int getCount() { return skeletonCount > 0 ? skeletonCount : items.size(); }
        @Override public Object getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View convertView, ViewGroup parent) {
            if (skeletonCount > 0) return skeletonRow(convertView);
            return gridMode ? gridCell(position, convertView) : listRow(position, convertView);
        }

        // ---- skeleton placeholder while a category scan runs ----
        private View skeletonRow(View convertView) {
            LinearLayout row;
            if (convertView != null && "skel".equals(convertView.getTag())) {
                row = (LinearLayout) convertView;
            } else {
                boolean light = Theme.isLight(store.theme());
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(dp(6), dp(10), dp(6), dp(10));
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setTag("skel");
                View dot = new View(MainActivity.this);
                android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
                d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                d.setColor(Theme.card2(light));
                dot.setBackground(d);
                row.addView(dot, new LinearLayout.LayoutParams(dp(42), dp(42)));
                LinearLayout bars = new LinearLayout(MainActivity.this);
                bars.setOrientation(LinearLayout.VERTICAL);
                bars.setPadding(dp(10), 0, 0, 0);
                View b1 = new View(MainActivity.this);
                android.graphics.drawable.GradientDrawable d1 = new android.graphics.drawable.GradientDrawable();
                d1.setCornerRadius(dp(5)); d1.setColor(Theme.card2(light));
                b1.setBackground(d1);
                LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(dp(160), dp(11));
                lp1.bottomMargin = dp(7);
                b1.setLayoutParams(lp1);
                View b2 = new View(MainActivity.this);
                android.graphics.drawable.GradientDrawable d2 = new android.graphics.drawable.GradientDrawable();
                d2.setCornerRadius(dp(5)); d2.setColor(Theme.alpha(Theme.card2(light), 0x99));
                b2.setBackground(d2);
                b2.setLayoutParams(new LinearLayout.LayoutParams(dp(95), dp(9)));
                bars.addView(b1); bars.addView(b2);
                row.addView(bars, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            return row;
        }

        // ---- one row of the list layout ----
        private View listRow(int position, View convertView) {
            LinearLayout row;
            FrameLayout iconBox;
            TextView icon, name, sub;
            ImageView img;
            if (convertView instanceof LinearLayout && convertView.findViewWithTag("name") != null) {
                row = (LinearLayout) convertView;
                iconBox = (FrameLayout) row.findViewWithTag("iconbox");
                icon = (TextView) row.findViewWithTag("icon");
                img = (ImageView) row.findViewWithTag("img");
                name = (TextView) row.findViewWithTag("name");
                sub = (TextView) row.findViewWithTag("sub");
            } else {
                row = new LinearLayout(MainActivity.this); row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(dp(6), dp(9), dp(6), dp(9)); row.setGravity(Gravity.CENTER_VERTICAL);
                iconBox = new FrameLayout(MainActivity.this);
                iconBox.setLayoutParams(new LinearLayout.LayoutParams(dp(42), dp(42)));
                iconBox.setTag("iconbox");
                icon = new TextView(MainActivity.this); icon.setTextSize(21);
                FrameLayout.LayoutParams icLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                icLp.gravity = Gravity.CENTER;
                icon.setLayoutParams(icLp); icon.setTag("icon");
                img = new ImageView(MainActivity.this);
                img.setLayoutParams(new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
                img.setScaleType(ImageView.ScaleType.FIT_CENTER);
                img.setTag("img");
                iconBox.addView(icon); iconBox.addView(img);
                LinearLayout text = new LinearLayout(MainActivity.this); text.setOrientation(LinearLayout.VERTICAL);
                text.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                name = new TextView(MainActivity.this); name.setTextColor(C_FG); name.setTextSize(15); name.setSingleLine(true); name.setEllipsize(TextUtils.TruncateAt.MIDDLE); name.setTag("name");
                sub = new TextView(MainActivity.this); sub.setTextColor(C_SUB); sub.setTextSize(11); sub.setSingleLine(true); sub.setTag("sub");
                text.addView(name); text.addView(sub); row.addView(iconBox); row.addView(text);
            }
            File f = items.get(position);
            try {
                boolean selectedNow = selectionMode && selected.contains(f.getAbsolutePath());
                row.setBackgroundColor(selectedNow ? selectionTint() : Color.TRANSPARENT);
                name.setTextColor(C_FG);
                sub.setTextColor(C_SUB);
                fillIcon(iconBox, icon, img, f, false);
                name.setText(f.getName());
                if (f.isDirectory()) {
                    File[] kids = f.listFiles(); int n = kids == null ? 0 : kids.length;
                    sub.setText(n + " item" + (n == 1 ? "" : "s") + "  •  " + formatDate(f.lastModified()));
                } else {
                    String label = apkLabels.get(f.getAbsolutePath());
                    if (isApk(f) && label != null) {
                        sub.setText(label + "  •  " + humanSize(f.length()) + "  •  " + formatDate(f.lastModified()));
                    } else {
                        sub.setText(humanSize(f.length()) + "  •  " + formatDate(f.lastModified()));
                    }
                }
                if (currentDir != null && currentDir.getAbsolutePath().equals(trashDir().getAbsolutePath())) {
                    name.setText(stripTrashPrefix(f.getName()));
                }
            } catch (Throwable t) {
                try {
                    img.setVisibility(View.GONE);
                    icon.setVisibility(View.VISIBLE);
                    icon.setText(Mime.iconFor(f));
                    name.setText(f.getName());
                    sub.setText(f.isDirectory() ? "" : humanSize(f.length()));
                } catch (Throwable ignored) { }
            }
            return row;
        }

        // ---- one cell of the grid layout ----
        private View gridCell(int position, View convertView) {
            LinearLayout cell;
            TextView icon, name, sub;
            ImageView img;
            if (convertView instanceof LinearLayout && convertView.findViewWithTag("gname") != null) {
                cell = (LinearLayout) convertView;
                icon = (TextView) cell.findViewWithTag("gicon");
                img = (ImageView) cell.findViewWithTag("gimg");
                name = (TextView) cell.findViewWithTag("gname");
                sub = (TextView) cell.findViewWithTag("gsub");
            } else {
                boolean light = Theme.isLight(store.theme());
                cell = new LinearLayout(MainActivity.this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setBackground(Theme.box(MainActivity.this, C_CARD, 14, Theme.line(light), 1));
                cell.setPadding(dp(8), dp(10), dp(8), dp(10));
                FrameLayout iconBox = new FrameLayout(MainActivity.this);
                icon = new TextView(MainActivity.this); icon.setTextSize(26); icon.setTag("gicon");
                img = new ImageView(MainActivity.this);
                img.setScaleType(ImageView.ScaleType.FIT_CENTER);
                img.setTag("gimg");
                iconBox.addView(icon, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
                iconBox.addView(img, new FrameLayout.LayoutParams(dp(62), dp(62), Gravity.CENTER));
                cell.addView(iconBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(70)));
                name = new TextView(MainActivity.this); name.setTextColor(C_FG); name.setTextSize(12);
                name.setMaxLines(2); name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                name.setGravity(Gravity.CENTER_HORIZONTAL); name.setTag("gname");
                name.setPadding(0, dp(7), 0, 0);
                sub = new TextView(MainActivity.this); sub.setTextColor(C_SUB); sub.setTextSize(10);
                sub.setGravity(Gravity.CENTER_HORIZONTAL); sub.setTag("gsub");
                cell.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                cell.addView(sub, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            File f = items.get(position);
            try {
                boolean selectedNow = selectionMode && selected.contains(f.getAbsolutePath());
                cell.setBackgroundColor(selectedNow ? selectionTint() : Color.TRANSPARENT);
                fillIcon((FrameLayout) icon.getParent(), icon, img, f, true);
                name.setText(f.getName());
                sub.setText(f.isDirectory() ? "Folder" : humanSize(f.length()));
                if (currentDir != null && currentDir.getAbsolutePath().equals(trashDir().getAbsolutePath())) {
                    name.setText(stripTrashPrefix(f.getName()));
                }
            } catch (Throwable t) {
                try { name.setText(f.getName()); } catch (Throwable ignored) { }
            }
            return cell;
        }

        /** Pick the right visual for a file: APK icon, image thumbnail, or type glyph. */
        private void fillIcon(FrameLayout iconBox, TextView icon, ImageView img, File f, boolean large) {
            if (isApk(f)) {
                String path = f.getAbsolutePath();
                icon.setVisibility(View.GONE);
                img.setVisibility(View.VISIBLE);
                img.setTag(path);
                android.graphics.Bitmap b = apkIcons.get(path);
                if (b != null) { img.setImageBitmap(b); }
                else { img.setImageResource(android.R.drawable.sym_def_app_icon); loadApkIcon(f, img); }
            } else if (!f.isDirectory() && Mime.isImage(f) && f.length() > 0) {
                String path = f.getAbsolutePath();
                icon.setVisibility(View.GONE);
                img.setVisibility(View.VISIBLE);
                img.setTag(path);
                android.graphics.Bitmap b = thumbs.get(path);
                if (b != null) { img.setImageBitmap(b); }
                else { img.setImageResource(android.R.drawable.ic_menu_gallery); loadThumb(f, img, large); }
            } else {
                img.setVisibility(View.GONE);
                icon.setVisibility(View.VISIBLE);
                icon.setText(Mime.iconFor(f));
            }
        }
    }
}
