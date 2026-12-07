package com.xiso.extractor;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ClipData;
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
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.StatFs;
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
import android.widget.Toast;

import com.xiso.extractor.core.CancelledException;
import com.xiso.extractor.core.NotXisoException;
import com.xiso.extractor.core.OutputTarget;
import com.xiso.extractor.core.ProgressListener;
import com.xiso.extractor.core.RandomAccessSource;
import com.xiso.extractor.core.XisoExtractor;

import org.json.JSONArray;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    static final String VERSION = "3.1";
    private static final int REQ_ISO = 1;
    private static final int REQ_TREE = 2;
    private static final String PREFS = "xiso_prefs";
    private static final String CHANNEL = "extraction";

    // colors (set by applyTheme)
    private int BG, PANEL, STROKE, TEXT, MUTED;
    private static final int GREEN = 0xFF107C10;
    private int GREEN_LIGHT;
    private int RED;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService scanner = Executors.newSingleThreadExecutor();

    /** One ISO in the queue. UI fields are touched on the main thread only. */
    static class Item {
        Uri uri;
        String name = "";
        long size = -1;
        XisoExtractor.Info info;
        String infoMsg;      // why info is unavailable
        boolean notIso;
        String notIsoDetail = "";
        boolean scanned;
        String status = "";
        int statusColor;
        TextView detailTv, statusTv;
    }

    private final List<Item> queue = new ArrayList<Item>();

    private SharedPreferences prefs;
    private int themeMode;   // 0 dark, 1 light
    private int langMode;    // 0 both, 1 darija, 2 english

    private TextView folderLabel, freeLabel, statusText, messageText;
    private Button isoButton, folderButton, extractButton, cancelButton, openButton, clearButton,
            logButton, settingsButton;
    private CheckBox xexCheck;
    private LinearLayout queueBox, settingsBox;
    private ProgressBar progressBar;

    private Uri treeUri;
    private String treeName = "";

    private volatile boolean cancelled = false;
    private volatile Thread worker;
    private volatile File workCacheFile;
    private final StringBuilder log = new StringBuilder();

    // ---------------- language ----------------

    /** Arabic (Darija) and English text, shown according to the language setting. */
    private String t(String ar, String en) {
        if (langMode == 1) return ar;
        if (langMode == 2) return en;
        return ar + "  /  " + en;
    }

    private String tn(String ar, String en) { // two-line variant
        if (langMode == 1) return ar;
        if (langMode == 2) return en;
        return ar + "\n" + en;
    }

    // ---------------- lifecycle ----------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        themeMode = prefs.getInt("theme", 0);
        langMode = prefs.getInt("lang", 0);
        applyTheme();
        buildUi();
        restoreState();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        scanner.shutdownNow();
    }

    private void applyTheme() {
        if (themeMode == 1) {
            BG = 0xFFF4F6F8; PANEL = 0xFFFFFFFF; STROKE = 0xFFCCD2D8; TEXT = 0xFF1B1F23;
            MUTED = 0xFF5F6870; GREEN_LIGHT = 0xFF0B6B0B; RED = 0xFFC62828;
        } else {
            BG = 0xFF101418; PANEL = 0xFF1A2027; STROKE = 0xFF2A3138; TEXT = 0xFFE8EAED;
            MUTED = 0xFF9AA0A6; GREEN_LIGHT = 0xFF4CC24C; RED = 0xFFE5534B;
        }
    }

    private boolean pb(String key, boolean def) { return prefs.getBoolean(key, def); }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(24));
        scroll.addView(root);

        root.addView(text("XISO Extractor", 26, TEXT, true));
        TextView sub = text(t("استخراج ملفات ألعاب Xbox 360 من ISO", "Extract Xbox 360 game ISOs"), 14, MUTED, false);
        sub.setPadding(0, dp(4), 0, dp(16));
        root.addView(sub);

        // output folder
        folderButton = button(t("📁  اختر فولدر الإخراج", "📁  Output folder"));
        root.addView(folderButton);
        folderLabel = text(t("ما تختار والو", "No folder selected"), 13, MUTED, false);
        folderLabel.setPadding(dp(4), dp(2), 0, 0);
        root.addView(folderLabel);
        freeLabel = text("", 12, MUTED, false);
        freeLabel.setPadding(dp(4), dp(0), 0, dp(6));
        root.addView(freeLabel);
        openButton = button(t("📂  حل الفولدر", "📂  Open output folder"));
        openButton.setEnabled(false);
        root.addView(openButton);

        // queue
        isoButton = button(t("📀  زيد ISO (تقدر تختار بزاف)", "📀  Add ISOs (multi-select)"));
        LinearLayout.LayoutParams ilp = (LinearLayout.LayoutParams) isoButton.getLayoutParams();
        ilp.topMargin = dp(16);
        root.addView(isoButton);
        queueBox = new LinearLayout(this);
        queueBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(queueBox);
        clearButton = button(t("🗑  مسح اللائحة", "🗑  Clear queue"));
        root.addView(clearButton);

        xexCheck = new CheckBox(this);
        xexCheck.setText(t("استخرج default.xex بوحدو", "Only default.xex"));
        xexCheck.setTextColor(TEXT);
        xexCheck.setTextSize(14);
        xexCheck.setPadding(dp(4), dp(4), 0, dp(8));
        xexCheck.setChecked(pb("onlyXex", false));
        xexCheck.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean("onlyXex", c).apply());
        root.addView(xexCheck);

        // settings
        settingsButton = button(t("⚙  الإعدادات", "⚙  Settings"));
        root.addView(settingsButton);
        settingsBox = new LinearLayout(this);
        settingsBox.setOrientation(LinearLayout.VERTICAL);
        settingsBox.setPadding(dp(8), dp(4), dp(8), dp(8));
        settingsBox.setVisibility(View.GONE);
        GradientDrawable sg = new GradientDrawable();
        sg.setColor(PANEL);
        sg.setCornerRadius(dp(8));
        sg.setStroke(dp(1), STROKE);
        settingsBox.setBackground(sg);
        root.addView(settingsBox);
        addSetting("subAlways", false, t("فولدر لكل ISO حتى ملي يكون واحد (وإلا غير ملي يكونو بزاف)", "Subfolder per ISO even for a single ISO (otherwise only when queue has 2+)"));
        addSetting("titleInName", false, t("زيد Title ID فسمية الفولدر", "Add title ID to the folder name"));
        addSetting("skipExisting", false, t("تخطى الملفات اللي كاينين بنفس الحجم (كمّل من فين وقفتي)", "Skip files that already exist with the same size (resume)"));
        addSetting("verify", false, t("تحقق من حجم كل ملف من بعد الاستخراج", "Verify each file's size after extracting"));
        addSetting("notify", true, t("إشعار ملي يسالي", "Notify when finished"));
        addSetting("keepOn", true, t("خلي الشاشة شاعلة ملي كيستخرج", "Keep screen on while extracting"));

        Button themeBtn = button(themeMode == 1 ? t("🌙  وضع غامق", "🌙  Dark theme") : t("☀  وضع فاتح", "☀  Light theme"));
        themeBtn.setOnClickListener(v -> {
            if (worker != null) return;
            prefs.edit().putInt("theme", themeMode == 1 ? 0 : 1).apply();
            recreate();
        });
        settingsBox.addView(themeBtn);
        String[] langNames = {"العربية + English", "العربية", "English"};
        Button langBtn = button("🌐  " + langNames[langMode]);
        langBtn.setOnClickListener(v -> {
            if (worker != null) return;
            prefs.edit().putInt("lang", (langMode + 1) % 3).apply();
            recreate();
        });
        settingsBox.addView(langBtn);

        extractButton = button(t("⬇  استخرج", "⬇  Extract"));
        stylePrimary(extractButton);
        extractButton.setEnabled(false);
        root.addView(extractButton);

        cancelButton = button(t("✖  إلغاء", "✖  Cancel"));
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

        logButton = button(t("📤  شارك اللوغ", "📤  Share log"));
        logButton.setEnabled(false);
        root.addView(logButton);

        TextView foot = text("v" + VERSION, 11, MUTED, false);
        foot.setGravity(Gravity.CENTER_HORIZONTAL);
        foot.setPadding(0, dp(24), 0, 0);
        root.addView(foot);

        setContentView(scroll);

        isoButton.setOnClickListener(v -> pickIso());
        folderButton.setOnClickListener(v -> pickTree());
        extractButton.setOnClickListener(v -> startExtraction());
        cancelButton.setOnClickListener(v -> cancelled = true);
        openButton.setOnClickListener(v -> openOutputFolder());
        clearButton.setOnClickListener(v -> {
            if (worker != null) return;
            queue.clear();
            saveQueue();
            renderQueue();
            refreshButtons();
        });
        logButton.setOnClickListener(v -> shareLog());
        settingsButton.setOnClickListener(v ->
                settingsBox.setVisibility(settingsBox.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
    }

    private void addSetting(final String key, boolean def, String label) {
        CheckBox cb = new CheckBox(this);
        cb.setText(label);
        cb.setTextColor(TEXT);
        cb.setTextSize(13);
        cb.setChecked(prefs.getBoolean(key, def));
        cb.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(key, c).apply());
        settingsBox.addView(cb);
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, android.graphics.Typeface.BOLD);
        return tv;
    }

    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        GradientDrawable g = new GradientDrawable();
        g.setColor(PANEL);
        g.setCornerRadius(dp(8));
        g.setStroke(dp(1), STROKE);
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

    // ---------------- queue UI ----------------

    private void renderQueue() {
        queueBox.removeAllViews();
        for (final Item it : queue) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(8), dp(4), dp(8));
            GradientDrawable g = new GradientDrawable();
            g.setColor(PANEL);
            g.setCornerRadius(dp(8));
            g.setStroke(dp(1), STROKE);
            row.setBackground(g);
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rl.setMargins(0, dp(4), 0, dp(4));
            row.setLayoutParams(rl);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            col.addView(text("📀 " + it.name, 14, TEXT, true));
            it.detailTv = text("", 12, MUTED, false);
            col.addView(it.detailTv);
            it.statusTv = text("", 12, MUTED, false);
            col.addView(it.statusTv);
            row.addView(col);

            Button rm = new Button(this);
            rm.setText("✖");
            rm.setAllCaps(false);
            rm.setTextColor(MUTED);
            rm.setBackgroundColor(Color.TRANSPARENT);
            rm.setMinWidth(dp(44));
            rm.setMinimumWidth(dp(44));
            rm.setOnClickListener(v -> {
                if (worker != null) return;
                queue.remove(it);
                saveQueue();
                renderQueue();
                refreshButtons();
            });
            row.addView(rm);
            queueBox.addView(row);
            updateRow(it);
        }
        clearButton.setVisibility(queue.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void updateRow(Item it) {
        if (it.detailTv == null) return;
        it.detailTv.setText(detailLine(it));
        it.statusTv.setText(it.status);
        it.statusTv.setTextColor(it.statusColor == 0 ? MUTED : it.statusColor);
        it.statusTv.setVisibility(it.status.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private String detailLine(Item it) {
        StringBuilder sb = new StringBuilder();
        if (it.size > 0) sb.append(fmtBytes(it.size));
        if (it.info != null) {
            XisoExtractor.Info in = it.info;
            sb.append("  •  ").append(in.fileCount).append(t(" ملف", " files"));
            sb.append("  •  ").append(fmtBytes(in.totalBytes)).append(t(" داخل", " content"));
            sb.append("  •  ").append(in.layout);
            if (in.titleId != null) sb.append("\nTitle ID: ").append(in.titleId);
            sb.append(in.hasDefaultXex ? "  •  default.xex ✓" : "  •  " + t("ما كاينش default.xex", "no default.xex"));
        } else if (it.notIso) {
        } else if (it.infoMsg != null) {
            sb.append("  •  ").append(it.infoMsg);
        } else if (!it.scanned) {
            sb.append("  •  ").append(t("كنقرا…", "Reading…"));
        }
        return sb.toString();
    }

    // ---------------- pickers & persistence ----------------

    private void pickIso() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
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
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == REQ_ISO) {
            List<Uri> uris = new ArrayList<Uri>();
            ClipData cd = data.getClipData();
            if (cd != null) {
                for (int i = 0; i < cd.getItemCount(); i++) uris.add(cd.getItemAt(i).getUri());
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            for (Uri uri : uris) addIso(uri);
            saveQueue();
            renderQueue();
            for (Item it : queue) if (!it.scanned) scan(it);
            refreshButtons();
        } else if (requestCode == REQ_TREE && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (SecurityException ignored) {}
            treeUri = uri;
            treeName = queryDisplayName(uri);
            showFolder();
            saveState();
            refreshButtons();
        }
    }

    private void addIso(Uri uri) {
        if (uri == null) return;
        for (Item it : queue) if (it.uri.equals(uri)) return; // no duplicates
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {}
        Item it = new Item();
        it.uri = uri;
        it.name = String.valueOf(queryDisplayName(uri));
        it.size = querySize(uri);
        queue.add(it);
    }

    private void showFolder() {
        if (treeUri == null) return;
        folderLabel.setText(t("الإخراج: ", "Output: ") + treeName);
        folderLabel.setTextColor(TEXT);
        long free = freeSpace(treeUri);
        freeLabel.setText(free >= 0 ? t("💾 بلاصة خاوية: ", "💾 Free space: ") + fmtBytes(free)
                : t("💾 ما قدرتش نعرف البلاصة الخاوية", "💾 Free space unknown for this location"));
    }

    private void saveState() {
        prefs.edit()
                .putString("treeUri", treeUri == null ? null : treeUri.toString())
                .putString("treeName", treeName)
                .apply();
    }

    private void saveQueue() {
        JSONArray a = new JSONArray();
        for (Item it : queue) a.put(it.uri.toString());
        prefs.edit().putString("queue", a.toString()).apply();
    }

    private void restoreState() {
        String tree = prefs.getString("treeUri", null);
        if (tree != null) {
            treeUri = Uri.parse(tree);
            treeName = prefs.getString("treeName", "");
            showFolder();
        }
        // queue (v3), or the single ISO saved by v2
        try {
            String q = prefs.getString("queue", null);
            if (q != null) {
                JSONArray a = new JSONArray(q);
                for (int i = 0; i < a.length(); i++) addIso(Uri.parse(a.getString(i)));
            } else if (prefs.getString("isoUri", null) != null) {
                addIso(Uri.parse(prefs.getString("isoUri", null)));
            }
        } catch (Exception ignored) {
        }
        renderQueue();
        for (Item it : queue) scan(it);
        refreshButtons();
    }

    private void refreshButtons() {
        boolean idle = worker == null;
        boolean hasValid = false;
        for (Item it : queue) if (!it.notIso) hasValid = true;
        extractButton.setEnabled(idle && treeUri != null && hasValid);
        isoButton.setEnabled(idle);
        folderButton.setEnabled(idle);
        xexCheck.setEnabled(idle);
        cancelButton.setEnabled(!idle);
        openButton.setEnabled(treeUri != null);
        logButton.setEnabled(log.length() > 0);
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

    // ---------------- ISO info scan ----------------

    private void scan(final Item it) {
        if (it.scanned) return;
        it.scanned = true; // claim; reset on failure to schedule
        scanner.execute(() -> {
            XisoExtractor.Info info = null;
            String msg = null;
            boolean notIso = false;
            String nd = "";
            ParcelFileDescriptor pfd = null;
            try {
                pfd = getContentResolver().openFileDescriptor(it.uri, "r");
                if (pfd == null) throw new IOException("open failed");
                boolean seekable = true;
                try {
                    Os.lseek(pfd.getFileDescriptor(), 0, OsConstants.SEEK_SET);
                } catch (ErrnoException e) {
                    seekable = false;
                }
                if (!seekable) {
                    msg = t("المعلومات غتبان ملي نبداو", "Info available once extraction starts");
                } else {
                    long size = pfd.getStatSize();
                    if (size <= 0) size = it.size;
                    PreadSource src = new PreadSource(pfd, size);
                    XisoExtractor x = new XisoExtractor(src);
                    x.open();
                    info = x.info();
                }
            } catch (NotXisoException e) {
                notIso = true;
                nd = e.detail;
            } catch (Exception e) {
                msg = t("ما قدرتش نقرا الملف: ", "Could not read: ") + e.getMessage();
            } finally {
                if (pfd != null) try { pfd.close(); } catch (Exception ignored) {}
            }
            final XisoExtractor.Info fi = info;
            final String fm = msg;
            final boolean fn = notIso;
            final String fd = nd;
            handler.post(() -> {
                it.notIsoDetail = fd;
                it.info = fi;
                it.infoMsg = fm;
                it.notIso = fn;
                if (fn) {
                    it.status = "❌ " + t("ماشي ISO ديال Xbox 360", "Not an Xbox 360 ISO")
                            + (fd.isEmpty() ? "" : "\n" + fd);
                    it.statusColor = RED;
                }
                updateRow(it);
                refreshButtons();
            });
        });
    }

    // ---------------- free space / open folder ----------------

    /** Best-effort free bytes for a SAF tree on shared or removable storage; -1 if unknown. */
    private long freeSpace(Uri tree) {
        try {
            if (!"com.android.externalstorage.documents".equals(tree.getAuthority())) return -1;
            String id = DocumentsContract.getTreeDocumentId(tree);
            int c = id.indexOf(':');
            String vol = c >= 0 ? id.substring(0, c) : id;
            String rest = c >= 0 ? id.substring(c + 1) : "";
            File dir = vol.equals("primary") ? Environment.getExternalStorageDirectory() : new File("/storage/" + vol);
            if (!rest.isEmpty()) dir = new File(dir, rest);
            while (dir != null && !dir.exists()) dir = dir.getParentFile();
            if (dir == null) return -1;
            return new StatFs(dir.getAbsolutePath()).getAvailableBytes();
        } catch (Exception e) {
            return -1;
        }
    }

    private void openOutputFolder() {
        if (treeUri == null) return;
        try {
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri));
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(doc, DocumentsContract.Document.MIME_TYPE_DIR);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivity(i);
            return;
        } catch (Exception ignored) {
        }
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            if (Build.VERSION.SDK_INT >= 26) i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, treeUri);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, t("ما لقيت تطبيق يحل الفولدر", "No app found to open the folder"), Toast.LENGTH_LONG).show();
        }
    }

    // ---------------- extraction ----------------

    private void startExtraction() {
        cancelled = false;
        log.setLength(0);
        showMessage("", TEXT);
        final List<Item> items = new ArrayList<Item>();
        for (Item it : queue) {
            if (it.notIso) continue;
            it.status = t("⏳ كيتسنى", "⏳ Waiting");
            it.statusColor = MUTED;
            updateRow(it);
            items.add(it);
        }
        final Uri tree = treeUri;
        final boolean onlyXex = xexCheck.isChecked();
        final boolean skip = pb("skipExisting", false);
        final boolean verify = pb("verify", false);
        final boolean subAlways = pb("subAlways", false);
        final boolean titleInName = pb("titleInName", false);
        final boolean notify = pb("notify", true);
        if (pb("keepOn", true)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setProgress(0, t("جارٍ الفتح…", "Opening…"));
        worker = new Thread(() -> runQueue(items, tree, onlyXex, skip, verify, subAlways, titleInName, notify));
        refreshButtons();
        worker.start();
    }

    private void logLine(String s) {
        synchronized (log) {
            log.append(new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date())).append("  ").append(s).append('\n');
        }
    }

    private void setStatus(final Item it, final String s, final int color) {
        handler.post(() -> {
            it.status = s;
            it.statusColor = color;
            updateRow(it);
        });
    }

    private static String safeName(String s) {
        String n = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        int dot = n.toLowerCase(Locale.US).lastIndexOf(".iso");
        if (dot > 0 && dot == n.length() - 4) n = n.substring(0, dot);
        while (n.endsWith(".")) n = n.substring(0, n.length() - 1);
        return n.isEmpty() ? "ISO" : n;
    }

    private void runQueue(List<Item> items, Uri tree, boolean onlyXex, boolean skip, boolean verify,
                          boolean subAlways, boolean titleInName, boolean notify) {
        int ok = 0, failed = 0;
        long filesTotal = 0, skippedFiles = 0;
        boolean wasCancelled = false;
        try {
            logLine("XISO Extractor v" + VERSION + " | Android " + Build.VERSION.RELEASE + " | " + Build.MODEL);
            logLine("Queue: " + items.size() + " ISO | onlyXex=" + onlyXex + " skipExisting=" + skip + " verify=" + verify);

            // total bytes for overall progress + free-space check
            long totalAll = 0;
            for (Item it : items) totalAll += expectedBytes(it, onlyXex);
            long free = freeSpace(tree);
            logLine("Needed (upper bound): " + fmtBytes(totalAll) + " | free: " + (free >= 0 ? fmtBytes(free) : "unknown"));
            if (!skip && free >= 0 && totalAll > 0 && free < totalAll) {
                final String m = "❌ " + tn("ما كافيش البلاصة: خاصك " + fmtBytes(totalAll) + " والخاوي " + fmtBytes(free) + ".",
                        "Not enough free space: need " + fmtBytes(totalAll) + ", only " + fmtBytes(free) + " free.");
                logLine("ABORT: not enough space");
                handler.post(() -> showMessage(m, RED));
                for (Item it : items) setStatus(it, "", MUTED);
                return;
            }

            boolean useSub = subAlways || items.size() > 1;
            Map<String, String> dirIds = new HashMap<String, String>();
            Set<String> usedFolders = new HashSet<String>();
            QueueProgress qp = new QueueProgress(totalAll, items.size());

            for (int idx = 0; idx < items.size(); idx++) {
                final Item it = items.get(idx);
                if (cancelled) { wasCancelled = true; break; }
                RandomAccessSource source = null;
                setStatus(it, "▶ " + t("كيستخرج…", "Extracting…"), GREEN_LIGHT);
                logLine("[" + (idx + 1) + "/" + items.size() + "] " + it.name);
                try {
                    source = openSource(it);
                    XisoExtractor extractor = new XisoExtractor(source);
                    extractor.open(() -> cancelled);
                    XisoExtractor.Info info = it.info != null ? it.info : extractor.info();
                    String folder = "";
                    if (useSub) {
                        folder = safeName(it.name);
                        if (titleInName && info.titleId != null) folder += " [" + info.titleId + "]";
                        String base = folder;
                        int n = 2;
                        while (!usedFolders.add(folder.toLowerCase(Locale.US))) folder = base + "_" + (n++);
                    }
                    SafTarget target = new SafTarget(this, tree, folder, dirIds);
                    extractor.verifySizes = verify;
                    qp.begin(idx, it.name, extractor, expectedBytes(it, onlyXex));
                    int n = extractor.extract(target, qp, () -> cancelled, onlyXex, skip);
                    qp.end(extractor);
                    ok++;
                    filesTotal += n;
                    skippedFiles += extractor.skippedFiles;
                    String st = "✅ " + n + t(" ملف", " files")
                            + (extractor.skippedFiles > 0 ? " (" + extractor.skippedFiles + t(" تخطاو", " skipped") + ")" : "")
                            + (folder.isEmpty() ? "" : "  →  " + folder);
                    setStatus(it, st, GREEN_LIGHT);
                    logLine("  OK: " + n + " files, skipped " + extractor.skippedFiles + (folder.isEmpty() ? "" : ", folder=" + folder));
                } catch (CancelledException e) {
                    wasCancelled = true;
                    setStatus(it, "⛔ " + t("تلغى", "Cancelled"), MUTED);
                    logLine("  CANCELLED");
                    break;
                } catch (NotXisoException e) {
                    failed++;
                    setStatus(it, "❌ " + t("ماشي ISO ديال Xbox 360", "Not an Xbox 360 ISO") + "\n" + e.detail, RED);
                    logLine("  FAILED: not an Xbox 360 ISO. " + e.detail);
                } catch (SecurityException e) {
                    failed++;
                    setStatus(it, "❌ " + t("الإذن تسالا، عاود اختار الملف/الفولدر", "Permission expired, pick the file/folder again"), RED);
                    logLine("  FAILED: permission " + e);
                } catch (IOException e) {
                    failed++;
                    String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                    if (msg.contains("No space") || msg.contains("ENOSPC")) {
                        setStatus(it, "❌ " + t("ما بقاش بلاصة فالذاكرة", "Not enough storage space"), RED);
                    } else {
                        setStatus(it, "❌ " + msg, RED);
                    }
                    logLine("  FAILED: " + msg);
                } catch (Exception e) {
                    failed++;
                    setStatus(it, "❌ " + e, RED);
                    logLine("  FAILED: " + e);
                } finally {
                    if (source != null) try { source.close(); } catch (Exception ignored) {}
                    File cf = workCacheFile;
                    if (cf != null) { cf.delete(); workCacheFile = null; }
                }
            }

            if (wasCancelled) {
                for (Item it : items) {
                    if (it.status.startsWith("⏳")) setStatus(it, "⛔ " + t("تلغى", "Cancelled"), MUTED);
                }
            }
            final int fok = ok, ffail = failed;
            final long ff = filesTotal, fs = skippedFiles;
            final boolean fc = wasCancelled;
            logLine("Done: ok=" + ok + " failed=" + failed + " files=" + filesTotal + " skipped=" + skippedFiles + " cancelled=" + wasCancelled);
            handler.post(() -> {
                if (fc) {
                    showMessage("⛔ " + t("تلغى.", "Cancelled.") + (fok > 0 ? "  (" + fok + " ✅)" : ""), MUTED);
                } else {
                    progressBar.setProgress(1000);
                    statusText.setText("100%");
                    String m = (ffail == 0 ? "✅ " : "⚠ ") + tn("سالا: " + fok + " ISO ناجحين، " + ffail + " فاشلين، " + ff + " ملف.",
                            "Finished: " + fok + " ISO ok, " + ffail + " failed, " + ff + " files.");
                    if (fs > 0) m += "\n" + t("تخطاو: ", "Skipped: ") + fs;
                    showMessage(m, ffail == 0 ? GREEN_LIGHT : RED);
                }
                showFolder();
            });
            if (notify && !wasCancelled) {
                notifyDone(getString(R.string.app_name), fok + " ISO ✅" + (failed > 0 ? "  " + failed + " ❌" : "") + "  •  " + filesTotal + " files");
            }
        } catch (Exception e) {
            logLine("UNEXPECTED: " + e);
            handler.post(() -> showMessage("❌ " + t("خطأ غير متوقع: ", "Unexpected error: ") + e, RED));
        } finally {
            handler.post(() -> {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                worker = null;
                refreshButtons();
            });
        }
    }

    private long expectedBytes(Item it, boolean onlyXex) {
        if (it.info != null) return onlyXex ? it.info.xexSize : it.info.totalBytes;
        return it.size > 0 ? it.size : 0;
    }

    /** Opens the ISO: direct random access when the provider supports it, else a cache copy. */
    private RandomAccessSource openSource(Item item) throws IOException {
        Uri iso = item.uri;
        ContentResolver cr = getContentResolver();
        ParcelFileDescriptor pfd;
        try {
            pfd = cr.openFileDescriptor(iso, "r");
        } catch (Exception e) {
            throw new IOException("Could not open the ISO file: " + e.getMessage());
        }
        if (pfd == null) throw new IOException("Could not open the ISO file.");
        long size = pfd.getStatSize();
        if (size <= 0) size = item.size;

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
                if (now - lastPost > 250) {
                    lastPost = now;
                    final long d = done, tt = size;
                    handler.post(() -> statusText.setText(
                            t("جارٍ التحضير: ", "Preparing: ") + (tt > 0 ? (100 * d / tt) + "%  " : "")
                                    + fmtBytes(d) + (tt > 0 ? " / " + fmtBytes(tt) : "")));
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

    private void shareLog() {
        String txt;
        synchronized (log) { txt = log.toString(); }
        if (txt.isEmpty()) return;
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "XISO Extractor log");
        i.putExtra(Intent.EXTRA_TEXT, txt);
        startActivity(Intent.createChooser(i, "XISO Extractor log"));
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

    /** Overall progress across the queue, with speed and ETA. Called from the worker thread. */
    private class QueueProgress implements ProgressListener {
        private final long totalAll;
        private final int count;
        private long baseDone = 0, writtenBase = 0;
        private int idx;
        private String name = "";
        private XisoExtractor ex;
        private long itemExpected;
        private long lastPost = 0, lastT = 0, lastEff = 0;
        private double speed = 0;

        QueueProgress(long totalAll, int count) {
            this.totalAll = totalAll;
            this.count = count;
        }

        void begin(int idx, String name, XisoExtractor ex, long expected) {
            this.idx = idx;
            this.name = name;
            this.ex = ex;
            this.itemExpected = expected;
        }

        void end(XisoExtractor e) {
            baseDone += itemExpected;
            writtenBase += Math.max(0, itemExpected - e.skippedBytes);
            lastEff = writtenBase;
        }

        public void onProgress(final long done, final long total, final int filesDone,
                               final int totalFiles, final String currentFile) {
            long now = System.currentTimeMillis();
            if (now - lastPost < 250 && done < total) return;
            lastPost = now;
            long eff = writtenBase + done - ex.skippedBytes;
            if (lastT > 0 && now > lastT) {
                double inst = (eff - lastEff) * 1000.0 / (now - lastT);
                speed = speed <= 0 ? inst : 0.8 * speed + 0.2 * inst;
            }
            lastT = now;
            lastEff = eff;
            long overallDone = baseDone + done;
            long left = Math.max(0, totalAll - overallDone);
            final int prog = totalAll > 0 ? (int) Math.min(1000, 1000L * overallDone / totalAll) : 0;
            StringBuilder sb = new StringBuilder();
            sb.append("ISO ").append(idx + 1).append("/").append(count).append("  •  ").append(name).append('\n');
            if (totalAll > 0) sb.append(100L * overallDone / totalAll).append("%  •  ");
            sb.append(fmtBytes(overallDone)).append(totalAll > 0 ? " / " + fmtBytes(totalAll) : "");
            if (speed > 1) {
                sb.append("  •  ").append(fmtBytes((long) speed)).append("/s");
                if (totalAll > 0) sb.append("  •  ETA ").append(fmtDuration((long) (left / speed)));
            }
            sb.append('\n').append(t("ملف ", "File ")).append(filesDone).append("/").append(totalFiles);
            if (currentFile != null) sb.append("  •  ").append(currentFile);
            final String s = sb.toString();
            handler.post(() -> setProgress(prog, s));
        }
    }

    static String fmtDuration(long sec) {
        if (sec < 0) sec = 0;
        long h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    static String fmtBytes(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format(Locale.US, "%.1f KB", b / 1024.0);
        if (b < 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024));
        return String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024 * 1024));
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
        private final String prefix; // "" or "Folder" (no slashes at ends)
        private final Map<String, String> dirIds;

        SafTarget(Context ctx, Uri treeUri, String prefix, Map<String, String> sharedDirIds) {
            this.ctx = ctx;
            this.treeUri = treeUri;
            this.rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
            this.prefix = prefix == null ? "" : prefix;
            this.dirIds = sharedDirIds;
        }

        private String full(String rel) {
            return prefix.isEmpty() ? rel : prefix + "/" + rel;
        }

        public boolean exists(String relIn, long size) {
            String[] parts = full(relIn).split("/");
            String parentId = rootDocId;
            for (int i = 0; i < parts.length - 1; i++) {
                String[] d = lookup(parentId, parts[i], true);
                if (d == null) return false;
                parentId = d[0];
            }
            String[] f = lookup(parentId, parts[parts.length - 1], false);
            if (f == null) return false;
            try {
                return Long.parseLong(f[1]) == size;
            } catch (Exception e) {
                return false;
            }
        }

        public OutputStream openFile(String relIn) throws IOException {
            String rel = full(relIn);
            String[] parts = rel.split("/");
            String parentId = rootDocId;
            StringBuilder path = new StringBuilder();
            for (int i = 0; i < parts.length - 1; i++) {
                if (path.length() > 0) path.append('/');
                path.append(parts[i]);
                String key = path.toString();
                String id = dirIds.get(key);
                if (id == null) {
                    String[] d = lookup(parentId, parts[i], true);
                    id = d == null ? null : d[0];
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
            String[] existing = lookup(parentId, name, false);
            if (existing != null) {
                try {
                    DocumentsContract.deleteDocument(ctx.getContentResolver(),
                            DocumentsContract.buildDocumentUriUsingTree(treeUri, existing[0]));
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

        /** Returns {docId, size} of the child with this name and kind, or null. */
        private String[] lookup(String parentDocId, String name, boolean wantDir) {
            Cursor c = null;
            try {
                Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId);
                c = ctx.getContentResolver().query(children,
                        new String[]{
                                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                                DocumentsContract.Document.COLUMN_MIME_TYPE,
                                DocumentsContract.Document.COLUMN_SIZE},
                        null, null, null);
                while (c != null && c.moveToNext()) {
                    String n = c.getString(1);
                    if (n != null && n.equals(name)) {
                        boolean isDir = DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2));
                        if (isDir == wantDir) {
                            return new String[]{c.getString(0), c.isNull(3) ? "-1" : String.valueOf(c.getLong(3))};
                        }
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
