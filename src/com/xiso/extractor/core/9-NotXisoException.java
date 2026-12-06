package com.xiso.extractor.core;

import java.io.IOException;

public class NotXisoException extends IOException {
    public NotXisoException() {
        super("This file is not an Xbox/Xbox 360 ISO (XDVDFS header not found).");
    }
}
