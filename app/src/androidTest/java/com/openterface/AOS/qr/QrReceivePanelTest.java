package com.openterface.AOS.qr;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.fragment.app.DialogFragment;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.openterface.AOS.ICameraHelper;
import com.openterface.AOS.R;
import com.openterface.AOS.activity.MainActivity;
import com.openterface.AOS.video.Luminance;
import com.serenegiant.usb.IFrameCallback;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicReference;

/** Plays a recorded transfer into the panel as if it came from the capture device. */
@RunWith(AndroidJUnit4.class)
public class QrReceivePanelTest {
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;

    private final AtomicReference<IFrameCallback> callback = new AtomicReference<>();
    private final ICameraHelper camera = (ICameraHelper) Proxy.newProxyInstance(
            ICameraHelper.class.getClassLoader(), new Class<?>[] {ICameraHelper.class}, (proxy, method, args) -> {
                if (method.getName().equals("setFrameCallback")) callback.set((IFrameCallback) args[0]);
                return null;
            });

    private static DialogFragment panel(MainActivity activity) {
        activity.getSupportFragmentManager().executePendingTransactions();
        return (DialogFragment) activity.getSupportFragmentManager().findFragmentByTag("qr_receive");
    }

    @Test
    public void showsTheReceivedFile() throws Exception {
        String[] names = InstrumentationRegistry.getInstrumentation().getContext().getAssets().list("qr");
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                activity.getVideoFrames().attach(camera);
                activity.getVideoFrames().setFrameSize(WIDTH, HEIGHT);
                activity.showQrReceivePanel();
                assertNotNull(panel(activity));
            });
            assertNotNull("the panel listens to the video", callback.get());

            AtomicReference<Integer> listed = new AtomicReference<>(0);
            for (int round = 0; round < 40 && listed.get() == 0; round++) {
                Luminance picture = ZxingQrDecoderTest.load(InstrumentationRegistry.getInstrumentation()
                        .getContext().getAssets(), names[round % names.length], WIDTH, HEIGHT);
                ByteBuffer frame = ByteBuffer.allocateDirect(WIDTH * HEIGHT * 3 / 2);
                frame.put(picture.pixels);
                frame.rewind();
                callback.get().onFrame(frame);
                Thread.sleep(300);
                scenario.onActivity(activity -> listed.set(
                        ((LinearLayout) panel(activity).requireView().findViewById(R.id.qr_transfers)).getChildCount()));
            }
            assertEquals(1, (int) listed.get());
            scenario.onActivity(activity -> {
                TextView name = panel(activity).requireView().findViewById(R.id.qr_item_name);
                TextView details = panel(activity).requireView().findViewById(R.id.qr_item_details);
                assertEquals("보고서 1.bin", name.getText().toString());
                assertTrue(details.getText().toString(), !details.getText().toString().contains("\n"));
            });
            // Leave time to look at it when run with -e hold <ms>
            Thread.sleep(Long.parseLong(InstrumentationRegistry.getArguments().getString("hold", "0")));
            scenario.onActivity(activity -> {
                panel(activity).dismiss();
                activity.getSupportFragmentManager().executePendingTransactions();
            });
            assertEquals("the camera callback is given back", null, callback.get());
        }
    }
}
