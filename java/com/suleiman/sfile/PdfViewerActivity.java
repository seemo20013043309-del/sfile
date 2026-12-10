package com.suleiman.sfile;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/** In-app PDF renderer using the framework's PdfRenderer — no external app needed. */
public class PdfViewerActivity extends Activity {

    private File file;
    private ParcelFileDescriptor pfd;
    private PdfRenderer renderer;
    private PdfRenderer.Page page;
    private int index = 0;
    private ImageView view;
    private TextView counter;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTheme(android.R.style.Theme_DeviceDefault_NoActionBar);
        String path = getIntent().getStringExtra("path");
        file = path == null ? null : new File(path);
        if (file == null || !file.exists()) { finish(); return; }
        try {
            pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
            renderer = new PdfRenderer(pfd);
        } catch (Throwable t) {
            Toast.makeText(this, "Cannot open PDF: " + t.getMessage(), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        buildUi();
        show(0);
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.bg(false));

        TextView title = new TextView(this);
        title.setText(file.getName());
        title.setTextColor(Color.WHITE);
        title.setTextSize(14);
        title.setGravity(Gravity.CENTER);
        title.setPadding(dp(8), dp(8), dp(8), dp(4));
        root.addView(title);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), 0, dp(8), dp(6));
        bar.addView(btn("◀", v -> show(index - 1)));
        counter = new TextView(this);
        counter.setTextColor(Theme.sub(false));
        counter.setTextSize(12);
        counter.setGravity(Gravity.CENTER);
        counter.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(counter);
        bar.addView(btn("▶", v -> show(index + 1)));
        bar.addView(btn("Open with…", v -> openWith()));
        root.addView(bar);

        view = new ImageView(this);
        view.setAdjustViewBounds(true);
        view.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(view);

        setContentView(root);
    }

    private View btn(String label, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(label); t.setTextColor(Color.WHITE); t.setTextSize(15);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        t.setOnClickListener(l);
        return t;
    }

    private void show(int i) {
        if (renderer == null) return;
        int count = renderer.getPageCount();
        if (count == 0) { counter.setText("no pages"); return; }
        index = Math.max(0, Math.min(count - 1, i));
        if (page != null) { page.close(); page = null; }
        page = renderer.openPage(index);
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = (int) ((float) page.getHeight() / page.getWidth() * w);
        Bitmap bmp = Bitmap.createBitmap(Math.max(w, 1), Math.max(h, 1), Bitmap.Config.ARGB_8888);
        bmp.eraseColor(Color.WHITE);
        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
        view.setImageBitmap(bmp);
        counter.setText("Page " + (index + 1) + " / " + count);
    }

    private void openWith() {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(FileContentProvider.uriFor(file), "application/pdf");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(Intent.createChooser(i, "Open PDF with")); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "No PDF app installed", Toast.LENGTH_SHORT).show(); }
    }

    @Override
    protected void onDestroy() {
        try { if (page != null) page.close(); } catch (Exception ignored) {}
        try { if (renderer != null) renderer.close(); } catch (Exception ignored) {}
        try { if (pfd != null) pfd.close(); } catch (Exception ignored) {}
        super.onDestroy();
    }
}
