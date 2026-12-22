/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.serial;

/** One keyboard report of a text transfer: at most one key plus modifiers. */
public final class KeyReport {
    /** Input mode of the target after a report that toggles it. */
    public enum Ime { ENGLISH, KOREAN }

    /** Right Alt is the Hangul/English key of the default Korean keyboard type on Windows. */
    public static final int HANGUL_KEY_MODIFIER = 0x40;
    /** The IME needs a moment before it handles keys in the new mode. */
    public static final int HANGUL_SWITCH_MS = 100;

    public final int modifier;
    public final int usage;
    /** Characters of the text that are complete once this report has been accepted. */
    public final int advance;
    /** Pause after this report. */
    public final int waitMs;
    /** Non-null if this report switches the input mode. */
    public final Ime ime;

    public KeyReport(int modifier, int usage, int advance, int waitMs, Ime ime) {
        this.modifier = modifier;
        this.usage = usage;
        this.advance = advance;
        this.waitMs = waitMs;
        this.ime = ime;
    }

    public boolean isRelease() {
        return modifier == 0 && usage == 0;
    }
}
