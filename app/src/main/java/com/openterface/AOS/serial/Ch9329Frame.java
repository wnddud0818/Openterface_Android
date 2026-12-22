/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.serial;

import java.util.Arrays;

/** One CH9329 frame: {@code 57 AB <address> <command> <length> <data...> <checksum>}. */
public final class Ch9329Frame {
    public static final int CMD_GET_INFO = 0x01;
    public static final int CMD_KEYBOARD = 0x02;
    public static final int CMD_MOUSE_RELATIVE = 0x05;

    /** The chip answers {@code command | 0x80} on success and {@code command | 0xC0} on error. */
    private static final int REPLY_OK = 0x80;
    private static final int REPLY_ERROR = 0xC0;

    static final int HEAD_1 = 0x57;
    static final int HEAD_2 = 0xAB;
    static final int MAX_DATA = 64;
    /** Header, address, command, length and checksum around the data bytes. */
    static final int OVERHEAD = 6;

    public final int address;
    public final int command;
    public final byte[] data;

    Ch9329Frame(int address, int command, byte[] data) {
        this.address = address;
        this.command = command;
        this.data = data;
    }

    boolean isReplyTo(int request) {
        return command == (request | REPLY_OK) || command == (request | REPLY_ERROR);
    }

    boolean isError() {
        return (command & REPLY_ERROR) == REPLY_ERROR;
    }

    /** Encode a request for address 0, the only address this app uses. */
    public static byte[] encode(int command, byte... data) {
        if (data.length > MAX_DATA) throw new IllegalArgumentException("CH9329 data too long: " + data.length);
        byte[] frame = new byte[data.length + OVERHEAD];
        frame[0] = (byte) HEAD_1;
        frame[1] = (byte) HEAD_2;
        frame[3] = (byte) command;
        frame[4] = (byte) data.length;
        System.arraycopy(data, 0, frame, 5, data.length);
        frame[frame.length - 1] = (byte) checksum(frame, frame.length - 1);
        return frame;
    }

    /** A keyboard report with one modifier byte and at most one key; 0/0 releases everything. */
    public static byte[] keyboard(int modifier, int usage) {
        return encode(CMD_KEYBOARD, (byte) modifier, (byte) 0, (byte) usage,
                (byte) 0, (byte) 0, (byte) 0, (byte) 0, (byte) 0);
    }

    /** A relative mouse report without movement and with every button released. */
    public static byte[] mouseRelease() {
        return encode(CMD_MOUSE_RELATIVE, (byte) 1, (byte) 0, (byte) 0, (byte) 0, (byte) 0);
    }

    static int checksum(byte[] bytes, int length) {
        int sum = 0;
        for (int i = 0; i < length; i++) sum += bytes[i] & 0xFF;
        return sum & 0xFF;
    }

    @Override
    public String toString() {
        return "Ch9329Frame{command=0x" + Integer.toHexString(command) + ", data=" + Arrays.toString(data) + "}";
    }
}
