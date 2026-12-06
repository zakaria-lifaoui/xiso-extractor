package com.xiso.extractor.core;

import java.io.IOException;

public class CancelledException extends IOException {
    public CancelledException() { super("Extraction cancelled"); }
}
