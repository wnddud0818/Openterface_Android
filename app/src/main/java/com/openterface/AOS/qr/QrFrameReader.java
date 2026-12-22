/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.qr;

import android.util.Log;

import com.openterface.AOS.video.Luminance;
import com.openterface.AOS.video.VideoFrameHub;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Reads QR codes from the captured video on its own thread, skipping frames while it is busy. */
public final class QrFrameReader implements VideoFrameHub.Tap {
    public interface Listener {
        /** Called on the reader thread for every picture that was examined. */
        void onCodes(List<String> texts);
    }

    private static final String TAG = "OP-QR";

    private final QrDecoder decoder;
    private final Listener listener;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(task -> new Thread(task, "QrReader"));
    private final AtomicBoolean busy = new AtomicBoolean();
    private final Luminance picture = new Luminance();

    public QrFrameReader(QrDecoder decoder, Listener listener) {
        this.decoder = decoder;
        this.listener = listener;
    }

    @Override
    public void onFrame(ByteBuffer frame, int pixelFormat, int width, int height) {
        if (!busy.compareAndSet(false, true)) return;
        if (!picture.copyFrom(frame, pixelFormat, width, height)) {
            busy.set(false);
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    listener.onCodes(decoder.decode(picture));
                } catch (RuntimeException e) {
                    Log.e(TAG, "Could not examine a frame", e);
                } finally {
                    busy.set(false);
                }
            });
        } catch (RejectedExecutionException e) {
            busy.set(false); // closed meanwhile
        }
    }

    public void close() {
        executor.shutdown();
    }
}
