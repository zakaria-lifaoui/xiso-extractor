import com.xiso.extractor.core.*;
import java.io.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public class TestHarness {

    static class RafSource implements RandomAccessSource {
        private final RandomAccessFile raf;
        RafSource(File f) throws IOException { raf = new RandomAccessFile(f, "r"); }
        public long size() throws IOException { return raf.length(); }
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
        public void close() throws IOException { raf.close(); }
    }

    static class DirTarget implements OutputTarget {
        private final File root;
        DirTarget(File root) { this.root = root; }
        public OutputStream openFile(String rel) throws IOException {
            File f = new File(root, rel);
            f.getParentFile().mkdirs();
            return new BufferedOutputStream(new FileOutputStream(f), 1024 * 1024);
        }
        public boolean exists(String rel, long size) {
            File f = new File(root, rel);
            return f.isFile() && f.length() == size;
        }
        public void close() {}
    }

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        File iso = new File(args[1]);

        if (mode.equals("extract")) {
            File out = new File(args[2]);
            boolean onlyXex = args.length > 3 && args[3].equals("xex");
            XisoExtractor x = new XisoExtractor(new RafSource(iso));
            x.open();
            List<XisoExtractor.Entry> files = x.listFiles();
            System.out.println("FILES " + files.size());
            final long[] calls = {0};
            int n = x.extract(new DirTarget(out), new ProgressListener() {
                public void onProgress(long d, long t, int fd, int tf, String cur) { calls[0]++; }
            }, null, onlyXex);
            System.out.println("EXTRACTED " + n + " PROGRESS_CALLS " + calls[0]);
        } else if (mode.equals("cancel")) {
            XisoExtractor x = new XisoExtractor(new RafSource(iso));
            x.open();
            File out = new File(args[2]);
            final AtomicBoolean cancel = new AtomicBoolean(false);
            try {
                x.extract(new DirTarget(out), new ProgressListener() {
                    public void onProgress(long d, long t, int fd, int tf, String cur) {
                        if (d > t / 2) cancel.set(true);
                    }
                }, new XisoExtractor.CancelCheck() {
                    public boolean isCancelled() { return cancel.get(); }
                }, false);
                System.out.println("CANCEL_FAIL: extraction completed");
                System.exit(1);
            } catch (CancelledException e) {
                System.out.println("CANCEL_OK: " + e.getMessage());
            }
        } else if (mode.equals("info")) {
            XisoExtractor x = new XisoExtractor(new RafSource(iso));
            x.open();
            XisoExtractor.Info i = x.info();
            System.out.println("INFO files=" + i.fileCount + " bytes=" + i.totalBytes + " xex=" + i.hasDefaultXex
                    + " xexSize=" + i.xexSize + " title=" + i.titleId + " media=" + i.mediaId + " layout=" + i.layout);
        } else if (mode.equals("skip")) {
            // extract twice into the same folder: second run must skip everything
            File out = new File(args[2]);
            XisoExtractor x = new XisoExtractor(new RafSource(iso));
            x.open();
            x.verifySizes = true;
            int a = x.extract(new DirTarget(out), null, null, false, false);
            int b = x.extract(new DirTarget(out), null, null, false, true);
            System.out.println("SKIP first=" + a + " second=" + b + " skippedFiles=" + x.skippedFiles
                    + " skippedBytes=" + x.skippedBytes);
        } else if (mode.equals("corrupt")) {
            try {
                XisoExtractor x = new XisoExtractor(new RafSource(iso));
                x.open();
                System.out.println("CORRUPT_FAIL: opened without error");
                System.exit(1);
            } catch (NotXisoException e) {
                System.out.println("CORRUPT_OK: " + e.getMessage());
            }
        } else if (mode.equals("bench")) {
            File out = new File(args[2]);
            XisoExtractor x = new XisoExtractor(new RafSource(iso));
            long t0 = System.nanoTime();
            x.open();
            long t1 = System.nanoTime();
            int n = x.extract(new DirTarget(out), null, null, false);
            long t2 = System.nanoTime();
            System.out.printf("BENCH open=%dms extract=%dms files=%d%n",
                    (t1 - t0) / 1000000, (t2 - t1) / 1000000, n);
        }
    }
}
