/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.qr;

import com.openterface.AOS.video.Luminance;

import java.util.List;

/** Finds the QR codes in one picture. */
public interface QrDecoder {
    List<String> decode(Luminance picture);
}
