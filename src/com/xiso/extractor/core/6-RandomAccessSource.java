package com.xiso.extractor.core;

import java.io.IOException;

/** Random-access read-only source (ISO image). */
public interface RandomAccessSource {
    long size() throws IOException;
    /** Reads buf.length bytes starting at absolute position pos (EOF-fills less). */
    int readAt(long pos, byte[] buf, int off, int len) throws IOException;
    void close() throws IOException;
}
