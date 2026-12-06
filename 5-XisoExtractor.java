package com.xiso.extractor.core;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * Reader/extractor for Xbox 360 (XDVDFS / XISO) disc images.
 * Pure Java: no Android dependencies, so it can be tested on a JVM.
 */
public class XisoExtractor {

    public interface CancelCheck { boolean isCancelled(); }

    private static final long SECTOR = 2048L;
    private static final long HEADER = 0x10000L;
    // Offsets tried by extract-xiso: plain XISO, XGD3 (backup) and XGD1 layouts.
    private static final long[] BASE_OFFSETS = {0L, 0x02080000L, 0x18300000L};
    private static final byte[] MAGIC = "MICROSOFT*XBOX*MEDIA".getBytes(Charset.forName("US-ASCII"));
    private static final int BUFFER_SIZE = 1024 * 1024; // 1 MB streaming chunks

    public static class Entry {
        public final String path;      // relative path, '/' separated
        public final long dataOffset;  // absolute offset in the ISO
        public final long size;
        public final boolean isDir;
        Entry(String path, long dataOffset, long size, boolean isDir) {
            this.path = path; this.dataOffset = dataOffset; this.size = size; this.isDir = isDir;
        }
    }

    private final RandomAccessSource src;
    private long baseOffset = -1;
    private long rootSector;
    private long rootSize;

    public XisoExtractor(RandomAccessSource src) { this.src = src; }

    /** Finds the XDVDFS header and reads the root directory record. */
    public void open() throws IOException {
        byte[] buf = new byte[64];
        for (long base : BASE_OFFSETS) {
            long pos = base + HEADER;
            if (pos + 28 > src.size()) continue;
            src.readAt(pos, buf, 0, 40);
            boolean match = true;
            for (int i = 0; i < MAGIC.length; i++) {
                if (buf[i] != MAGIC[i]) { match = false; break; }
            }
            if (match) {
                this.baseOffset = base;
                this.rootSector = u32(buf, 20);
                this.rootSize = u32(buf, 24);
                return;
            }
        }
        throw new NotXisoException();
    }

    /** Lists files (not directories) in the ISO. */
    public List<Entry> listFiles() throws IOException {
        if (baseOffset < 0) throw new IOException("Not opened");
        List<Entry> out = new ArrayList<Entry>();
        parseDir("", rootSector, rootSize, out);
        return out;
    }

    private void parseDir(String prefix, long sector, long size, List<Entry> out) throws IOException {
        if (size <= 0 || size > 64L * 1024 * 1024) return; // sanity bound
        byte[] block = new byte[(int) size];
        long abs = baseOffset + sector * SECTOR;
        int got = src.readAt(abs, block, 0, (int) size);
        if (got < size) throw new IOException("Unexpected end of ISO while reading directory");
        if (u16(block, 0) == 0xFFFF) return; // empty directory
        parseNode(prefix, block, (int) size, 0, out);
    }

    // Parses the entry at dword offset off, then its left and right subtrees.
    private void parseNode(String prefix, byte[] block, int size, int off, List<Entry> out) throws IOException {
        int left = u16(block, off);
        if (left == 0xFFFF) {
            // padding entry: real entry starts at the next 2048-byte boundary
            if (off == 0) return;
            off = (int) (off + (SECTOR - (off % SECTOR)));
            if (off + 14 > size) return;
            left = u16(block, off);
        }
        int right = u16(block, off + 2);
        long startSector = u32(block, off + 4);
        long fileSize = u32(block, off + 8);
        int attr = block[off + 12] & 0xFF;
        int nameLen = block[off + 13] & 0xFF;
        if (off + 14 + nameLen > size) return;
        String name = new String(block, off + 14, nameLen, Charset.forName("ISO-8859-1"));
        if (name.equals(".") || name.equals("..") || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) {
            throw new IOException("ISO contains an invalid file name: " + name);
        }
        boolean isDir = (attr & 0x10) != 0;
        String path = prefix.isEmpty() ? name : prefix + "/" + name;

        if (left != 0 && left * 4 + 14 <= size) parseNode(prefix, block, size, left * 4, out);

        if (isDir) {
            parseDir(path, startSector, fileSize, out);
        } else {
            out.add(new Entry(path, baseOffset + startSector * SECTOR, fileSize, false));
        }

        if (right != 0 && right * 4 + 14 <= size) parseNode(prefix, block, size, right * 4, out);
    }

    /**
     * Extracts files. If onlyDefaultXex, only a root-level default.xex is written.
     * Returns number of files written.
     */
    public int extract(OutputTarget target, ProgressListener listener,
                       CancelCheck cancel, boolean onlyDefaultXex) throws IOException {
        List<Entry> all = listFiles();
        List<Entry> sel = new ArrayList<Entry>();
        long total = 0;
        for (Entry e : all) {
            if (onlyDefaultXex && !(e.path.equalsIgnoreCase("default.xex"))) continue;
            sel.add(e);
            total += e.size;
        }
        if (onlyDefaultXex && sel.isEmpty()) {
            throw new IOException("No default.xex found at the root of this ISO.");
        }

        byte[] buf = new byte[BUFFER_SIZE];
        long done = 0;
        int filesDone = 0;
        for (Entry e : sel) {
            if (cancel != null && cancel.isCancelled()) throw new CancelledException();
            if (listener != null) listener.onProgress(done, total, filesDone, sel.size(), e.path);
            OutputStream os = target.openFile(onlyDefaultXex ? "default.xex" : e.path);
            try {
                long remaining = e.size;
                long pos = e.dataOffset;
                while (remaining > 0) {
                    if (cancel != null && cancel.isCancelled()) throw new CancelledException();
                    int chunk = (int) Math.min(buf.length, remaining);
                    int n = src.readAt(pos, buf, 0, chunk);
                    if (n <= 0) throw new IOException("Unexpected end of ISO in file " + e.path);
                    os.write(buf, 0, n);
                    pos += n;
                    remaining -= n;
                    done += n;
                    if (listener != null) listener.onProgress(done, total, filesDone, sel.size(), e.path);
                }
            } finally {
                try { os.close(); } catch (IOException ignored) {}
            }
            filesDone++;
        }
        if (listener != null) listener.onProgress(done, total, filesDone, sel.size(), null);
        return filesDone;
    }

    private static int u16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    private static long u32(byte[] b, int o) {
        return ((long) (b[o] & 0xFF)) | ((long) (b[o + 1] & 0xFF) << 8)
                | ((long) (b[o + 2] & 0xFF) << 16) | ((long) (b[o + 3] & 0xFF) << 24);
    }
}
