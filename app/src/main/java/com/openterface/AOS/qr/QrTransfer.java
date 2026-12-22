/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.qr;

/** A text or file that arrived completely. */
public final class QrTransfer {
    public final String id;
    /** File name, or null for text. */
    public final String name;
    public final String mimeType;
    public final byte[] data;
    /** False if the sender announced another size; the content is probably damaged. */
    public final boolean sizeMatches;
    public final long durationMs;

    QrTransfer(String id, String name, String mimeType, byte[] data, boolean sizeMatches, long durationMs) {
        this.id = id;
        this.name = name;
        this.mimeType = mimeType;
        this.data = data;
        this.sizeMatches = sizeMatches;
        this.durationMs = durationMs;
    }

    public boolean isText() {
        return name == null;
    }

    public String text() {
        return new String(data, java.nio.charset.StandardCharsets.UTF_8);
    }
}
