package com.openterface.AOS.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.openterface.AOS.serial.Ch9329Frame;
import com.openterface.AOS.serial.Ch9329Link;
import com.openterface.AOS.serial.FakeCh9329;
import com.openterface.AOS.target.CH9329MSKBMap;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** The whole way from text to what the target computer shows. */
public class TextHidSenderTest {
    private final FakeCh9329 chip = new FakeCh9329();
    private final List<String> progress = new ArrayList<>();

    private TextHidSender.Result send(String text, boolean fast) throws Exception {
        return TextHidSender.send(new Ch9329Link(chip.session), text, CH9329MSKBMap.getKeyCodeMap(), true, fast,
                new AtomicBoolean(), (completed, total) -> progress.add(completed + "/" + total));
    }

    private String shown() {
        FakeKoreanPc pc = new FakeKoreanPc();
        for (Ch9329Frame frame : chip.received) {
            if (frame.command == Ch9329Frame.CMD_KEYBOARD) pc.report(frame.data[0] & 0xFF, frame.data[2] & 0xFF);
        }
        assertTrue(pc.nothingPressed());
        assertFalse(pc.korean);
        return pc.text();
    }

    private int keyboardReports() {
        int count = 0;
        for (Ch9329Frame frame : chip.received) if (frame.command == Ch9329Frame.CMD_KEYBOARD) count++;
        return count;
    }

    @Test
    public void typesTextInEveryMode() throws Exception {
        String text = "Hi 안녕 ㅋㅋ!\nbb";
        assertEquals(TextHidSender.Result.COMPLETED, send(text, true));
        assertEquals(text, shown());
        assertEquals("12/12", progress.get(progress.size() - 1));
        int fast = keyboardReports();

        chip.received.clear();
        assertEquals(TextHidSender.Result.COMPLETED, send(text, false));
        assertEquals(text, shown());
        assertTrue(keyboardReports() > fast);

        chip.received.clear();
        chip.answers = false;
        assertEquals(TextHidSender.Result.COMPLETED, send(text, true));
        assertEquals(text, shown());
    }

    @Test
    public void doesNotTypeWhenItWouldGoWrong() throws Exception {
        chip.capsLock = true;
        assertEquals(TextHidSender.Result.CAPS_LOCK_ON, send("abc", true));
        chip.targetConnected = false;
        assertEquals(TextHidSender.Result.TARGET_NOT_CONNECTED, send("abc", true));
        assertEquals(0, keyboardReports());
    }
}
