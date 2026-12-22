/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.utils;

import android.util.Log;

import com.openterface.AOS.serial.Ch9329Link;
import com.openterface.AOS.serial.KeyReport;
import com.openterface.AOS.serial.KeyReportTransmitter;
import com.openterface.AOS.serial.UsbDeviceManager;
import com.openterface.AOS.target.KeyBoardManager;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Types text on the target computer through the CH9329. */
public final class TextHidSender {
    private static final String TAG = "OP-KB";

    public enum Result {
        COMPLETED,
        CANCELLED,
        /** Another transfer is using the serial port. */
        BUSY,
        /** The chip answers, but the target computer has not detected the keyboard. */
        TARGET_NOT_CONNECTED,
        /** Letters would arrive in the wrong case. */
        CAPS_LOCK_ON,
        /** The connection broke; part of the text may have arrived. */
        FAILED,
    }

    /** Invoked from the send thread after each typed character. */
    public interface SendProgressListener {
        void onProgress(int completed, int total);
    }

    private TextHidSender() {}

    /**
     * Send text as keystrokes. Must be called from a background thread.
     *
     * @param text     text to send, see {@link TextKeyReports} for the supported tags
     * @param fast     send as quickly as the chip confirms the keys. Without replies from the chip
     *                 fixed delays are used in any case.
     * @param cancel   polled between steps; true aborts
     * @param progress optional progress callback (invoked on caller thread)
     */
    public static Result send(String text, boolean fast, AtomicBoolean cancel, SendProgressListener progress)
            throws InterruptedException {
        if (text == null || text.isEmpty()) return Result.COMPLETED;
        UsbDeviceManager manager = KeyBoardManager.getUsbDeviceManager();
        if (manager == null) return Result.FAILED;
        if (manager.isSessionOpen()) return Result.BUSY;
        try (Ch9329Link link = new Ch9329Link(manager.openSession("text"))) {
            return send(link, text, KeyBoardManager.getCurrentKeyCodeMap(), fast, cancel, progress);
        } catch (IOException e) {
            Log.e(TAG, "Text transfer failed: " + e.getMessage(), e);
            return Result.FAILED;
        }
    }

    static Result send(Ch9329Link link, String text, Map<Object, String> keyMap, boolean fast,
                       AtomicBoolean cancel, SendProgressListener progress)
            throws IOException, InterruptedException {
        Ch9329Link.Info info = link.probe();
        if (info != null && !info.targetConnected) return Result.TARGET_NOT_CONNECTED;
        if (info != null && info.capsLock) return Result.CAPS_LOCK_ON;

        // Overlapping keys are only safe when the chip confirms each report.
        boolean confirmed = fast && link.hasReplies();
        List<KeyReport> reports = TextKeyReports.compile(text, keyMap, confirmed, fast);
        int total = TextKeyReports.countCharacters(reports);
        Log.i(TAG, "Sending " + total + " characters in " + reports.size() + " reports, replies="
                + link.hasReplies() + " fast=" + fast);
        KeyReportTransmitter transmitter = new KeyReportTransmitter(link, !confirmed, cancel,
                progress == null ? null : done -> progress.onProgress(done, total));
        return transmitter.send(reports) ? Result.COMPLETED : Result.CANCELLED;
    }
}
