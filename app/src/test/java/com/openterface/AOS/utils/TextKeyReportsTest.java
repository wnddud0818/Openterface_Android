package com.openterface.AOS.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.openterface.AOS.serial.KeyReport;
import com.openterface.AOS.target.CH9329MSKBMap;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.text.Normalizer;
import java.util.List;
import java.util.Random;

public class TextKeyReportsTest {
    private static List<KeyReport> compile(String text, boolean overlap, boolean perRun) {
        return TextKeyReports.compile(text, CH9329MSKBMap.getKeyCodeMap(), overlap, perRun);
    }

    private static int switches(String text, boolean perRun) {
        int count = 0;
        for (KeyReport report : compile(text, true, perRun)) if (report.ime != null) count++;
        return count;
    }

    /** Types the text on the simulated PC in every mode and returns what it shows. */
    private static void assertTyped(String expected, String text) {
        for (int mode = 0; mode < 4; mode++) {
            FakeKoreanPc pc = new FakeKoreanPc();
            List<KeyReport> reports = compile(text, (mode & 1) != 0, (mode & 2) != 0);
            for (KeyReport report : reports) pc.report(report.modifier, report.usage);
            assertEquals("mode " + mode, expected, pc.text());
            assertTrue(pc.nothingPressed());
            assertFalse("must end in English mode", pc.korean);
        }
    }

    private static void assertTyped(String text) {
        assertTyped(text, text);
    }

    @Test
    public void typesEveryAsciiCharacter() {
        StringBuilder all = new StringBuilder("aa AA a1!\tb\n\nc");
        for (char c = 0x20; c <= 0x7E; c++) all.append(c);
        assertTyped(all.toString());
    }

    @Test
    public void typesMixedHangulAndEnglish() {
        assertTyped("안녕하세요 hello, 반갑습니다! 123번째 줄\n다음 줄: 값=\"없음\"\t끝");
        assertTyped("간아 가나 각시 갃이 닭이 읽고 앉아 많이 옳은 값이 없다 뛰어 의외 꽃꽂이 쀍");
    }

    @Test
    public void singleLettersDoNotJoinTheirNeighbours() {
        assertTyped("하ㅋㅋㅋ 오ㅏ 안ㅎ ㄱㅅ ㄱ사 ㅠㅠ ㅇㅋ? 가ㅏ 네ㅎ요");
    }

    @Test
    public void typesEverySyllable() {
        StringBuilder all = new StringBuilder();
        for (char c = 0xAC00; c <= 0xD7A3; c++) all.append(c);
        assertTyped(all.toString());
    }

    @Test
    public void typesRandomText() {
        Random random = new Random(1);
        String jamo = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎㅏㅐㅑㅒㅓㅔㅕㅖㅗㅛㅜㅠㅡㅣ";
        for (int round = 0; round < 300; round++) {
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < 60; i++) {
                int kind = random.nextInt(10);
                if (kind < 6) text.append((char) (0xAC00 + random.nextInt(11172)));
                else if (kind < 7) text.append(jamo.charAt(random.nextInt(jamo.length())));
                else if (kind < 8) text.append('\n');
                else text.append((char) (0x20 + random.nextInt(95)));
            }
            // "<" would start a tag by chance
            assertTyped(text.toString().replace('<', '('));
        }
    }

    @Test
    public void switchesTheImeOncePerRun() {
        String text = "안녕하세요, 반갑습니다 2번";
        assertEquals(2, switches(text, true));
        assertEquals(2 * 11, switches(text, false));
        assertEquals(0, switches("plain text", true));
    }

    @Test
    public void normalizesLineBreaksAndDecomposedHangul() {
        String text = "가각\r\n힣\rend";
        assertTyped("가각\n힣\nend", Normalizer.normalize(text, Normalizer.Form.NFD));
    }

    @Test
    public void countsAndSkipsCharactersWithoutAKey() {
        String text = "a😀漢ㄳ가\u00A0b";
        assertEquals(4, TextKeyReports.countUnsupported(text));
        assertTyped("a가b", text);
        assertEquals(3, TextKeyReports.countCharacters(compile(text, true, true)));
        assertTrue(TextKeyReports.containsHangul(text));
        assertFalse(TextKeyReports.containsHangul("a漢"));
    }

    @Test
    public void overlappingKeysNeedFarFewerReports() {
        String text = "The quick brown fox jumps over the lazy dog";
        int separate = compile(text, false, true).size();
        int overlapping = compile(text, true, true).size();
        assertEquals(2 * text.length(), separate);
        assertTrue(overlapping + " of " + separate, overlapping < separate * 0.6);
    }

    @Test
    public void onlyKnownTagsAreKeys() {
        assertTyped("<DIV>x</DIV>", "<DIV>x</DIV>");
        FakeKoreanPc pc = new FakeKoreanPc();
        String text = "<ENTER></CTRL>";
        for (KeyReport report : TextKeyReports.compileLiteral(text, CH9329MSKBMap.getKeyCodeMap(), true, true)) {
            pc.report(report.modifier, report.usage);
        }
        assertEquals(text, pc.text());
    }

    @Test
    public void typesTheQrSenderPageExactly() throws Exception {
        String page = new String(Files.readAllBytes(Paths.get("src/main/assets/qr/qr-send-installer.html")),
                StandardCharsets.UTF_8);
        FakeKoreanPc pc = new FakeKoreanPc();
        for (KeyReport report : TextKeyReports.compileLiteral(page, CH9329MSKBMap.getKeyCodeMap(), true, true)) {
            pc.report(report.modifier, report.usage);
        }
        assertEquals(page, pc.text());
    }

    @Test
    public void tagsBecomeKeysAndPauses() {
        List<KeyReport> reports = compile("<CTRL>a</CTRL>가<ENTER><DELAY2S><F5>", true, true);
        assertEquals(1, reports.get(0).modifier);
        assertEquals(4, reports.get(0).usage);
        int enter = -1;
        int english = -1;
        int longest = 0;
        for (int i = 0; i < reports.size(); i++) {
            if (reports.get(i).usage == 0x28) enter = i;
            if (reports.get(i).ime == KeyReport.Ime.ENGLISH) english = i;
            longest = Math.max(longest, reports.get(i).waitMs);
        }
        assertTrue("the syllable is committed before Enter", english > 0 && english < enter);
        assertEquals(2000, longest);
        assertEquals(0x3E, reports.get(reports.size() - 2).usage);
        assertTrue(reports.get(reports.size() - 1).isRelease());
        assertEquals(4, TextKeyReports.countCharacters(reports));
    }
}
