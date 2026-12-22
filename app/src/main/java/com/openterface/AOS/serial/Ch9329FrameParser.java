/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.serial;

import java.util.Arrays;

/**
 * Rebuilds CH9329 frames from a serial byte stream. USB delivers the bytes in arbitrary pieces:
 * a frame may be split over several reads and one read may hold several frames.
 */
public final class Ch9329FrameParser {
    public interface Listener {
        void onFrame(Ch9329Frame frame);
    }

    private final Listener listener;
    private final byte[] input = new byte[Ch9329Frame.MAX_DATA + Ch9329Frame.OVERHEAD];
    private int length;

    public Ch9329FrameParser(Listener listener) {
        this.listener = listener;
    }

    public void push(byte[] bytes, int count) {
        for (int i = 0; i < count; i++) {
            input[length++] = bytes[i];
            parse();
        }
    }

    private void parse() {
        while (length >= 2) {
            if ((input[0] & 0xFF) != Ch9329Frame.HEAD_1 || (input[1] & 0xFF) != Ch9329Frame.HEAD_2) {
                discard(1);
                continue;
            }
            if (length < 5) return;
            int dataLength = input[4] & 0xFF;
            if (dataLength > Ch9329Frame.MAX_DATA) {
                discard(1);
                continue;
            }
            int size = dataLength + Ch9329Frame.OVERHEAD;
            if (length < size) return;
            if (Ch9329Frame.checksum(input, size - 1) != (input[size - 1] & 0xFF)) {
                discard(1);
                continue;
            }
            Ch9329Frame frame = new Ch9329Frame(input[2] & 0xFF, input[3] & 0xFF,
                    Arrays.copyOfRange(input, 5, size - 1));
            discard(size);
            listener.onFrame(frame);
        }
    }

    private void discard(int count) {
        System.arraycopy(input, count, input, 0, length - count);
        length -= count;
    }
}
