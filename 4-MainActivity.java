package com.xiso.extractor;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.xiso.extractor.core.CancelledException;
import com.xiso.extractor.core.NotXisoException;
import com.xiso.extractor.core.OutputTarget;
import com.xiso.extractor.core.ProgressListener;
import com.xiso.extractor.core.RandomAccessSource;
import com.xiso.extractor.core.XisoExtractor;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.HashMap;
import java.util.Map;

public class MainActivity extends Activity {

    private static final int REQ_ISO = 1;
    private static final int REQ_TREE = 2;
    private static final String PREFS = "xiso_prefs";
    private static final String CHANNEL = "extraction";

    // colors
    private static final int BG = 0xFF101418;
    private static final int PANEL = 0xFF1A2027;
    private static final int GREEN = 0xFF107C10;
    private static final int GREEN_LIGHT = 0xFF4CC24C;
    private static final int TEXT = 0xFFE8EAED;
    private static final int MUTED = 0xFF9AA0A6;
    private static final int RED = 0xFFE5534B;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private TextView isoLabel, folderLabel, statusText, messageText, titleText;
    private Button isoButton, folderButton, extractButton, cancelButton;
    private CheckBox xexCheck;
    private ProgressBar progressBar;

    private Uri isoUri, treeUri;
    private String isoName = "", treeName = "";
    private long isoSize = -1;

    private volatile boolean cancelled = false;
    private Thread worker;
    private volatile File workCacheFile;

    // ---------------- lifecycle ----------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        restoreState();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(24));
        scroll.addView(root);

        titleText = text("XISO Extractor", 26, TEXT, true);
        root.addView(titleText);

        TextView sub = text("استخراج ملفات ألعاب Xbox 360 من ISO", 14, MUTED, false);
        sub.setPadding(0, dp(4), 0, dp(20));
        root.addView(sub);

        isoButton = button("📀  اختر ملف ISO  /  Choose ISO");
        root.addView(isoButton);
        isoLabel = text("ما تختار والو  /  No ISO selected", 13, MUTED, false);
        isoLabel.setPadding(dp(4), dp(2), 0, dp(12));
        root.addView(isoLabel);

        folderButton = button("📁  اختر فولدر الإخراج  /  Output folder");
        root.addView(folderButton);
        folderLabel = text("ما تختار والو  /  No folder selected", 13, MUTED, false);
        folderLabel.setPadding(dp(4), dp(2), 0, dp(12));
        root.addView(folderLabel);

        xexCheck = new CheckBox(this);
        xexCheck.setText("استخرج default.xex بوحدو  /  Only default.xex");
        xexCheck.setTextColor(TEXT);
        xexCheck.setTextSize(14);
        xexCheck.setPadding(dp(4), dp(4), 0, dp(12));
        root.addView(xexCheck);

        extractButton = button("⬇  استخرج  /  Extract");
        stylePrimary(extractButton);
        extractButton.setEnabled(false);
        root.addView(extractButton);

