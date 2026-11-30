package com.example.parkguardai.data.datasource;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.ExifInterface;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Đọc ảnh đúng chiều, chuẩn hóa vùng cắt biển số và tạo JPEG crop; ảnh gốc luôn nguyên vẹn. */
public final class GuardImageProcessor {
    public Bitmap loadPreview(File original) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(original.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("Image unreadable");
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / sample > 4096) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        Bitmap bitmap = BitmapFactory.decodeFile(original.getAbsolutePath(), options);
        if (bitmap == null) throw new IOException("Image unreadable");
        int orientation = new ExifInterface(original.getAbsolutePath())
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        Matrix transform = new Matrix();
        if (orientation == ExifInterface.ORIENTATION_ROTATE_90) transform.postRotate(90);
        else if (orientation == ExifInterface.ORIENTATION_ROTATE_180) transform.postRotate(180);
        else if (orientation == ExifInterface.ORIENTATION_ROTATE_270) transform.postRotate(270);
        if (transform.isIdentity()) return bitmap;
        Bitmap rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(),
                transform, true);
        bitmap.recycle();
        return rotated;
    }

    public void saveCrop(Bitmap preview, RectF normalizedSelection, File output) throws IOException {
        float left = Math.max(0f, Math.min(1f, normalizedSelection.left));
        float top = Math.max(0f, Math.min(1f, normalizedSelection.top));
        float right = Math.max(0f, Math.min(1f, normalizedSelection.right));
        float bottom = Math.max(0f, Math.min(1f, normalizedSelection.bottom));
        int x = Math.max(0, Math.min(preview.getWidth() - 1, Math.round(left * preview.getWidth())));
        int y = Math.max(0, Math.min(preview.getHeight() - 1, Math.round(top * preview.getHeight())));
        int width = Math.min(preview.getWidth() - x, Math.round((right - left) * preview.getWidth()));
        int height = Math.min(preview.getHeight() - y, Math.round((bottom - top) * preview.getHeight()));
        if (width < 32 || height < 20) throw new IOException("Crop too small");
        Bitmap crop = Bitmap.createBitmap(preview, x, y, width, height);
        try {
            saveBitmapJpeg(crop, output, 92);
        } finally {
            crop.recycle();
        }
    }

    /** Mở rộng bounding box theo tỷ lệ padding an toàn trong biên ảnh. */
    public static RectF expandBox(RectF box, int imgW, int imgH, float padFactorX, float padFactorY) {
        float padX = box.width() * padFactorX;
        float padY = box.height() * padFactorY;
        return new RectF(
                Math.max(0f, box.left - padX),
                Math.max(0f, box.top - padY),
                Math.min((float) imgW, box.right + padX),
                Math.min((float) imgH, box.bottom + padY)
        );
    }

    /** Cắt bitmap an toàn theo khung tọa độ pixel đã clamp trong ảnh nguồn. */
    @Nullable
    public static Bitmap cropBox(@Nullable Bitmap source, @Nullable RectF pixelBox) {
        if (source == null || source.isRecycled() || pixelBox == null) return null;
        int left = Math.max(0, Math.min(source.getWidth() - 1, (int) Math.floor(pixelBox.left)));
        int top = Math.max(0, Math.min(source.getHeight() - 1, (int) Math.floor(pixelBox.top)));
        int right = Math.max(left, Math.min(source.getWidth(), (int) Math.ceil(pixelBox.right)));
        int bottom = Math.max(top, Math.min(source.getHeight(), (int) Math.ceil(pixelBox.bottom)));
        int width = right - left;
        int height = bottom - top;
        if (width <= 4 || height <= 4) return null;
        return Bitmap.createBitmap(source, left, top, width, height);
    }

    /** Chuẩn hóa tọa độ pixel sang dải [0..1] để lưu trữ độc lập độ phân giải. */
    public static float[] toNormalizedBox(RectF pixelBox, int imgW, int imgH) {
        float safeW = Math.max(1f, (float) imgW);
        float safeH = Math.max(1f, (float) imgH);
        float l = clamp01(pixelBox.left / safeW);
        float t = clamp01(pixelBox.top / safeH);
        float r = clamp01(pixelBox.right / safeW);
        float b = clamp01(pixelBox.bottom / safeH);
        if (r < l) r = l;
        if (b < t) b = t;
        return new float[]{l, t, r, b};
    }

    /** Khôi phục RectF tọa độ pixel từ mảng chuẩn hóa [left, top, right, bottom]. */
    public static RectF fromNormalizedBox(float[] norm, int imgW, int imgH) {
        if (norm == null || norm.length < 4) return new RectF();
        float l = clamp01(norm[0]) * imgW;
        float t = clamp01(norm[1]) * imgH;
        float r = clamp01(norm[2]) * imgW;
        float b = clamp01(norm[3]) * imgH;
        return new RectF(l, t, Math.max(l + 1f, r), Math.max(t + 1f, b));
    }

    /** Lưu Bitmap ra JPEG trên ổ đĩa và đồng bộ bộ đệm. */
    public static void saveBitmapJpeg(Bitmap bitmap, File output, int quality) throws IOException {
        File parent = output.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try (FileOutputStream stream = new FileOutputStream(output)) {
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)) {
                throw new IOException("Bitmap compress failed");
            }
            stream.getFD().sync();
        }
    }

    /**
     * Ghép 1 hoặc nhiều ảnh vùng biển số thành dải ảnh xem trước rõ nét cho bản nháp và hồ sơ.
     */
    @Nullable
    public static Bitmap buildPlateStripBitmap(@Nullable List<Bitmap> crops) {
        if (crops == null || crops.isEmpty()) return null;
        List<Bitmap> valid = new ArrayList<>();
        for (Bitmap b : crops) {
            if (b != null && !b.isRecycled() && b.getWidth() > 0 && b.getHeight() > 0) {
                valid.add(b);
            }
        }
        if (valid.isEmpty()) return null;
        if (valid.size() == 1) {
            Bitmap single = valid.get(0);
            Bitmap.Config cfg = single.getConfig() != null ? single.getConfig() : Bitmap.Config.ARGB_8888;
            return single.copy(cfg, false);
        }

        final int targetH = 220;
        final int pad = 12;
        final int gap = 12;
        int[] slotWidths = new int[valid.size()];
        int totalWidth = pad * 2 + gap * (valid.size() - 1);
        for (int i = 0; i < valid.size(); i++) {
            Bitmap b = valid.get(i);
            int w = Math.round((float) b.getWidth() * targetH / Math.max(1, b.getHeight()));
            w = Math.max(120, Math.min(420, w));
            slotWidths[i] = w;
            totalWidth += w;
        }
        int totalHeight = targetH + pad * 2;
        Bitmap strip = Bitmap.createBitmap(totalWidth, totalHeight, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(strip);
        canvas.drawColor(Color.parseColor("#0F172A"));

        Paint imgPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(2f);
        borderPaint.setColor(Color.parseColor("#38BDF8"));

        Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        badgeBgPaint.setStyle(Paint.Style.FILL);
        badgeBgPaint.setColor(Color.parseColor("#CC0F172A"));

        Paint badgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        badgeTextPaint.setColor(Color.parseColor("#38BDF8"));
        badgeTextPaint.setTextSize(22f);
        badgeTextPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));

        int curX = pad;
        for (int i = 0; i < valid.size(); i++) {
            Bitmap src = valid.get(i);
            int slotW = slotWidths[i];
            RectF dst = new RectF(curX, pad, curX + slotW, pad + targetH);
            canvas.drawBitmap(src, null, dst, imgPaint);
            canvas.drawRoundRect(dst, 8f, 8f, borderPaint);

            String label = "#" + (i + 1);
            float textW = badgeTextPaint.measureText(label);
            RectF badgeRect = new RectF(curX + 6f, pad + 6f, curX + 18f + textW, pad + 34f);
            canvas.drawRoundRect(badgeRect, 6f, 6f, badgeBgPaint);
            canvas.drawText(label, curX + 12f, pad + 28f, badgeTextPaint);

            curX += slotW + gap;
        }
        return strip;
    }

    /** Phóng đại ảnh cắt biển số nhỏ để ML Kit OCR đọc ký tự chính xác hơn. */
    public static Bitmap prepareForOcr(Bitmap crop) {
        if (crop.getWidth() < 320 || crop.getHeight() < 140) {
            int newW = Math.max(1, crop.getWidth() * 2);
            int newH = Math.max(1, crop.getHeight() * 2);
            return Bitmap.createScaledBitmap(crop, newW, newH, true);
        }
        return crop;
    }

    /** Xoay nhẹ bitmap theo góc nghiêng (độ) để thử OCR khi biển số bị nghiêng. */
    public static Bitmap rotateBitmap(Bitmap source, float degrees) {
        Matrix matrix = new Matrix();
        matrix.postRotate(degrees);
        return Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), matrix, true);
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
