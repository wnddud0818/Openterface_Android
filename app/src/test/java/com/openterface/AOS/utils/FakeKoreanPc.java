package com.openterface.AOS.utils;

import com.openterface.AOS.target.CH9329MSKBMap;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.Map;

/**
 * A Windows PC with the Korean IME (two-set layout), fed with raw keyboard reports. It composes
 * syllables the way the IME does, including the cases that go wrong: a lone consonant joins the
 * syllable before it and two lone consonants join into a compound one.
 */
final class FakeKoreanPc {
    private static final String INITIALS = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
    private static final String VOWELS = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ";
    private static final String FINALS = " ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ";
    private static final String LOWER = "ㅁㅠㅊㅇㄷㄹㅎㅗㅑㅓㅏㅣㅡㅜㅐㅔㅂㄱㄴㅅㅕㅍㅈㅌㅛㅋ";
    private static final Map<Character, Character> UPPER = new HashMap<>();
    private static final Map<String, Character> PAIRS = new HashMap<>();
    private static final Map<Integer, Character> KEYS = new HashMap<>();

    static {
        String upper = "QㅃWㅉEㄸRㄲTㅆOㅒPㅖ";
        for (int i = 0; i < upper.length(); i += 2) UPPER.put(upper.charAt(i), upper.charAt(i + 1));
        String pairs = "ㅗㅏㅘㅗㅐㅙㅗㅣㅚㅜㅓㅝㅜㅔㅞㅜㅣㅟㅡㅣㅢㄱㅅㄳㄴㅈㄵㄴㅎㄶㄹㄱㄺㄹㅁㄻㄹㅂㄼㄹㅅㄽㄹㅌㄾㄹㅍㄿㄹㅎㅀㅂㅅㅄ";
        for (int i = 0; i < pairs.length(); i += 3) PAIRS.put(pairs.substring(i, i + 2), pairs.charAt(i + 2));
        String shifted = "~!@#$%^&*()_+{}|:\"<>?";
        for (char c = 0x21; c <= 0x7E; c++) {
            boolean shift = shifted.indexOf(c) >= 0 || Character.isUpperCase(c);
            int usage = Integer.parseInt(CH9329MSKBMap.getKeyCodeMap().get(String.valueOf(c)), 16);
            KEYS.put(usage | (shift ? 0x200 : 0), c);
        }
        KEYS.put(0x2C, ' ');
        KEYS.put(0x28, '\n');
        KEYS.put(0x2B, '\t');
    }

    private final StringBuilder committed = new StringBuilder();
    private char initial;
    private char vowel;
    private char last;
    private int modifiers;
    private int key;
    boolean korean;

    void report(int newModifiers, int usage) {
        if ((newModifiers & 0x40) != 0 && (modifiers & 0x40) == 0) {
            commit();
            korean = !korean;
        }
        boolean pressed = usage != 0 && usage != key;
        modifiers = newModifiers;
        key = usage;
        if (pressed) type(usage | ((newModifiers & 0x22) != 0 ? 0x200 : 0));
    }

    String text() {
        commit();
        return committed.toString();
    }

    boolean nothingPressed() {
        return modifiers == 0 && key == 0;
    }

    private void type(int code) {
        Character c = KEYS.get(code);
        if (c == null) throw new AssertionError("unknown key " + Integer.toHexString(code));
        boolean letter = Character.isLetter(c);
        if (!korean || !letter) {
            commit();
            committed.append((char) c);
            return;
        }
        Character jamo = UPPER.get(c);
        jamo(jamo != null ? jamo : LOWER.charAt(Character.toLowerCase(c) - 'a'));
    }

    private void jamo(char j) {
        if (INITIALS.indexOf(j) >= 0) consonant(j);
        else vowel(j);
    }

    private void consonant(char j) {
        if (vowel == 0 && initial != 0) {
            Character pair = PAIRS.get("" + initial + j);
            if (pair != null) {
                initial = pair;
                return;
            }
        } else if (vowel != 0 && initial != 0) {
            if (last == 0 && FINALS.indexOf(j) > 0) {
                last = j;
                return;
            }
            Character pair = PAIRS.get("" + last + j);
            if (last != 0 && pair != null) {
                last = pair;
                return;
            }
        }
        commit();
        initial = j;
    }

    private void vowel(char j) {
        if (last != 0) {
            // The final consonant, or the second half of a compound one, starts the next syllable.
            char next = last;
            char stays = 0;
            for (Map.Entry<String, Character> pair : PAIRS.entrySet()) {
                if (pair.getValue() == last) {
                    stays = pair.getKey().charAt(0);
                    next = pair.getKey().charAt(1);
                }
            }
            last = stays;
            commit();
            initial = next;
            vowel = j;
            return;
        }
        if (vowel != 0) {
            Character pair = PAIRS.get("" + vowel + j);
            if (pair != null) {
                vowel = pair;
                return;
            }
            commit();
        }
        if (initial != 0 && INITIALS.indexOf(initial) < 0) {
            // ㄳ + ㅏ becomes ㄱ사
            for (Map.Entry<String, Character> pair : PAIRS.entrySet()) {
                if (pair.getValue() == initial) {
                    committed.append(pair.getKey().charAt(0));
                    initial = pair.getKey().charAt(1);
                    break;
                }
            }
        }
        vowel = j;
    }

    private void commit() {
        if (initial != 0 && vowel != 0) {
            committed.append((char) (0xAC00 + (INITIALS.indexOf(initial) * 21 + VOWELS.indexOf(vowel)) * 28
                    + Math.max(0, last == 0 ? 0 : FINALS.indexOf(last))));
        } else if (initial != 0 || vowel != 0) {
            committed.append(initial != 0 ? initial : vowel);
        }
        initial = vowel = last = 0;
    }

    static String normalized(String text) {
        return Normalizer.normalize(text.replace("\r\n", "\n"), Normalizer.Form.NFC);
    }
}
