package com.scanpro.smartyt.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public class UiIconDrawable extends Drawable {
    public static final int HOME = 0;
    public static final int HOME_FILLED = 1;
    public static final int SHORTS = 2;
    public static final int LIVE = 3;
    public static final int SETTINGS = 4;
    public static final int SEARCH = 5;
    public static final int BACK = 6;
    public static final int CLOSE = 7;
    public static final int PLAY = 8;
    public static final int PAUSE = 9;
    public static final int FULLSCREEN = 10;
    public static final int FULLSCREEN_EXIT = 11;
    public static final int AUDIO = 12;
    public static final int BRAND_PLAY = 13;

    private final int type;
    private final Paint paint;
    private int color;
    private final Path path = new Path();
    private final RectF rect = new RectF();

    public UiIconDrawable(int type, int color) {
        this.type = type;
        this.color = color;
        this.paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        this.paint.setColor(color);
        this.paint.setStrokeCap(Paint.Cap.ROUND);
        this.paint.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setIconColor(int color) {
        if (this.color != color) {
            this.color = color;
            this.paint.setColor(color);
            invalidateSelf();
        }
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Rect b = getBounds();
        float size = Math.min(b.width(), b.height());
        if (size <= 0) return;

        float cx = b.exactCenterX();
        float cy = b.exactCenterY();
        float s = size / 24f;
        float sw = Math.max(1.5f, 1.9f * s);
        paint.setColor(color);

        canvas.save();
        canvas.translate(cx - 12f * s, cy - 12f * s);
        canvas.scale(s, s);
        paint.setStrokeWidth(sw / s);

        switch (type) {
            case HOME:
            case HOME_FILLED: {
                path.reset();
                path.moveTo(4f, 10.5f);
                path.lineTo(12f, 4f);
                path.lineTo(20f, 10.5f);
                path.lineTo(20f, 20f);
                path.lineTo(14.5f, 20f);
                path.lineTo(14.5f, 14f);
                path.lineTo(9.5f, 14f);
                path.lineTo(9.5f, 20f);
                path.lineTo(4f, 20f);
                path.close();
                paint.setStyle(type == HOME_FILLED ? Paint.Style.FILL : Paint.Style.STROKE);
                canvas.drawPath(path, paint);
                break;
            }
            case SHORTS: {
                path.reset();
                path.moveTo(14.5f, 3.5f);
                path.lineTo(6.5f, 12.5f);
                path.lineTo(11.5f, 12.5f);
                path.lineTo(9.5f, 20.5f);
                path.lineTo(17.5f, 11.5f);
                path.lineTo(12.5f, 11.5f);
                path.close();
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawPath(path, paint);
                break;
            }
            case LIVE: {
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(12f, 12f, 2.5f, paint);
                paint.setStyle(Paint.Style.STROKE);
                rect.set(7.5f, 7.5f, 16.5f, 16.5f);
                canvas.drawArc(rect, -45f, 90f, false, paint);
                canvas.drawArc(rect, 135f, 90f, false, paint);
                rect.set(4f, 4f, 20f, 20f);
                canvas.drawArc(rect, -40f, 80f, false, paint);
                canvas.drawArc(rect, 140f, 80f, false, paint);
                break;
            }
            case SETTINGS: {
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawLine(4f, 7f, 20f, 7f, paint);
                canvas.drawLine(4f, 12f, 20f, 12f, paint);
                canvas.drawLine(4f, 17f, 20f, 17f, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(9f, 7f, 2.2f, paint);
                canvas.drawCircle(15.5f, 12f, 2.2f, paint);
                canvas.drawCircle(10.5f, 17f, 2.2f, paint);
                break;
            }
            case SEARCH: {
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawCircle(10.5f, 10.5f, 6.2f, paint);
                canvas.drawLine(15.2f, 15.2f, 20f, 20f, paint);
                break;
            }
            case BACK: {
                paint.setStyle(Paint.Style.STROKE);
                path.reset();
                path.moveTo(14.5f, 5.5f);
                path.lineTo(8f, 12f);
                path.lineTo(14.5f, 18.5f);
                canvas.drawPath(path, paint);
                break;
            }
            case CLOSE: {
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawLine(6.5f, 6.5f, 17.5f, 17.5f, paint);
                canvas.drawLine(17.5f, 6.5f, 6.5f, 17.5f, paint);
                break;
            }
            case PLAY:
            case BRAND_PLAY: {
                paint.setStyle(Paint.Style.FILL);
                path.reset();
                path.moveTo(8.5f, 6.2f);
                path.lineTo(18f, 12f);
                path.lineTo(8.5f, 17.8f);
                path.close();
                canvas.drawPath(path, paint);
                break;
            }
            case PAUSE: {
                paint.setStyle(Paint.Style.FILL);
                rect.set(6.8f, 5.5f, 10.4f, 18.5f);
                canvas.drawRoundRect(rect, 1f, 1f, paint);
                rect.set(13.6f, 5.5f, 17.2f, 18.5f);
                canvas.drawRoundRect(rect, 1f, 1f, paint);
                break;
            }
            case FULLSCREEN: {
                paint.setStyle(Paint.Style.STROKE);
                path.reset();
                path.moveTo(4.5f, 9.5f); path.lineTo(4.5f, 4.5f); path.lineTo(9.5f, 4.5f);
                path.moveTo(14.5f, 4.5f); path.lineTo(19.5f, 4.5f); path.lineTo(19.5f, 9.5f);
                path.moveTo(19.5f, 14.5f); path.lineTo(19.5f, 19.5f); path.lineTo(14.5f, 19.5f);
                path.moveTo(9.5f, 19.5f); path.lineTo(4.5f, 19.5f); path.lineTo(4.5f, 14.5f);
                canvas.drawPath(path, paint);
                break;
            }
            case FULLSCREEN_EXIT: {
                paint.setStyle(Paint.Style.STROKE);
                path.reset();
                path.moveTo(9f, 4.5f); path.lineTo(9f, 9f); path.lineTo(4.5f, 9f);
                path.moveTo(15f, 4.5f); path.lineTo(15f, 9f); path.lineTo(19.5f, 9f);
                path.moveTo(19.5f, 15f); path.lineTo(15f, 15f); path.lineTo(15f, 19.5f);
                path.moveTo(4.5f, 15f); path.lineTo(9f, 15f); path.lineTo(9f, 19.5f);
                canvas.drawPath(path, paint);
                break;
            }
            case AUDIO: {
                paint.setStyle(Paint.Style.STROKE);
                rect.set(5f, 5f, 19f, 19f);
                canvas.drawArc(rect, 180f, 180f, false, paint);
                paint.setStyle(Paint.Style.FILL);
                rect.set(4.5f, 12f, 8f, 19f);
                canvas.drawRoundRect(rect, 1.5f, 1.5f, paint);
                rect.set(16f, 12f, 19.5f, 19f);
                canvas.drawRoundRect(rect, 1.5f, 1.5f, paint);
                break;
            }
        }
        canvas.restore();
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}