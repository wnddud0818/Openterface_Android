/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.video;

import com.serenegiant.usb.UVCCamera;

import java.nio.ByteBuffer;

/** Brightness of a camera frame, one byte per pixel. Rows are padded to a multiple of 16. */
public final class Luminance {
    public byte[] pixels = new byte[0];
    public int stride;
    public int width;
    public int height;

    /** @return false if the buffer does not hold a frame of this size, e.g. during a format change */
    public boolean copyFrom(ByteBuffer frame, int pixelFormat, int width, int height) {
        if (width <= 0 || height <= 0) return false;
        frame.rewind();
        int stride = (width + 15) & ~15;
        int size = stride * height;
        if (pixelFormat == UVCCamera.PIXEL_FORMAT_NV12) {
            // The brightness plane comes first and has the same padding, see UVCPreview.cpp.
            if (frame.remaining() != size + stride * ((height + 1) / 2)) return false;
            allocate(size);
            frame.get(pixels, 0, size);
        } else if (pixelFormat == UVCCamera.PIXEL_FORMAT_RGBX) {
            if (frame.remaining() != width * height * 4) return false;
            allocate(size);
            byte[] row = new byte[width * 4];
            for (int y = 0; y < height; y++) {
                frame.get(row);
                int out = y * stride;
                for (int x = 0; x < row.length; x += 4) {
                    pixels[out++] = (byte) (((row[x] & 0xFF) + 2 * (row[x + 1] & 0xFF) + (row[x + 2] & 0xFF)) >> 2);
                }
            }
        } else {
            return false;
        }
        this.stride = stride;
        this.width = width;
        this.height = height;
        return true;
    }

    private void allocate(int size) {
        if (pixels.length != size) pixels = new byte[size];
    }
}
