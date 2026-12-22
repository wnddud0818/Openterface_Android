/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.fragment;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModelProvider;

import com.openterface.AOS.R;
import com.openterface.AOS.qr.QrFrameReader;
import com.openterface.AOS.qr.QrProgressView;
import com.openterface.AOS.qr.QrReceiveViewModel;
import com.openterface.AOS.qr.QrTransfer;
import com.openterface.AOS.qr.QrTransferAssembler;
import com.openterface.AOS.qr.ZxingQrDecoder;
import com.openterface.AOS.target.HidManager;
import com.openterface.AOS.utils.TextHidSender;
import com.openterface.AOS.video.VideoFrameHub;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Receives text and files from the target computer, which shows them as an animated QR code
 * (qr-send.html). The panel floats over the video and leaves touch and keyboard input outside of
 * it to the activity, so the page on the target can still be operated.
 */
public class QrReceiveFragment extends DialogFragment {
    public interface Host {
        VideoFrameHub getVideoFrames();
    }

    private static final String TAG = "OP-QR";
    private static final String SENDER_ASSET = "qr/qr-send-installer.html";
    private static final String SHARED_DIR = "shared";
    private static final int WIDTH_DP = 340;
    private static final int MARGIN_DP = 12;
    private static final int STATUS_INTERVAL_MS = 1000;
    private static final int PREVIEW_CHARACTERS = 300;
    private static final int MAX_LISTED_MISSING = 12;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean cancelTyping = new AtomicBoolean();
    private QrReceiveViewModel model;
    private VideoFrameHub frames;
    private QrFrameReader reader;
    private boolean typing;
    private boolean positioned;
    private ActivityResultLauncher<Intent> saveLauncher;

    private TextView count;
    private TextView status;
    private TextView note;
    private TextView typeSender;
    private QrProgressView progress;
    private LinearLayout transferList;

    private final Runnable statusTick = new Runnable() {
        @Override
        public void run() {
            showStatus();
            main.postDelayed(this, STATUS_INTERVAL_MS);
        }
    };

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        model = new ViewModelProvider(requireActivity()).get(QrReceiveViewModel.class);
        saveLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            QrTransfer transfer = model.pendingSave;
            model.pendingSave = null;
            Uri uri = result.getResultCode() == Activity.RESULT_OK && result.getData() != null
                    ? result.getData().getData() : null;
            if (uri != null && transfer != null) save(transfer, uri);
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
        return inflater.inflate(R.layout.fragment_qr_receive, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        count = view.findViewById(R.id.qr_count);
        status = view.findViewById(R.id.qr_status);
        note = view.findViewById(R.id.qr_note);
        progress = view.findViewById(R.id.qr_progress);
        transferList = view.findViewById(R.id.qr_transfers);
        typeSender = view.findViewById(R.id.qr_type_sender);
        view.findViewById(R.id.qr_close).setOnClickListener(v -> dismiss());
        view.findViewById(R.id.qr_reset).setOnClickListener(v -> reset());
        view.findViewById(R.id.qr_title).setOnTouchListener(new DragListener());
        typeSender.setOnClickListener(v -> onTypeSenderClicked());
        for (QrTransfer transfer : model.transfers) addTransfer(transfer);
        showProgress(null);
    }

    @Override
    public void onStart() {
        super.onStart();
        setupWindow();
        if (getActivity() instanceof Host) {
            frames = ((Host) getActivity()).getVideoFrames();
            startReading();
        }
        statusTick.run();
    }

    @Override
    public void onStop() {
        super.onStop();
        main.removeCallbacks(statusTick);
        cancelTyping.set(true);
        if (frames != null) frames.setTap(null);
        if (reader != null) reader.close();
        reader = null;
    }

    private void setupWindow() {
        Window window = getDialog() == null ? null : getDialog().getWindow();
        if (window == null) return;
        // Not focusable: hardware keys keep going to the target computer.
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        float density = getResources().getDisplayMetrics().density;
        int margin = (int) (MARGIN_DP * density);
        int available = getResources().getDisplayMetrics().widthPixels - 2 * margin;
        WindowManager.LayoutParams params = window.getAttributes();
        params.width = Math.min((int) (WIDTH_DP * density), available);
        params.height = WindowManager.LayoutParams.WRAP_CONTENT;
        params.gravity = Gravity.BOTTOM | Gravity.END;
        if (!positioned) {
            params.x = margin;
            params.y = margin;
            positioned = true;
        }
        window.setAttributes(params);
    }

    /** The title moves the panel out of the way of the QR code. */
    private final class DragListener implements View.OnTouchListener {
        private float lastX;
        private float lastY;

