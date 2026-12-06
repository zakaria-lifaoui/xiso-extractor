package com.xiso.extractor.core;

import java.io.IOException;
import java.io.OutputStream;

/** Destination for extracted files. Paths use '/' separators, no leading slash. */
public interface OutputTarget {
    OutputStream openFile(String relativePath) throws IOException;
    void close();
}
