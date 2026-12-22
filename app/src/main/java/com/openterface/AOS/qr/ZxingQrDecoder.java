/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.qr;

import android.graphics.Bitmap;
import android.graphics.Rect;

import com.openterface.AOS.video.Luminance;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import zxingcpp.BarcodeReader;

/**
 * zxing-cpp reads every frame of the sender at 1080p, 720p and 480p. jsQR and the Java version of
 * ZXing fail on some dense codes each time, and as the sender repeats the same codes a transfer
 * with one of those never completes.
 */
public final class ZxingQrDecoder implements QrDecoder {
    private final BarcodeReader reader = new BarcodeReader();
    private Bitmap bitmap;

    public ZxingQrDecoder() {
        BarcodeReader.Options options = new BarcodeReader.Options();
        options.setFormats(Collections.singleton(BarcodeReader.Format.QR_CODE));
        reader.setOptions(options);
    }

    @Override
    public List<String> decode(Luminance picture) {
        // The reader takes an alpha-only bitmap as brightness without converting any colors.
        if (bitmap == null || bitmap.getWidth() != picture.stride || bitmap.getHeight() != picture.height) {
            if (bitmap != null) bitmap.recycle();
            bitmap = Bitmap.createBitmap(picture.stride, picture.height, Bitmap.Config.ALPHA_8);
        }
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(picture.pixels));
        List<String> texts = new ArrayList<>();
        for (BarcodeReader.Result result : reader.read(bitmap, new Rect(0, 0, picture.width, picture.height), 0)) {
            if (result.getText() != null) texts.add(result.getText());
        }
        return texts;
    }
}
