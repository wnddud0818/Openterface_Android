/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.serial;

import java.io.Closeable;
import java.io.IOException;

/**
 * Exclusive use of the serial port, handed out by {@link UsbDeviceManager#openSession(String)}.
 *
 * <p>While a session is open every other writer (touch mouse, on-screen keyboard, VNC and WebRTC
 * clients) is ignored. A long text or file transfer would otherwise get foreign key reports in
 * the middle, and their replies could not be told apart from its own.
 */
public final class SerialSession implements Closeable {
    /** Called on the serial read thread; implementations must not block. */
    public interface Listener {
        void onBytes(byte[] bytes, int count);

        /** The port is gone. No more bytes will arrive and writes fail with the same reason. */
        void onFailed(IOException reason);
    }

    interface Transport {
        void write(SerialSession session, byte[] bytes) throws IOException;

        void release(SerialSession session);
    }

    public final String owner;
    private final Transport transport;
    private Listener listener;
    private IOException failure;
    private boolean closed;

    SerialSession(String owner, Transport transport) {
        this.owner = owner;
        this.transport = transport;
    }

    public void setListener(Listener listener) {
        IOException reason;
        synchronized (this) {
            this.listener = listener;
            reason = failure;
        }
        if (reason != null && listener != null) listener.onFailed(reason);
    }

    public void write(byte[] bytes) throws IOException {
        synchronized (this) {
            if (failure != null) throw new IOException(failure.getMessage(), failure);
            if (closed) throw new IOException("Serial session closed");
        }
        transport.write(this, bytes);
    }

    public synchronized boolean isOpen() {
        return !closed && failure == null;
    }

    void deliver(byte[] bytes, int count) {
        Listener target;
        synchronized (this) {
            target = closed || failure != null ? null : listener;
        }
        if (target != null) target.onBytes(bytes, count);
    }

    void fail(IOException reason) {
        Listener target;
        synchronized (this) {
            if (closed || failure != null) return;
            failure = reason;
            target = listener;
        }
        if (target != null) target.onFailed(reason);
    }

    /** Give the port back to the other writers. Held keys and mouse buttons are released first. */
    @Override
    public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
        }
        transport.release(this);
    }
}
