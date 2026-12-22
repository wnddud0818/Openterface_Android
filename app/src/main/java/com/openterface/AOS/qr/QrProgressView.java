/*
 * This file is part of the Openterface Mini KVM App Android version.
 * Licensed under the GNU Affero General Public License, version 3.
 */
package com.openterface.AOS.qr;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.openterface.AOS.R;

/** One cell per frame of the transfer; the sender's position in the round is easy to follow. */
public final class QrProgressView extends View {
    private static final int MIN_CELL_DP = 5;
    private static final int MAX_CELL_DP = 18;
    private static final int MAX_ROWS = 10;

    private final Paint paint = new Paint();
    private final int emptyColor;
    private final int filledColor;
    private boolean[] cells = new boolean[0];

    public QrProgressView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        emptyColor = ContextCompat.getColor(context, R.color.qr_cell_empty);
        filledColor = ContextCompat.getColor(context, R.color.qr_cell_received);
    }

    public void setCells(boolean[] received) {
        boolean resize = received.length != cells.length;
        cells = received;
        if (resize) requestLayout();
        invalidate();
    }

    private int columns(int width) {
        float density = getResources().getDisplayMetrics().density;
        int widest = Math.max(1, (int) (width / (MIN_CELL_DP * density)));
        int fewest = Math.max(1, (int) (width / (MAX_CELL_DP * density)));
        int columns = fewest;
        while (columns < widest && shown(columns) > columns * 4) columns++;
        return columns;
    }

    /** With more frames than cells fit, a cell stands for several frames. */
    private int shown(int columns) {
        return Math.min(cells.length, columns * MAX_ROWS);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int columns = columns(width);
        int rows = (shown(columns) + columns - 1) / columns;
        setMeasuredDimension(width, rows * width / columns);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int columns = columns(getWidth());
        int shown = shown(columns);
        float size = (float) getWidth() / columns;
        float gap = Math.max(1, size * 0.15f);
        for (int cell = 0; cell < shown; cell++) {
            int from = (int) ((long) cell * cells.length / shown);
            int to = (int) ((long) (cell + 1) * cells.length / shown);
            boolean filled = true;
            for (int i = from; i < to; i++) filled &= cells[i];
            paint.setColor(filled ? filledColor : emptyColor);
            float x = cell % columns * size;
            float y = cell / columns * size;
            canvas.drawRect(x, y, x + size - gap, y + size - gap, paint);
        }
    }
}
