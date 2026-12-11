package com.suleiman.sfile;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Browse one archive and extract it (all or selected entries). */
public class ArchiveActivity extends Activity {

    private final List<Archives.Entry> entries = new ArrayList<>();
    private File archive;
    private SettingsStore store;
    private TextView status;
    private EntryAdapter adapter;

    private int C_BG, C_CARD, C_FG, C_SUB, C_ACCENT;

    @Override
    protected void onCreate(Bundle b) {
        store = new SettingsStore(this);
        setTheme(android.R.style.Theme_DeviceDefault_NoActionBar);
        super.onCreate(b);
        String path = getIntent().getStringExtra("path");
        archive = path == null ? null : new File(path);
        if (archive == null || !archive.exists()) { finish(); return; }
        resolveColors();
        buildUi();
        loadListing();
    }

    private void resolveColors() {
        boolean l = Theme.isLight(store.theme());
        C_BG = Theme.bg(l); C_CARD = Theme.card(l);
        C_FG = Theme.fg(l); C_SUB = Theme.sub(l); C_ACCENT = Theme.accent(l);
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);
        root.setPadding(dp(12), dp(12), dp(12), dp(8));

        TextView title = new TextView(this);
        title.setText(archive.getName());
        title.setTextColor(C_FG); title.setTextSize(18); title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true); title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        root.addView(title);

        status = new TextView(this);
        status.setTextColor(C_SUB); status.setTextSize(12);
        status.setText("Reading…");
        root.addView(status);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, dp(8), 0, dp(6));
        bar.addView(btn("Extract all → " + folderName(), v -> extractAll()));
        bar.addView(btn("Extract here", v -> extractHere()));
        root.addView(bar);

        ListView list = new ListView(this);
        list.setDivider(null); list.setDividerHeight(0);
        adapter = new EntryAdapter();
        list.setAdapter(adapter);
        list.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        list.setOnItemLongClickListener((p, v, pos, id) -> { extractOne(entries.get(pos)); return true; });
        root.addView(list);

        TextView hint = new TextView(this);
        hint.setText("Long-press an entry to extract just that one.");
        hint.setTextColor(C_SUB); hint.setTextSize(11); hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(4), 0, 0);
        root.addView(hint);

        setContentView(root);
    }

    private Button btn(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label); b.setAllCaps(false); b.setTextSize(12);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setPadding(dp(10), dp(2), dp(10), dp(2));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
        lp.rightMargin = dp(6); b.setLayoutParams(lp);
        return b;
    }

    private String folderName() {
        String n = archive.getName();
        int dot = n.lastIndexOf('.');
        String base = dot > 0 ? n.substring(0, dot) : n;
        if (base.toLowerCase(Locale.US).endsWith(".tar")) base = base.substring(0, base.length() - 4);
        return base;
    }

    private void loadListing() {
        final ProgressDialog pd = busy("Reading archive…");
        new Thread(() -> {
            final List<Archives.Entry> got = new ArrayList<>();
            String err = null;
            try { got.addAll(Archives.list(archive)); }
            catch (Throwable t) { err = t.getClass().getSimpleName() + ": " + t.getMessage(); }
            final String e = err;
            runOnUiThread(() -> {
                dismiss(pd);
                if (e != null) {
                    status.setText("Cannot read: " + e);
                    return;
                }
                entries.clear(); entries.addAll(got);
                int files = 0, dirs = 0; long size = 0;
                for (Archives.Entry en : entries) { if (en.dir) dirs++; else { files++; if (en.size > 0) size += en.size; } }
                status.setText(Archives.kind(archive).toUpperCase(Locale.US) + " archive  •  "
                        + files + " file" + (files == 1 ? "" : "s")
                        + (dirs > 0 ? ", " + dirs + " folder" + (dirs == 1 ? "" : "s") : "")
                        + (size > 0 ? "  •  " + Mime.humanSize(size) : ""));
                adapter.notifyDataSetChanged();
            });
        }).start();
    }

    private void extractAll() {
        File out = siblingFolder(folderName());
        runExtract(out, null, "Extracting to " + out.getName() + "…");
    }

    private void extractHere() {
        File out = archive.getParentFile();
        if (out == null) out = archive.getParentFile();
        runExtract(out, null, "Extracting next to the archive…");
    }

    private void extractOne(Archives.Entry e) {
        if (e.dir) { toast("That is a folder entry"); return; }
        File out = siblingFolder(folderName());
        java.util.Set<String> only = new java.util.HashSet<>();
        only.add(e.name);
        only.add(e.name.replace('/', '\\'));
        runExtract(out, only, "Extracting " + e.name + "…");
    }

    private File siblingFolder(String name) {
        File parent = archive.getParentFile();
        if (parent == null) parent = new File("/sdcard");
        File out = new File(parent, name);
        int i = 1;
        while (out.exists() && out.list() != null && out.list().length > 0) {
            out = new File(parent, name + " (" + (i++) + ")");
        }
        return out;
    }

    private void runExtract(final File out, final java.util.Set<String> only, String msg) {
        // test the archive first: an encrypted one prompts before anything is written
        final String message = msg;
        new Thread(() -> {
            boolean enc = false;
            try { enc = Archives.isEncrypted(archive); } catch (Throwable ignored) { }
            final boolean encrypted = enc;
            runOnUiThread(() -> {
                if (encrypted) askPassword(out, only, message, false);
                else doExtract(out, only, message, null);
            });
        }).start();
    }

    private void askPassword(final File out, final java.util.Set<String> only, final String msg, final boolean retry) {
        final EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("Archive password");
        new AlertDialog.Builder(this).setTitle(retry ? "Wrong password" : "Password required")
                .setView(input)
                .setCancelable(false)
                .setPositiveButton("Extract", (d, w) -> doExtract(out, only, msg, input.getText().toString()))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void doExtract(final File out, final java.util.Set<String> only, final String msg, final String password) {
        final ProgressDialog pd = busy(msg);
        new Thread(() -> {
            final Archives.Result r = Archives.extract(archive, out, only, password);
            runOnUiThread(() -> {
                dismiss(pd);
                // wrong password (or still locked): ask again instead of reporting a failure
                boolean needPw = false;
                for (String e : r.errors) {
                    String el = e.toLowerCase(Locale.US);
                    if (el.contains("passwordrequired") || el.contains("password") || el.contains("encrypted")) needPw = true;
                }
                if (needPw && r.files == 0) { askPassword(out, only, msg, true); return; }
                StringBuilder sb = new StringBuilder(r.summary());
                if (!r.errors.isEmpty()) {
                    sb.append("\n\nProblems:");
                    int n = Math.min(r.errors.size(), 6);
                    for (int i = 0; i < n; i++) sb.append("\n• ").append(r.errors.get(i));
                }
                new AlertDialog.Builder(ArchiveActivity.this)
                        .setTitle(r.failed == 0 ? "Done" : "Finished with problems")
                        .setMessage(sb.toString() + "\n\nFolder: " + out.getAbsolutePath())
                        .setPositiveButton("Open folder", (d, w) -> {
                            android.content.Intent i = new android.content.Intent(ArchiveActivity.this, MainActivity.class);
                            i.putExtra("open_path", out.getAbsolutePath());
                            i.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP);
                            startActivity(i);
                            finish();
                        })
                        .setNegativeButton("Close", null)
                        .show();
            });
        }).start();
    }

    private ProgressDialog busy(String m) {
        ProgressDialog p = new ProgressDialog(this);
        p.setMessage(m); p.setCancelable(false); p.show(); return p;
    }

    private void dismiss(ProgressDialog p) { try { if (p != null && p.isShowing()) p.dismiss(); } catch (Exception ignored) {} }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private class EntryAdapter extends BaseAdapter {
        @Override public int getCount() { return entries.size(); }
        @Override public Object getItem(int i) { return entries.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int pos, View cv, ViewGroup parent) {
            LinearLayout row;
            TextView icon, name, sub;
            if (cv instanceof LinearLayout && cv.findViewWithTag("name") != null) {
                row = (LinearLayout) cv;
                icon = (TextView) row.findViewWithTag("icon");
                name = (TextView) row.findViewWithTag("name");
                sub = (TextView) row.findViewWithTag("sub");
            } else {
                row = new LinearLayout(ArchiveActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(4), dp(9), dp(4), dp(9));
                icon = new TextView(ArchiveActivity.this); icon.setTextSize(18);
                icon.setLayoutParams(new LinearLayout.LayoutParams(dp(34), ViewGroup.LayoutParams.WRAP_CONTENT));
                icon.setTag("icon");
                LinearLayout text = new LinearLayout(ArchiveActivity.this);
                text.setOrientation(LinearLayout.VERTICAL);
                text.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                name = new TextView(ArchiveActivity.this); name.setTextColor(C_FG); name.setTextSize(14);
                name.setSingleLine(true); name.setEllipsize(TextUtils.TruncateAt.MIDDLE); name.setTag("name");
                sub = new TextView(ArchiveActivity.this); sub.setTextColor(C_SUB); sub.setTextSize(11);
                sub.setSingleLine(true); sub.setTag("sub");
                text.addView(name); text.addView(sub);
                row.addView(icon); row.addView(text);
            }
            Archives.Entry e = entries.get(pos);
            icon.setText(e.dir ? "📁" : "📄");
            name.setText(e.name);
            sub.setText((e.dir ? "folder" : (e.size >= 0 ? Mime.humanSize(e.size) : "compressed stream"))
                    + (e.name.contains("/") ? "  •  " + e.name.substring(0, Math.max(0, e.name.lastIndexOf('/'))) : ""));
            return row;
        }
    }
}
