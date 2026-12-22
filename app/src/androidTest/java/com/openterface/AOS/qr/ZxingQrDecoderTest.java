package com.openterface.AOS.qr;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.openterface.AOS.video.Luminance;
import com.serenegiant.usb.UVCCamera;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;

/** Reads screenshots of qr-send.html (1920x1080, density 25) with the native decoder. */
@RunWith(AndroidJUnit4.class)
public class ZxingQrDecoderTest {
    static Luminance load(AssetManager assets, String name, int width, int height) throws Exception {
        Bitmap screen;
        try (InputStream in = assets.open("qr/" + name)) {
            screen = BitmapFactory.decodeStream(in);
        }
        Bitmap scaled = Bitmap.createScaledBitmap(screen, width, height, true);
        int[] argb = new int[width * height];
        scaled.getPixels(argb, 0, width, 0, 0, width, height);
        int stride = (width + 15) & ~15;
        byte[] nv12 = new byte[stride * height + stride * ((height + 1) / 2)];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) nv12[y * stride + x] = (byte) (argb[y * width + x] >> 8);
        }
        Luminance picture = new Luminance();
        assertTrue(picture.copyFrom(ByteBuffer.wrap(nv12), UVCCamera.PIXEL_FORMAT_NV12, width, height));
        return picture;
    }

    @Test
    public void readsAWholeTransferAtCommonCaptureSizes() throws Exception {
        AssetManager assets = InstrumentationRegistry.getInstrumentation().getContext().getAssets();
        String[] names = assets.list("qr");
        byte[] expected = expectedFile();
        ZxingQrDecoder decoder = new ZxingQrDecoder();
        for (int[] size : new int[][] {{1920, 1080}, {1360, 768}, {1280, 720}}) {
            QrTransferAssembler assembler = new QrTransferAssembler();
            QrTransferAssembler.Outcome outcome = null;
            for (String name : names) {
                List<String> texts = decoder.decode(load(assets, name, size[0], size[1]));
                assertEquals(name + " at " + size[0], 1, texts.size());
                outcome = assembler.accept(texts.get(0), 0);
            }
            assertEquals(QrTransferAssembler.Outcome.COMPLETED, outcome);
            assertArrayEquals(expected, assembler.getTransfer().data);
        }
    }

    /** The bytes of test/resources/qr/file.bin: a chain of SHA-256 hashes. */
    private static byte[] expectedFile() throws Exception {
        byte[] file = new byte[5024];
        byte[] hash = "openterface".getBytes("US-ASCII");
        for (int at = 0; at < file.length; at += hash.length) {
            hash = MessageDigest.getInstance("SHA-256").digest(hash);
            System.arraycopy(hash, 0, file, at, hash.length);
        }
        return Arrays.copyOf(file, 5000);
    }
}
