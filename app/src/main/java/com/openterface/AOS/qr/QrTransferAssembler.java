/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.qr;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.SerializedName;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/**
 * Collects the frames of the animated QR code shown by qr-send.html (qr-drop).
 *
 * <p>A frame is {@code QX}, a transfer id (4), the index (3) and the number of frames (3), all in
 * base 36, followed by Base45 data. The frames together are a two byte length, JSON metadata of
 * that length and the content, which may be gzip compressed. The sender repeats all frames, so
 * the order does not matter and missed ones arrive in the next round.
 */
public final class QrTransferAssembler {
    /** Far more than anyone would send at a few KB/s; protects against a bogus compressed frame. */
    static final int MAX_BYTES = 64 * 1024 * 1024;
    private static final int HEADER = 12;
    private static final String BASE45 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:";

    public enum Outcome {
        /** Not a frame of a transfer, or one that is already known. */
        IGNORED,
        ADDED,
        COMPLETED,
    }

    private static final class Metadata {
        @SerializedName("n") String name;
        @SerializedName("t") String type;
        @SerializedName("x") int text;
        @SerializedName("z") int compressed;
        @SerializedName("s") Long size;
    }

    private final Set<String> completedIds = new HashSet<>();
    private String id;
    private byte[][] parts = new byte[0][];
    private int received;
    private long startedAt;
    private QrTransfer transfer;

    /**
     * @param text content of a QR code
     * @param now  current time in milliseconds
     * @throws IOException if the last frame arrived but the content cannot be restored
     */
    public Outcome accept(String text, long now) throws IOException {
        if (text == null || text.length() <= HEADER || !text.startsWith("QX")) return Outcome.IGNORED;
        String frameId = text.substring(2, 6);
        int index = base36(text, 6);
        int total = base36(text, 9);
        if (index < 0 || total <= 0 || index >= total || completedIds.contains(frameId)) return Outcome.IGNORED;
        byte[] data = base45(text, HEADER);
        if (data == null) return Outcome.IGNORED;
        if (!frameId.equals(id) || parts.length != total) {
            id = frameId;
            parts = new byte[total][];
            received = 0;
            startedAt = now;
        }
        if (parts[index] != null) return Outcome.IGNORED;
        parts[index] = data;
        received++;
        if (received < total) return Outcome.ADDED;
        completedIds.add(id);
        transfer = restore(now - startedAt);
        return Outcome.COMPLETED;
    }

    /** The transfer that completed last. */
    public QrTransfer getTransfer() {
        return transfer;
    }

    public int getTotal() {
        return parts.length;
    }

    public int getReceived() {
        return received;
    }

    public boolean hasPart(int index) {
        return parts[index] != null;
    }

    public long getStartedAt() {
        return startedAt;
    }

    /** Forget everything, so that a transfer that was already received can be read again. */
    public void reset() {
        completedIds.clear();
        id = null;
        parts = new byte[0][];
        received = 0;
    }

    private QrTransfer restore(long durationMs) throws IOException {
        long size = 0;
        for (byte[] part : parts) size += part.length;
        if (size > MAX_BYTES) throw new IOException("transfer too large");
        byte[] all = new byte[(int) size];
        int at = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, all, at, part.length);
            at += part.length;
        }
        int metadataLength = all.length < 2 ? all.length : (all[0] & 0xFF) << 8 | (all[1] & 0xFF);
        if (2 + metadataLength > all.length) throw new IOException("metadata incomplete");
        Metadata metadata;
        try {
            metadata = new Gson().fromJson(
                    new String(all, 2, metadataLength, StandardCharsets.UTF_8), Metadata.class);
        } catch (JsonParseException e) {
            throw new IOException("metadata unreadable", e);
        }
        if (metadata == null) throw new IOException("metadata missing");
        InputStream content = new ByteArrayInputStream(all, 2 + metadataLength, all.length - 2 - metadataLength);
        byte[] data = readAll(metadata.compressed != 0 ? new GZIPInputStream(content) : content);
        String type = metadata.type == null || metadata.type.isEmpty() ? "application/octet-stream" : metadata.type;
        boolean isText = metadata.text != 0;
        return new QrTransfer(id, isText ? null : safeName(metadata.name), isText ? "text/plain" : type,
                data, metadata.size == null || metadata.size == data.length, durationMs);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int count; (count = in.read(buffer)) >= 0; ) {
            if (out.size() + count > MAX_BYTES) throw new IOException("transfer too large");
            out.write(buffer, 0, count);
        }
        return out.toByteArray();
    }

    /** The name comes from the target computer: no path, no characters a file system rejects. */
    static String safeName(String name) {
        String safe = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_").trim();
        return safe.isEmpty() || safe.equals(".") || safe.equals("..") ? "received.bin" : safe;
    }

    private static int base36(String text, int at) {
        int value = 0;
        for (int i = at; i < at + 3; i++) {
            int digit = BASE45.indexOf(text.charAt(i));
            if (digit < 0 || digit >= 36) return -1;
            value = value * 36 + digit;
        }
        return value;
    }

    /** RFC 9285, or null if the text is not valid Base45. */
    static byte[] base45(String text, int from) {
        int length = text.length() - from;
        if (length % 3 == 1) return null;
        byte[] out = new byte[length / 3 * 2 + (length % 3 == 2 ? 1 : 0)];
        int at = 0;
        for (int i = from; i < text.length(); i += 3) {
            int c = BASE45.indexOf(text.charAt(i));
            int d = BASE45.indexOf(text.charAt(i + 1));
            if (c < 0 || d < 0) return null;
            int value = c + d * 45;
            if (i + 2 < text.length()) {
                int e = BASE45.indexOf(text.charAt(i + 2));
                value += e * 2025;
                if (e < 0 || value > 0xFFFF) return null;
                out[at++] = (byte) (value >> 8);
            } else if (value > 0xFF) {
                return null;
            }
            out[at++] = (byte) value;
        }
        return out;
    }
}
