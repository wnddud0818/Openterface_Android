/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.hiddesk;

import com.openterface.AOS.serial.Ch9329Link;
import com.openterface.AOS.serial.SerialSession;

import java.io.IOException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * The serial port as the HID Desk page sees it, on top of the connection of this app.
 *
 * <p>The page stays "connected" as long as it is open. Taking the port away from the app for all
 * that time would leave no way to click into the window on the target that is to receive the
 * text. So the port is only taken while the page talks to the chip and given back after a short
 * pause; the page's countdown before a transfer is such a pause.
 */
public final class HidDeskPort {
    public interface SessionSource {
        SerialSession open() throws IOException;
    }

    /** One keyboard report of the page: the eight data bytes of the command and a pause after it. */
    public static final class Report {
        final byte[] data;
        final int waitMs;

        public Report(byte[] data, int waitMs) {
            this.data = data;
            this.waitMs = waitMs;
        }
    }

    public static final class BatchResult {
        /** Reports the chip has confirmed. The page resumes behind them. */
        public final int completed;
        public final boolean cancelled;
        /** Null unless the connection failed. */
        public final IOException failure;

        BatchResult(int completed, boolean cancelled, IOException failure) {
            this.completed = completed;
            this.cancelled = cancelled;
            this.failure = failure;
        }
    }

    /** Longer than the pauses inside a transfer (at most 100 ms). */
    static final int IDLE_MS = 500;
    /** The page waits 3000 ms for a reply. It would be lost if the port was given back before. */
    private static final int REPLY_MS = 3500;
    /** Replies to whatever the app sent last are over by then. */
    private static final int SETTLE_MS = 30;
    private static final byte[] CLOSED = new byte[0];

    private final SessionSource source;
    private final ScheduledExecutorService timer;
    private final LinkedBlockingQueue<byte[]> received = new LinkedBlockingQueue<>();
    private final SerialSession.Listener listener = new SerialSession.Listener() {
        @Override
        public void onBytes(byte[] bytes, int count) {
            received.add(java.util.Arrays.copyOf(bytes, count));
            try {
                timer.execute(HidDeskPort.this::replyArrived); // must not block the read thread
            } catch (RejectedExecutionException e) {
                // closing
            }
        }

        @Override
        public void onFailed(IOException reason) {
            // The next write reports it; a page that is only waiting is told by the fragment.
        }
    };
    private SerialSession session;
    private ScheduledFuture<?> idle;
    private boolean closed;
    private volatile boolean cancelled;

    public HidDeskPort(SessionSource source, ScheduledExecutorService timer) {
        this.source = source;
        this.timer = timer;
    }

    public synchronized void write(byte[] bytes) throws IOException, InterruptedException {
        SerialSession active = acquire();
        try {
            active.write(bytes);
        } finally {
            releaseAfter(REPLY_MS);
        }
    }

    private synchronized void replyArrived() {
        if (session != null) releaseAfter(IDLE_MS);
    }

    /** Waits for bytes from the chip. @return null once the port is closed */
    public byte[] read() throws InterruptedException {
        byte[] bytes = received.take();
        if (bytes != CLOSED) return bytes;
        received.add(CLOSED); // for the next reader
        return null;
    }

    /** Send reports one by one, each after the chip confirmed the one before. */
    public synchronized BatchResult sendBatch(Report[] reports) throws IOException, InterruptedException {
        SerialSession active = acquire();
        int completed = 0;
        try {
            Ch9329Link link = Ch9329Link.withReplies(active);
            for (Report report : reports) {
                if (cancelled || closed) break;
                link.keyboard(report.data);
                completed++;
                pause(report.waitMs);
            }
            return new BatchResult(completed, completed < reports.length, null);
        } catch (IOException e) {
            return new BatchResult(completed, false, e);
        } finally {
            active.setListener(listener);
            releaseAfter(IDLE_MS);
        }
    }

    /** Ends the running batch after the report that is on its way. */
    public void cancelBatch() {
        cancelled = true;
    }

    /** Has to be called before a batch is queued, so that a cancel is never overtaken. */
    public void prepareBatch() {
        cancelled = false;
    }

    public void close() {
        cancelled = true;
        synchronized (this) {
            closed = true;
            release();
        }
        received.add(CLOSED);
    }

    private SerialSession acquire() throws IOException, InterruptedException {
        if (closed) throw new IOException("closed");
        if (idle != null) idle.cancel(false);
        idle = null;
        if (session != null && session.isOpen()) return session;
        session = source.open();
        Thread.sleep(SETTLE_MS);
        received.clear();
        session.setListener(listener);
        return session;
    }

    private void releaseAfter(int delayMs) {
        if (idle != null) idle.cancel(false);
        idle = null;
        if (closed) return;
        idle = timer.schedule(() -> {
            synchronized (this) {
                // Cancelling comes too late if this was already waiting for the lock.
                if (idle != null && idle.getDelay(TimeUnit.MILLISECONDS) <= 0) release();
            }
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    private void release() {
        if (idle != null) idle.cancel(false);
        idle = null;
        if (session != null) session.close();
        session = null;
    }

    private void pause(int ms) throws InterruptedException {
        long end = System.nanoTime() + ms * 1_000_000L;
        for (long left; (left = end - System.nanoTime()) > 0 && !cancelled; ) {
            Thread.sleep(Math.min((left + 999_999L) / 1_000_000L, 50));
        }
    }
}
