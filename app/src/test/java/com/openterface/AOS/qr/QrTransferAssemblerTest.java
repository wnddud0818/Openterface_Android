package com.openterface.AOS.qr;

import static com.openterface.AOS.qr.QrTransferAssembler.Outcome.ADDED;
import static com.openterface.AOS.qr.QrTransferAssembler.Outcome.COMPLETED;
import static com.openterface.AOS.qr.QrTransferAssembler.Outcome.IGNORED;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** The frames in test/resources/qr were recorded from qr-send.html. */
public class QrTransferAssemblerTest {
    private final QrTransferAssembler assembler = new QrTransferAssembler();

    static byte[] resource(String name) throws IOException {
        try (InputStream in = QrTransferAssemblerTest.class.getResourceAsStream("/qr/" + name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int count; (count = in.read(buffer)) >= 0; ) out.write(buffer, 0, count);
            return out.toByteArray();
        }
    }

    private static List<String> frames(String name) throws IOException {
        return new ArrayList<>(Arrays.asList(new String(resource(name), StandardCharsets.US_ASCII).split("\n")));
    }

    private static String frame(String id, int index, int total, byte[] data) {
        String digits = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:";
        StringBuilder text = new StringBuilder("QX" + id);
        for (int value : new int[] {index, total}) {
            text.append(digits.charAt(value / 1296)).append(digits.charAt(value / 36 % 36)).append(digits.charAt(value % 36));
        }
        for (int i = 0; i < data.length; i += 2) {
            boolean pair = i + 1 < data.length;
            int value = pair ? (data[i] & 0xFF) << 8 | (data[i + 1] & 0xFF) : data[i] & 0xFF;
            text.append(digits.charAt(value % 45)).append(digits.charAt(value / 45 % 45));
            if (pair) text.append(digits.charAt(value / 2025));
        }
        return text.toString();
    }

    private static byte[] payload(String metadata, byte[] content) {
        byte[] json = metadata.getBytes(StandardCharsets.UTF_8);
        byte[] all = new byte[2 + json.length + content.length];
        all[0] = (byte) (json.length >> 8);
        all[1] = (byte) json.length;
        System.arraycopy(json, 0, all, 2, json.length);
        System.arraycopy(content, 0, all, 2 + json.length, content.length);
        return all;
    }

    @Test
    public void restoresCompressedText() throws Exception {
        List<String> frames = frames("text-frames.txt");
        for (int i = 0; i < frames.size(); i++) {
            assertEquals(i < frames.size() - 1 ? ADDED : COMPLETED, assembler.accept(frames.get(i), 100 * i));
        }
        QrTransfer transfer = assembler.getTransfer();
        assertTrue(transfer.isText());
        assertTrue(transfer.sizeMatches);
        assertEquals(new String(resource("text.txt"), StandardCharsets.UTF_8), transfer.text());
        assertEquals(100 * (frames.size() - 1), transfer.durationMs);
    }

    @Test
    public void restoresAFileFromFramesInAnyOrder() throws Exception {
        List<String> frames = frames("file-frames.txt");
        frames.addAll(new ArrayList<>(frames));
        Collections.shuffle(frames, new Random(3));
        int completed = 0;
        for (String frame : frames) if (assembler.accept(frame, 0) == COMPLETED) completed++;
        assertEquals("repeated frames do not complete it again", 1, completed);
        QrTransfer transfer = assembler.getTransfer();
        assertFalse(transfer.isText());
        assertEquals("보고서 1.bin", transfer.name);
        assertArrayEquals(resource("file.bin"), transfer.data);
    }

    @Test
    public void reportsMissingFrames() throws Exception {
        List<String> frames = frames("file-frames.txt");
        assembler.accept(frames.get(2), 0);
        assembler.accept(frames.get(0), 0);
        assertEquals(frames.size(), assembler.getTotal());
        assertEquals(2, assembler.getReceived());
        assertFalse(assembler.hasPart(1));
        assertTrue(assembler.hasPart(2));
    }

    @Test
    public void newTransferReplacesAnUnfinishedOne() throws Exception {
        assembler.accept(frames("file-frames.txt").get(0), 0);
        for (String frame : frames("text-frames.txt")) assembler.accept(frame, 0);
        assertTrue(assembler.getTransfer().isText());
    }

    @Test
    public void canReadTheSameTransferAgainAfterReset() throws Exception {
        List<String> frames = frames("text-frames.txt");
        for (String frame : frames) assembler.accept(frame, 0);
        assertEquals(IGNORED, assembler.accept(frames.get(0), 0));
        assembler.reset();
        assertEquals(0, assembler.getTotal());
        assertEquals(ADDED, assembler.accept(frames.get(0), 0));
    }

    @Test
    public void ignoresOtherCodes() throws Exception {
        for (String text : new String[] {null, "", "https://openterface.com", "QXABCD000", "QXABCD000000AB",
                "QXABCD002001ABC", "QXABCD00 001ABC", "QXABCD000001ab", "QXABCD000001:::", "QXABCD000001A"}) {
            assertEquals(String.valueOf(text), IGNORED, assembler.accept(text, 0));
        }
        assertEquals(0, assembler.getTotal());
    }

    @Test
    public void damagedContentIsAnError() throws Exception {
        byte[] notGzip = payload("{\"n\":\"a\",\"z\":1,\"s\":3}", new byte[] {1, 2, 3});
        byte[] notJson = payload("[1", new byte[0]);
        byte[] tooShort = {0x7F, 0x7F, 1};
        int id = 0;
        for (byte[] data : new byte[][] {notGzip, notJson, tooShort}) {
            try {
                assembler.accept(frame("000" + id++, 0, 1, data), 0);
                fail("expected an error");
            } catch (IOException expected) {
                assertNull(assembler.getTransfer());
            }
        }
    }

    @Test
    public void namesCannotLeaveTheirDirectory() throws Exception {
        assertEquals(COMPLETED, assembler.accept(
                frame("ABCD", 0, 1, payload("{\"n\":\"../../a:b.txt\",\"s\":9}", new byte[] {1})), 0));
        assertEquals(".._.._a_b.txt", assembler.getTransfer().name);
        assertFalse(assembler.getTransfer().sizeMatches);
        assertEquals("received.bin", QrTransferAssembler.safeName(".."));
        assertEquals("received.bin", QrTransferAssembler.safeName(null));
    }
}
