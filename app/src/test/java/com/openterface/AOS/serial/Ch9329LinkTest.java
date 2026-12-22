package com.openterface.AOS.serial;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class Ch9329LinkTest {
    private final FakeCh9329 chip = new FakeCh9329();
    private final Ch9329Link link = new Ch9329Link(chip.session);

    @Test
    public void keyboardFrameMatchesTheOneThatIsSentToday() {
        assertArrayEquals(CH9329Function.hexStringToByteArray("57AB00020800000000000000000C"),
                Ch9329Frame.keyboard(0, 0));
        assertArrayEquals(CH9329Function.hexStringToByteArray("57AB000208020004000000000012"),
                Ch9329Frame.keyboard(2, 4));
    }

    @Test
    public void parserHandlesNoiseSplitAndJoinedFrames() {
        byte[] first = Ch9329Frame.encode(0x82, (byte) 0);
        byte[] damaged = Ch9329Frame.encode(0x82, (byte) 0);
        damaged[damaged.length - 1]++;
        byte[] second = Ch9329Frame.encode(0x81, (byte) 0x57, (byte) 0xAB, (byte) 1);
        byte[] stream = new byte[2 + first.length + damaged.length + second.length];
        stream[0] = 0x57;
        stream[1] = 0x11;
        System.arraycopy(first, 0, stream, 2, first.length);
        System.arraycopy(damaged, 0, stream, 2 + first.length, damaged.length);
        System.arraycopy(second, 0, stream, 2 + first.length + damaged.length, second.length);
        for (int piece = 1; piece <= stream.length; piece++) {
            List<Ch9329Frame> frames = new ArrayList<>();
            Ch9329FrameParser parser = new Ch9329FrameParser(frames::add);
            for (int at = 0; at < stream.length; at += piece) {
                byte[] part = java.util.Arrays.copyOfRange(stream, at, Math.min(stream.length, at + piece));
                parser.push(part, part.length);
            }
            assertEquals("piece size " + piece, 2, frames.size());
            assertEquals(0x82, frames.get(0).command);
            assertArrayEquals(new byte[] {0x57, (byte) 0xAB, 1}, frames.get(1).data);
        }
    }

    @Test
    public void probeReportsTheStateOfTheTarget() throws Exception {
        chip.capsLock = true;
        Ch9329Link.Info info = link.probe();
        assertTrue(link.hasReplies());
        assertTrue(info.targetConnected);
        assertTrue(info.capsLock);
        assertFalse(info.numLock);
    }

    @Test
    public void lateReplyToAnOlderCommandIsNotTakenForOurs() throws Exception {
        chip.strayBytes = Ch9329Frame.encode(0xC2, (byte) 0xE5);
        link.probe();
        link.keyboard(0, 4);
        assertEquals(2, chip.received.size());
    }

    @Test
    public void silentAdapterFallsBackToWritingWithoutReplies() throws Exception {
        chip.answers = false;
        assertNull(link.probe());
        assertFalse(link.hasReplies());
        link.keyboard(0, 4);
        assertEquals(Ch9329Frame.CMD_KEYBOARD, chip.received.get(chip.received.size() - 1).command);
    }

    @Test
    public void missingReplyFailsWithoutRepeatingTheKey() throws Exception {
        link.probe();
        chip.swallowReport = 1;
        int before = chip.received.size();
        try {
            link.keyboard(0, 4);
            fail("expected a timeout");
        } catch (IOException expected) {
            assertEquals(before + 1, chip.received.size());
        }
    }

    @Test
    public void rejectedReportIsReported() throws Exception {
        link.probe();
        chip.rejectReport = 1;
        try {
            link.keyboard(0, 4);
            fail("expected a rejection");
        } catch (Ch9329Link.RejectedException expected) {
            assertTrue(link.isOpen());
        }
    }

    @Test
    public void disconnectWakesUpAWaitingCommand() throws Exception {
        link.probe();
        chip.swallowReport = 1;
        new Thread(() -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException ignored) {
                return;
            }
            chip.session.fail(new IOException("unplugged"));
        }).start();
        long start = System.nanoTime();
        try {
            link.keyboard(0, 4);
            fail("expected a failure");
        } catch (IOException expected) {
            assertEquals("unplugged", expected.getMessage());
        }
        assertTrue((System.nanoTime() - start) / 1_000_000 < Ch9329Link.REPLY_TIMEOUT_MS);
        assertFalse(link.isOpen());
    }
}
