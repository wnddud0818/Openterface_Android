/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.serial;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Sends key reports in order, and leaves no key pressed however the transfer ends. */
public final class KeyReportTransmitter {
    public interface ProgressListener {
        /** Called on the sending thread with the number of characters typed so far. */
        void onProgress(int characters);
    }

    // Delays for adapters without replies and for targets that miss keys at full speed.
    private static final int HOLD_MS = 15;
    private static final int GAP_MS = 20;

    private final Ch9329Link link;
    private final boolean paced;
    private final AtomicBoolean cancel;
    private final ProgressListener progress;
    private KeyReport.Ime ime = KeyReport.Ime.ENGLISH;
    private int characters;

    public KeyReportTransmitter(Ch9329Link link, boolean paced, AtomicBoolean cancel, ProgressListener progress) {
        this.link = link;
        this.paced = paced;
        this.cancel = cancel;
        this.progress = progress;
    }

    /** @return false if the transfer was cancelled */
    public boolean send(List<KeyReport> reports) throws IOException, InterruptedException {
        try {
            for (KeyReport report : reports) {
                if (cancel.get()) return false;
                link.keyboard(report.modifier, report.usage);
                if (report.ime != null) ime = report.ime;
                if (report.advance > 0) {
                    characters += report.advance;
                    if (progress != null) progress.onProgress(characters);
                }
                pause((paced ? (report.isRelease() ? GAP_MS : HOLD_MS) : 0) + report.waitMs);
            }
            return !cancel.get();
        } finally {
            restore();
        }
    }

    public int characters() {
        return characters;
    }

    private void pause(int ms) throws InterruptedException {
        long end = System.nanoTime() + ms * 1_000_000L;
        for (long left; (left = end - System.nanoTime()) > 0 && !cancel.get(); ) {
            // Round up: a hold that ends early is the kind of thing that loses keys.
            Thread.sleep(Math.min((left + 999_999L) / 1_000_000L, 50));
        }
    }

    /** Release all keys and put the IME back into English mode after an early end. */
    private void restore() {
        if (!link.isOpen()) return;
        try {
            link.keyboard(0, 0);
            if (ime == KeyReport.Ime.KOREAN) {
                // A switch may still be in progress if the transfer stopped right after it.
                Thread.sleep(KeyReport.HANGUL_SWITCH_MS);
                link.keyboard(KeyReport.HANGUL_KEY_MODIFIER, 0);
                if (paced) Thread.sleep(HOLD_MS);
                link.keyboard(0, 0);
                Thread.sleep(KeyReport.HANGUL_SWITCH_MS);
            }
        } catch (IOException e) {
            // The transfer already failed or the device is gone; the session release tries again.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
