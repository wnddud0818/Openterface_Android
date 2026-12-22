package com.openterface.AOS.video;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.openterface.AOS.ICameraHelper;
import com.serenegiant.usb.IFrameCallback;
import com.serenegiant.usb.UVCCamera;

import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class VideoFrameHubTest {
    private final ICameraHelper camera = mock(ICameraHelper.class);
    private final VideoFrameHub hub = new VideoFrameHub();
    private final List<String> events = new ArrayList<>();

    private IFrameCallback installed(int pixelFormat) {
        ArgumentCaptor<IFrameCallback> callback = ArgumentCaptor.forClass(IFrameCallback.class);
        verify(camera, org.mockito.Mockito.atLeastOnce()).setFrameCallback(callback.capture(), eq(pixelFormat));
        return callback.getValue();
    }

    @Test
    public void tapAloneGetsBrightnessFrames() {
        hub.attach(camera);
        hub.setFrameSize(64, 2);
        hub.setTap((frame, format, width, height) -> events.add(format + " " + width + "x" + height));
        installed(UVCCamera.PIXEL_FORMAT_NV12).onFrame(ByteBuffer.allocate(8));
        assertEquals(Arrays.asList(UVCCamera.PIXEL_FORMAT_NV12 + " 64x2"), events);
    }

    @Test
    public void tapDoesNotDisturbTheServer() {
        hub.attach(camera);
        hub.setServer(frame -> events.add("server at " + frame.position()), UVCCamera.PIXEL_FORMAT_RGBX);
        hub.setTap((frame, format, width, height) -> {
            frame.position(5);
            events.add("tap " + format);
        });
        installed(UVCCamera.PIXEL_FORMAT_RGBX).onFrame(ByteBuffer.allocate(8));
        assertEquals(Arrays.asList("tap " + UVCCamera.PIXEL_FORMAT_RGBX, "server at 0"), events);

        hub.setTap(null);
        events.clear();
        installed(UVCCamera.PIXEL_FORMAT_RGBX).onFrame(ByteBuffer.allocate(8));
        assertEquals(Arrays.asList("server at 0"), events);
    }

    @Test
    public void registrationsSurviveAReconnect() {
        hub.setTap((frame, format, width, height) -> events.add("tap"));
        verify(camera, never()).setFrameCallback(any(), org.mockito.ArgumentMatchers.anyInt());
        hub.attach(camera);
        hub.detach();
        assertFalse(hub.isAttached());
        ICameraHelper next = mock(ICameraHelper.class);
        hub.attach(next);
        verify(next).setFrameCallback(any(IFrameCallback.class), eq(UVCCamera.PIXEL_FORMAT_NV12));
        hub.setTap(null);
        verify(next).setFrameCallback(null, 0);
    }

    @Test
    public void luminanceOfBothFormats() {
        Luminance picture = new Luminance();
        // 18 pixels wide: rows of an NV12 frame are padded to 32 bytes
        byte[] nv12 = new byte[32 * 2 + 32];
        for (int i = 0; i < 64; i++) nv12[i] = (byte) i;
        assertTrue(picture.copyFrom(ByteBuffer.wrap(nv12), UVCCamera.PIXEL_FORMAT_NV12, 18, 2));
        assertEquals(32, picture.stride);
        assertArrayEquals(Arrays.copyOf(nv12, 64), picture.pixels);

        byte[] rgbx = new byte[18 * 2 * 4];
        Arrays.fill(rgbx, 18 * 4, rgbx.length, (byte) 0xFF);
        assertTrue(picture.copyFrom(ByteBuffer.wrap(rgbx), UVCCamera.PIXEL_FORMAT_RGBX, 18, 2));
        assertEquals(0, picture.pixels[17]);
        assertEquals((byte) 0xFF, picture.pixels[32]);
        assertEquals((byte) 0xFF, picture.pixels[32 + 17]);

        assertFalse("frame of another size", picture.copyFrom(ByteBuffer.wrap(nv12), UVCCamera.PIXEL_FORMAT_NV12, 64, 2));
        assertFalse("size unknown", picture.copyFrom(ByteBuffer.wrap(nv12), UVCCamera.PIXEL_FORMAT_NV12, 0, 0));
    }
}
