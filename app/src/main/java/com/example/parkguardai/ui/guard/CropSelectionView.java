package com.example.parkguardai.ui.guard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import com.example.parkguardai.R;

import java.util.ArrayList;
import java.util.List;

/** Vùng chọn ảnh cắt có thể kéo/chỉnh góc, đồng thời hiển thị nhiều khung biển số khi quét đa xe. */
public final class CropSelectionView extends View {
    private static final float MIN_BOX_W = 0.04f;
    private static final float MIN_BOX_H = 0.04f;

    private final RectF selection = new RectF(0.22f, 0.35f, 0.78f, 0.65f);
    private final List<RectF> detectedBoxes = new ArrayList<>();
    private final Paint shade = new Paint();
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint multiBorder = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path overlayPath = new Path();
    private final float density;
    private int dragMode;
    private float lastX;
    private float lastY;

    public CropSelectionView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        shade.setColor(0x66000000);

        border.setColor(Color.WHITE);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(3f * density);

        multiBorder.setColor(Color.parseColor("#10B981"));
        multiBorder.setStyle(Paint.Style.STROKE);
        multiBorder.setStrokeWidth(3f * density);

        badgeBgPaint.setColor(Color.parseColor("#D90F172A"));
        badgeBgPaint.setStyle(Paint.Style.FILL);

        badgeTextPaint.setColor(Color.parseColor("#10B981"));
        badgeTextPaint.setTextSize(11f * density);
        badgeTextPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));

        setContentDescription(getResources().getString(R.string.guard_review_crop_accessibility));
    }

    public RectF getNormalizedSelection() { return new RectF(selection); }

    /** Đặt 1 khung theo tọa độ chuẩn hóa 0..1 của view; bảo vệ vẫn có thể kéo chỉnh. */
    public void setNormalizedSelection(RectF value) {
        detectedBoxes.clear();
        selection.set(clampBox(value));
        invalidate();
    }

    /** Đặt danh sách các khung biển số AI phát hiện được (1 hoặc nhiều xe). */
    public void setDetectedBoxes(@Nullable List<RectF> boxes) {
        detectedBoxes.clear();
        if (boxes == null || boxes.isEmpty()) {
            invalidate();
            return;
        }
        if (boxes.size() == 1) {
            setNormalizedSelection(boxes.get(0));
            return;
        }
        for (RectF box : boxes) {
            if (box != null) {
                detectedBoxes.add(clampBox(box));
            }
        }
        if (!detectedBoxes.isEmpty()) {
            selection.set(detectedBoxes.get(0));
        }
        invalidate();
    }

    private RectF clampBox(RectF value) {
        float left = clamp(value.left, 0f, 1f - MIN_BOX_W);
        float top = clamp(value.top, 0f, 1f - MIN_BOX_H);
        float right = clamp(value.right, left + MIN_BOX_W, 1f);
        float bottom = clamp(value.bottom, top + MIN_BOX_H, 1f);
        return new RectF(left, top, right, bottom);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float corner = 8f * density;

        if (detectedBoxes.size() > 1) {
            overlayPath.reset();
            overlayPath.setFillType(Path.FillType.EVEN_ODD);
            overlayPath.addRect(0f, 0f, w, h, Path.Direction.CW);
            for (RectF box : detectedBoxes) {
                overlayPath.addRoundRect(
                        box.left * w, box.top * h, box.right * w, box.bottom * h,
                        corner, corner, Path.Direction.CW);
            }
            canvas.drawPath(overlayPath, shade);

            float badgePadH = 5f * density;
            float badgeH = 16f * density;
            for (int i = 0; i < detectedBoxes.size(); i++) {
                RectF box = detectedBoxes.get(i);
                float l = box.left * w;
                float t = box.top * h;
                float r = box.right * w;
                float b = box.bottom * h;
                canvas.drawRoundRect(l, t, r, b, corner, corner, multiBorder);

                String label = "#" + (i + 1);
                float textW = badgeTextPaint.measureText(label);
                float badgeW = textW + badgePadH * 2f;
                float bx = Math.max(4f, Math.min(w - badgeW - 4f, l));
                float by = t >= badgeH + 6f ? t - badgeH - 4f : Math.min(h - badgeH - 4f, t + 4f);
                RectF badgeRect = new RectF(bx, by, bx + badgeW, by + badgeH);
                canvas.drawRoundRect(badgeRect, 4f * density, 4f * density, badgeBgPaint);
                Paint.FontMetrics fm = badgeTextPaint.getFontMetrics();
                float textY = by + (badgeH - fm.ascent - fm.descent) / 2f;
                canvas.drawText(label, bx + badgePadH, textY, badgeTextPaint);
            }
            return;
        }

        float l = selection.left * w;
        float t = selection.top * h;
        float r = selection.right * w;
        float b = selection.bottom * h;
        canvas.drawRect(0, 0, w, t, shade);
        canvas.drawRect(0, b, w, h, shade);
        canvas.drawRect(0, t, l, b, shade);
        canvas.drawRect(r, t, w, b, shade);
        canvas.drawRoundRect(l, t, r, b, corner, corner, border);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (getWidth() == 0 || getHeight() == 0) return false;
        float x = event.getX() / getWidth();
        float y = event.getY() / getHeight();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                float edge = 0.09f;
                dragMode = Math.abs(x - selection.left) < edge && Math.abs(y - selection.top) < edge ? 1
                        : Math.abs(x - selection.right) < edge && Math.abs(y - selection.bottom) < edge ? 2
                        : selection.contains(x, y) ? 3 : 0;
                if (dragMode == 0 && detectedBoxes.size() > 1) {
                    for (RectF box : detectedBoxes) {
                        if (box.contains(x, y)) {
                            selection.set(box);
                            dragMode = 3;
                            break;
                        }
                    }
                }
                if (dragMode != 0 && detectedBoxes.size() > 1) {
                    detectedBoxes.clear();
                    invalidate();
                }
                lastX = x;
                lastY = y;
                return dragMode != 0;
            case MotionEvent.ACTION_MOVE:
                float dx = x - lastX;
                float dy = y - lastY;
                if (dragMode == 1) {
                    selection.left = clamp(x, 0f, selection.right - MIN_BOX_W);
                    selection.top = clamp(y, 0f, selection.bottom - MIN_BOX_H);
                } else if (dragMode == 2) {
                    selection.right = clamp(x, selection.left + MIN_BOX_W, 1f);
                    selection.bottom = clamp(y, selection.top + MIN_BOX_H, 1f);
                } else if (dragMode == 3) {
                    dx = clamp(dx, -selection.left, 1f - selection.right);
                    dy = clamp(dy, -selection.top, 1f - selection.bottom);
                    selection.offset(dx, dy);
                }
                lastX = x;
                lastY = y;
                invalidate();
                return dragMode != 0;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragMode = 0;
                performClick();
                return true;
            default: return false;
        }
    }

    @Override public boolean performClick() { super.performClick(); return true; }

    private float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
