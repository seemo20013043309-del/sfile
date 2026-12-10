package com.suleiman.sfile;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.text.method.LinkMovementMethod;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Enumeration;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * In-app text viewer. Also reads Word/Excel/PowerPoint (OOXML) text by pulling the
 * document XML out of the zip container. Old binary .doc/.xls/.ppt are handed to
 * another app instead, since only a full office engine could render those.
 */
public class TextViewerActivity extends Activity {

    private File file;
    private TextView body;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTheme(android.R.style.Theme_DeviceDefault_NoActionBar);
        String path = getIntent().getStringExtra("path");
        file = path == null ? null : new File(path);
        if (file == null || !file.exists()) { finish(); return; }
        buildUi();
        load();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.bg(false));
        root.setPadding(dp(12), dp(10), dp(12), dp(6));

        TextView title = new TextView(this);
        title.setText(file.getName());
        title.setTextColor(Theme.fg(false));
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        root.addView(title);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, dp(6), 0, dp(6));
        bar.addView(btn("Open with…", v -> openWith()));
        bar.addView(btn("Refresh", v -> load()));
        root.addView(bar);

        ScrollView sv = new ScrollView(this);
        body = new TextView(this);
        body.setTextColor(Theme.fg(false));
        body.setTextSize(14);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextIsSelectable(true);
        body.setPadding(dp(4), dp(4), dp(4), dp(16));
        body.setInputType(InputType.TYPE_CLASS_TEXT);
        body.setMovementMethod(LinkMovementMethod.getInstance());
        sv.addView(body);
        sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(sv);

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

    private void load() {
        final String name = file.getName().toLowerCase(Locale.US);
        new Thread(() -> {
            final StringBuilder text = new StringBuilder();
            try {
                if (name.endsWith(".docx")) text.append(readDocx());
                else if (name.endsWith(".pptx")) text.append(readPptx());
                else if (name.endsWith(".xlsx")) text.append(readXlsx());
                else if (name.endsWith(".doc") || name.endsWith(".xls") || name.endsWith(".ppt")) {
                    text.append("This is an old binary Office file, not readable as text.\n\n")
                        .append("Tap \"Open with…\" to open it in a document app (WPS Office, Google Docs, Microsoft Word…).");
                } else {
                    text.append(readPlain());
                }
            } catch (Throwable t) {
                text.setLength(0);
                text.append("Could not read this file.\n\n").append(t.getClass().getSimpleName()).append(": ").append(t.getMessage())
                    .append("\n\nTap \"Open with…\" to try another app.");
            }
            final String out = text.toString();
            runOnUiThread(() -> body.setText(out.isEmpty() ? "(empty file)" : out));
        }).start();
    }

    private String readPlain() throws Exception {
        long len = file.length();
        int limit = 2 * 1024 * 1024;
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream bout = new ByteArrayOutputStream();
            byte[] buf = new byte[65536]; int n; int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > limit) { bout.write(buf, 0, n - (total - limit)); break; }
                bout.write(buf, 0, n);
            }
            byte[] data = bout.toByteArray();
            String s = decode(data);
            StringBuilder sb = new StringBuilder(s);
            if (len > limit) sb.append("\n\n… truncated at 2 MB (file is ").append(Mime.humanSize(len)).append(")");
            return sb.toString();
        }
    }

    private String decode(byte[] data) {
        // BOM
        if (data.length > 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            return safeUtf8(data, 3);
        }
        if (data.length > 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE) {
            try { return new String(data, 2, data.length - 2, "UTF-16LE"); } catch (Exception ignored) { }
        }
        String utf8 = safeUtf8(data, 0);
        // rough binary check
        int bad = 0;
        for (int i = 0; i < Math.min(data.length, 4096); i++) {
            int c = data[i] & 0xFF;
            if (c < 9 || (c > 13 && c < 32)) bad++;
        }
        if (bad > 32) return "(binary file — " + Mime.humanSize(data.length) + ")\n\nTap \"Open with…\" to open it in an app that handles this format.";
        return utf8;
    }

    private String safeUtf8(byte[] d, int off) {
        try { return new String(d, off, d.length - off, "UTF-8"); }
        catch (Exception e) { return new String(d, off, d.length - off); }
    }

    // --------------------------------------------------------------- ooxml

    private String zipText(File f, String entryName) throws Exception {
        try (ZipFile z = new ZipFile(f)) {
            ZipEntry e = z.getEntry(entryName);
            if (e == null) return "";
            try (InputStream in = z.getInputStream(e)) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
                return new String(b.toByteArray(), "UTF-8");
            }
        }
    }

    private String readDocx() throws Exception {
        String xml = zipText(file, "word/document.xml");
        if (xml.isEmpty()) return "(no document.xml inside this .docx)";
        xml = xml.replaceAll("<w:p[ >]", "\n<w:p ").replaceAll("<w:br[^>]*>", "\n").replaceAll("<w:tab[^>]*>", "\t");
        return stripXml(xml);
    }

    private String readPptx() throws Exception {
        StringBuilder sb = new StringBuilder();
        try (ZipFile z = new ZipFile(file)) {
            Enumeration<? extends ZipEntry> en = z.entries();
            int slide = 0;
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String n = e.getName();
                if (n.startsWith("ppt/slides/slide") && n.endsWith(".xml")) {
                    slide++;
                    try (InputStream in = z.getInputStream(e)) {
                        ByteArrayOutputStream b = new ByteArrayOutputStream();
                        byte[] buf = new byte[65536]; int k;
                        while ((k = in.read(buf)) > 0) b.write(buf, 0, k);
                        String xml = new String(b.toByteArray(), "UTF-8")
                                .replaceAll("<a:p[ >]", "\n<a:p ").replaceAll("<a:br[^>]*>", "\n");
                        sb.append("\n──── Slide ").append(slide).append(" ────\n").append(stripXml(xml)).append("\n");
                    }
                }
            }
        }
        return sb.length() == 0 ? "(no slides found)" : sb.toString();
    }

    private String readXlsx() throws Exception {
        String shared = zipText(file, "xl/sharedStrings.xml");
        StringBuilder sb = new StringBuilder();
        if (!shared.isEmpty()) {
            for (String part : shared.split("<si>")) sb.append(stripXml(part)).append("\n");
        }
        String sheet = zipText(file, "xl/worksheets/sheet1.xml");
        if (!sheet.isEmpty()) {
            sb.append("\n──── Sheet 1 values ────\n");
            for (String part : sheet.split("<row")) sb.append(stripXml(part)).append("\n");
        }
        return sb.length() == 0 ? "(no sheet text found)" : sb.toString();
    }

    /** Strip tags, keep text, decode the common XML entities, collapse blank runs. */
    private String stripXml(String xml) {
        String s = xml.replaceAll("<[^>]+>", " ");
        s = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
        s = s.replaceAll("&#(\\d+);", " ").replaceAll("&[a-zA-Z]+;", " ");
        s = s.replaceAll("[ \\t]+", " ");
        s = s.replaceAll("\\n\\s*\\n+", "\n\n");
        return s.trim();
    }

    private void openWith() {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(FileContentProvider.uriFor(file), Mime.typeOf(file));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(Intent.createChooser(i, "Open " + file.getName())); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "No app for that format", Toast.LENGTH_SHORT).show(); }
    }
}