        @Override
        public boolean onTouch(View view, MotionEvent event) {
            Window window = getDialog() == null ? null : getDialog().getWindow();
            if (window == null) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastX = event.getRawX();
                    lastY = event.getRawY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    WindowManager.LayoutParams params = window.getAttributes();
                    int maxX = getResources().getDisplayMetrics().widthPixels - params.width;
                    int maxY = getResources().getDisplayMetrics().heightPixels - window.getDecorView().getHeight();
                    params.x = clamp(params.x - Math.round(event.getRawX() - lastX), maxX);
                    params.y = clamp(params.y - Math.round(event.getRawY() - lastY), maxY);
                    lastX = event.getRawX();
                    lastY = event.getRawY();
                    window.setAttributes(params);
                    return true;
                default:
                    return true;
            }
        }

        private int clamp(int value, int max) {
            return Math.max(0, Math.min(value, Math.max(0, max)));
        }
    }

    private void startReading() {
        final ZxingQrDecoder decoder;
        try {
            decoder = new ZxingQrDecoder();
        } catch (LinkageError e) {
            Log.e(TAG, "QR decoder not available", e);
            note.setText(R.string.qr_decoder_missing);
            return;
        }
        reader = new QrFrameReader(decoder, this::onCodes);
        frames.setTap(reader);
    }

    // ---- Receiving ----

    /** Reader thread. The assembler is shared with {@link #reset()} on the main thread. */
    private void onCodes(List<String> texts) {
        for (String text : texts) {
            QrTransfer completed = null;
            String error = null;
            synchronized (model.assembler) {
                try {
                    QrTransferAssembler.Outcome outcome = model.assembler.accept(text, SystemClock.elapsedRealtime());
                    if (outcome == QrTransferAssembler.Outcome.IGNORED) continue;
                    if (outcome == QrTransferAssembler.Outcome.COMPLETED) completed = model.assembler.getTransfer();
                } catch (IOException e) {
                    Log.e(TAG, "Received transfer cannot be restored", e);
                    error = e.getMessage();
                }
            }
            final QrTransfer transfer = completed;
            final String failure = error;
            main.post(() -> {
                if (transfer != null) model.transfers.add(transfer);
                if (getView() == null) return;
                if (transfer != null) {
                    addTransfer(transfer);
                    requireView().performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                }
                showProgress(failure);
            });
        }
    }

    private void reset() {
        synchronized (model.assembler) {
            model.assembler.reset();
        }
        showProgress(null);
    }

    private void showProgress(@Nullable String failure) {
        boolean[] cells;
        int received;
        synchronized (model.assembler) {
            cells = new boolean[model.assembler.getTotal()];
            for (int i = 0; i < cells.length; i++) cells[i] = model.assembler.hasPart(i);
            received = model.assembler.getReceived();
        }
        progress.setCells(cells);
        count.setText(getString(R.string.progress_format, String.valueOf(received), String.valueOf(cells.length)));
        if (failure != null) {
            note.setText(getString(R.string.qr_note_damaged, failure));
        } else if (cells.length == 0) {
            note.setText(R.string.qr_note_waiting);
        } else if (received == cells.length) {
            note.setText(R.string.qr_note_complete);
        } else if (cells.length - received <= MAX_LISTED_MISSING) {
            List<Integer> missing = new ArrayList<>();
            for (int i = 0; i < cells.length; i++) if (!cells[i]) missing.add(i + 1);
            note.setText(getString(R.string.qr_note_missing, TextUtils.join(", ", missing)));
        } else {
            note.setText(getString(R.string.qr_note_receiving, received * 100 / cells.length));
        }
        showStatus();
    }

    private void showStatus() {
        if (frames == null || !frames.isAttached()) {
            status.setText(R.string.qr_status_no_video);
        } else {
            status.setText(getString(R.string.qr_status_video, frames.getWidth(), frames.getHeight()));
        }
    }

    private void addTransfer(QrTransfer transfer) {
        View item = getLayoutInflater().inflate(R.layout.item_qr_transfer, transferList, false);
        TextView name = item.findViewById(R.id.qr_item_name);
        TextView details = item.findViewById(R.id.qr_item_details);
        name.setText(transfer.isText() ? getString(R.string.qr_text) : transfer.name);
        String size = Formatter.formatShortFileSize(requireContext(), transfer.data.length);
        String line = getString(R.string.qr_item_details, size, transfer.durationMs / 1000f);
        if (!transfer.sizeMatches) line += "\n" + getString(R.string.qr_size_mismatch);
        details.setText(line);
        View copy = item.findViewById(R.id.qr_item_copy);
        if (transfer.isText()) {
            String text = transfer.text();
            TextView preview = item.findViewById(R.id.qr_item_preview);
            preview.setVisibility(View.VISIBLE);
            preview.setText(text.length() > PREVIEW_CHARACTERS ? text.substring(0, PREVIEW_CHARACTERS) : text);
            copy.setOnClickListener(v -> copy(text));
        } else {
            copy.setVisibility(View.GONE);
        }
        item.findViewById(R.id.qr_item_save).setOnClickListener(v -> chooseFile(transfer));
        item.findViewById(R.id.qr_item_share).setOnClickListener(v -> share(transfer));
        transferList.addView(item, 0);
    }

    // ---- Using what was received ----

    private void copy(String text) {
        try {
            ClipboardManager clipboard = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("QR", text));
            toast(R.string.qr_copied);
        } catch (RuntimeException e) {
            // The clipboard has a size limit of about 1 MB
            toast(R.string.qr_too_large_to_copy);
        }
    }

    private void chooseFile(QrTransfer transfer) {
        model.pendingSave = transfer;
        try {
            saveLauncher.launch(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(transfer.mimeType)
                    .putExtra(Intent.EXTRA_TITLE, fileName(transfer)));
        } catch (android.content.ActivityNotFoundException e) {
            model.pendingSave = null;
            toast(R.string.qr_save_failed);
        }
    }

    private void save(QrTransfer transfer, Uri uri) {
        Context app = requireContext().getApplicationContext();
        new Thread(() -> {
            int message = R.string.qr_saved;
            try (OutputStream out = app.getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException("no output stream");
                out.write(transfer.data);
            } catch (IOException | RuntimeException e) {
                Log.e(TAG, "Could not save the received file", e);
                message = R.string.qr_save_failed;
            }
            final int text = message;
            main.post(() -> Toast.makeText(app, text, Toast.LENGTH_SHORT).show());
        }, "qr-save").start();
    }

    private void share(QrTransfer transfer) {
        Context context = requireContext();
        try {
            File directory = new File(context.getCacheDir(), SHARED_DIR);
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("no cache directory");
            File file = new File(directory, fileName(transfer));
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(transfer.data);
            }
            Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".files", file);
            Intent send = new Intent(Intent.ACTION_SEND)
                    .setType(transfer.mimeType)
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            send.setClipData(ClipData.newRawUri(null, uri));
            startActivity(Intent.createChooser(send, fileName(transfer)));
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "Could not share the received file", e);
            toast(R.string.qr_share_failed);
        }
    }

    private static String fileName(QrTransfer transfer) {
        return transfer.isText() ? "text.txt" : transfer.name;
    }

    // ---- Installing the sender page on the target ----

    private void onTypeSenderClicked() {
        if (typing) {
            cancelTyping.set(true);
            return;
        }
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.qr_type_sender)
                .setMessage(R.string.qr_type_sender_explanation)
                .setPositiveButton(R.string.qr_type_sender_start, (dialog, which) -> typeSenderPage())
                .setNegativeButton(R.string.permission_cancel, null)
                .show();
    }

    private void typeSenderPage() {
        if (typing) return;
        final String page;
        try {
            page = readAsset(SENDER_ASSET);
        } catch (IOException e) {
            toast(R.string.send_failed);
            return;
        }
        typing = true;
        cancelTyping.set(false);
        HidManager.unlockAll();
        typeSender.setText(getString(R.string.qr_type_sender_progress, 0));
        new Thread(() -> {
            TextHidSender.Result result;
            final int[] shown = {0};
            try {
                result = TextHidSender.sendLiteral(page, true, cancelTyping, (completed, total) -> {
                    int percent = completed * 100 / total;
                    if (percent == shown[0]) return;
                    shown[0] = percent;
                    main.post(() -> {
                        if (typing && getView() != null) {
                            typeSender.setText(getString(R.string.qr_type_sender_progress, percent));
                        }
                    });
                });
            } catch (InterruptedException e) {
                result = TextHidSender.Result.CANCELLED;
            }
            final TextHidSender.Result finalResult = result;
            main.post(() -> {
                typing = false;
                if (getView() == null) return;
                typeSender.setText(R.string.qr_type_sender);
                toast(finalResult == TextHidSender.Result.COMPLETED
                        ? R.string.qr_type_sender_done : finalResult.message);
            });
        }, "qr-type-sender").start();
    }

    private String readAsset(String name) throws IOException {
        try (InputStream in = requireContext().getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int read; (read = in.read(buffer)) >= 0; ) out.write(buffer, 0, read);
            return new String(out.toByteArray(), StandardCharsets.US_ASCII);
        }
    }

    private void toast(int message) {
        Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
    }
}
