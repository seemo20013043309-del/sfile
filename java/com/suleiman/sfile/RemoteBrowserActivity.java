package com.suleiman.sfile;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Browses one saved remote connection: list folders, download, upload, rename,
 * delete, mkdir. All work happens on background threads with cancellable
 * progress dialogs; the UI only talks to {@link RemoteClient}.
 */
public class RemoteBrowserActivity extends Activity {

    private RemoteStore store;
    private RemoteStore.Conn conn;
    private RemoteClient client;
    private String cwd = "";
    private final List<RemoteClient.Entry> items = new ArrayList<>();

    private LinearLayout root;
    private TextView title, status;
    private ListView list;
    private EntryAdapter adapter;
    private TextView footer;
    private boolean light;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new RemoteStore(this);
        String id = getIntent().getStringExtra("conn_id");
        conn = store.byId(id);
        if (conn == null) { finish(); return; }
        light = Theme.isLight(new SettingsStore(this).theme());
        Theme.bg(light); // warm up nothing; colors used directly below

        buildUi();
        openPath(conn.path == null ? "" : conn.path, true);
    }

    private int bg() { return Theme.bg(light); }
    private int card() { return Theme.card(light); }
    private int fg() { return Theme.fg(light); }
    private int sub() { return Theme.sub(light); }
    private int line() { return Theme.line(light); }
    private int accent() { return Theme.accentFor(conn.type, light)[1]; }
    private int dp(float v) { return Theme.dp(this, v); }

    private void buildUi() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg());

        TextView head = new TextView(this);
        head.setText(conn.name + "  (" + RemoteConnections.label(conn.type) + ")");
        head.setTextColor(fg()); head.setTextSize(17); head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setPadding(dp(16), dp(14), dp(16), dp(2));
        root.addView(head);

        status = new TextView(this);
        status.setTextColor(sub()); status.setTextSize(12);
        status.setPadding(dp(16), 0, dp(16), dp(8));
        status.setText(conn.displayHost());
        root.addView(status);

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(12), 0, dp(12), dp(4));
        bar.addView(barBtn("⬆ Up", v -> goUp()));
        bar.addView(barBtn("⟳ Refresh", v -> openPath(cwd, false)));
        bar.addView(barBtn("＋ Folder", v -> promptMkdir()));
        bar.addView(barBtn("⬆ Upload", v -> pickUpload()));
        hs.addView(bar);
        root.addView(hs);

        list = new ListView(this);
        list.setDivider(null); list.setDividerHeight(0); list.setCacheColorHint(Color.TRANSPARENT);
        adapter = new EntryAdapter();
        list.setAdapter(adapter);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lp.topMargin = dp(4); list.setLayoutParams(lp);
        list.setOnItemClickListener((p, v, pos, id) -> handleTap(items.get(pos)));
        list.setOnItemLongClickListener((p, v, pos, id) -> { showMenu(items.get(pos)); return true; });
        root.addView(list);

        footer = new TextView(this);
        footer.setTextColor(sub()); footer.setTextSize(11); footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(6), 0, dp(8));
        root.addView(footer);

        setContentView(root);
    }

    private Button barBtn(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label); b.setAllCaps(false); b.setTextSize(12);
        b.setTextColor(fg());
        b.setBackground(Theme.pill(this, card(), line()));
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setPadding(dp(12), dp(2), dp(12), dp(2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        lp.rightMargin = dp(6);
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        return b;
    }

    // ---- browsing ------------------------------------------------------------

    private void goUp() {
        if (cwd.isEmpty() || "/".equals(cwd)) { toast("Already at the root"); return; }
        String p = cwd.endsWith("/") ? cwd.substring(0, cwd.length() - 1) : cwd;
        int cut = p.lastIndexOf('/');
        openPath(cut <= 0 ? "" : p.substring(0, cut), false);
    }

    private void openPath(final String path, final boolean initial) {
        status.setText("Connecting to " + conn.displayHost() + "…");
        footer.setText("Loading…");
        items.clear();
        adapter.notifyDataSetChanged();
        final ProgressDialog pd = initial ? busy("Connecting…") : null;
        new Thread(() -> {
            try {
                if (client == null) client = RemoteConnections.create(conn);
                List<RemoteClient.Entry> got = client.list(path);
                Collections.sort(got, (a, b) -> {
                    if (a.dir != b.dir) return a.dir ? -1 : 1;
                    return a.name.compareToIgnoreCase(b.name);
                });
                cwd = path == null ? "" : path;
                runOnUiThread(() -> {
                    if (pd != null) try { pd.dismiss(); } catch (Throwable ignored) { }
                    items.clear(); items.addAll(got);
                    adapter.notifyDataSetChanged();
                    status.setText(conn.name + "  —  " + (cwd.isEmpty() ? "/" : cwd));
                    footer.setText(items.size() + " item" + (items.size() == 1 ? "" : "s"));
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    if (pd != null) try { pd.dismiss(); } catch (Throwable ignored) { }
                    footer.setText("Not connected");
                    String msg = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                    new AlertDialog.Builder(this).setTitle("Could not open " + conn.name)
                            .setMessage(msg + "\n\nCheck the server, your login details, and the network.")
                            .setPositiveButton("OK", null).show();
                });
            }
        }).start();
    }

    private void handleTap(RemoteClient.Entry e) {
        if (e.dir) openPath(e.path, false);
        else download(e);
    }

    // ---- actions -------------------------------------------------------------

    private void showMenu(final RemoteClient.Entry e) {
        List<String> opts = new ArrayList<>();
        if (!e.dir) opts.add("Download");
        opts.add("Rename");
        opts.add("Delete");
        opts.add("Details");
        new AlertDialog.Builder(this).setTitle(e.name)
                .setItems(opts.toArray(new String[0]), (d, w) -> {
                    String a = opts.get(w);
                    if ("Download".equals(a)) download(e);
                    else if ("Rename".equals(a)) promptRename(e);
                    else if ("Delete".equals(a)) confirmDelete(e);
                    else if ("Details".equals(a)) {
                        String dt = e.modified > 0 ? new SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault()).format(new Date(e.modified)) : "unknown";
                        new AlertDialog.Builder(this).setTitle(e.name)
                                .setMessage((e.dir ? "Folder" : "File") + "\nPath: " + e.path
                                        + "\nSize: " + (e.dir ? "—" : humanSize(e.size)) + "\nModified: " + dt)
                                .setPositiveButton("OK", null).show();
                    }
                }).show();
    }

    private void download(final RemoteClient.Entry e) {
        File base = new File(Environment.getExternalStorageDirectory(),
                "Download/Sfile Remote/" + sanitize(conn.name.isEmpty() ? conn.host : conn.name));
        //noinspection ResultOfMethodCallIgnored
        base.mkdirs();
        final File dst = new File(base, e.name);
        final ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("Downloading " + e.name);
        pd.setMessage("Starting…");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(true);
        pd.setButton(ProgressDialog.BUTTON_NEGATIVE, "Cancel", (d, w) -> { /* flag checked in progress */ });
        pd.setCanceledOnTouchOutside(false);
        pd.show();
        final RemoteClient.Progress prog = new RemoteClient.Progress() {
            volatile boolean cancel = false;
            { pd.setOnCancelListener(d -> cancel = true); }
            @Override public void onProgress(long done, long total) {
                final int pct = total > 0 ? (int) (done * 100 / total) : 0;
                runOnUiThread(() -> {
                    pd.setProgress(pct);
                    pd.setMessage(humanSize(done) + (total > 0 ? " / " + humanSize(total) : ""));
                });
            }
            @Override public boolean cancelled() { return cancel; }
        };
        new Thread(() -> {
            try {
                if (client == null) client = RemoteConnections.create(conn);
                client.download(e.path, dst, prog);
                runOnUiThread(() -> {
                    try { pd.dismiss(); } catch (Throwable ignored) { }
                    toast("Saved to " + dst.getAbsolutePath());
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    try { pd.dismiss(); } catch (Throwable ignored) { }
                    // remove a partial download
                    //noinspection ResultOfMethodCallIgnored
                    dst.delete();
                    toast("Download failed: " + msg(t));
                });
            }
        }).start();
    }

    private void pickUpload() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(Intent.createChooser(i, "Upload files"), 42);
        } catch (Throwable t) {
            toast("No file picker available");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != 42 || res != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getData() != null) uris.add(data.getData());
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                Uri u = data.getClipData().getItemAt(i).getUri();
                if (u != null) uris.add(u);
            }
        }
        if (uris.isEmpty()) return;
        uploadAll(uris);
    }

    private void uploadAll(final List<Uri> uris) {
        final ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("Uploading " + uris.size() + " file" + (uris.size() == 1 ? "" : "s"));
        pd.setMessage("Starting…");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(uris.size());
        pd.setCancelable(false);
        pd.setButton(ProgressDialog.BUTTON_NEGATIVE, "Cancel", (d, w) -> { });
        pd.show();
        final RemoteClient.Progress[] prog = new RemoteClient.Progress[1];
        new Thread(() -> {
            int ok = 0, fail = 0;
            try {
                if (client == null) client = RemoteConnections.create(conn);
                for (int i = 0; i < uris.size() && !cancelled(prog); i++) {
                    final int idx = i;
                    runOnUiThread(() -> { pd.setProgress(idx); pd.setMessage("File " + (idx + 1) + " of " + uris.size()); });
                    String nm = queryName(uris.get(idx));
                    if (nm == null || nm.isEmpty()) nm = "upload-" + System.currentTimeMillis();
                    final String name = nm;
                    final String target = (cwd.isEmpty() ? "" : cwd) + "/" + name;
                    RemoteClient.Progress p = new RemoteClient.Progress() {
                        volatile boolean cancel = false;
                        @Override public void onProgress(long done, long total) {
                            runOnUiThread(() -> pd.setMessage(name + "  " + humanSize(done) + (total > 0 ? " / " + humanSize(total) : "")));
                        }
                        @Override public boolean cancelled() { return cancel; }
                    };
                    prog[0] = p;
                    InputStream in = null;
                    OutputStream out = null;
                    try {
                        in = getContentResolver().openInputStream(uris.get(idx));
                        out = client.write(target);
                        byte[] buf = new byte[32 * 1024];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            out.write(buf, 0, n);
                            p.onProgress(0, -1);
                        }
                        out.flush();
                        ok++;
                    } catch (Throwable t) {
                        fail++;
                    } finally {
                        try { if (in != null) in.close(); } catch (Throwable ignored) { }
                        try { if (out != null) out.close(); } catch (Throwable ignored) { }
                    }
                }
            } catch (Throwable t) {
                fail++;
            }
            final int fok = ok, ffail = fail;
            runOnUiThread(() -> {
                try { pd.dismiss(); } catch (Throwable ignored) { }
                toast("Uploaded " + fok + (ffail > 0 ? ", failed " + ffail : ""));
                openPath(cwd, false);
            });
        }).start();
    }

    private boolean cancelled(RemoteClient.Progress[] prog) {
        return prog[0] != null && prog[0].cancelled();
    }

    private String queryName(Uri u) {
        try (android.database.Cursor c = getContentResolver().query(u, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Throwable ignored) { }
        return null;
    }

    private void promptMkdir() {
        final EditText e = new EditText(this);
        e.setHint("New folder");
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        new AlertDialog.Builder(this).setTitle("New folder").setView(e)
                .setPositiveButton("Create", (d, w) -> {
                    String n = e.getText().toString().trim();
                    if (n.isEmpty()) return;
                    final String path = (cwd.isEmpty() ? "" : cwd) + "/" + n;
                    final ProgressDialog pd = busy("Creating…");
                    new Thread(() -> {
                        String err = null;
                        try {
                            if (client == null) client = RemoteConnections.create(conn);
                            client.mkdir(path);
                        } catch (Throwable t) { err = msg(t); }
                        final String ferr = err;
                        runOnUiThread(() -> {
                            try { pd.dismiss(); } catch (Throwable ignored) { }
                            if (ferr == null) toast("Folder created");
                            else toast("Failed: " + ferr);
                            openPath(cwd, false);
                        });
                    }).start();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void promptRename(final RemoteClient.Entry e) {
        final EditText et = new EditText(this);
        et.setText(e.name);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        new AlertDialog.Builder(this).setTitle("Rename").setView(et)
                .setPositiveButton("Rename", (d, w) -> {
                    String n = et.getText().toString().trim();
                    if (n.isEmpty() || n.equals(e.name)) return;
                    String parent = cwd.isEmpty() ? "" : cwd;
                    final String to = parent + "/" + n;
                    final ProgressDialog pd = busy("Renaming…");
                    new Thread(() -> {
                        String err = null;
                        try {
                            if (client == null) client = RemoteConnections.create(conn);
                            client.rename(e.path, to);
                        } catch (Throwable t) { err = msg(t); }
                        final String ferr = err;
                        runOnUiThread(() -> {
                            try { pd.dismiss(); } catch (Throwable ignored) { }
                            if (ferr == null) toast("Renamed");
                            else toast("Failed: " + ferr);
                            openPath(cwd, false);
                        });
                    }).start();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void confirmDelete(final RemoteClient.Entry e) {
        new AlertDialog.Builder(this).setTitle("Delete " + e.name + "?")
                .setMessage(e.dir ? "The folder and everything inside it will be deleted on the server."
                        : "This file will be deleted on the server.")
                .setPositiveButton("Delete", (d, w) -> {
                    final ProgressDialog pd = busy("Deleting…");
                    new Thread(() -> {
                        String err = null;
                        try {
                            if (client == null) client = RemoteConnections.create(conn);
                            client.delete(e.path);
                        } catch (Throwable t) { err = msg(t); }
                        final String ferr = err;
                        runOnUiThread(() -> {
                            try { pd.dismiss(); } catch (Throwable ignored) { }
                            if (ferr == null) toast("Deleted");
                            else toast("Failed: " + ferr);
                            openPath(cwd, false);
                        });
                    }).start();
                })
                .setNegativeButton("Cancel", null).show();
    }

    // ---- adapter -------------------------------------------------------------

    private class EntryAdapter extends android.widget.BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row;
            TextView icon, name, sub;
            if (convertView instanceof LinearLayout && convertView.findViewWithTag("rname") != null) {
                row = (LinearLayout) convertView;
                icon = row.findViewWithTag("ricon");
                name = row.findViewWithTag("rname");
                sub = row.findViewWithTag("rsub");
            } else {
                row = new LinearLayout(RemoteBrowserActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(14), dp(9), dp(14), dp(9));
                icon = new TextView(RemoteBrowserActivity.this);
                icon.setTextSize(21);
                LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(34), ViewGroup.LayoutParams.WRAP_CONTENT);
                icon.setLayoutParams(icLp); icon.setTag("ricon");
                LinearLayout text = new LinearLayout(RemoteBrowserActivity.this);
                text.setOrientation(LinearLayout.VERTICAL);
                name = new TextView(RemoteBrowserActivity.this);
                name.setTextColor(fg()); name.setTextSize(14); name.setSingleLine(true);
                name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE); name.setTag("rname");
                sub = new TextView(RemoteBrowserActivity.this);
                sub.setTextColor(sub()); sub.setTextSize(11); sub.setSingleLine(true); sub.setTag("rsub");
                text.addView(name); text.addView(sub);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                tlp.leftMargin = dp(10);
                text.setLayoutParams(tlp);
                row.addView(icon); row.addView(text);
            }
            RemoteClient.Entry e = items.get(position);
            icon.setText(e.dir ? "📁" : "📄");
            name.setText(e.name);
            String dt = e.modified > 0 ? "  •  " + new SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(new Date(e.modified)) : "";
            sub.setText((e.dir ? "Folder" : humanSize(e.size)) + dt);
            return row;
        }
    }

    // ---- helpers -------------------------------------------------------------

    private ProgressDialog busy(String msg) {
        ProgressDialog pd = new ProgressDialog(this);
        pd.setMessage(msg);
        pd.setCancelable(false);
        pd.show();
        return pd;
    }

    private static String msg(Throwable t) {
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }

    private static String sanitize(String s) {
        return s.replaceAll("[^A-Za-z0-9._ -]", "_");
    }

    private static String humanSize(long b) {
        if (b < 0) return "—";
        if (b < 1024) return b + " B";
        double v = b;
        String[] u = {"KB", "MB", "GB", "TB"};
        int i = -1;
        while (v >= 1024 && i < u.length - 1) { v /= 1024; i++; }
        return String.format(Locale.US, "%.1f %s", v, u[i < 0 ? 0 : i]);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onDestroy() {
        try { if (client != null) client.close(); } catch (Throwable ignored) { }
        client = null;
        super.onDestroy();
    }
}
