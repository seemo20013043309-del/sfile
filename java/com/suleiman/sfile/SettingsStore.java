package com.suleiman.sfile;

import android.content.Context;
import android.content.SharedPreferences;

public final class SettingsStore {
    private static final String P = "sfile_prefs";
    private final SharedPreferences sp;

    public SettingsStore(Context c) { sp = c.getSharedPreferences(P, Context.MODE_PRIVATE); }

    public String theme() { return sp.getString("theme", "system"); } // system|light|dark
    public void setTheme(String v) { sp.edit().putString("theme", v).apply(); }

    public boolean showHidden() { return sp.getBoolean("show_hidden", false); }
    public void setShowHidden(boolean v) { sp.edit().putBoolean("show_hidden", v).apply(); }

    public boolean useRecycleBin() { return sp.getBoolean("use_recycle", true); }
    public void setUseRecycleBin(boolean v) { sp.edit().putBoolean("use_recycle", v).apply(); }

    public boolean confirmRecycle() { return sp.getBoolean("confirm_recycle", true); }
    public void setConfirmRecycle(boolean v) { sp.edit().putBoolean("confirm_recycle", v).apply(); }

    public boolean alwaysShowNav() { return sp.getBoolean("always_nav", true); }
    public void setAlwaysShowNav(boolean v) { sp.edit().putBoolean("always_nav", v).apply(); }

    public String sizeUnit() { return sp.getString("size_unit", "auto"); } // auto|KB|MB|GB
    public void setSizeUnit(String v) { sp.edit().putString("size_unit", v).apply(); }

    public String dateFormat() { return sp.getString("date_fmt", "dd MMM yyyy"); }
    public void setDateFormat(String v) { sp.edit().putString("date_fmt", v).apply(); }

    // ---- look & feel ----
    public String accent() { return sp.getString("accent", "blue"); }   // blue|ice|amber|mint|violet
    public void setAccent(String v) { sp.edit().putString("accent", v).apply(); }

    public String density() { return sp.getString("density", "default"); } // compact|default|roomy
    public void setDensity(String v) { sp.edit().putString("density", v).apply(); }

    public boolean gridView() { return sp.getBoolean("grid_view", false); }
    public void setGridView(boolean v) { sp.edit().putBoolean("grid_view", v).apply(); }

    // ---- recently visited folders (quick access) ----
    public String recentDirs() { return sp.getString("recent_dirs", ""); }
    public void setRecentDirs(String v) { sp.edit().putString("recent_dirs", v).apply(); }
    public void addRecentDir(String path) {
        if (path == null || path.isEmpty()) return;
        StringBuilder out = new StringBuilder();
        out.append(path);
        for (String p : recentDirs().split("\n")) {
            String t = p.trim();
            if (t.isEmpty() || t.equals(path)) continue;
            if (out.length() > 0) out.append("\n");
            out.append(t);
        }
        // keep at most 6
        String[] parts = out.toString().split("\n");
        StringBuilder trimmed = new StringBuilder();
        for (int i = 0; i < Math.min(6, parts.length); i++) {
            if (trimmed.length() > 0) trimmed.append("\n");
            trimmed.append(parts[i]);
        }
        setRecentDirs(trimmed.toString());
    }

    public String bookmarks() { return sp.getString("bookmarks", ""); } // newline-separated paths
    public void setBookmarks(String v) { sp.edit().putString("bookmarks", v).apply(); }

    // ---- clipboard (copy / cut survives rotation, theme change and app restart) ----
    public String clipPaths() { return sp.getString("clip_paths", ""); } // newline-separated absolute paths
    public boolean clipCut() { return sp.getBoolean("clip_cut", false); }
    public void setClipboard(String paths, boolean cut) {
        sp.edit().putString("clip_paths", paths).putBoolean("clip_cut", cut).apply();
    }
    public void clearClipboard() { sp.edit().remove("clip_paths").remove("clip_cut").apply(); }

    public void addBookmark(String path) {
        String b = bookmarks();
        String line = path.trim();
        if (line.isEmpty()) return;
        String[] parts = b.split("\n");
        StringBuilder out = new StringBuilder();
        out.append(line);
        for (String p : parts) {
            String t = p.trim();
            if (t.isEmpty() || t.equals(line)) continue;
            out.append("\n").append(t);
        }
        setBookmarks(out.toString());
    }
    public void removeBookmark(String path) {
        String b = bookmarks();
        StringBuilder out = new StringBuilder();
        for (String p : b.split("\n")) {
            String t = p.trim();
            if (t.isEmpty() || t.equals(path)) continue;
            if (out.length() > 0) out.append("\n");
            out.append(t);
        }
        setBookmarks(out.toString());
    }
}
