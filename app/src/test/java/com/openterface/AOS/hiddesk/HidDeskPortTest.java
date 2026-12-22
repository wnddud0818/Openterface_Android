package com.openterface.AOS.hiddesk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.openterface.AOS.serial.Ch9329Frame;
import com.openterface.AOS.serial.FakeCh9329;

import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

public class HidDeskPortTest {
    private final FakeCh9329 chip = new FakeCh9329();
    private final AtomicInteger sessions = new AtomicInteger();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private final HidDeskPort port = new HidDeskPort(() -> {
        sessions.incrementAndGet();
        return chip.reopen();
    }, timer);

    @After
    public void tearDown() {
        port.close();
        timer.shutdownNow();
    }

    private static HidDeskPort.Report[] reports(int count, int waitMs) {
        HidDeskPort.Report[] reports = new HidDeskPort.Report[count];
        for (int i = 0; i < count; i++) {
            reports[i] = new HidDeskPort.Report(new byte[] {0, 0, (byte) (4 + i), 0, 0, 0, 0, 0}, waitMs);
        }
        return reports;
    }

    private byte[] readBytes(int count) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (out.size() < count) out.write(port.read());
        return out.toByteArray();
    }

    @Test
    public void passesBytesBothWays() throws Exception {
        port.write(Ch9329Frame.encode(Ch9329Frame.CMD_GET_INFO));
        byte[] reply = readBytes(14);
        assertEquals((byte) 0x81, reply[3]);
        assertEquals(1, reply[6]);
    }

    @Test
    public void portIsGivenBackBetweenTransfers() throws Exception {
        port.write(Ch9329Frame.keyboard(0, 4));
        port.write(Ch9329Frame.keyboard(0, 0));
        assertEquals("one session for consecutive commands", 1, sessions.get());
        assertFalse(chip.released);
        Thread.sleep(HidDeskPort.IDLE_MS + 300);
        assertTrue(chip.released);
        port.write(Ch9329Frame.keyboard(0, 5));
        assertEquals(2, sessions.get());
        assertFalse(chip.released);
    }

    @Test
    public void slowReplyIsNotLost() throws Exception {
        chip.replyDelayMs = HidDeskPort.IDLE_MS + 400;
        port.write(Ch9329Frame.encode(Ch9329Frame.CMD_GET_INFO));
        assertEquals((byte) 0x81, readBytes(14)[3]);
        assertFalse(chip.released);
        Thread.sleep(HidDeskPort.IDLE_MS + 300);
        assertTrue("given back after the reply", chip.released);
    }

    @Test
    public void batchKeepsThePortWhilePausing() throws Exception {
        port.prepareBatch();
        HidDeskPort.BatchResult result = port.sendBatch(reports(8, 100));
        assertEquals(8, result.completed);
        assertFalse(result.cancelled);
        assertNull(result.failure);
        assertEquals(1, sessions.get());
        // Replies to the batch are not passed to the page, later ones are.
        port.write(Ch9329Frame.encode(Ch9329Frame.CMD_GET_INFO));
        assertEquals((byte) 0x81, readBytes(14)[3]);
    }

    @Test
    public void cancelStopsBetweenReports() throws Exception {
        port.prepareBatch();
        timer.execute(() -> {
            try {
                Thread.sleep(120);
            } catch (InterruptedException ignored) {
                return;
            }
            port.cancelBatch();
        });
        HidDeskPort.BatchResult result = port.sendBatch(reports(32, 50));
        assertTrue(result.cancelled);
        assertTrue("completed " + result.completed, result.completed > 0 && result.completed < 10);
        assertEquals(result.completed, chip.received.size());

        port.prepareBatch();
        assertEquals(2, port.sendBatch(reports(2, 0)).completed);
    }

    @Test
    public void failureTellsHowMuchArrived() throws Exception {
        chip.rejectReport = 3;
        port.prepareBatch();
        HidDeskPort.BatchResult result = port.sendBatch(reports(5, 0));
        assertEquals(2, result.completed);
        assertNotNull(result.failure);
        assertEquals(3, chip.received.size());
    }

    @Test
    public void closingEndsAWaitingRead() throws Exception {
        port.write(Ch9329Frame.keyboard(0, 0));
        readBytes(7);
        timer.execute(port::close);
        assertNull(port.read());
        assertNull(port.read());
        assertTrue(chip.released);
    }
}
