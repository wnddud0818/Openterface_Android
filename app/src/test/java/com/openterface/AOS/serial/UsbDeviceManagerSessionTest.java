package com.openterface.AOS.serial;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.usb.UsbManager;
import android.os.Handler;

import com.hoho.android.usbserial.driver.UsbSerialPort;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;

public class UsbDeviceManagerSessionTest {
    private static final byte[] MOUSE = Ch9329Frame.mouseRelease();
    private final List<byte[]> written = Collections.synchronizedList(new ArrayList<>());
    private final LinkedBlockingQueue<byte[]> incoming = new LinkedBlockingQueue<>();
    private UsbDeviceManager manager;
    private UsbSerialPort port;
    private Handler handler;
    private volatile boolean open = true;

    @Before
    public void setUp() throws Exception {
        Context context = mock(Context.class);
        when(context.getSharedPreferences(anyString(), anyInt())).thenReturn(mock(SharedPreferences.class));
        manager = new UsbDeviceManager(context, mock(UsbManager.class));
        handler = mock(Handler.class);
        Field field = UsbDeviceManager.class.getDeclaredField("mSerialAsyncHandler");
        field.setAccessible(true);
        field.set(manager, handler);
        port = mock(UsbSerialPort.class);
        when(port.isOpen()).thenAnswer(call -> open);
        org.mockito.Mockito.doAnswer(call -> {
            written.add(call.getArgument(0));
            return null;
        }).when(port).write(any(byte[].class), anyInt());
        when(port.read(any(byte[].class), anyInt())).thenAnswer(call -> {
            byte[] next = incoming.take();
            if (next.length == 0) throw new IOException("Connection closed");
            System.arraycopy(next, 0, (byte[]) call.getArgument(0), 0, next.length);
            return next.length;
        });
        UsbDeviceManager.port = port;
        UsbDeviceManager.driver = null;
    }

    @After
    public void tearDown() {
        open = false;
        incoming.add(new byte[0]);
        UsbDeviceManager.port = null;
    }

    private void call(String name) throws Exception {
        Method method = UsbDeviceManager.class.getDeclaredMethod(name);
        method.setAccessible(true);
        method.invoke(manager);
    }

    @Test
    public void otherWritersAreIgnoredWhileASessionIsOpen() throws Exception {
        assertTrue(manager.writeData(MOUSE));
        written.clear();

        SerialSession session = manager.openSession("test");
        assertFalse(manager.writeData(MOUSE));
        assertFalse(manager.writeKeyboardData(Ch9329Frame.keyboard(0, 4), 50));
        assertTrue(written.isEmpty());

        session.write(Ch9329Frame.keyboard(0, 5));
        assertEquals(1, written.size());
        written.clear();

        session.close();
        assertArrayEquals(Ch9329Frame.keyboard(0, 0), written.get(0));
        assertArrayEquals(Ch9329Frame.mouseRelease(), written.get(1));
        assertTrue(manager.writeData(MOUSE));
    }

    @Test
    public void onlyOneSessionAtATime() throws Exception {
        SerialSession first = manager.openSession("first");
        try {
            manager.openSession("second");
            fail("expected the port to be in use");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("first"));
        }
        first.close();
        manager.openSession("second").close();
    }

    @Test
    public void readLoopRunsOffTheHandlerAndFeedsTheSession() throws Exception {
        UsbDeviceManager.OnDataReadListener listener = mock(UsbDeviceManager.OnDataReadListener.class);
        manager.setOnDataReadListener(listener);
        call("startReading");
        verify(handler, never()).post(any(Runnable.class));

        incoming.add(new byte[] {1, 2});
        verify(listener, timeout(2000)).onDataRead(any(byte[].class), eq(2));

        SerialSession session = manager.openSession("test");
        SerialSession.Listener sessionListener = mock(SerialSession.Listener.class);
        session.setListener(sessionListener);
        incoming.add(new byte[] {3, 4, 5});
        verify(sessionListener, timeout(2000)).onBytes(any(byte[].class), eq(3));
        verify(listener, never()).onDataRead(any(byte[].class), eq(3));
        session.close();
    }

    @Test
    public void disconnectFailsTheSessionAndFreesThePort() throws Exception {
        SerialSession session = manager.openSession("test");
        SerialSession.Listener listener = mock(SerialSession.Listener.class);
        session.setListener(listener);
        call("closeDevice");
        verify(listener).onFailed(any(IOException.class));
        assertFalse(session.isOpen());
        assertFalse(manager.isSessionOpen());
        try {
            session.write(MOUSE);
            fail("expected the session to be closed");
        } catch (IOException expected) {
            // the reason of the failure is passed on
            assertEquals("USB device disconnected", expected.getMessage());
        }
        session.close();
    }

    @Test
    public void automaticKeyReleaseIsACompleteFrame() {
        manager.sendKeyPressWithAutoRelease(4, 2);
        assertArrayEquals(Ch9329Frame.keyboard(2, 4), written.get(0));
        manager.sendKeyRelease();
        assertArrayEquals(Ch9329Frame.keyboard(0, 0), written.get(1));
    }
}
