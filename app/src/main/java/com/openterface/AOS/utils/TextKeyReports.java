/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 *
 * The Hangul key tables and the idea of replacing one key report directly by the next one come
 * from Web Virtual Keyboard (https://github.com/wnddud0818/Web-Virtual-Keyboard), licensed under
 * the EUPL-1.2 and combined here under its compatibility clause.
 */
package com.openterface.AOS.utils;

import com.openterface.AOS.serial.KeyReport;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns text into keyboard reports.
 *
 * <p>ASCII characters use the key map of the selected layout. Hangul is typed as the keys of the
 * Korean two-set (Dubeolsik) layout, which needs a Windows target with the Microsoft Korean IME in
 * English mode; the reports switch the IME with the right Alt key and leave it in English mode.
 * {@code <ENTER>}, {@code <CTRL>}...{@code </CTRL>}, {@code <DELAY1S>} and similar tags are keys.
 */
public final class TextKeyReports {
    private static final int CTRL = 0x01;
    private static final int SHIFT = 0x02;
    private static final int ALT = 0x04;
    private static final int WIN = 0x08;

    private static final int HANGUL_FIRST = 0xAC00;
    private static final int HANGUL_LAST = 0xD7A3;
    private static final String[] INITIALS = {
            "r", "R", "s", "e", "E", "f", "a", "q", "Q", "t", "T", "d", "w", "W", "c", "z", "x", "v", "g"};
    private static final String[] VOWELS = {
            "k", "o", "i", "O", "j", "p", "u", "P", "h", "hk", "ho", "hl", "y", "n", "nj", "np", "nl",
            "b", "m", "ml", "l"};
    private static final String[] FINALS = {
            "", "r", "R", "rt", "s", "sw", "sg", "e", "f", "fr", "fa", "fq", "ft", "fx", "fv", "fg", "a",
            "q", "qt", "t", "T", "d", "w", "c", "z", "x", "v", "g"};
    // Letters that are a single key. Compound ones such as ㄳ cannot be typed on their own.
    private static final String JAMO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎㅏㅐㅑㅒㅓㅔㅕㅖㅗㅛㅜㅠㅡㅣ";
    private static final String JAMO_KEYS = "rRseEfaqQtTdwWczxvgkoiOjpuPhynbml";

    private static final Pattern TOKENS = Pattern.compile("</?[A-Z0-9]+>|[\\s\\S]");
    private static final String SHIFTED = "~!@#$%^&*()_+{}|:\"<>?";

    private final Map<Object, String> keyMap;
    private final boolean overlapKeys;
    private final boolean switchPerRun;
    private final List<KeyReport> reports = new ArrayList<>();
    private int heldModifier;
    private int heldUsage;
    private boolean korean;
    /** Previous Hangul character while the IME may still combine it with the next key. */
    private char composing;

    private TextKeyReports(Map<Object, String> keyMap, boolean overlapKeys, boolean switchPerRun) {
        this.keyMap = keyMap;
        this.overlapKeys = overlapKeys;
        this.switchPerRun = switchPerRun;
    }

    /**
     * @param keyMap       key names to hex usage codes, see {@code KeyBoardManager.getCurrentKeyCodeMap()}
     * @param overlapKeys  replace one key directly by the next instead of releasing every key
     * @param switchPerRun switch the IME once per run of Hangul instead of once per syllable
     */
    public static List<KeyReport> compile(String text, Map<Object, String> keyMap,
                                          boolean overlapKeys, boolean switchPerRun) {
        TextKeyReports compiler = new TextKeyReports(keyMap, overlapKeys, switchPerRun);
        compiler.addWithTags(normalize(text));
        compiler.finish();
        return compiler.reports;
    }

    /** Like {@link #compile}, but {@code <ENTER>} and the like are typed as they are. */
    public static List<KeyReport> compileLiteral(String text, Map<Object, String> keyMap,
                                                 boolean overlapKeys, boolean switchPerRun) {
        TextKeyReports compiler = new TextKeyReports(keyMap, overlapKeys, switchPerRun);
        compiler.addCharacters(normalize(text), 0);
        compiler.finish();
        return compiler.reports;
    }

    /** Characters that become keys, which is also the total of all {@link KeyReport#advance}. */
    public static int countCharacters(List<KeyReport> reports) {
        int count = 0;
        for (KeyReport report : reports) count += report.advance;
        return count;
    }

    /** Number of characters without a key, such as emoji or Hanja. They are left out. */
    public static int countUnsupported(String text) {
        String normalized = normalize(text);
        int count = 0;
        for (int i = 0; i < normalized.length(); ) {
            int cp = normalized.codePointAt(i);
            i += Character.charCount(cp);
            boolean ascii = cp == '\n' || cp == '\t' || (cp >= 0x20 && cp <= 0x7E);
            if (!ascii && hangulKeys(cp) == null) count++;
        }
        return count;
    }

    public static boolean containsHangul(String text) {
        String normalized = normalize(text);
        for (int i = 0; i < normalized.length(); i++) {
            if (hangulKeys(normalized.charAt(i)) != null) return true;
        }
        return false;
    }

    /** One line break per line and precomposed syllables, also for text from macOS. */
    private static String normalize(String text) {
        String lines = text.replace("\r\n", "\n").replace('\r', '\n');
        return Normalizer.normalize(lines, Normalizer.Form.NFC);
    }

    /** Two-set keys as US letters, or null if the character is not typeable Hangul. */
    static String hangulKeys(int cp) {
        if (cp >= HANGUL_FIRST && cp <= HANGUL_LAST) {
            int index = cp - HANGUL_FIRST;
            return INITIALS[index / 588] + VOWELS[index / 28 % 21] + FINALS[index % 28];
        }
        int jamo = JAMO.indexOf(cp);
        return jamo < 0 ? null : JAMO_KEYS.substring(jamo, jamo + 1);
    }

    private static boolean isSyllable(char c) {
        return c >= HANGUL_FIRST && c <= HANGUL_LAST;
    }

    private void addWithTags(String text) {
        int modifiers = 0;
        Matcher matcher = TOKENS.matcher(text);
        while (matcher.find()) {
            String token = matcher.group();
            switch (token) {
                case "</CTRL>":
                case "</SHIFT>":
                case "</ALT>":
                case "</WIN>": modifiers = 0; continue;
                case "<CTRL>": modifiers |= CTRL; continue;
                case "<SHIFT>": modifiers |= SHIFT; continue;
                case "<ALT>": modifiers |= ALT; continue;
                case "<WIN>": modifiers |= WIN; continue;
                case "<DELAY1S>": pause(1000); continue;
                case "<DELAY2S>": pause(2000); continue;
                case "<DELAY5S>": pause(5000); continue;
                case "<DELAY10S>": pause(10000); continue;
                default: break;
            }
            String special = specialKeyName(token);
            if (special != null) {
                key(modifiers, special);
                continue;
            }
            addCharacters(token, modifiers);
        }
    }

    private void addCharacters(String text, int modifiers) {
        for (int i = 0; i < text.length(); i++) character(text.charAt(i), modifiers);
    }

    private void finish() {
        english();
        release();
    }

    private void character(char c, int modifiers) {
        String keys = modifiers == 0 ? hangulKeys(c) : null;
        if (keys != null) {
            hangul(c, keys);
            return;
        }
        if (c == '\n') {
            key(modifiers, "ENTER");
        } else if (c == '\t') {
            key(modifiers, "TAB");
        } else if (c >= 0x20 && c <= 0x7E) {
            boolean letter = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
            // Digits, spaces and symbols are the same keys in both modes, so "안녕, 반가워 2" needs
            // no switch in between. Letters and shortcuts do.
            if (letter || modifiers != 0 || !switchPerRun) english();
            composing = 0;
            int modifier = modifiers;
            if (modifier == 0 && (Character.isUpperCase(c) || SHIFTED.indexOf(c) >= 0)) modifier = SHIFT;
            press(modifier, c == ' ' ? "SPACE" : String.valueOf(c));
        }
    }

    private void key(int modifiers, String name) {
        // Finish the syllable first: some programs drop an Enter that arrives while composing.
        english();
        press(modifiers, name);
    }

    private void hangul(char c, String keys) {
        // Complete syllables always split correctly, because each one starts with a consonant and
        // a vowel. A single letter would join its neighbour (하 + ㅋ = 핰), so commit in between.
        boolean joins = composing != 0 && composing != c && !(isSyllable(composing) && isSyllable(c));
        if (joins || (composing != 0 && !switchPerRun)) english();
        if (!korean) toggleIme(KeyReport.Ime.KOREAN);
        for (int i = 0; i < keys.length(); i++) {
            char key = keys.charAt(i);
            boolean shift = Character.isUpperCase(key);
            // Physical US positions, independent of the layout that is used for ASCII.
            int usage = Character.toLowerCase(key) - 'a' + 0x04;
            stroke(shift ? SHIFT : 0, usage, i == keys.length() - 1 ? 1 : 0);
        }
        composing = c;
    }

    private void press(int modifier, String keyName) {
        String code = keyMap.get(keyName);
        if (code != null) stroke(modifier, Integer.parseInt(code, 16), 1);
    }

    private void stroke(int modifier, int usage, int advance) {
        if (!overlapKeys) {
            reports.add(new KeyReport(modifier, usage, 0, 0, null));
            reports.add(new KeyReport(0, 0, advance, 0, null));
            return;
        }
        // A new report releases the old key and presses the new one. The same key, or another
        // modifier, needs a release in between.
        if (heldUsage == usage || heldModifier != modifier) release();
        reports.add(new KeyReport(modifier, usage, advance, 0, null));
        heldModifier = modifier;
        heldUsage = usage;
    }

    private void release() {
        if (heldModifier == 0 && heldUsage == 0) return;
        reports.add(new KeyReport(0, 0, 0, 0, null));
        heldModifier = 0;
        heldUsage = 0;
    }

    private void pause(int ms) {
        release();
        reports.add(new KeyReport(0, 0, 0, ms, null));
    }

    private void english() {
        if (korean) toggleIme(KeyReport.Ime.ENGLISH);
        composing = 0;
    }

    private void toggleIme(KeyReport.Ime target) {
        release();
        reports.add(new KeyReport(KeyReport.HANGUL_KEY_MODIFIER, 0, 0, 0, target));
        reports.add(new KeyReport(0, 0, 0, KeyReport.HANGUL_SWITCH_MS, null));
        korean = target == KeyReport.Ime.KOREAN;
    }

    private static String specialKeyName(String token) {
        if (token.length() < 3 || !token.startsWith("<") || !token.endsWith(">")) return null;
        String content = token.substring(1, token.length() - 1).toUpperCase(Locale.ROOT);
        switch (content) {
            case "ENTER": return "ENTER";
            case "ESC": return "Esc";
            case "BACK":
            case "BACKSPACE": return "BACK";
            case "TAB": return "TAB";
            case "SPACE": return "SPACE";
            case "RIGHT": return "DPAD_RIGHT";
            case "LEFT": return "DPAD_LEFT";
            case "DOWN": return "DPAD_DOWN";
            case "UP": return "DPAD_UP";
            case "HOME": return "Home";
            case "END": return "End";
            case "PAGEUP":
            case "PGUP": return "PgUp";
            case "PAGEDOWN":
            case "PGDN": return "PgDn";
            case "INSERT": return "Ins";
            case "DELETE":
            case "DEL": return "DEL";
            case "F1": case "F2": case "F3": case "F4": case "F5": case "F6":
            case "F7": case "F8": case "F9": case "F10": case "F11": case "F12":
                return content;
            default: return null;
        }
    }
}
