/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 *
 * The bridge between page and app follows the Android version of HID Desk, part of Web Virtual
 * Keyboard (https://github.com/wnddud0818/Web-Virtual-Keyboard), licensed under the EUPL-1.2 and
 * combined here under its compatibility clause.
 */
package com.openterface.AOS.hiddesk;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;

import com.openterface.AOS.R;
import com.openterface.AOS.serial.Ch9329Link;
import com.openterface.AOS.serial.UsbDeviceManager;
import com.openterface.AOS.target.HidManager;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Sends files and changes to the target as keystrokes and edits the settings stored in the CH9329.
 * The pages of HID Desk do the work; they come from the assets and have no network access. The
 * video next to the panel stays usable, for instance to click into the decoder on the target.
 */
public class HidDeskFragment extends DialogFragment {
    public interface Host {
        UsbDeviceManager getUsbDeviceManager();
    }

    private static final String TAG = "OP-HIDDESK";
    private static final String HOST = "appassets.androidplatform.net";
    private static final String ASSET_DIR = "hiddesk/";
    private static final String QR_SENDER = "qr/qr-send-installer.html";
    private static final String PAGE = "https://" + HOST + "/" + ASSET_DIR + "index.html";
    private static final String CONTENT_POLICY = "default-src 'none'; script-src 'self'; "
            + "style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; "
            + "base-uri 'none'; form-action 'none'; frame-src 'none'; object-src 'none'";
    private static final int MAX_MESSAGE = 2_000_000;
    private static final int MAX_SAVED_BYTES = 1_000_000;
    private static final int MAX_WRITE_BYTES = 4096;
    private static final int REPORT_SIZE = 9;
    private static final int MAX_REPORTS = 32;
    private static final int CONNECTION_CHECK_MS = 1000;
    private static final int TEXT_ZOOM = 120;
    private static final float PORTRAIT_HEIGHT = 0.62f;
    private static final float LANDSCAPE_WIDTH = 0.45f;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> new Thread(r, "HidDeskIo"));
    private final ExecutorService reads = Executors.newSingleThreadExecutor(r -> new Thread(r, "HidDeskRead"));
    private final ScheduledExecutorService timer =
            Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "HidDeskTimer"));

    private Context appContext;
    private UsbDeviceManager device;
    private WebView web;
    private volatile HidDeskPort port;
    private volatile int session;
    private volatile String batchToken;

    private ActivityResultLauncher<Intent> pickLauncher;
    private ActivityResultLauncher<Intent> saveLauncher;
    private ValueCallback<Uri[]> pickCallback;
    private String saveRequest;
    private byte[] saveBytes;

    private final Runnable connectionCheck = new Runnable() {
        @Override
        public void run() {
            if (port != null && !device.isConnected()) {
                closePort();
                script("disconnected(" + JSONObject.quote(appContext.getString(R.string.hiddesk_not_connected)) + ")");
            }
            main.postDelayed(this, CONNECTION_CHECK_MS);
        }
    };

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        appContext = requireContext().getApplicationContext();
        device = ((Host) requireActivity()).getUsbDeviceManager();
        pickLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (pickCallback == null) return;
            pickCallback.onReceiveValue(
                    WebChromeClient.FileChooserParams.parseResult(result.getResultCode(), result.getData()));
            pickCallback = null;
        });
        saveLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            Uri uri = result.getResultCode() == Activity.RESULT_OK && result.getData() != null
                    ? result.getData().getData() : null;
            finishSave(uri);
        });
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Dialog dialog = super.onCreateDialog(savedInstanceState);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(false);
        return dialog;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_hid_desk, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        view.findViewById(R.id.hiddesk_close).setOnClickListener(v -> dismiss());
        try {
            web = new WebView(requireContext());
        } catch (RuntimeException e) {
            // No WebView installed, or it is being updated right now
            Log.e(TAG, "WebView not available", e);
            Toast.makeText(appContext, R.string.hiddesk_no_webview, Toast.LENGTH_LONG).show();
            dismiss();
            return;
        }
        ((FrameLayout) view.findViewById(R.id.hiddesk_web)).addView(web);
        setupWeb();
        web.loadUrl(PAGE);
        connectionCheck.run();
    }

    @Override
    public void onStart() {
        super.onStart();
        setupWindow();
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        setupWindow();
    }

    @Override
    public void onStop() {
        super.onStop();
        // The system may freeze the process in the background, with a key held down.
        HidDeskPort active = port;
        if (active != null) active.cancelBatch();
        script("background()");
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        main.removeCallbacksAndMessages(null);
        closePort();
        if (pickCallback != null) pickCallback.onReceiveValue(null);
        pickCallback = null;
        if (web != null) {
            web.removeJavascriptInterface("HidNative");
            web.destroy();
            web = null;
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        // Lets the port close first, which releases the keys
        io.execute(timer::shutdown);
        io.shutdown();
        reads.shutdown();
    }

    /** Bottom part of the screen, or the right part in landscape; the video keeps the rest. */
    private void setupWindow() {
        Window window = getDialog() == null ? null : getDialog().getWindow();
        if (window == null) return;
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        DisplayMetrics metrics = requireActivity().getResources().getDisplayMetrics();
        boolean portrait = metrics.heightPixels > metrics.widthPixels;
        window.setGravity(portrait ? Gravity.BOTTOM : Gravity.END);
        window.setLayout(
                portrait ? ViewGroup.LayoutParams.MATCH_PARENT : (int) (metrics.widthPixels * LANDSCAPE_WIDTH),
                portrait ? (int) (metrics.heightPixels * PORTRAIT_HEIGHT) : ViewGroup.LayoutParams.MATCH_PARENT);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWeb() {
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setBlockNetworkLoads(true);
        settings.setTextZoom(TEXT_ZOOM);
        web.addJavascriptInterface(new Bridge(), "HidNative");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return asset(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true; // the bridge is only for the page in the assets
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                Log.e(TAG, "Page process gone");
                dismissAllowingStateLoss();
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    Log.e(TAG, message.message() + " (" + message.sourceId() + ":" + message.lineNumber() + ")");
                }
                return true;
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (pickCallback != null) pickCallback.onReceiveValue(null);
                pickCallback = callback;
                try {
                    pickLauncher.launch(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"));
                } catch (ActivityNotFoundException e) {
                    pickCallback = null;
                    return false;
                }
                return true;
            }
        });
    }

    private WebResourceResponse asset(Uri url) {
        String path = url.getPath();
        if ("https".equals(url.getScheme()) && HOST.equals(url.getHost()) && path != null
                && (path.startsWith("/" + ASSET_DIR) || path.equals("/" + QR_SENDER)) && !path.contains("..")) {
            String type = path.endsWith(".html") ? "text/html" : path.endsWith(".js") ? "application/javascript"
                    : path.endsWith(".css") ? "text/css" : "text/plain";
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-store");
            headers.put("Content-Security-Policy", CONTENT_POLICY);
            try {
                return new WebResourceResponse(type, "UTF-8", 200, "OK", headers,
                        appContext.getAssets().open(path.substring(1)));
            } catch (IOException e) {
                Log.e(TAG, "Missing page file " + path);
            }
        }
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", Collections.emptyMap(),
                new ByteArrayInputStream(new byte[0]));
    }

    private void closePort() {
        HidDeskPort active = port;
        port = null;
        if (active == null) return;
        active.cancelBatch();
        io.execute(active::close); // may have to wait for the reply to the last key
    }

    // ---- Requests of the page ----

    private final class Bridge {
        /** Called by android-bridge.js on a WebView thread; the answer goes to {@link #reply}. */
        @JavascriptInterface
        public void postMessage(String message) {
            if (message == null || message.length() > MAX_MESSAGE) return;
            final String id;
            final String method;
            final JSONObject args;
            try {
                JSONObject request = new JSONObject(message);
                id = request.getString("id");
                method = request.getString("method");
                args = request.optJSONObject("args") == null ? new JSONObject() : request.getJSONObject("args");
            } catch (JSONException e) {
                return;
            }
            if (method.equals("save")) {
                main.post(() -> startSave(id, args));
                return;
            }
            if (method.equals("cancelBatch")) {
                HidDeskPort active = port;
                if (active != null && args.optString("token").equals(batchToken)) active.cancelBatch();
                reply(id, true, null);
                return;
            }
            if (method.equals("keyboardBatch") && port != null) {
                // Before queueing, so that a cancel that follows right away is not lost
                port.prepareBatch();
                batchToken = args.optString("token");
            }
            try {
                (method.equals("read") ? reads : io).execute(() -> handle(id, method, args));
            } catch (RejectedExecutionException e) {
                Log.d(TAG, "Request after closing: " + method);
            }
        }
    }

    private void handle(String id, String method, JSONObject args) {
        try {
            Object value;
            switch (method) {
                case "select":
                    if (!device.isConnected()) throw new IOException("not connected");
                    int baudRate = device.getCurrentBaudrate();
                    value = new JSONObject().put("device", "openterface")
                            .put("baudRate", baudRate > 0 ? baudRate : device.getPreferredBaudrate());
                    break;
                case "open":
                    if (!device.isConnected()) throw new IOException("not connected");
                    if (port != null) port.close();
                    main.post(HidManager::unlockAll);
                    port = new HidDeskPort(() -> device.openSession("hiddesk"), timer);
                    value = new JSONObject().put("session", ++session);
                    break;
                case "read": {
                    HidDeskPort active = port;
                    byte[] bytes = active == null || args.optInt("session") != session ? null : active.read();
                    value = bytes == null ? new JSONObject().put("done", true)
                            : new JSONObject().put("data", Base64.encodeToString(bytes, Base64.NO_WRAP));
                    break;
                }
                case "write": {
                    byte[] bytes = Base64.decode(args.getString("data"), Base64.DEFAULT);
                    if (bytes.length == 0 || bytes.length > MAX_WRITE_BYTES) throw new IOException("write size");
                    openPort(args).write(bytes);
                    value = true;
                    break;
                }
                case "keyboardBatch": {
                    HidDeskPort.BatchResult result = openPort(args).sendBatch(reports(args));
                    value = new JSONObject().put("completed", result.completed).put("cancelled", result.cancelled);
                    if (result.failure != null) {
                        reply(id, value, describe(result.failure));
                        return;
                    }
                    break;
                }
                case "close":
                    if (args.optInt("session") == session && port != null) {
                        port.close();
                        port = null;
                    }
                    value = true;
                    break;
                case "baudRateSaved":
                    // Applies when the device is plugged in again, which is also when the chip switches
                    device.setPreferredBaudrate(args.getInt("baudRate"));
                    value = true;
                    break;
                default:
                    throw new IOException("unknown request " + method);
            }
            reply(id, value, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | JSONException | RuntimeException e) {
            Log.w(TAG, method + " failed: " + e);
            reply(id, null, describe(e));
        }
    }

    private HidDeskPort openPort(JSONObject args) throws IOException {
        HidDeskPort active = port;
        if (active == null || args.optInt("session") != session) throw new IOException("port closed");
        return active;
    }

    /** Records of modifier, six keys and a 16 bit pause. */
    private static HidDeskPort.Report[] reports(JSONObject args) throws JSONException, IOException {
        byte[] data = Base64.decode(args.getString("data"), Base64.DEFAULT);
        if (data.length == 0 || data.length % REPORT_SIZE != 0 || data.length > MAX_REPORTS * REPORT_SIZE) {
            throw new IOException("batch size");
        }
        HidDeskPort.Report[] reports = new HidDeskPort.Report[data.length / REPORT_SIZE];
        for (int i = 0; i < reports.length; i++) {
            int at = i * REPORT_SIZE;
            byte[] report = new byte[8];
            report[0] = data[at];
            System.arraycopy(data, at + 1, report, 2, 6);
            reports[i] = new HidDeskPort.Report(report, (data[at + 7] & 0xFF) << 8 | (data[at + 8] & 0xFF));
        }
        return reports;
    }

    private String describe(Exception e) {
        int message;
        if (!device.isConnected()) message = R.string.hiddesk_not_connected;
        else if (e instanceof UsbDeviceManager.PortBusyException) message = R.string.send_busy;
        else if (e instanceof Ch9329Link.RejectedException) message = R.string.hiddesk_rejected;
        else message = R.string.send_failed;
        return appContext.getString(message);
    }

    private void reply(String id, Object value, String error) {
        try {
            JSONObject reply = new JSONObject().put("id", id).put("value", value == null ? JSONObject.NULL : value);
            if (error != null) reply.put("error", error);
            main.post(() -> script("receive(" + reply + ")"));
        } catch (JSONException e) {
            Log.e(TAG, "Reply cannot be encoded", e);
        }
    }

    private void script(String call) {
        if (web != null) web.evaluateJavascript("window.AndroidHid&&AndroidHid." + call + ";", null);
    }

    // ---- Saving files the page has made ----

    private void startSave(String id, JSONObject args) {
        if (saveRequest != null) {
            reply(id, null, appContext.getString(R.string.qr_save_failed));
            return;
        }
        try {
            byte[] bytes = Base64.decode(args.getString("data"), Base64.DEFAULT);
            if (bytes.length > MAX_SAVED_BYTES) throw new IOException("file too large");
            saveRequest = id;
            saveBytes = bytes;
            saveLauncher.launch(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(args.optString("mime", "application/octet-stream").split(";", 2)[0])
                    .putExtra(Intent.EXTRA_TITLE, args.getString("name").replaceAll("[\\\\/\\x00-\\x1f]", "_")));
        } catch (IOException | JSONException | RuntimeException e) {
            Log.e(TAG, "Could not offer the file", e);
            saveRequest = null;
            saveBytes = null;
            reply(id, null, appContext.getString(R.string.qr_save_failed));
        }
    }

    private void finishSave(@Nullable Uri uri) {
        final String id = saveRequest;
        final byte[] bytes = saveBytes;
        saveRequest = null;
        saveBytes = null;
        if (id == null) return;
        if (uri == null) {
            reply(id, null, appContext.getString(R.string.hiddesk_save_cancelled));
            return;
        }
        io.execute(() -> {
            try (OutputStream out = appContext.getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException("no output stream");
                out.write(bytes);
                reply(id, true, null);
            } catch (IOException | RuntimeException e) {
                Log.e(TAG, "Could not save the file", e);
                reply(id, null, appContext.getString(R.string.qr_save_failed));
            }
        });
    }
}
