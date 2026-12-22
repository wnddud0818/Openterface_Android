package com.openterface.AOS.hiddesk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;
import android.webkit.WebView;
import android.widget.FrameLayout;

import androidx.fragment.app.DialogFragment;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.openterface.AOS.R;
import com.openterface.AOS.activity.MainActivity;
import com.openterface.AOS.serial.UsbDeviceManager;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPInputStream;

/** Operates the real pages in a WebView, with a simulated CH9329 at the other end. */
@RunWith(AndroidJUnit4.class)
public class HidDeskPanelTest {
    private static final byte[] MOUSE_RELEASE = {0x57, (byte) 0xAB, 0, 5, 5, 1, 0, 0, 0, 0, 0x0D};

    private final FakeChipPort chip = new FakeChipPort();
    private final AtomicReference<WebView> web = new AtomicReference<>();
    private final AtomicReference<UsbDeviceManager> device = new AtomicReference<>();
    private ActivityScenario<MainActivity> scenario;

    /** Loading the WebView for the first time takes seconds on an emulator without acceleration. */
    @BeforeClass
    public static void loadWebView() {
        long start = SystemClock.elapsedRealtime();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                new WebView(InstrumentationRegistry.getInstrumentation().getTargetContext()).destroy());
        Log.i("HidDeskPanelTest", "WebView loaded in " + (SystemClock.elapsedRealtime() - start) + " ms");
    }

    @Before
    public void openPanel() throws Exception {
        scenario = ActivityScenario.launch(MainActivity.class);
        scenario.onActivity(activity -> {
            try {
                chip.connect(activity.getUsbDeviceManager());
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            device.set(activity.getUsbDeviceManager());
            activity.showHidDeskPanel();
            activity.getSupportFragmentManager().executePendingTransactions();
            DialogFragment panel = (DialogFragment) activity.getSupportFragmentManager().findFragmentByTag("hid_desk");
            web.set((WebView) ((FrameLayout) panel.requireView().findViewById(R.id.hiddesk_web)).getChildAt(0));
        });
        // Connects by itself
        waitFor("document.getElementById('connectionBadge') "
                + "&& document.getElementById('connectionBadge').textContent === '연결됨'");
    }

    @After
    public void close() {
        chip.disconnect();
        scenario.close();
        UsbDeviceManager.port = null;
    }

    private String js(String script) throws Exception {
        SynchronousQueue<String> result = new SynchronousQueue<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> web.get().evaluateJavascript(script,
                value -> new Thread(() -> {
                    try {
                        result.offer(String.valueOf(value), 10, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        // the test has given up
                    }
                }).start()));
        return result.poll(20, TimeUnit.SECONDS);
    }

    private void waitFor(String condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);
        while (!"true".equals(js("Boolean(" + condition + ")"))) {
            if (System.nanoTime() > end) {
                throw new AssertionError("timeout: " + condition + ", state: "
                        + js("document.getElementById('jobTitle').textContent + ' ' + "
                        + "document.getElementById('jobDetail').textContent + ' ' + "
                        + "document.getElementById('connectionError').textContent"));
            }
            Thread.sleep(200);
        }
    }

    private void waitForJob() throws Exception {
        waitFor("document.getElementById('jobTitle').textContent === '완료했습니다'");
    }

    private void hold() throws Exception {
        Thread.sleep(Long.parseLong(InstrumentationRegistry.getArguments().getString("hold", "0")));
    }

    /** What decoder.html does with the typed text. */
    private static byte[] decode(String envelope) throws Exception {
        assertTrue(envelope, envelope.endsWith("END\n"));
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        for (String line : envelope.split("\n")) {
            if (line.startsWith("C|")) data.write(Base64.decode(line.split("\\|")[3], Base64.DEFAULT));
        }
        if (!envelope.contains("ENCODING=gzip")) return data.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(data.toByteArray()))) {
            byte[] buffer = new byte[1024];
            for (int count; (count = in.read(buffer)) >= 0; ) out.write(buffer, 0, count);
        }
        return out.toByteArray();
    }

    @Test
    public void sendsContentTheKeyboardCannotType() throws Exception {
        String text = "漢字, 이모지 🙂 and more\nLine 2";
        assertEquals("false", js("document.getElementById('panel-files').hidden"));
        js("document.querySelector('[data-tab=keyboard]').click();"
                + "document.getElementById('text').value = " + org.json.JSONObject.quote(text) + ";"
                + "document.getElementById('sendUnicode').click()");
        waitForJob();
        assertEquals(text, new String(decode(chip.typed.toString()), StandardCharsets.UTF_8));
        assertFalse(chip.keyPressed);
        // The port goes back to touch and keyboard shortly after the transfer
        Thread.sleep(HidDeskPort.IDLE_MS + 500);
        assertFalse(device.get().isSessionOpen());
        assertTrue(device.get().writeData(MOUSE_RELEASE));
        hold();
    }

    /** Fill a file input of the page as the file picker would. */
    private void choose(String input, String name, String content) throws Exception {
        js("(() => { const files = new DataTransfer(), input = document.getElementById('" + input + "');"
                + "files.items.add(new File([" + org.json.JSONObject.quote(content) + "], "
                + org.json.JSONObject.quote(name) + ")); input.files = files.files;"
                + "input.dispatchEvent(new Event('change')); })()");
    }

    @Test
    public void sendsAFileAndThenOnlyItsChanges() throws Exception {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 60; i++) text.append(i).append("번째 줄 ").append(Integer.toHexString(i * 7919)).append('\n');
        choose("fileInput", "메모.txt", text.toString());
        js("document.getElementById('prepareFile').click()");
        waitFor("!document.getElementById('sendFile').disabled");
        js("document.getElementById('sendFile').click()");
        waitForJob();
        assertEquals(text.toString(), new String(decode(chip.typed.toString()), StandardCharsets.UTF_8));
        int whole = chip.typed.length();
        hold();

        chip.typed.setLength(0);
        js("document.getElementById('fileMode').value = 'diff';"
                + "document.getElementById('fileMode').dispatchEvent(new Event('change'))");
        choose("fileInput", "메모.txt", text.toString().replace("30번째", "서른 번째"));
        choose("baseFileInput", "메모.txt", text.toString());
        js("document.getElementById('prepareFile').click()");
        waitFor("!document.getElementById('sendFile').disabled");
        js("document.getElementById('jobTitle').textContent = ''; document.getElementById('sendFile').click()");
        waitForJob();
        assertTrue(chip.typed.toString().endsWith("END\n"));
        assertTrue(chip.typed.length() + " of " + whole, chip.typed.length() < whole);
    }

    @Test
    public void typesTheQrSender() throws Exception {
        js("document.getElementById('typeQrSender').scrollIntoView({ block:'center' })");
        hold();
        js("document.getElementById('typeQrSender').click()");
        waitForJob();
        ByteArrayOutputStream page = new ByteArrayOutputStream();
        try (InputStream in = InstrumentationRegistry.getInstrumentation().getTargetContext().getAssets()
                .open("qr/qr-send-installer.html")) {
            byte[] buffer = new byte[1024];
            for (int count; (count = in.read(buffer)) >= 0; ) page.write(buffer, 0, count);
        }
        assertEquals(page.toString("UTF-8"), chip.typed.toString());
        assertFalse(chip.keyPressed);
    }

    @Test
    public void stopReleasesTheKeys() throws Exception {
        chip.keyDelayMs = 20;
        js("document.getElementById('text').value = 'abcdefghij'.repeat(200);"
                + "document.getElementById('sendText').click()");
        waitFor("document.body.classList.contains('transferring')");
        for (int i = 0; i < 100 && chip.typed.length() < 20; i++) Thread.sleep(100);
        assertFalse("other input is ignored meanwhile", device.get().writeData(MOUSE_RELEASE));
        hold();
        js("document.getElementById('stop').click()");
        waitFor("document.getElementById('jobTitle').textContent === '전송을 중지했습니다'");
        int typed = chip.typed.length();
        assertTrue("typed " + typed, typed >= 20 && typed < 2000);
        assertFalse(chip.keyPressed);
        Thread.sleep(300);
        assertEquals(typed, chip.typed.length());
    }

    @Test
    public void storesTheUsbProductName() throws Exception {
        js("document.querySelector('[data-tab=settings]').click();"
                + "document.getElementById('readUsbIdentity').click()");
        waitFor("!document.getElementById('usbProductEnabled').disabled");
        assertEquals("\"CH9329\"", js("document.getElementById('usbProduct').value"));
        js("document.getElementById('usbProductEnabled').click();"
                + "document.getElementById('usbProduct').value = 'My Keyboard';"
                + "document.getElementById('saveUsbIdentity').click()");
        waitForJob();
        assertEquals("My Keyboard", chip.usbStrings[1]);
        assertEquals("WCH", chip.usbStrings[0]);
        assertEquals("only the product name is custom", (byte) 0x82, chip.config[36]);
        hold();
    }

    @Test
    public void unpluggingIsShown() throws Exception {
        chip.disconnect();
        waitFor("document.getElementById('connectionBadge').textContent === '연결 안 됨'");
    }
}
