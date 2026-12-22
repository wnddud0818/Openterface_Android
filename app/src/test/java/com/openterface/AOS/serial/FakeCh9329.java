package com.openterface.AOS.serial;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Transport of a {@link SerialSession} that behaves like a CH9329 answering on another thread. */
public class FakeCh9329 implements SerialSession.Transport {
    /** Every frame received from the app, in order. */
    public final List<Ch9329Frame> received = new ArrayList<>();
    public boolean answers = true;
    public boolean capsLock;
    public boolean targetConnected = true;
    /** Refuse the n-th keyboard report (1-based); 0 accepts all. */
    public int rejectReport;
    /** Never answer the n-th keyboard report (1-based). */
    public int swallowReport;
    public volatile int replyDelayMs;
    /** Reply bytes are delivered in pieces of this size. */
    public int pieceSize = 3;
    /** Bytes that arrive before the next reply, such as the reply to an earlier command. */
    public byte[] strayBytes;
    public volatile boolean released;
    public volatile SerialSession session = new SerialSession("test", this);

    private final ExecutorService serial = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "fake-ch9329");
        t.setDaemon(true);
        return t;
    });
    private int keyboardReports;

    /** Hand out the port again after it was released. */
    public SerialSession reopen() {
        released = false;
        session = new SerialSession("test", this);
        return session;
    }

    @Override
    public synchronized void write(SerialSession owner, byte[] bytes) throws IOException {
        List<Ch9329Frame> frames = new ArrayList<>();
        new Ch9329FrameParser(frames::add).push(bytes, bytes.length);
        if (frames.size() != 1) throw new IOException("malformed frame");
        Ch9329Frame frame = frames.get(0);
        received.add(frame);
        byte[] reply = answers ? answer(frame) : null;
        if (reply == null) return;
        if (strayBytes != null) {
            deliver(strayBytes);
            strayBytes = null;
        }
        deliver(reply);
    }

    private byte[] answer(Ch9329Frame frame) {
        switch (frame.command) {
            case Ch9329Frame.CMD_GET_INFO:
                return Ch9329Frame.encode(0x81, (byte) 0x31, (byte) (targetConnected ? 1 : 0),
                        (byte) (capsLock ? 2 : 0), (byte) 0, (byte) 0, (byte) 0, (byte) 0, (byte) 0);
            case Ch9329Frame.CMD_KEYBOARD:
                keyboardReports++;
                if (keyboardReports == swallowReport) return null;
                if (keyboardReports == rejectReport) return Ch9329Frame.encode(0xC2, (byte) 0xE5);
                return Ch9329Frame.encode(0x82, (byte) 0);
            default:
                return Ch9329Frame.encode(frame.command | 0x80, (byte) 0);
        }
    }

    private void deliver(byte[] bytes) {
        serial.execute(() -> {
            try {
                Thread.sleep(replyDelayMs);
            } catch (InterruptedException e) {
                return;
            }
            for (int at = 0; at < bytes.length; at += pieceSize) {
                int count = Math.min(pieceSize, bytes.length - at);
                byte[] piece = new byte[count];
                System.arraycopy(bytes, at, piece, 0, count);
                session.deliver(piece, count);
            }
        });
    }

    @Override
    public void release(SerialSession owner) {
        released = true;
    }
}