        cancelButton = button("✖  إلغاء  /  Cancel");
        styleDanger(cancelButton);
        cancelButton.setEnabled(false);
        root.addView(cancelButton);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(1000);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(10));
        lp.setMargins(0, dp(18), 0, dp(8));
        progressBar.setLayoutParams(lp);
        root.addView(progressBar);

        statusText = text("", 13, MUTED, false);
        statusText.setPadding(0, dp(4), 0, dp(10));
        root.addView(statusText);

        messageText = text("", 14, TEXT, false);
        messageText.setPadding(0, dp(6), 0, dp(10));
        root.addView(messageText);

        TextView foot = text("v2.1", 11, MUTED, false);
        foot.setGravity(Gravity.CENTER_HORIZONTAL);
        foot.setPadding(0, dp(24), 0, 0);
        root.addView(foot);

        setContentView(scroll);

        isoButton.setOnClickListener(v -> pickIso());
        folderButton.setOnClickListener(v -> pickTree());
        extractButton.setOnClickListener(v -> startExtraction());
        cancelButton.setOnClickListener(v -> cancelled = true);
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(null, android.graphics.Typeface.BOLD);
        return t;
    }

    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        GradientDrawable g = new GradientDrawable();
        g.setColor(PANEL);
        g.setCornerRadius(dp(8));
        g.setStroke(dp(1), 0xFF2A3138);
        b.setBackground(g);
        b.setTextColor(TEXT);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, dp(6));
        b.setLayoutParams(lp);
        return b;
    }

    private void stylePrimary(Button b) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(GREEN);
        g.setCornerRadius(dp(8));
        b.setBackground(g);
        b.setTextColor(Color.WHITE);
    }

    private void styleDanger(Button b) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(PANEL);
        g.setCornerRadius(dp(8));
        g.setStroke(dp(1), RED);
        b.setBackground(g);
        b.setTextColor(RED);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    // ---------------- pickers & persistence ----------------

    private void pickIso() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, REQ_ISO);
    }

    private void pickTree() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, REQ_TREE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_ISO) {
            try {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) {}
            isoUri = uri;
            isoName = queryDisplayName(uri);
            isoSize = querySize(uri);
            isoLabel.setText("ISO: " + isoName + (isoSize > 0 ? "  (" + fmtBytes(isoSize) + ")" : ""));
            isoLabel.setTextColor(TEXT);
        } else if (requestCode == REQ_TREE) {
            try {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (SecurityException ignored) {}
            treeUri = uri;
            treeName = queryDisplayName(uri);
            folderLabel.setText("الإخراج / Output: " + treeName);
            folderLabel.setTextColor(TEXT);
        }
        saveState();
        refreshExtractButton();
    }

    private void saveState() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        p.edit()
                .putString("isoUri", isoUri == null ? null : isoUri.toString())
                .putString("isoName", isoName)
                .putLong("isoSize", isoSize)
                .putString("treeUri", treeUri == null ? null : treeUri.toString())
                .putString("treeName", treeName)
                .apply();
    }

    private void restoreState() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        String iso = p.getString("isoUri", null);
        String tree = p.getString("treeUri", null);
        if (iso != null) {
            isoUri = Uri.parse(iso);
            isoName = p.getString("isoName", "");
            isoSize = p.getLong("isoSize", -1);
            isoLabel.setText("ISO: " + isoName + (isoSize > 0 ? "  (" + fmtBytes(isoSize) + ")" : ""));
            isoLabel.setTextColor(TEXT);
        }
        if (tree != null) {
            treeUri = Uri.parse(tree);
            treeName = p.getString("treeName", "");
            folderLabel.setText("الإخراج / Output: " + treeName);
            folderLabel.setTextColor(TEXT);
        }
        refreshExtractButton();
    }

    private void refreshExtractButton() {
        extractButton.setEnabled(isoUri != null && treeUri != null && worker == null);
    }

    private String queryDisplayName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (i >= 0) return c.getString(i);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return uri.getLastPathSegment();
    }

    private long querySize(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(android.provider.OpenableColumns.SIZE);
                if (i >= 0 && !c.isNull(i)) return c.getLong(i);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return -1;
    }

    // ---------------- extraction ----------------

    private void startExtraction() {
        cancelled = false;
        setBusy(true);
        showMessage("", TEXT);
        setProgress(0, "جارٍ الفتح…  /  Opening…");
        final boolean onlyXex = xexCheck.isChecked();
        final Uri iso = isoUri, tree = treeUri;
        worker = new Thread(() -> runExtraction(iso, tree, onlyXex));
        worker.start();
    }

    private void setBusy(boolean busy) {
        if (busy) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            worker = null;
        }
        isoButton.setEnabled(!busy);
        folderButton.setEnabled(!busy);
        xexCheck.setEnabled(!busy);
        cancelButton.setEnabled(busy);
        refreshExtractButton();
        if (busy) extractButton.setEnabled(false);
    }

    private void runExtraction(Uri iso, Uri tree, boolean onlyXex) {
        RandomAccessSource source = null;
        int filesWritten = 0;
        try {
            source = openSource(iso);
            XisoExtractor extractor = new XisoExtractor(source);
            extractor.open();
            SafTarget target = new SafTarget(this, tree);
            ThrottledProgress tp = new ThrottledProgress();
            filesWritten = extractor.extract(target, tp, () -> cancelled, onlyXex);
            tp.flush();
            int n = filesWritten;
            handler.post(() -> {
                setProgress(1000, "100%");
                showMessage("✅ تم! تخرجو " + n + " ملفات.\nDone! Extracted " + n + " files.", GREEN_LIGHT);
            });
            notifyDone(getString(R.string.app_name), "Extracted " + n + " files ✅");
        } catch (CancelledException e) {
            handler.post(() -> showMessage("⛔ تّم الإلغاء.  /  Cancelled.", MUTED));
        } catch (NotXisoException e) {
            handler.post(() -> showMessage("❌ هاد الملف ماشي ISO ديال Xbox 360.\nThis file is not an Xbox 360 ISO.", RED));
        } catch (SecurityException e) {
            handler.post(() -> showMessage("❌ الإذن تسالا. عاود اختار الفولدر.\nPermission expired. Pick the folder again.", RED));
        } catch (IOException e) {
            String msg = e.getMessage() == null ? "" : e.getMessage();
            if (msg.contains("No space") || msg.contains("ENOSPC")) {
                handler.post(() -> showMessage("❌ ما بقاش بلاصة فالذاكرة.\nNot enough storage space.", RED));
            } else {
                handler.post(() -> showMessage("❌ خطأ: " + msg + "\nError: " + msg, RED));
            }
        } catch (Exception e) {
            handler.post(() -> showMessage("❌ خطأ غير متوقع / Unexpected error: " + e, RED));
        } finally {
            if (source != null) try { source.close(); } catch (Exception ignored) {}
            File cf = workCacheFile;
            if (cf != null) { cf.delete(); workCacheFile = null; }
            handler.post(() -> setBusy(false));
        }
    }

    /** Opens the ISO: direct random access when the provider supports it, else a cache copy. */
    private RandomAccessSource openSource(Uri iso) throws IOException {
        ContentResolver cr = getContentResolver();
        ParcelFileDescriptor pfd;
        try {
            pfd = cr.openFileDescriptor(iso, "r");
        } catch (Exception e) {
            throw new IOException("Could not open the ISO file: " + e.getMessage());
        }
        if (pfd == null) throw new IOException("Could not open the ISO file.");
        long size = pfd.getStatSize();
        if (size <= 0) size = isoSize;

        boolean seekable = false;
        try {
            Os.lseek(pfd.getFileDescriptor(), 0, OsConstants.SEEK_SET);
            seekable = true;
        } catch (ErrnoException ignored) {
        }
        if (seekable) return new PreadSource(pfd, size);

        // Fallback: copy to app cache with progress, then random access on the copy.
        try { pfd.close(); } catch (Exception ignored) {}
        if (size > 0) {
            StatFs st = new StatFs(getCacheDir().getAbsolutePath());
            if (st.getAvailableBytes() < size + 64L * 1024 * 1024) {
                throw new IOException("No space left to prepare the ISO (need " + fmtBytes(size) + " free).");
            }
        }
        File cache = new File(getCacheDir(), "xiso_work.iso");
        workCacheFile = cache;
        InputStream in = cr.openInputStream(iso);
        if (in == null) throw new IOException("Could not read the ISO file.");
        OutputStream out = new FileOutputStream(cache);
        byte[] buf = new byte[1024 * 1024];
        long done = 0;
        long lastPost = 0;
        try {
            int n;
            while ((n = in.read(buf)) > 0) {
                if (cancelled) throw new CancelledException();
                out.write(buf, 0, n);
                done += n;
                long now = System.currentTimeMillis();
                if (now - lastPost > 200) {
                    lastPost = now;
                    final long d = done, t = size;
                    handler.post(() -> statusText.setText(
                            "جارٍ التحضير / Preparing: " + (t > 0 ? (100 * d / t) + "%  " : "")
                                    + fmtBytes(d) + (t > 0 ? " / " + fmtBytes(t) : "")));
                }
            }
        } finally {
            try { in.close(); } catch (Exception ignored) {}
            try { out.close(); } catch (Exception ignored) {}
        }
        return new FileSource(cache);
    }

    private void notifyDone(String title, String body) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(
                        CHANNEL, "Extraction", NotificationManager.IMPORTANCE_DEFAULT));
            }
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CHANNEL)
                    : new Notification.Builder(this);
            b.setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setAutoCancel(true);
            nm.notify(1, b.build());
        } catch (Exception ignored) {
        }
    }

    // ---------------- UI helpers (main thread) ----------------

    private void setProgress(int p, String status) {
        progressBar.setProgress(p);
        statusText.setText(status);
    }

    private void showMessage(String msg, int color) {
        messageText.setText(msg);
        messageText.setTextColor(color);
    }

    private class ThrottledProgress implements ProgressListener {
        private long lastPost = 0;
        private String pending = null;
        private int pendingProg = 0;

        public void onProgress(final long done, final long total, final int filesDone,
                               final int totalFiles, final String currentFile) {
            long now = System.currentTimeMillis();
            if (now - lastPost < 150 && done < total) return;
            lastPost = now;
            final int prog = total > 0 ? (int) (1000L * done / total) : 0;
            final String s = (total > 0 ? (100L * done / total) + "%  •  " : "")
                    + fmtBytes(done) + (total > 0 ? " / " + fmtBytes(total) : "")
                    + "  •  ملف " + filesDone + "/" + totalFiles
                    + (currentFile != null ? "\n" + currentFile : "");
            handler.post(() -> setProgress(prog, s));
        }

        void flush() {
            handler.post(() -> setProgress(1000, "100%"));
        }
    }

    static String fmtBytes(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format("%.1f KB", b / 1024.0);
        if (b < 1024L * 1024 * 1024) return String.format("%.1f MB", b / (1024.0 * 1024));
        return String.format("%.2f GB", b / (1024.0 * 1024 * 1024));
    }

    // ---------------- sources & target ----------------

    /** Random access via pread on a seekable SAF file descriptor. No copying. */
    static class PreadSource implements RandomAccessSource {
        private final ParcelFileDescriptor pfd;
        private final long size;

        PreadSource(ParcelFileDescriptor pfd, long size) {
            this.pfd = pfd;
            this.size = size;
        }

        public long size() {
            return size;
        }

        public synchronized int readAt(long pos, byte[] buf, int off, int len) throws IOException {
            int total = 0;
            while (total < len) {
                final int n;
                try {
                    n = Os.pread(pfd.getFileDescriptor(), buf, off + total, len - total, pos + total);
                } catch (ErrnoException | java.io.InterruptedIOException e) {
                    throw new IOException(e);
                }
                if (n <= 0) break;
                total += n;
            }
            return total;
        }

        public void close() throws IOException {
            pfd.close();
        }
    }

    /** Random access on a local file (cache copy fallback). */
    static class FileSource implements RandomAccessSource {
        private final RandomAccessFile raf;

        FileSource(File f) throws IOException {
            raf = new RandomAccessFile(f, "r");
        }

        public long size() throws IOException {
            return raf.length();
        }

        public synchronized int readAt(long pos, byte[] buf, int off, int len) throws IOException {
            raf.seek(pos);
            int total = 0;
            while (total < len) {
                int n = raf.read(buf, off + total, len - total);
                if (n < 0) break;
                total += n;
            }
            return total;
        }

        public void close() throws IOException {
            raf.close();
        }
    }

    /** Writes extracted files into a SAF document tree, creating folders as needed. */
    static class SafTarget implements OutputTarget {
        private final Context ctx;
        private final Uri treeUri;
        private final String rootDocId;
        private final Map<String, String> dirIds = new HashMap<>();

        SafTarget(Context ctx, Uri treeUri) {
            this.ctx = ctx;
            this.treeUri = treeUri;
            this.rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
        }

        public OutputStream openFile(String rel) throws IOException {
            String[] parts = rel.split("/");
            String parentId = rootDocId;
            StringBuilder path = new StringBuilder();
            for (int i = 0; i < parts.length - 1; i++) {
                if (path.length() > 0) path.append('/');
                path.append(parts[i]);
                String key = path.toString();
                String id = dirIds.get(key);
                if (id == null) {
                    id = findChild(parentId, parts[i], true);
                    if (id == null) {
                        Uri parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId);
                        Uri created = DocumentsContract.createDocument(ctx.getContentResolver(),
                                parent, DocumentsContract.Document.MIME_TYPE_DIR, parts[i]);
                        if (created == null) throw new IOException("Could not create folder " + parts[i]);
                        id = DocumentsContract.getDocumentId(created);
                    }
                    dirIds.put(key, id);
                }
                parentId = id;
            }
            String name = parts[parts.length - 1];
            // overwrite if a file with this name already exists
            String existing = findChild(parentId, name, false);
            if (existing != null) {
                try {
                    DocumentsContract.deleteDocument(ctx.getContentResolver(),
                            DocumentsContract.buildDocumentUriUsingTree(treeUri, existing));
                } catch (Exception ignored) {}
            }
            Uri parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId);
            Uri created = DocumentsContract.createDocument(ctx.getContentResolver(),
                    parent, "application/octet-stream", name);
            if (created == null) throw new IOException("Could not create file " + name);
            OutputStream os = ctx.getContentResolver().openOutputStream(created, "w");
            if (os == null) throw new IOException("Could not write file " + name);
            return os;
        }

        private String findChild(String parentDocId, String name, boolean wantDir) {
            Cursor c = null;
            try {
                Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId);
                c = ctx.getContentResolver().query(children,
                        new String[]{
                                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                                DocumentsContract.Document.COLUMN_MIME_TYPE},
                        null, null, null);
                while (c != null && c.moveToNext()) {
                    String n = c.getString(1);
                    if (n != null && n.equals(name)) {
                        String mime = c.getString(2);
                        boolean isDir = DocumentsContract.Document.MIME_TYPE_DIR.equals(mime);
                        if (isDir == wantDir) return c.getString(0);
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.close();
            }
            return null;
        }

        public void close() {}
    }
}
