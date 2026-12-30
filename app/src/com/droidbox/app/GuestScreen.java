package com.droidbox.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shows the droidbox guest screen full screen (same plumbing as droidbox's own MainActivity). */
public final class GuestScreen extends Activity implements SurfaceHolder.Callback, View.OnTouchListener {
    private static final int SLEEP = 223, WAKE = 224;
    private static final int C_PANEL = 0xD9141B22, C_BTN = 0xFF2A3540, C_TEXT = 0xFFE8EDF2;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SurfaceView screen;
    private FrameLayout root;
    private LinearLayout floatPanel, dock;
    private TextView floatBubble;
    private String navMode = "float";
    private int dockWidth;
    private boolean floatPlaced;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        SharedPreferences sp = getSharedPreferences("alas_ui", MODE_PRIVATE);
        navMode = sp.getString("nav_guest", "float");

        screen = new SurfaceView(this);
        screen.getHolder().addCallback(this);
        screen.setOnTouchListener(this);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.addView(screen, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        buildNav();
        setContentView(root);

        getWindow().setDecorFitsSystemWindows(false);
        WindowManager.LayoutParams p = getWindow().getAttributes();
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        getWindow().setAttributes(p);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowInsetsController c = getWindow().getInsetsController();
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        c.hide(WindowInsets.Type.systemBars());
        Native.onTurned = () -> handler.post(this::turn);
        turn();
        applyNavMode();
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
            if (!floatPlaced) placeFloatDefault();
        });
    }

    // ------------------------------------------------------------------ navigation overlay

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private static GradientDrawable round(int fill, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        return d;
    }

    /** one navigation key: icon glyph on a rounded button */
    private TextView key(String glyph, float sp, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(glyph);
        t.setTextSize(sp);
        t.setTextColor(C_TEXT);
        t.setGravity(Gravity.CENTER);
        t.setBackground(round(C_BTN, dp(12)));
        t.setClickable(true);
        t.setOnClickListener(l);
        return t;
    }

    private LinearLayout.LayoutParams lp(int w, int h, float weight) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.setMargins(dp(2), dp(2), dp(2), dp(2));
        return p;
    }

    private void buildNav() {
        dockWidth = dp(56);

        // ---- floating bubble: draggable, stays where the user leaves it
        floatBubble = new TextView(this);
        floatBubble.setText("☰");
        floatBubble.setTextSize(18);
        floatBubble.setTextColor(C_TEXT);
        floatBubble.setGravity(Gravity.CENTER);
        floatBubble.setBackground(round(C_PANEL, dp(22)));
        floatBubble.setAlpha(0.85f);
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(dp(44), dp(44));
        flp.gravity = Gravity.TOP | Gravity.START;
        root.addView(floatBubble, flp);
        enableDrag(floatBubble);

        // ---- keys panel: pops up at the bottom centre of the screen; the bubble itself does not move
        floatPanel = new LinearLayout(this);
        floatPanel.setOrientation(LinearLayout.HORIZONTAL);
        floatPanel.setGravity(Gravity.CENTER_VERTICAL);
        floatPanel.setPadding(dp(3), dp(3), dp(3), dp(3));
        floatPanel.setBackground(round(C_PANEL, dp(16)));
        floatPanel.setVisibility(View.GONE);
        floatPanel.addView(key("□", 18, v -> press(KeyEvent.KEYCODE_APP_SWITCH)), lp(dp(48), dp(44), 0f));
        floatPanel.addView(key("○", 18, v -> press(KeyEvent.KEYCODE_HOME)), lp(dp(48), dp(44), 0f));
        floatPanel.addView(key("◁", 18, v -> press(KeyEvent.KEYCODE_BACK)), lp(dp(48), dp(44), 0f));
        floatPanel.addView(key("侧边", 11, v -> setNavMode("dock")), lp(dp(44), dp(44), 0f));
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        plp.bottomMargin = dp(30);
        root.addView(floatPanel, plp);

        // ---- dock: keys fill the whole right edge; the guest picture shifts to its left
        dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.VERTICAL);
        dock.setGravity(Gravity.CENTER_HORIZONTAL);
        dock.setPadding(dp(3), dp(8), dp(3), dp(8));
        dock.setBackgroundColor(C_PANEL);
        dock.addView(key("□", 24, v -> press(KeyEvent.KEYCODE_APP_SWITCH)), lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        dock.addView(key("○", 24, v -> press(KeyEvent.KEYCODE_HOME)), lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        dock.addView(key("◁", 24, v -> press(KeyEvent.KEYCODE_BACK)), lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        dock.addView(key("悬浮", 11, v -> setNavMode("float")), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(40), 0f));
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dockWidth, ViewGroup.LayoutParams.MATCH_PARENT);
        dlp.gravity = Gravity.END;
        root.addView(dock, dlp);
        dock.setVisibility(View.GONE);
    }

    /** Applies the navigation mode: floating widget, right-side dock, or none. */
    private void applyNavMode() {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) screen.getLayoutParams();
        boolean dockOn = "dock".equals(navMode);
        boolean floatOn = "float".equals(navMode);
        int margin = dockOn ? dockWidth : 0;
        if (lp.rightMargin != margin) {
            lp.rightMargin = margin;
            screen.setLayoutParams(lp);
        }
        dock.setVisibility(dockOn ? View.VISIBLE : View.GONE);
        floatBubble.setVisibility(floatOn ? View.VISIBLE : View.GONE);
        if (!floatOn) floatPanel.setVisibility(View.GONE);
        handler.postDelayed(this::reapplySurface, 50);
    }

    private void setNavMode(String mode) {
        navMode = mode;
        getSharedPreferences("alas_ui", MODE_PRIVATE).edit().putString("nav_guest", mode).apply();
        floatPanel.setVisibility(View.GONE);
        applyNavMode();
    }

    private void toggleFloatPanel() {
        floatPanel.setVisibility(floatPanel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
    }

    private void enableDrag(View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startL, startT;
            boolean moved;

            @Override public boolean onTouch(View v, MotionEvent e) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) floatBubble.getLayoutParams();
                switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startL = lp.leftMargin;
                    startT = lp.topMargin;
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (!moved && (Math.abs(dx) > dp(5) || Math.abs(dy) > dp(5))) moved = true;
                    if (moved) {
                        int maxL = Math.max(0, root.getWidth() - floatBubble.getWidth());
                        int maxT = Math.max(0, root.getHeight() - floatBubble.getHeight());
                        lp.leftMargin = Math.max(0, Math.min(maxL, startL + (int) dx));
                        lp.topMargin = Math.max(0, Math.min(maxT, startT + (int) dy));
                        floatBubble.setLayoutParams(lp);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (!moved) toggleFloatPanel();
                    return true;
                }
                return false;
            }
        });
    }

    private void placeFloatDefault() {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) floatBubble.getLayoutParams();
        int rw = root.getWidth(), rh = root.getHeight();
        if (rw <= 0 || rh <= 0) return;
        // the window ignores the display cutout, so root can be wider than the visible screen: clamp to the screen
        android.graphics.Rect vis = getWindowManager().getCurrentWindowMetrics().getBounds();
        int maxL = Math.max(0, Math.min(rw, vis.width()) - floatBubble.getWidth() - dp(6));
        lp.leftMargin = maxL;
        lp.topMargin = Math.min(rh, vis.height()) / 2 - floatBubble.getHeight() / 2;
        floatBubble.setLayoutParams(lp);
        floatPlaced = true;
    }
    // ------------------------------------------------------------------ activity lifecycle

    @Override protected void onStart() {
        super.onStart();
        press(WAKE);
    }

    /** True while the control screen is in front: only then the guest's sound is let through. */
    static volatile boolean visible;

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        // The previous activity's surface may be destroyed after ours is created, which clears the native window size:
        // apply ours again once the transition has settled.
        handler.postDelayed(this::reapplySurface, 300);
        handler.postDelayed(this::reapplySurface, 1200);
    }

    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has) handler.postDelayed(this::reapplySurface, 200);
    }

    private void reapplySurface() {
        SurfaceHolder h = screen == null ? null : screen.getHolder();
        if (h == null) return;
        android.view.Surface s = h.getSurface();
        if (s != null && s.isValid()) Native.surface(s, screen.getWidth(), screen.getHeight());
    }

    @Override protected void onPause() {
        visible = false;
        super.onPause();
    }

    @Override protected void onStop() {
        super.onStop();
        visible = false;
        // Do NOT send the sleep key here: the guest must keep running (and drawing) while ALAS works in the background.
        Native.onTurned = null;
    }

    private void turn() {
        int t = Native.turn();
        if (t < 0) return;
        final int up = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, down = ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
                left = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, right = ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
        int want = (t < 4 ? new int[] {up, left, down, right} : new int[] {left, down, right, up})[t & 3];
        if (getRequestedOrientation() != want) setRequestedOrientation(want);
    }

    private static void press(int code) {
        Native.key(KeyEvent.ACTION_DOWN, code, 0, 0, 0);
        Native.key(KeyEvent.ACTION_UP, code, 0, 0, 0);
    }

    @Override public void surfaceCreated(SurfaceHolder h) {}
    @Override public void surfaceChanged(SurfaceHolder h, int format, int width, int height) {
        Native.surface(h.getSurface(), width, height);
    }
    @Override public void surfaceDestroyed(SurfaceHolder h) { Native.surface(null, 0, 0); }

    @Override public boolean onTouch(View v, MotionEvent e) {
        int action = e.getActionMasked(), i = e.getActionIndex(), n = e.getPointerCount();
        switch (action) {
        case MotionEvent.ACTION_MOVE:
            for (int k = 0; k < n; k++) Native.touch(2, e.getPointerId(k), e.getX(k), e.getY(k), k < n - 1);
            break;
        case MotionEvent.ACTION_DOWN:
        case MotionEvent.ACTION_POINTER_DOWN: Native.touch(0, e.getPointerId(i), e.getX(i), e.getY(i), false); break;
        case MotionEvent.ACTION_UP:
        case MotionEvent.ACTION_POINTER_UP: Native.touch(1, e.getPointerId(i), e.getX(i), e.getY(i), false); break;
        case MotionEvent.ACTION_CANCEL: Native.touch(3, e.getPointerId(0), e.getX(), e.getY(), false); break;
        default: return false;
        }
        return true;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        if (e.isSystem() || Native.state() != Native.SHOWN) return super.dispatchKeyEvent(e);
        Native.key(e.getAction(), code, e.getScanCode(), e.getMetaState(), e.getRepeatCount());
        return true;
    }
}
