package com.xiso.extractor.core;

/** Called from the worker thread; implementations must be cheap. */
public interface ProgressListener {
    void onProgress(long bytesDone, long totalBytes, int filesDone, int totalFiles, String currentFile);
}
