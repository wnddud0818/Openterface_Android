/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.video;

import com.openterface.AOS.ICameraHelper;
import com.serenegiant.usb.IFrameCallback;
import com.serenegiant.usb.Size;
import com.serenegiant.usb.UVCCamera;

import java.nio.ByteBuffer;

/**
 * Shares the one frame callback of the camera between the running server (VNC or WebRTC) and a
 * tap that looks at the picture, such as the QR receiver. The server chooses the pixel format; a
 * tap has to take the frames as they come. Used on the main thread.
 */
public final class VideoFrameHub {
    public interface Tap {
        /**
         * Called on the capture thread. The buffer is only valid during the call.
         *
         * @param pixelFormat {@link UVCCamera#PIXEL_FORMAT_NV12} or {@link UVCCamera#PIXEL_FORMAT_RGBX}
         */
        void onFrame(ByteBuffer frame, int pixelFormat, int width, int height);
    }

    private ICameraHelper camera;
    private IFrameCallback server;
    private int serverFormat;
    private Tap tap;
    private volatile int width;
    private volatile int height;

    /** The camera has opened. Whatever was registered before starts receiving frames. */
    public void attach(ICameraHelper camera) {
        this.camera = camera;
        Size size = camera.getPreviewSize();
        if (size != null) setFrameSize(size.width, size.height);
        if (server != null || tap != null) apply();
    }

    public void detach() {
        if (camera != null) camera.setFrameCallback(null, 0);
        camera = null;
    }

    public boolean isAttached() {
        return camera != null;
    }

    public void setFrameSize(int width, int height) {
        this.width = width;
        this.height = height;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    /** @param callback null to stop */
    public void setServer(IFrameCallback callback, int pixelFormat) {
        server = callback;
        serverFormat = pixelFormat;
        apply();
    }

    /** @param tap null to stop */
    public void setTap(Tap tap) {
        this.tap = tap;
        apply();
    }

    private void apply() {
        if (camera == null) return;
        final IFrameCallback currentServer = server;
        final Tap currentTap = tap;
        if (currentServer == null && currentTap == null) {
            camera.setFrameCallback(null, 0);
            return;
        }
        if (currentTap == null) {
            camera.setFrameCallback(currentServer, serverFormat);
            return;
        }
        final int format = currentServer != null ? serverFormat : UVCCamera.PIXEL_FORMAT_NV12;
        camera.setFrameCallback(frame -> {
            currentTap.onFrame(frame.duplicate(), format, width, height);
            if (currentServer != null) currentServer.onFrame(frame);
        }, format);
    }
}
