package com.xiso.extractor.core;

import java.io.IOException;
import java.io.OutputStream;

/** Destination for extracted files. Paths use '/' separators, no leading slash. */
public interface OutputTarget {
    OutputStream openFile(String relativePath) throws IOException;
    /** True if a file with this path and exactly this size already exists. */
    boolean exists(String relativePath, long size);
    void close();
}
