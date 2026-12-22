/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.qr;

import androidx.lifecycle.ViewModel;

import java.util.ArrayList;
import java.util.List;

/** Keeps what has been received when the activity is rebuilt. */
public final class QrReceiveViewModel extends ViewModel {
    public final QrTransferAssembler assembler = new QrTransferAssembler();
    public final List<QrTransfer> transfers = new ArrayList<>();
    /** The transfer the user is choosing a file for. */
    public QrTransfer pendingSave;
}
