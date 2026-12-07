package com.xiso.extractor.core;

import java.io.IOException;

public class NotXisoException extends IOException {
    /** Debug text: file size and the offsets that were checked. */
    public final String detail;

    public NotXisoException() {
        this("");
    }

    public NotXisoException(String detail) {
        super("This file is not an Xbox/Xbox 360 ISO (XDVDFS header not found)."
                + (detail == null || detail.isEmpty() ? "" : " " + detail));
        this.detail = detail == null ? "" : detail;
    }
}
