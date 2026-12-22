/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.serial;

import java.io.Closeable;
import java.io.IOException;

/**
 * Request/reply access to the CH9329 on top of a {@link SerialSession}.
 *
 * <p>The chip answers every command. Waiting for that answer paces the transfer to what the chip
 * can take and tells exactly how much arrived, which fixed delays cannot do. Some adapters never
 * return anything (Mini-KVM v2 has only been used as write-only so far); {@link #probe()} finds
 * out and {@link #hasReplies()} lets the caller fall back to fixed delays.
 *
 * <p>Not thread safe: one thread issues the commands.
 */
public final class Ch9329Link implements Closeable {
    /** Thrown when the chip answered, but refused the command. */
    public static final class RejectedException extends IOException {
        RejectedException(String message) {
            super(message);
        }
    }

    public static final class Info {
        /** The target computer has enumerated the keyboard/mouse. */
        public final boolean targetConnected;
        public final boolean numLock;
        public final boolean capsLock;

        Info(byte[] data) {
            targetConnected = data[1] == 1;
            numLock = (data[2] & 1) != 0;
            capsLock = (data[2] & 2) != 0;
        }
    }

    static final int REPLY_TIMEOUT_MS = 1200;
    private static final int PROBE_TIMEOUT_MS = 400;
    private static final int PROBE_ATTEMPTS = 2;

    private final SerialSession session;
    private final Object lock = new Object();
    private int pendingCommand = -1;
    private Ch9329Frame reply;
    private IOException failure;
    private boolean replies;
    private Info info;

    public Ch9329Link(SerialSession session) {
        this.session = session;
        Ch9329FrameParser parser = new Ch9329FrameParser(this::onFrame);
        session.setListener(new SerialSession.Listener() {
            @Override
            public void onBytes(byte[] bytes, int count) {
                parser.push(bytes, count);
            }

            @Override
            public void onFailed(IOException reason) {
                synchronized (lock) {
                    failure = reason;
                    lock.notifyAll();
                }
            }
        });
    }

    /** A link for a chip that is known to answer, without asking it again. */
    public static Ch9329Link withReplies(SerialSession session) {
        Ch9329Link link = new Ch9329Link(session);
        link.replies = true;
        return link;
    }

    private void onFrame(Ch9329Frame frame) {
        synchronized (lock) {
            // Anything else is a late reply to a command sent before this session.
            if (pendingCommand < 0 || !frame.isReplyTo(pendingCommand)) return;
            pendingCommand = -1;
            reply = frame;
            lock.notifyAll();
        }
    }

    /**
     * Ask the chip for its state. Commands are handled in order, so its answer also proves that
     * replies to older commands have been read and cannot be mistaken for ours.
     *
     * @return null if the adapter does not return replies
     */
    public Info probe() throws IOException, InterruptedException {
        for (int attempt = 0; attempt < PROBE_ATTEMPTS && !replies; attempt++) {
            Ch9329Frame frame = exchange(Ch9329Frame.CMD_GET_INFO, new byte[0], PROBE_TIMEOUT_MS);
            if (frame != null && !frame.isError() && frame.data.length >= 3) {
                info = new Info(frame.data);
                replies = true;
            }
        }
        return info;
    }

    public boolean hasReplies() {
        return replies;
    }

    /**
     * Send one keyboard report. With replies available this returns once the chip accepted it. A
     * report is never repeated: after a timeout nobody knows whether the key was typed.
     */
    public void keyboard(int modifier, int usage) throws IOException, InterruptedException {
        keyboard(new byte[] {(byte) modifier, 0, (byte) usage, 0, 0, 0, 0, 0});
    }

    /** @param report modifiers, a zero byte and up to six keys */
    public void keyboard(byte[] report) throws IOException, InterruptedException {
        if (!replies) {
            session.write(Ch9329Frame.encode(Ch9329Frame.CMD_KEYBOARD, report));
            return;
        }
        Ch9329Frame frame = exchange(Ch9329Frame.CMD_KEYBOARD, report, REPLY_TIMEOUT_MS);
        if (frame == null) throw new IOException("CH9329 did not answer in time");
        if (frame.isError() || frame.data.length != 1 || frame.data[0] != 0) {
            throw new RejectedException("CH9329 rejected the key report: " + frame);
        }
    }

    public boolean isOpen() {
        return session.isOpen();
    }

    /** @return the reply, or null when none arrived in time */
    private Ch9329Frame exchange(int command, byte[] data, int timeoutMs) throws IOException, InterruptedException {
        synchronized (lock) {
            if (failure != null) throw new IOException(failure.getMessage(), failure);
            reply = null;
            pendingCommand = command;
        }
        try {
            session.write(Ch9329Frame.encode(command, data));
            long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
            synchronized (lock) {
                while (reply == null && failure == null) {
                    long left = deadline - System.nanoTime();
                    if (left <= 0) return null;
                    lock.wait(Math.max(1, left / 1_000_000L));
                }
                if (reply != null) return reply;
                throw new IOException(failure.getMessage(), failure);
            }
        } finally {
            synchronized (lock) {
                pendingCommand = -1;
            }
        }
    }

    @Override
    public void close() {
        session.close();
    }
}
