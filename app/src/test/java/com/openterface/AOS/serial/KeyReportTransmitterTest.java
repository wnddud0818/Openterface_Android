package com.openterface.AOS.serial;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.openterface.AOS.target.CH9329MSKBMap;
import com.openterface.AOS.utils.TextKeyReports;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public class KeyReportTransmitterTest {
    private final FakeCh9329 chip = new FakeCh9329();
    private final Ch9329Link link = new Ch9329Link(chip.session);
    private final AtomicBoolean cancel = new AtomicBoolean();
    private final List<Integer> progress = new ArrayList<>();

    private KeyReportTransmitter transmitter(boolean paced) {
        return new KeyReportTransmitter(link, paced, cancel, progress::add);
    }

    private static List<KeyReport> reports(String text, boolean overlap) {
        return TextKeyReports.compile(text, CH9329MSKBMap.getKeyCodeMap(), overlap, true);
    }

    private List<String> keyboard() {
        List<String> keys = new ArrayList<>();
        for (Ch9329Frame frame : chip.received) {
            if (frame.command == Ch9329Frame.CMD_KEYBOARD) keys.add(frame.data[0] + ":" + frame.data[2]);
        }
        return keys;
    }

    @Test
    public void sendsEveryReportOnceAndEndsReleased() throws Exception {
        link.probe();
        List<KeyReport> reports = reports("abba", true);
        assertTrue(transmitter(false).send(reports));
        List<String> expected = new ArrayList<>();
        for (KeyReport report : reports) expected.add(report.modifier + ":" + report.usage);
        expected.add("0:0");
        assertEquals(expected, keyboard());
        assertEquals(java.util.Arrays.asList(1, 2, 3, 4), progress);
    }

    @Test
    public void cancelInsideHangulReturnsToEnglish() throws Exception {
        link.probe();
        KeyReportTransmitter transmitter = new KeyReportTransmitter(link, false, cancel, done -> {
            if (done == 1) cancel.set(true);
        });
        assertFalse(transmitter.send(reports("가나다", true)));
        assertEquals(1, transmitter.characters());
        List<String> keys = keyboard();
        // ㄴ was never typed; the last reports release the key and press the Hangul key once more.
        assertFalse(keys.contains("0:" + 0x16));
        int size = keys.size();
        assertEquals(java.util.Arrays.asList("0:0", "64:0", "0:0"), keys.subList(size - 3, size));
    }

    @Test
    public void stopsAtTheFirstRejectedReport() throws Exception {
        link.probe();
        chip.rejectReport = 2;
        KeyReportTransmitter transmitter = transmitter(false);
        try {
            transmitter.send(reports("abc", true));
            fail("expected a rejection");
        } catch (IOException expected) {
            assertEquals(1, transmitter.characters());
        }
        List<String> keys = keyboard();
        assertFalse(keys.contains("0:6"));
        assertEquals("0:0", keys.get(keys.size() - 1));
    }

    @Test
    public void worksWithoutReplies() throws Exception {
        chip.answers = false;
        link.probe();
        long start = System.nanoTime();
        assertTrue(transmitter(true).send(reports("ab", false)));
        assertTrue("keys are held long enough", (System.nanoTime() - start) / 1_000_000 >= 2 * 35);
        assertEquals(java.util.Arrays.asList("0:4", "0:0", "0:5", "0:0", "0:0"), keyboard());
    }
}
