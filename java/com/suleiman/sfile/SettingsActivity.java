package com.suleiman.sfile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class SettingsActivity extends Activity {

    private SettingsStore store;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        store = new SettingsStore(this);
        applyTheme(store.theme());
        super.onCreate(savedInstanceState);
        buildUi();
    }

    private void applyTheme(String t) {
        if ("light".equals(t)) setTheme(android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        else if ("dark".equals(t)) setTheme(android.R.style.Theme_DeviceDefault_NoActionBar);
        else setTheme(android.R.style.Theme_DeviceDefault_NoActionBar);
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
    private boolean dark() {
        String t = store.theme();
        if ("light".equals(t)) return false;
        return true; // dark or system default for our simple styling
    }

    private void buildUi() {
        boolean l = Theme.isLight(store.theme());
        int bg = Theme.bg(l);
        int fg = Theme.fg(l);
        int sub = Theme.sub(l);
        int card = Theme.card(l);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(bg);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(24));
        sv.addView(root);

        TextView title = new TextView(this);
        title.setText("Settings");
        title.setTextColor(fg);
        title.setTextSize(24);
        title.setPadding(0, 0, 0, dp(12));
        root.addView(title);

        root.addView(section("General", fg));
        root.addView(card(card, toggleRow("Show hidden files", "Show files and folders starting with .", store.showHidden(), sub, fg, v -> store.setShowHidden(v))));
        root.addView(space());
        root.addView(card(card, choiceRow("Theme", themeLabel(store.theme()), sub, fg, v -> showThemeDialog())));

        root.addView(section("Recycle Bin", fg));
        root.addView(card(card, toggleRow("Use Recycle Bin by default", "Deleted items go to Recycle Bin so you can restore them", store.useRecycleBin(), sub, fg, v -> store.setUseRecycleBin(v))));
        root.addView(space());
        root.addView(card(card, toggleRow("Show recycle confirmation", "Ask before moving files to Recycle Bin", store.confirmRecycle(), sub, fg, v -> store.setConfirmRecycle(v))));
        root.addView(space());
        root.addView(card(card, actionRow("Empty Recycle Bin", "Delete all items in Recycle Bin permanently", sub, fg, v -> confirmEmptyTrash())));

        root.addView(section("Display", fg));
        root.addView(card(card, toggleRow("Always show nav icon", "Keep the up/home bar visible while browsing", store.alwaysShowNav(), sub, fg, v -> store.setAlwaysShowNav(v))));
        root.addView(space());
        root.addView(card(card, choiceRow("File size unit", store.sizeUnit().equals("auto") ? "Auto" : store.sizeUnit(), sub, fg, v -> showSizeUnitDialog())));
        root.addView(space());
        root.addView(card(card, choiceRow("Date format", store.dateFormat(), sub, fg, v -> showDateFormatDialog())));
        root.addView(space());
        root.addView(card(card, choiceRow("Accent color", accentLabel(store.accent()), sub, fg, v -> showAccentDialog())));
        root.addView(space());
        root.addView(card(card, choiceRow("Interface density", densityLabel(store.density()), sub, fg, v -> showDensityDialog())));
        root.addView(space());
        root.addView(card(card, toggleRow("Grid layout", "Browse folders as a grid of tiles instead of a list", store.gridView(), sub, fg, v -> store.setGridView(v))));

        root.addView(section("Bookmarks", fg));
        root.addView(card(card, actionRow("Add bookmark", "Save a folder path for quick access", sub, fg, v -> showAddBookmark())));
        root.addView(space());
        root.addView(card(card, actionRow("Manage bookmarks", "View or remove saved bookmarks", sub, fg, v -> showBookmarks())));

        root.addView(section("Storage access", fg));
        root.addView(card(card, actionRow("All files access", "Open Android settings for Sfile storage permission", sub, fg, v -> openAllFilesAccess())));

        root.addView(section("About", fg));
        TextView about = new TextView(this);
        String ver;
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { ver = "?"; }
        about.setText("Sfile\nVersion " + ver + "\nPackage: " + getPackageName() + "\n\nA fast file manager built on your phone.\nMade by Suleiman.");
        about.setTextColor(sub);
        about.setTextSize(14);
        about.setPadding(dp(12), dp(12), dp(12), dp(12));
        about.setBackgroundColor(card);
        root.addView(about);

        setContentView(sv);
    }

    private TextView section(String t, int fg) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextColor(Theme.accent(Theme.isLight(store.theme())));
        v.setTextSize(13);
        v.setPadding(dp(4), dp(18), dp(4), dp(8));
        return v;
    }

    private View space() { View v = new View(this); v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8))); return v; }

    private LinearLayout card(int bg, View child) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(bg);
        l.setPadding(dp(4), dp(4), dp(4), dp(4));
        l.addView(child);
        return l;
    }

    private View toggleRow(String title, String desc, boolean checked, int sub, int fg, final BoolCb cb) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(10), dp(10), dp(10), dp(10));
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView t = new TextView(this); t.setText(title); t.setTextColor(fg); t.setTextSize(15);
        TextView d = new TextView(this); d.setText(desc); d.setTextColor(sub); d.setTextSize(12);
        text.addView(t); text.addView(d);
        Switch s = new Switch(this);
        s.setChecked(checked);
        s.setOnCheckedChangeListener((b, is) -> cb.run(is));
        row.addView(text); row.addView(s);
        return row;
    }

    private View choiceRow(String title, String value, int sub, int fg, final View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(10), dp(12), dp(10), dp(12));
        row.setClickable(true);
        row.setOnClickListener(onClick);
        TextView t = new TextView(this); t.setText(title); t.setTextColor(fg); t.setTextSize(15);
        TextView v = new TextView(this); v.setText(value); v.setTextColor(sub); v.setTextSize(12); v.setTag("value");
        row.addView(t); row.addView(v);
        return row;
    }

    private View actionRow(String title, String desc, int sub, int fg, final View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(10), dp(12), dp(10), dp(12));
        row.setClickable(true);
        row.setOnClickListener(onClick);
        TextView t = new TextView(this); t.setText(title); t.setTextColor(fg); t.setTextSize(15);
        TextView d = new TextView(this); d.setText(desc); d.setTextColor(sub); d.setTextSize(12);
        row.addView(t); row.addView(d);
        return row;
    }

    interface BoolCb { void run(boolean v); }

    private String themeLabel(String t) {
        if ("light".equals(t)) return "Light";
        if ("dark".equals(t)) return "Dark";
        return "System";
    }

    private void showThemeDialog() {
        final String[] labels = {"System", "Light", "Dark"};
        final String[] vals = {"system", "light", "dark"};
        int sel = 0; for (int i=0;i<vals.length;i++) if (vals[i].equals(store.theme())) sel=i;
        new AlertDialog.Builder(this).setTitle("Theme").setSingleChoiceItems(labels, sel, (d,w)->{
            store.setTheme(vals[w]); d.dismiss(); recreate();
        }).show();
    }

    private void showSizeUnitDialog() {
        final String[] vals = {"auto","KB","MB","GB"};
        final String[] labels = {"Auto","KB","MB","GB"};
        int sel = 0; for (int i=0;i<vals.length;i++) if (vals[i].equals(store.sizeUnit())) sel=i;
        new AlertDialog.Builder(this).setTitle("File size unit").setSingleChoiceItems(labels, sel, (d,w)->{
            store.setSizeUnit(vals[w]); d.dismiss(); toast("Saved"); recreate();
        }).show();
    }

    private void showDateFormatDialog() {
        final String[] vals = {"dd MMM yyyy","yyyy-MM-dd","MM/dd/yyyy","dd/MM/yyyy","dd MMM yyyy HH:mm"};
        final String[] labels = {"10 Dec 2026","2026-12-10","12/10/2026","10/12/2026","10 Dec 2026 13:45"};
        int sel = 0; for (int i=0;i<vals.length;i++) if (vals[i].equals(store.dateFormat())) sel=i;
        new AlertDialog.Builder(this).setTitle("Date format").setSingleChoiceItems(labels, sel, (d,w)->{
            store.setDateFormat(vals[w]); d.dismiss(); toast("Saved"); recreate();
        }).show();
    }

    private String accentLabel(String k) {
        if ("ice".equals(k)) return "Ice";
        if ("amber".equals(k)) return "Amber";
        if ("mint".equals(k)) return "Mint";
        if ("violet".equals(k)) return "Violet";
        return "Blue";
    }

    private String densityLabel(String k) {
        if ("compact".equals(k)) return "Compact";
        if ("roomy".equals(k)) return "Roomy";
        return "Default";
    }

    private void showAccentDialog() {
        final String[] labels = {"Blue", "Ice", "Amber", "Mint", "Violet"};
        final String[] vals = {"blue", "ice", "amber", "mint", "violet"};
        int sel = 0; for (int i=0;i<vals.length;i++) if (vals[i].equals(store.accent())) sel=i;
        new AlertDialog.Builder(this).setTitle("Accent color").setSingleChoiceItems(labels, sel, (d,w)->{
            store.setAccent(vals[w]); d.dismiss(); toast("Saved"); recreate();
        }).show();
    }

    private void showDensityDialog() {
        final String[] labels = {"Compact", "Default", "Roomy"};
        final String[] vals = {"compact", "default", "roomy"};
        int sel = 0; for (int i=0;i<vals.length;i++) if (vals[i].equals(store.density())) sel=i;
        new AlertDialog.Builder(this).setTitle("Interface density").setSingleChoiceItems(labels, sel, (d,w)->{
            store.setDensity(vals[w]); d.dismiss(); toast("Saved"); recreate();
        }).show();
    }

    private void showAddBookmark() {
        final EditText e = new EditText(this);
        e.setHint("/storage/emulated/0/Download");
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        new AlertDialog.Builder(this).setTitle("Add bookmark").setView(e)
            .setPositiveButton("Add", (d,w)->{
                String p = e.getText().toString().trim();
                if (p.isEmpty()) return;
                File f = new File(p);
                if (!f.exists() || !f.isDirectory()) { toast("Folder not found"); return; }
                store.addBookmark(f.getAbsolutePath()); toast("Bookmark added");
            }).setNegativeButton("Cancel", null).show();
    }

    private void showBookmarks() {
        final List<String> list = new ArrayList<>();
        for (String p : store.bookmarks().split("\n")) { String t=p.trim(); if (!t.isEmpty()) list.add(t); }
        if (list.isEmpty()) { toast("No bookmarks yet"); return; }
        final String[] arr = list.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("Bookmarks (tap to remove)").setItems(arr, (d,w)->{
            store.removeBookmark(arr[w]); toast("Removed");
        }).setNegativeButton("Close", null).show();
    }

    private void confirmEmptyTrash() {
        File trash = new File(getExternalFilesDir(null), "trash");
        new AlertDialog.Builder(this).setTitle("Empty Recycle Bin")
            .setMessage("Permanently delete everything in the Recycle Bin? This cannot be undone.")
            .setPositiveButton("Empty", (d,w)->{
                deleteRecursive(trash);
                trash.mkdirs();
                toast("Recycle Bin emptied");
            }).setNegativeButton("Cancel", null).show();
    }

    private boolean deleteRecursive(File f) {
        if (f == null || !f.exists()) return true;
        if (f.isDirectory()) { File[] k=f.listFiles(); if (k!=null) for (File c:k) deleteRecursive(c); }
        return f.delete();
    }

    private void openAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try { startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:"+getPackageName()))); }
            catch (Exception e) { try { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); } catch (Exception e2) { toast("Open Settings > Apps > Sfile manually"); } }
        } else {
            toast("Not needed on this Android version");
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
