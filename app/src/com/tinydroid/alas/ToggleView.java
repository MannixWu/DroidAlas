package com.tinydroid.alas;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.View;

/** A capsule (iOS style) switch for boolean settings. */
public final class ToggleView extends View {
    public interface OnChange { void onChanged(boolean on); }

    private static final int C_ON = 0xFF2EB3A5;
    private static final int C_OFF = 0xFF2A3540;
    private static final int C_THUMB = 0xFFE8EDF2;

    private boolean checked;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final OnChange listener;
    private final float pad;

    public ToggleView(Context c, boolean initial, OnChange l) {
        super(c);
        checked = initial;
        listener = l;
        pad = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 3, getResources().getDisplayMetrics());
        setClickable(true);
        setFocusable(true);
    }

    public boolean isChecked() { return checked; }

    public void setChecked(boolean on) {
        if (checked == on) return;
        checked = on;
        invalidate();
    }

    public void toggle() {
        checked = !checked;
        invalidate();
        if (listener != null) listener.onChanged(checked);
    }

    @Override public boolean performClick() {
        toggle();
        return true;
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        float r = h / 2f;
        paint.setColor(checked ? C_ON : C_OFF);
        canvas.drawRoundRect(new RectF(0, 0, w, h), r, r, paint);
        float tr = r - pad;
        paint.setColor(C_THUMB);
        canvas.drawCircle(checked ? w - r : r, h / 2f, tr, paint);
    }
}
