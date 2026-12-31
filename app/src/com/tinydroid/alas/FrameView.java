package com.tinydroid.alas;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.Log;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import java.io.IOException;
import java.nio.ByteBuffer;

final class FrameView extends SurfaceView implements SurfaceHolder.Callback {
    static { System.loadLibrary("frame"); }
    private static native boolean unpack(ByteBuffer rgb, Bitmap target);
    private final boolean fullscreen;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private volatile Thread reader;
    private volatile boolean displayed;
    boolean hasFrame() { return displayed; }

    FrameView(Context c, boolean fullscreen) {
        super(c);
        this.fullscreen = fullscreen;
        getHolder().addCallback(this);
    }

    @Override protected void onMeasure(int wSpec, int hSpec) {
        if (fullscreen) { super.onMeasure(wSpec, hSpec); return; }
        int w = MeasureSpec.getSize(wSpec);
        setMeasuredDimension(w, Math.round(w * 9f / 16f));
    }

    @Override public void surfaceCreated(SurfaceHolder h) {
        displayed = false;
        reader = new Thread(this::render, fullscreen ? "tiny-screen" : "tiny-preview");
        reader.start();
    }
    @Override public void surfaceChanged(SurfaceHolder h, int format, int w, int height) {}
    @Override public void surfaceDestroyed(SurfaceHolder h) {
        Thread old = reader;
        reader = null;
        if (old != null) old.interrupt();
    }

    private boolean active() { return reader == Thread.currentThread(); }
    private void render() {
        Bitmap bitmap = Bitmap.createBitmap(FrameProtocol.WIDTH, FrameProtocol.HEIGHT, Bitmap.Config.ARGB_8888);
        try {
            while (active()) {
                if (!Guest.running()) { displayed = false; Thread.sleep(250); continue; }
                try (FrameBus.Capture capture = new FrameBus.Capture(getContext())) {
                    long previous = -1;
                    int width = 0, height = 0;
                    while (active() && Guest.running()) {
                        long start = SystemClock.elapsedRealtime();
                        long seq = capture.acquire();
                        boolean changed = seq != previous || width != getWidth() || height != getHeight();
                        if (changed && !unpack(capture.pixels, bitmap)) throw new IOException("RGB 转换失败");
                        capture.release();
                        if (changed && active()) {
                            width = getWidth();
                            height = getHeight();
                            if (drawFrame(bitmap)) {
                                previous = seq;
                                displayed = true;
                            }
                        }
                        // Keep preview requests outside the host's 95 ms continuous video window.
                        Thread.sleep(Math.max(1, (fullscreen ? 33 : 250) - (SystemClock.elapsedRealtime() - start)));
                    }
                } catch (IOException | RuntimeException e) {
                    if (!active()) break;
                    Log.w("TinyDroid", "FrameBus 暂不可用，尝试 ADB 截图", e);
                    // Some kernels do not support the memfd seals used by FB02.
                    try (AlasAdb adb = AlasAdb.connect(AlasActivity.HOST, AlasAdb.port, 2000)) {
                        adb.checkBoot();
                        byte[] png = adb.screenshot();
                        Bitmap backup = BitmapFactory.decodeByteArray(png, 0, png.length);
                        if (backup != null) {
                            if (active() && drawFrame(backup)) displayed = true;
                            backup.recycle();
                        }
                    } catch (IOException | RuntimeException ignored) {}
                    Thread.sleep(750);
                }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } finally { bitmap.recycle(); }
    }

    private boolean drawFrame(Bitmap image) {
        Canvas canvas = getHolder().lockCanvas();
        if (canvas == null) return false;
        try {
            if (!active()) return false;
            FrameProtocol.Viewport v = new FrameProtocol.Viewport(canvas.getWidth(), canvas.getHeight());
            canvas.drawColor(Color.BLACK);
            canvas.drawBitmap(image, null, new Rect(v.left, v.top, v.left + v.width, v.top + v.height), paint);
            return true;
        } finally { getHolder().unlockCanvasAndPost(canvas); }
    }
}
