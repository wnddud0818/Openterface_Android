package com.openterface.AOS.hiddesk;

import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.openterface.AOS.serial.UsbDeviceManager;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.LinkedBlockingQueue;

/** A serial port with a CH9329 behind it. It remembers what was typed and stored. */
final class FakeChipPort {
    final StringBuffer typed = new StringBuffer();
    final String[] usbStrings = {"WCH", "CH9329", "0001"};
    volatile byte[] config = new byte[50];
    volatile boolean keyPressed;
    volatile int mouseReports;
    volatile int keyDelayMs;
    private final LinkedBlockingQueue<byte[]> replies = new LinkedBlockingQueue<>();
    private volatile boolean open = true;
    private int lastKey;

    FakeChipPort() {
        config[5] = 0x25; // 9600 baud, big endian from byte 3
        config[6] = (byte) 0x80;
    }

    /** Make the app believe that this port is connected. */
    void connect(UsbDeviceManager manager) throws Exception {
        UsbDeviceManager.port = (UsbSerialPort) Proxy.newProxyInstance(UsbSerialPort.class.getClassLoader(),
                new Class<?>[] {UsbSerialPort.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "isOpen": return open;
                        case "write": answer((byte[]) args[0]); return null;
                        case "read":
                            byte[] next = replies.take();
                            if (!open) throw new IOException("Connection closed");
                            System.arraycopy(next, 0, (byte[]) args[0], 0, next.length);
                            return next.length;
                        case "close": disconnect(); return null;
                        case "equals": return proxy == args[0];
                        case "hashCode": return 1;
                        default: return null;
                    }
                });
        Method startReading = UsbDeviceManager.class.getDeclaredMethod("startReading");
        startReading.setAccessible(true);
        startReading.invoke(manager);
    }

    void disconnect() {
        open = false;
        replies.add(new byte[0]);
    }

    private void answer(byte[] frame) throws InterruptedException {
        byte[] data = Arrays.copyOfRange(frame, 5, frame.length - 1);
        switch (frame[3]) {
            case 0x01:
                reply(0x81, new byte[] {0x31, 1, 0, 0, 0, 0, 0, 0});
                break;
            case 0x02:
                if (keyDelayMs > 0) Thread.sleep(keyDelayMs);
                type(data[0], data[2]);
                reply(0x82, new byte[1]);
                break;
            case 0x08:
                reply(0x88, config);
                break;
            case 0x09:
                config = data;
                reply(0x89, new byte[1]);
                break;
            case 0x0A:
                byte[] text = usbStrings[data[0]].getBytes(StandardCharsets.US_ASCII);
                byte[] answer = new byte[text.length + 2];
                answer[0] = data[0];
                answer[1] = (byte) text.length;
                System.arraycopy(text, 0, answer, 2, text.length);
                reply(0x8A, answer);
                break;
            case 0x0B:
                usbStrings[data[0]] = new String(data, 2, data[1], StandardCharsets.US_ASCII);
                reply(0x8B, new byte[1]);
                break;
            default:
                mouseReports++;
                reply(frame[3] | 0x80, new byte[1]);
        }
    }

    private void reply(int command, byte[] data) {
        byte[] frame = new byte[data.length + 6];
        frame[0] = 0x57;
        frame[1] = (byte) 0xAB;
        frame[3] = (byte) command;
        frame[4] = (byte) data.length;
        System.arraycopy(data, 0, frame, 5, data.length);
        for (int i = 0; i < frame.length - 1; i++) frame[frame.length - 1] += frame[i];
        replies.add(frame);
    }

    private void type(int modifier, int key) {
        keyPressed = modifier != 0 || key != 0;
        if (key != 0 && key != lastKey) typed.append(character(key, (modifier & 0x22) != 0));
        lastKey = key;
    }

    private static char character(int key, boolean shift) {
        if (key >= 4 && key < 30) return (char) ((shift ? 'A' : 'a') + key - 4);
        if (key == 40) return '\n';
        String keys = shift ? "!@#$%^&*()   \t _+{}| :\"~<>?" : "1234567890   \t -=[]\\ ;'`,./";
        return keys.charAt(key - 30);
    }
}
