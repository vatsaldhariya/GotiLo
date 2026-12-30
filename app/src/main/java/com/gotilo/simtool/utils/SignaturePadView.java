package com.gotilo.simtool.utils;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.util.Base64;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;

public class SignaturePadView extends View {

    public interface OnSignatureChangeListener {
        void onSignatureChanged(boolean hasSignature);
    }

    private final Path drawPath = new Path();
    private final Paint drawPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private float lastX;
    private float lastY;
    private float totalStrokeDistance = 0f;
    private boolean hasSignature = false;
    private OnSignatureChangeListener listener;

    public SignaturePadView(Context context) {
        super(context);
        init();
    }

    public SignaturePadView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public SignaturePadView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        drawPaint.setColor(Color.BLACK);
        drawPaint.setStyle(Paint.Style.STROKE);
        drawPaint.setStrokeJoin(Paint.Join.ROUND);
        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setStrokeWidth(6f);
    }

    public void setOnSignatureChangeListener(OnSignatureChangeListener listener) {
        this.listener = listener;
    }

    public boolean hasSignature() {
        return hasSignature;
    }

    public void clear() {
        drawPath.reset();
        totalStrokeDistance = 0f;
        if (hasSignature) {
            hasSignature = false;
            if (listener != null) {
                listener.onSignatureChanged(false);
            }
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawPath(drawPath, drawPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;

        float x = event.getX();
        float y = event.getY();

        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                drawPath.moveTo(x, y);
                drawPath.lineTo(x + 0.1f, y + 0.1f);
                lastX = x;
                lastY = y;
                invalidate();
                return true;

            case MotionEvent.ACTION_MOVE:
                float dx = Math.abs(x - lastX);
                float dy = Math.abs(y - lastY);
                if (dx >= 2f || dy >= 2f) {
                    drawPath.quadTo(lastX, lastY, (x + lastX) / 2f, (y + lastY) / 2f);
                    totalStrokeDistance += (float) Math.hypot(dx, dy);
                    lastX = x;
                    lastY = y;

                    if (!hasSignature && totalStrokeDistance >= 30f) {
                        hasSignature = true;
                        if (listener != null) {
                            listener.onSignatureChanged(true);
                        }
                    }
                    invalidate();
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                drawPath.lineTo(lastX, lastY);
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                invalidate();
                return true;

            default:
                return super.onTouchEvent(event);
        }
    }

    public String exportSignatureBase64() {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || !hasSignature) return null;

        int maxWidth = 600;
        float scale = w > maxWidth ? (float) maxWidth / w : 1f;
        int outW = Math.max(1, Math.round(w * scale));
        int outH = Math.max(1, Math.round(h * scale));

        Bitmap bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
        Canvas exportCanvas = new Canvas(bitmap);
        exportCanvas.drawColor(Color.WHITE);
        exportCanvas.scale(scale, scale);

        Paint exportPaint = new Paint(drawPaint);
        exportPaint.setColor(Color.BLACK);
        exportCanvas.drawPath(drawPath, exportPaint);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos);
        bitmap.recycle();

        String encoded = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
        return "data:image/png;base64," + encoded;
    }
}