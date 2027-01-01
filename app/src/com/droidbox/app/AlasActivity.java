package com.droidbox.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.net.Uri;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.database.Cursor;
import android.provider.OpenableColumns;
import java.io.FileOutputStream;
import java.io.InputStream;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** ALAS · Droidbox: hangar page (live guest preview + scheduler control), ALAS WebUI page, settings page. */
public final class AlasActivity extends Activity {
    static final String HOST = "127.0.0.1";
    static final int ADB_PORT_DEFAULT = 5566;      // 客机 adbd（guest system/build.prop 的 service.adb.tcp.port）
    static final int ALAS_PORT_DEFAULT = 22267;    // ALAS WebUI（deploy.yaml WebuiPort）
    static final int OCR_PORT_DEFAULT = 22268;     // 外挂 OCR（deploy.yaml OcrServerPort / OcrClientAddress）
    // 实际用的端口：每次启动时检测，被别的程序占着就自动换一个空端口，并写回 ALAS 配置
    volatile int adbPort = ADB_PORT_DEFAULT;
    volatile int alasPort = ALAS_PORT_DEFAULT;
    volatile int ocrPort = OCR_PORT_DEFAULT;

    static final int C_BG = 0xFF0E1318, C_CARD = 0xFF171E25, C_CARD2 = 0xFF202A32,
            C_TEXT = 0xFFE8EDF2, C_MUTED = 0xFF8B98A6, C_ACCENT = 0xFF2EB3A5,
            C_ACCENT_SOFT = 0x332EB3A5, C_DANGER = 0xFFDE5A5F, C_LINE = 0xFF283440;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Guest guest;
    private AlasProot proot;

    private FrameLayout content;
    private View pageHangar, pageWeb, pageSettings;
    private final TextView[] navLabels = new TextView[3];
    private final View[] navBars = new View[3];
    private WebView web;
    private boolean webLoaded;
    private int tab;
    private ValueCallback<Uri[]> pendingFileChooser;
    private static final int REQ_FILE_CHOOSER = 4001;
    private static final int REQ_ALAS_IMPORT = 4002;

    // hangar page widgets
    private TextView pill, schedState, logView, previewOverlay, logTabApp, logTabAlas;
    private ScrollView logScroll;
    private boolean logAtBottom = true;
    private String alasLogLastText = "";
    private boolean logNoDate;
    private Button btnStart, btnStop;
    // scheduler state as reported by the ALAS WebUI (the scheduler belongs to it, not to us)
    private volatile String schedWeb = "";
    private volatile boolean schedCtlBusy;
    private long schedPollAt;
    private long overviewNavAt;
    private long webReloadAt;
    // the hangar log has two tabs: the app's own output and ALAS's console output
    private final StringBuilder appLogBuf = new StringBuilder();
    private final StringBuilder alasLogBuf = new StringBuilder();
    private boolean logTabAlasSel;

    // settings page widgets
    private TextView setGuest, setSched;
    private TextView setAdb, setWeb, setOcr;
    private TextView setWebZoom;
    private TextView setAlasSrc;
    private TextView setAlasSerial;
    private ToggleView swDesktop, swNavHangar, swLogNoDate;
    private ToggleView swAutoStart, swWatchdog, swKeepAudio, swKeepOverlay;
    private TextView stBattery, stBgRestrict, stAutostart, stOverlay, stNotif;
    private boolean alasBusy;
    private boolean autoStart, watchdog, keepAudio, keepOverlay;
    private volatile boolean autoStartPending, desiredRunning;
    private long watchdogAt;
    private int wdEmptyRounds;
    private boolean tickRunning;
    private volatile boolean exiting;
    // watchdog escalation: several triggerings within a window -> kill the game, then restart ALAS
    private final java.util.ArrayList<Long> wdHits = new java.util.ArrayList<>();
    private long wdEscalateAt;
    private volatile boolean wdEscalating, wdRestartPending;
    private static final long WD_WINDOW_MS = 15 * 60_000L;
    private static final int WD_ESCALATE_HITS = 3;
    private static final long WD_ESCALATE_COOLDOWN_MS = 5 * 60_000L;
    // guest sound: muted unless the control screen (GuestScreen) is open
    private volatile int guestVolState = -1;   // -1 unknown, 0 muted, 1 audible
    private volatile boolean guestVolBusy;
    private int guestRestoreVol = 12;
    private long guestVolAt;

    // hangar log auto-scroll toggle placed in the tab row
    private TextView logAutoBtn;
    private boolean logFollow = true;

    // dashboard: resource numbers parsed from the ALAS log's OCR lines
    private TextView dashOil, dashCoin, dashAp, dashDorm, dashExer, dashGuild, dashTime;
    private java.io.File dashFile;
    private long dashOffset;
    private volatile long dOil = -1, dCoin = -1;
    private volatile int dAp = -1, dApMax = -1, dExer = -1;
    private volatile String dDorm = "", dGuild = "";
    private final java.util.concurrent.atomic.AtomicBoolean dashBusy = new java.util.concurrent.atomic.AtomicBoolean(false);
    private long dashPollAt;

    // ALAS WebUI display preferences (persisted)
    private static final String PREFS = "alas_ui";
    private static final String KEY_MODE = "web_mode", KEY_ZOOM = "web_zoom";
    private static final String[] MODE_KEYS = {"auto", "mobile", "desktop"};
    private static final String[] MODE_NAMES = {"自动", "手机", "电脑"};
    private static final int[] ZOOM_VALUES = {50, 67, 80, 100, 125, 150};
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private String webMode = "auto";
    private int webZoom = 100;

    // guest display + navigation keys (persisted)
    private static final String KEY_RES = "guest_res", KEY_NAV_HANGAR = "nav_hangar", KEY_NAV_GUEST = "nav_guest";
    private static final String KEY_LOG_NODATE = "log_no_date";
    private static final String KEY_LOG_FOLLOW = "log_follow";
    private static final String KEY_AUTO_START = "auto_start", KEY_WATCHDOG = "watchdog";
    private static final String KEY_KEEP_AUDIO = KeepAliveService.KEY_AUDIO, KEY_KEEP_OVERLAY = KeepAliveService.KEY_OVERLAY;
    private static final String RES_DEFAULT = "1280x720";
    private static final String[] RES_VALUES = {"1280x720", "1600x900", "1920x1080", "720x1280", "1080x1920"};
    private static final String[] RES_NAMES = {"1280×720 横屏（默认）", "1600×900 横屏", "1920×1080 横屏", "720×1280 竖屏", "1080×1920 竖屏"};
    private static final String[] NAV_GUEST_KEYS = {"float", "dock", "off"};
    private static final String[] NAV_GUEST_NAMES = {"悬浮窗", "侧边栏", "关闭"};
    private String guestRes = RES_DEFAULT;
    private boolean navHangar = true;
    private String navGuest = "float";
    private LinearLayout quickNav;
    private TextView setRes, setNavGuest;

    private volatile boolean busy;
    private volatile boolean ready;
    private volatile boolean settingsOpen;
    private boolean asked;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        android.content.SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        webMode = sp.getString(KEY_MODE, "auto");
        webZoom = sp.getInt(KEY_ZOOM, 100);
        guestRes = sp.getString(KEY_RES, RES_DEFAULT);
        navHangar = sp.getBoolean(KEY_NAV_HANGAR, true);
        navGuest = sp.getString(KEY_NAV_GUEST, "float");
        logNoDate = sp.getBoolean(KEY_LOG_NODATE, false);
        logFollow = sp.getBoolean(KEY_LOG_FOLLOW, true);
        autoStart = sp.getBoolean(KEY_AUTO_START, false);
        watchdog = sp.getBoolean(KEY_WATCHDOG, false);
        keepAudio = sp.getBoolean(KEY_KEEP_AUDIO, false);
        keepOverlay = sp.getBoolean(KEY_KEEP_OVERLAY, false);
        guest = new Guest(this);
        guest.serve();
        buildShell();
        KeepAliveService.sync(this);
        requestPermissions(Guest.PERMISSIONS, 1);
    }

    // ------------------------------------------------------------------ shell

    private int dp(int v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }

    private static GradientDrawable round(int fill, float radius, int stroke, int strokeW) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (strokeW > 0) d.setStroke(strokeW, stroke);
        return d;
    }

    private TextView tv(String text, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button btn(String text, int bg, int fg, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTextColor(fg);
        b.setBackground(round(bg, dp(10), bg == C_ACCENT ? 0 : C_LINE, bg == C_ACCENT ? 0 : dp(1)));
        b.setStateListAnimator(null);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(C_CARD, dp(14), 0, 0));
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        return c;
    }

    private void buildShell() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(C_BG);

        content = new FrameLayout(this);
        root.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        pageHangar = buildHangarPage();
        pageWeb = buildWebPage();
        pageSettings = buildSettingsPage();
        content.addView(pageHangar);
        content.addView(pageWeb);
        content.addView(pageSettings);

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(C_CARD);
        String[] names = {"挂机", "ALAS", "设置"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setClickable(true);
            item.setOnClickListener(v -> showTab(idx));
            View bar = new View(this);
            bar.setBackgroundColor(C_ACCENT);
            item.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)));
            TextView label = tv(names[i], 13, C_MUTED, false);
            label.setGravity(Gravity.CENTER);
            item.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            nav.addView(item, new LinearLayout.LayoutParams(0, dp(52), 1f));
            navBars[i] = bar;
            navLabels[i] = label;
        }
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        np.gravity = Gravity.BOTTOM;
        root.addView(nav, np);

        // content sits above the nav
        FrameLayout.LayoutParams cp = (FrameLayout.LayoutParams) content.getLayoutParams();
        cp.bottomMargin = dp(52);
        content.setLayoutParams(cp);

        setContentView(root);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        showTab(0);
    }

    private void showTab(int i) {
        tab = i;
        pageHangar.setVisibility(i == 0 ? View.VISIBLE : View.GONE);
        pageWeb.setVisibility(i == 1 ? View.VISIBLE : View.GONE);
        pageSettings.setVisibility(i == 2 ? View.VISIBLE : View.GONE);
        for (int k = 0; k < 3; k++) {
            navLabels[k].setTextColor(k == i ? C_ACCENT : C_MUTED);
            navLabels[k].setTypeface(k == i ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            navBars[k].setVisibility(k == i ? View.VISIBLE : View.INVISIBLE);
        }
        if (i == 1 && !webLoaded) {
            webLoaded = true;
            web.loadUrl("http://127.0.0.1:" + alasPort + "/");
        }
        if (i == 1 && webLoaded) pollSchedState();
        refreshStates();
    }

    // ------------------------------------------------------------------ hangar page

    /** 16:9 SurfaceView showing the guest screen through Native's display socket. */
    static final class PreviewView extends SurfaceView implements SurfaceHolder.Callback {
        PreviewView(Context c) {
            super(c);
            getHolder().addCallback(this);
        }
        @Override protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            setMeasuredDimension(w, Math.round(w * 9f / 16f));
        }
        @Override public void surfaceCreated(SurfaceHolder h) {}
        @Override public void surfaceChanged(SurfaceHolder h, int format, int w, int hh) {
            Native.surface(h.getSurface(), w, hh);
        }
        @Override public void surfaceDestroyed(SurfaceHolder h) { Native.surface(null, 0, 0); }
    }

    private TextView navIcon(String glyph, String desc, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(glyph);
        t.setTextSize(18);
        t.setTextColor(C_TEXT);
        t.setGravity(Gravity.CENTER);
        t.setBackground(round(C_CARD2, dp(10), C_LINE, dp(1)));
        t.setContentDescription(desc);
        t.setClickable(true);
        t.setOnClickListener(l);
        return t;
    }

    private TextView logTab(String text, boolean alas) {
        TextView t = tv(text, 12, C_MUTED, false);
        t.setPadding(dp(12), dp(3), dp(12), dp(3));
        t.setClickable(true);
        t.setOnClickListener(v -> selectLogTab(alas));
        return t;
    }

    /** Switches the hangar log between the app's own output and ALAS's console output. */
    private void selectLogTab(boolean alas) {
        logTabAlasSel = alas;
        logAtBottom = true;
        alasLogLastText = "";
        if (logTabApp != null) {
            logTabApp.setTextColor(alas ? C_MUTED : C_TEXT);
            logTabApp.setTypeface(alas ? Typeface.DEFAULT : Typeface.DEFAULT_BOLD);
            logTabApp.setBackground(alas ? null : round(C_CARD2, dp(10), 0, 0));
        }
        if (logTabAlas != null) {
            logTabAlas.setTextColor(alas ? C_TEXT : C_MUTED);
            logTabAlas.setTypeface(alas ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            logTabAlas.setBackground(alas ? round(C_CARD2, dp(10), 0, 0) : null);
        }
        refreshLogFollowBtn();
        renderLog();
        if (logFollow && logScroll != null) {
            logScroll.post(() -> { if (logScroll != null) logScroll.fullScroll(View.FOCUS_DOWN); });
        }
    }

    private void refreshLogFollowBtn() {
        if (logAutoBtn == null) return;
        logAutoBtn.setText(logFollow ? "自动滚动 开" : "自动滚动 关");
        logAutoBtn.setTextColor(logFollow ? C_ACCENT : C_MUTED);
    }

    private void toggleLogFollow() {
        logFollow = !logFollow;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_LOG_FOLLOW, logFollow).apply();
        refreshLogFollowBtn();
        if (logFollow && logScroll != null) {
            logScroll.post(() -> { if (logScroll != null) logScroll.fullScroll(View.FOCUS_DOWN); });
        }
    }

    private static final int LOG_MAX_LINES = 300;
    private static final int C_LOG_TS = 0xFF6E8091, C_LOG_LINE = 0xFFA8B6C4,
            C_LOG_INFO = 0xFF59B7D6, C_LOG_WARN = 0xFFE5A64B, C_LOG_ERR = 0xFFE56B70, C_LOG_DEBUG = 0xFF8A8FA0;
    private static final java.util.regex.Pattern TS_ALAS =
            java.util.regex.Pattern.compile("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3}");
    private static final java.util.regex.Pattern TS_APP =
            java.util.regex.Pattern.compile("^\\d{2}:\\d{2}:\\d{2}  ");
    private static final java.util.regex.Pattern LVL =
            java.util.regex.Pattern.compile("\\| (INFO|WARNING|ERROR|CRITICAL|DEBUG) \\|");

    /**
     * Turns raw log text into a styled view: timestamps dimmed, level tokens coloured, warnings amber,
     * errors red. If the "omit date" option is on, the leading yyyy-MM-dd of ALAS lines is dropped.
     * Only the last LOG_MAX_LINES lines are shown so the view never grows without bound.
     */
    private CharSequence buildLogText(String text) {
        String[] all = text.split("\n", -1);
        int from = Math.max(0, all.length - LOG_MAX_LINES);
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        for (int i = from; i < all.length; i++) {
            String line = all[i];
            if (line.isEmpty() && i == all.length - 1) continue;
            String shown = line;
            int tsEnd = -1;
            java.util.regex.Matcher m = TS_ALAS.matcher(line);
            if (m.find()) {
                tsEnd = m.end();
                if (logNoDate) {
                    shown = line.substring(11);            // drop "2026-12-31 "
                    tsEnd -= 11;
                }
            } else {
                java.util.regex.Matcher m2 = TS_APP.matcher(line);
                if (m2.find()) tsEnd = m2.end();
            }
            int level = 0;   // 0 normal, 1 info, 2 warn, 3 error, 4 debug
            int lvlStart = -1, lvlEnd = -1;
            java.util.regex.Matcher lm = LVL.matcher(shown);
            if (lm.find()) {
                lvlStart = lm.start();
                lvlEnd = lm.end();
                String lv = lm.group(1);
                if (lv.equals("INFO")) level = 1;
                else if (lv.equals("WARNING")) level = 2;
                else if (lv.equals("DEBUG")) level = 4;
                else level = 3;
            }
            String up = shown.toUpperCase();
            if (level == 0 && (up.contains("ERROR") || up.contains("TRACEBACK") || shown.contains("失败") || shown.contains("错误"))) level = 3;
            if (level == 0 && (up.contains("WARNING") || shown.contains("警告"))) level = 2;

            int base = sb.length();
            sb.append(shown).append('\n');
            int lineColor = level == 3 ? C_LOG_ERR : level == 2 ? C_LOG_WARN : C_LOG_LINE;
            sb.setSpan(new android.text.style.ForegroundColorSpan(lineColor), base, base + shown.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (tsEnd > 0) {
                sb.setSpan(new android.text.style.ForegroundColorSpan(C_LOG_TS), base, base + tsEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (lvlStart >= 0) {
                int lc = level == 1 ? C_LOG_INFO : level == 2 ? C_LOG_WARN : level == 4 ? C_LOG_DEBUG : C_LOG_ERR;
                sb.setSpan(new android.text.style.ForegroundColorSpan(lc), base + lvlStart, base + lvlEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), base + lvlStart, base + lvlEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return sb;
    }

    /** Sets the styled log text: follows the bottom only if the user is already at the bottom. */
    private void pushLogText(CharSequence cs) {
        if (logView == null) return;
        final boolean follow = logFollow;
        final int oldY = logScroll != null ? logScroll.getScrollY() : 0;
        logView.setText(cs);
        if (logScroll == null) return;
        if (follow) {
            logScroll.post(() -> { if (logScroll != null) logScroll.fullScroll(View.FOCUS_DOWN); });
            logScroll.postDelayed(() -> { if (logScroll != null) logScroll.fullScroll(View.FOCUS_DOWN); }, 80);
        } else {
            logScroll.post(() -> { if (logScroll != null) logScroll.scrollTo(0, oldY); });
        }
    }

    private void renderLog() {
        if (logView == null) return;
        if (logTabAlasSel) { renderAlasLog(); return; }
        pushLogText(buildLogText(appLogBuf.toString()));
    }

    /** ALAS's own scheduler log: tail of the newest <date>_alas.txt that ALAS writes in its log/ folder. */
    private void renderAlasLog() {
        if (logView == null) return;
        try {
            if (proot == null || !proot.alasInstalled()) { pushLogText(buildLogText("ALAS 还没就绪")); return; }
            java.io.File dir = new java.io.File(proot.alasDir(), "log");
            String[] names = dir.list();
            java.io.File newest = null;
            if (names != null) {
                for (String n : names) {
                    if (!n.endsWith("_alas.txt")) continue;
                    java.io.File f = new java.io.File(dir, n);
                    if (newest == null || f.lastModified() > newest.lastModified()) newest = f;
                }
            }
            if (newest == null) { pushLogText(buildLogText("ALAS 还没有运行日志（点「开始挂机」后这里会显示）")); return; }
            long len = newest.length();
            int want = (int) Math.min(len, 40000);
            byte[] buf = new byte[want];
            try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(newest, "r")) {
                raf.seek(len - want);
                raf.readFully(buf);
            }
            String text = new String(buf, java.nio.charset.StandardCharsets.UTF_8);
            if (want < len) {
                int nl = text.indexOf(10);
                if (nl >= 0) text = text.substring(nl + 1);
            }
            if (text.equals(alasLogLastText)) return;
            alasLogLastText = text;
            pushLogText(buildLogText(text));
        } catch (Throwable t) {
            pushLogText(buildLogText("读取 ALAS 日志失败: " + t));
        }
    }

    private TextView dashChip(LinearLayout parent, String label) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(tv(label, 10, C_MUTED, false));
        TextView v = tv("—", 14, C_TEXT, true);
        col.addView(v);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        parent.addView(col, lp);
        return v;
    }

    private static final java.util.regex.Pattern D_OIL = java.util.regex.Pattern.compile("\\[OCR_OIL [\\d.]+s\\] (\\d+)");
    private static final java.util.regex.Pattern D_COIN = java.util.regex.Pattern.compile("\\[OCR_COIN [\\d.]+s\\] (\\d+)");
    private static final java.util.regex.Pattern D_DORM = java.util.regex.Pattern.compile("\\[OCR_DORM_FILL [\\d.]+s\\] (\\d+)/(\\d+)");
    private static final java.util.regex.Pattern D_AP = java.util.regex.Pattern.compile("Action points: (\\d+)\\((\\d+)\\), oil: (\\d+)");
    private static final java.util.regex.Pattern D_EXER = java.util.regex.Pattern.compile("\\[OCR_EXERCISE_REMAIN [\\d.]+s\\] (\\d+)");
    private static final java.util.regex.Pattern D_GUILD = java.util.regex.Pattern.compile("\\[OCR_GUILD_OPERATIONS_PROGRESS [\\d.]+s\\] (\\d+/\\d+)");

    /** Asks a worker thread to read whatever the ALAS log has appended since the last pass. */
    private void pollDashboard() {
        if (proot == null || !proot.alasInstalled()) return;
        long now = System.currentTimeMillis();
        if (now - dashPollAt < 1500) return;
        if (!dashBusy.compareAndSet(false, true)) return;
        dashPollAt = now;
        new Thread(() -> {
            boolean changed = false;
            try { changed = scanDashboard(); } catch (Throwable ignored) { } finally { dashBusy.set(false); }
            if (changed) ui.post(this::refreshDashboardUi);
        }, "dash").start();
    }

    /** Incrementally scans the newest ALAS scheduler log for OCR resource lines. */
    private boolean scanDashboard() throws IOException {
        java.io.File dir = new java.io.File(proot.alasDir(), "log");
        String[] names = dir.list();
        java.io.File newest = null;
        if (names != null) {
            for (String n : names) {
                if (!n.endsWith("_alas.txt")) continue;
                java.io.File f = new java.io.File(dir, n);
                if (newest == null || f.lastModified() > newest.lastModified()) newest = f;
            }
        }
        if (newest == null) return false;
        if (dashFile == null || !dashFile.getAbsolutePath().equals(newest.getAbsolutePath()) || newest.length() < dashOffset) {
            dashFile = newest;
            dashOffset = 0;
            dOil = -1; dCoin = -1; dAp = -1; dApMax = -1; dExer = -1; dDorm = ""; dGuild = "";
        }
        long len = newest.length();
        if (len <= dashOffset) return false;
        long maxBytes = 8L * 1024 * 1024;    // catch up at most 8 MB per pass
        long from = dashOffset;
        int n = (int) Math.min(maxBytes, len - from);
        byte[] buf = new byte[n];
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(newest, "r")) {
            raf.seek(from);
            raf.readFully(buf);
        }
        int lastNl = -1;
        for (int i = n - 1; i >= 0; i--) if (buf[i] == 10) { lastNl = i; break; }
        if (lastNl < 0) return false;
        String text = new String(buf, 0, lastNl, java.nio.charset.StandardCharsets.UTF_8);
        dashOffset = from + lastNl + 1;
        boolean changed = false;
        for (String line : text.split("\n")) {
            java.util.regex.Matcher m = D_OIL.matcher(line);
            if (m.find()) { long v = Long.parseLong(m.group(1)); if (v != dOil) { dOil = v; changed = true; } }
            m = D_COIN.matcher(line);
            if (m.find()) { long v = Long.parseLong(m.group(1)); if (v != dCoin) { dCoin = v; changed = true; } }
            m = D_DORM.matcher(line);
            if (m.find()) { String v = m.group(1) + "/" + m.group(2); if (!v.equals(dDorm)) { dDorm = v; changed = true; } }
            m = D_AP.matcher(line);
            if (m.find()) {
                int a = Integer.parseInt(m.group(1)), t = Integer.parseInt(m.group(2));
                long oil = Long.parseLong(m.group(3));
                if (a != dAp || t != dApMax || oil != dOil) { dAp = a; dApMax = t; dOil = oil; changed = true; }
            }
            m = D_EXER.matcher(line);
            if (m.find()) { int v = Integer.parseInt(m.group(1)); if (v != dExer) { dExer = v; changed = true; } }
            m = D_GUILD.matcher(line);
            if (m.find()) { String v = m.group(1); if (!v.equals(dGuild)) { dGuild = v; changed = true; } }
        }
        return changed;
    }

    private static String fmtNum(long v) {
        return v < 0 ? "—" : String.format(Locale.US, "%,d", v);
    }

    private static String fmtSlash(String v) {
        if (v == null || v.isEmpty()) return "—";
        String[] p = v.split("/");
        try {
            if (p.length == 2) return String.format(Locale.US, "%,d/%,d", Long.parseLong(p[0]), Long.parseLong(p[1]));
        } catch (Exception ignored) { }
        return v;
    }

    private void refreshDashboardUi() {
        if (dashOil != null) dashOil.setText(fmtNum(dOil));
        if (dashCoin != null) dashCoin.setText(fmtNum(dCoin));
        if (dashAp != null) dashAp.setText(dAp < 0 ? "—" : (dApMax > 0 ? dAp + "/" + dApMax : String.valueOf(dAp)));
        if (dashDorm != null) dashDorm.setText(fmtSlash(dDorm));
        if (dashExer != null) dashExer.setText(dExer < 0 ? "—" : String.valueOf(dExer));
        if (dashGuild != null) dashGuild.setText(dGuild.isEmpty() ? "—" : dGuild);
        if (dashTime != null && dashFile != null) {
            dashTime.setText("日志 " + new SimpleDateFormat("HH:mm", Locale.US).format(new java.util.Date(dashFile.lastModified())));
        }
    }

    private View buildHangarPage() {
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(12), dp(18), dp(8));

        // header: title + status pill
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(tv("挂机", 22, C_TEXT, true));
        header.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1f));
        pill = tv("正在启动环境…", 12, C_ACCENT, false);
        pill.setPadding(dp(10), dp(4), dp(10), dp(4));
        pill.setBackground(round(C_ACCENT_SOFT, dp(12), 0, 0));
        header.addView(pill);
        page.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- preview card (16:9 guest screen)
        FrameLayout pv = new FrameLayout(this);
        pv.setBackground(round(0xFF0A0E12, dp(14), C_LINE, dp(1)));
        pv.setClipToOutline(true);
        PreviewView surface = new PreviewView(this);
        pv.addView(surface, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        previewOverlay = tv("正在接入画面…", 14, C_MUTED, false);
        previewOverlay.setGravity(Gravity.CENTER);
        pv.addView(previewOverlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pv.setOnClickListener(v -> {
            if (ready && Native.state() != 0) startActivity(new Intent(this, GuestScreen.class));
            else appendLog("环境还没就绪");
        });

        // ---- guest navigation keys: icons, order flipped so that 返回 sits on the right
        quickNav = new LinearLayout(this);
        quickNav.setOrientation(LinearLayout.HORIZONTAL);
        TextView nRec = navIcon("□", "最近任务", v -> sendGuestKey(KeyEvent.KEYCODE_APP_SWITCH));
        TextView nHome = navIcon("○", "主页", v -> sendGuestKey(KeyEvent.KEYCODE_HOME));
        TextView nBack = navIcon("◁", "返回", v -> sendGuestKey(KeyEvent.KEYCODE_BACK));
        LinearLayout.LayoutParams np1 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        np1.rightMargin = dp(8);
        quickNav.addView(nRec, np1);
        LinearLayout.LayoutParams np2 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        np2.rightMargin = dp(8);
        quickNav.addView(nHome, np2);
        quickNav.addView(nBack, new LinearLayout.LayoutParams(0, dp(40), 1f));
        quickNav.setVisibility(navHangar ? View.VISIBLE : View.GONE);

        // ---- control: one line = scheduler state + start / stop (same source of truth as the ALAS page)
        LinearLayout ctl = card();
        ctl.setOrientation(LinearLayout.HORIZONTAL);
        ctl.setGravity(Gravity.CENTER_VERTICAL);
        ctl.addView(tv("ALAS 调度器", 14, C_TEXT, false));
        schedState = tv("已停止", 14, C_TEXT, true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = dp(10);
        ctl.addView(schedState, slp);
        ctl.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1f));
        btnStart = btn("开始挂机", C_ACCENT, 0xFF08211E, v -> onStartHangar());
        btnStop = btn("停止挂机", C_CARD2, C_TEXT, v -> onStopHangar());
        btnStart.setTextSize(13);
        btnStop.setTextSize(13);
        LinearLayout.LayoutParams bp1 = new LinearLayout.LayoutParams(dp(92), dp(38));
        bp1.leftMargin = dp(8);
        ctl.addView(btnStart, bp1);
        LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(dp(92), dp(38));
        bp2.leftMargin = dp(8);
        ctl.addView(btnStop, bp2);

        // ---- dashboard card: resource numbers parsed from the ALAS log's OCR lines
        LinearLayout dash = card();
        LinearLayout dhead = new LinearLayout(this);
        dhead.setOrientation(LinearLayout.HORIZONTAL);
        dhead.setGravity(Gravity.CENTER_VERTICAL);
        dhead.addView(tv("仪表盘", 13, C_MUTED, true));
        dhead.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1f));
        dashTime = tv("", 11, C_MUTED, false);
        dhead.addView(dashTime);
        dash.addView(dhead);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        dashOil = dashChip(chips, "石油");
        dashCoin = dashChip(chips, "物资");
        dashAp = dashChip(chips, "行动力");
        dashDorm = dashChip(chips, "宿舍食物");
        dashExer = dashChip(chips, "演习");
        dashGuild = dashChip(chips, "大舰队");
        LinearLayout.LayoutParams chipsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipsLp.topMargin = dp(4);
        dash.addView(chips, chipsLp);
        refreshDashboardUi();

        // ---- log card: two tabs (ALAS / 应用), one log view
        LinearLayout logCard = card();
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        logTabAlas = logTab("ALAS", true);
        logTabApp = logTab("应用", false);
        tabs.addView(logTabAlas);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(6);
        tabs.addView(logTabApp, tlp);
        tabs.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1f));
        logAutoBtn = tv("", 12, C_ACCENT, false);
        logAutoBtn.setPadding(dp(8), dp(3), dp(8), dp(3));
        logAutoBtn.setClickable(true);
        logAutoBtn.setOnClickListener(v -> toggleLogFollow());
        tabs.addView(logAutoBtn);
        logCard.addView(tabs);
        logScroll = new ScrollView(this);
        ScrollView ls = logScroll;
        logView = tv("", 10, C_LOG_LINE, false);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        logView.setLineSpacing(dp(1), 1f);
        ls.addView(logView);
        LinearLayout.LayoutParams lsv = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lsv.topMargin = dp(6);
        logCard.addView(ls, lsv);
        selectLogTab(true);

        if (landscape) {
            // two columns: left = preview + nav + control, right = log
            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pl.topMargin = dp(10);
            left.addView(pv, pl);
            LinearLayout.LayoutParams ql = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ql.topMargin = dp(8);
            left.addView(quickNav, ql);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cl.topMargin = dp(8);
            left.addView(ctl, cl);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dl.topMargin = dp(8);
            left.addView(dash, dl);

            LinearLayout right = new LinearLayout(this);
            right.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            rl.topMargin = dp(10);
            right.addView(logCard, rl);

            LinearLayout body = new LinearLayout(this);
            body.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.45f);
            lpL.rightMargin = dp(12);
            body.addView(left, lpL);
            body.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            page.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            // portrait: one column
            LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pl.topMargin = dp(10);
            page.addView(pv, pl);
            LinearLayout.LayoutParams ql = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ql.topMargin = dp(8);
            page.addView(quickNav, ql);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cl.topMargin = dp(8);
            page.addView(ctl, cl);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dl.topMargin = dp(8);
            page.addView(dash, dl);
            LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            ll.topMargin = dp(10);
            page.addView(logCard, ll);
        }
        return page;
    }

    private LinearLayout.LayoutParams rowParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(8);
        return p;
    }

    /** a key/value row: label on the left, value on the right */
    private static final class Kv {
        LinearLayout root;
        TextView value;
    }

    private Kv kv(String label, String value) {
        Kv k = new Kv();
        k.root = new LinearLayout(this);
        k.root.setOrientation(LinearLayout.HORIZONTAL);
        k.root.setGravity(Gravity.CENTER_VERTICAL);
        TextView l = tv(label, 13, C_TEXT, false);
        k.root.addView(l);
        Space sp = new Space(this);
        k.root.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));
        k.value = tv(value, 13, C_TEXT, true);
        k.root.addView(k.value);
        return k;
    }

    // ------------------------------------------------------------------ ALAS WebUI page

    /**
     * Intercepts the download links pywebio/FileSaver creates (an <a download> with a blob: URL) and
     * hands the bytes to the AlasSave bridge instead of relying on WebView's download listener
     * (which got no filename). Installed once per page load; returns 'ok' when active.
     */
    private static final String JS_SAVE_HOOK = "(function(){" +
            "if(window.__alasSaveHook) return 'ok';" +
            "window.__alasSaveHook=true;" +
            "function grab(a){try{" +
            "if(!a||!a.download||!a.href) return false;" +
            "var h=a.href;if(h.indexOf('blob:')!==0&&h.indexOf('data:')!==0) return false;" +
            "var name=a.download||'download';" +
            "if(!window.AlasSave) return false;" +
            "if(h.indexOf('data:')===0){window.AlasSave.saveDataUrl(h,name);return true;}" +
            "var x=new XMLHttpRequest();x.open('GET',h,true);x.responseType='blob';" +
            "x.onload=function(){var r=new FileReader();r.onload=function(){window.AlasSave.saveDataUrl(r.result,name);};r.readAsDataURL(x.response);};" +
            "x.send();return true;}catch(e){return false;}}" +
            "var od=HTMLAnchorElement.prototype.dispatchEvent;" +
            "HTMLAnchorElement.prototype.dispatchEvent=function(ev){if(ev&&ev.type==='click'&&grab(this)) return true;return od.apply(this,arguments);};" +
            "var oc=HTMLAnchorElement.prototype.click;" +
            "HTMLAnchorElement.prototype.click=function(){if(grab(this)) return;return oc.apply(this,arguments);};" +
            "return 'hook';})()";

    private View buildWebPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(18), dp(10), dp(18), dp(8));
        TextView title = tv("ALAS 控制台", 20, C_TEXT, true);
        bar.addView(title);
        Space sp = new Space(this);
        bar.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));
        Button reload = btn("刷新", C_CARD2, C_TEXT, v -> { if (web != null) web.reload(); });
        bar.addView(reload, new LinearLayout.LayoutParams(dp(72), dp(34)));
        page.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        applyWebDisplay();
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) {
                super.onPageFinished(v, url);
                applyWebZoom();
                ui.postDelayed(AlasActivity.this::applyWebZoom, 1500);
                try { v.evaluateJavascript(JS_SAVE_HOOK, null); } catch (Exception ignored) { }
            }
        });
        web.setBackgroundColor(C_BG);
        // file chooser for <input type="file"> (ALAS 配置文件导入)
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (pendingFileChooser != null) {
                    try { pendingFileChooser.onReceiveValue(null); } catch (Exception ignored) {}
                }
                pendingFileChooser = cb;
                try {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    startActivityForResult(Intent.createChooser(i, "选择配置文件"), REQ_FILE_CHOOSER);
                    return true;
                } catch (Exception e) {
                    pendingFileChooser = null;
                    return false;
                }
            }
        });
        // download (ALAS 配置文件导出): WebView gives us blob:/data: urls; fetch them in JS and save via the bridge.
        web.addJavascriptInterface(new SaveBridge(), "AlasSave");
        web.setDownloadListener(new DownloadListener() {
            @Override public void onDownloadStart(String url, String userAgent, String contentDisposition, String mimetype, long contentLength) {
                if (url.startsWith("blob:") || url.startsWith("data:")) {
                    String name = guessFileName(contentDisposition, url);
                    String js = "(function(){var u=" + jsStr(url) + ",n=" + jsStr(name) + ";" +
                            "var x=new XMLHttpRequest();x.open('GET',u,true);x.responseType='blob';" +
                            "x.onload=function(){var r=new FileReader();r.onload=function(){AlasSave.saveDataUrl(r.result,n);};r.readAsDataURL(x.response);};x.send();})()";
                    web.evaluateJavascript(js, null);
                }
            }
        });
        page.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return page;
    }

    private boolean isDesktopMode() { return "desktop".equals(webMode); }

    /** Applies the display mode to the WebView (user-agent + viewport behaviour). */
    private void applyWebDisplay() {
        if (web == null) return;
        WebSettings s = web.getSettings();
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        if (isDesktopMode()) {
            s.setUserAgentString(DESKTOP_UA);
            s.setSupportZoom(true);
            s.setBuiltInZoomControls(true);
            s.setDisplayZoomControls(false);
        } else {
            s.setUserAgentString(null);
            s.setSupportZoom(true);
            s.setBuiltInZoomControls(true);
            s.setDisplayZoomControls(false);
        }
        applyWebZoom();
    }

    /** Applies the user zoom; in desktop mode first shrinks the page to fit the viewport width so nothing spills off-screen. */
    private void applyWebZoom() {
        if (web == null) return;
        String js = "(function(){var u=" + (webZoom / 100f) + ",desktop=" + isDesktopMode() + ";" +
                "var r=document.documentElement;if(!r) return;" +
                "r.style.zoom='';r.style.width='';r.style.minHeight='';" +
                "var old=document.getElementById('alas-zoom-fix');if(old) old.remove();" +
                "var z=u;" +
                "if(desktop){" +
                "  var vw=window.innerWidth||r.clientWidth;" +
                "  var sw=Math.max(r.scrollWidth, document.body?document.body.scrollWidth:0);" +
                "  if(sw>0 && sw>vw){ z=u*(vw/sw); }" +
                "  if(z<0.25) z=0.25;" +                    // never shrink into illegibility
                "}" +
                "r.style.zoom=z;" +
                "if(Math.abs(z-1)>0.001){" +              // CSS zoom shrinks the layout box too; stretch it back
                "  var inv=1/z;" +
                "  r.style.width=(100*inv)+'vw';" +
                "  r.style.minHeight=(100*inv)+'vh';" +
                "  var st=document.createElement('style');st.id='alas-zoom-fix';" +
                "  st.textContent='body{min-height:calc(100vh*'+inv+')!important}'+ " +
                "    '#pywebio-scope-ROOT{height:calc(100vh*'+inv+')!important}';" +
                "  document.head.appendChild(st);" +
                "}" +
                "return z;})()";
        try {
            web.evaluateJavascript(js, v -> android.util.Log.i("alas-droidbox",
                    "web zoom " + webZoom + "% desktop=" + isDesktopMode() + " -> " + v));
        } catch (Exception ignored) {}
        // A second pass a moment later, in case the page was still laying out.
        ui.postDelayed(() -> {
            try { if (web != null) web.evaluateJavascript(js, null); } catch (Exception ignored) {}
        }, 700);
    }

    private void setWebMode(String mode) {
        webMode = mode;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_MODE, mode).apply();
        refreshWebLabels();
        applyWebDisplay();
        if (webLoaded && web != null) web.reload();
    }

    private void setWebZoom(int z) {
        webZoom = z;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_ZOOM, z).apply();
        refreshWebLabels();
        applyWebZoom();
    }

    // ------------------------------------------------------------------ guest resolution & nav keys

    private String guestResName() {
        for (int i = 0; i < RES_VALUES.length; i++) if (RES_VALUES[i].equals(guestRes)) return RES_NAMES[i];
        return RES_NAMES[0];
    }

    private String navGuestName() {
        for (int i = 0; i < NAV_GUEST_KEYS.length; i++) if (NAV_GUEST_KEYS[i].equals(navGuest)) return NAV_GUEST_NAMES[i];
        return NAV_GUEST_NAMES[0];
    }

    private String alasStateText() {
        if (alasBusy) return "处理中…";
        if (proot == null) return "未就绪";
        if (proot.alasInstalled()) {
            String o = proot.alasOrigin();
            return o.isEmpty() ? "已安装" : "已安装 · " + o;
        }
        return "未安装";
    }

    private void refreshSettingsLabels() {
        if (setAlasSrc != null) setAlasSrc.setText(alasStateText());
        if (setRes != null) setRes.setText(guestResName());
        if (setNavGuest != null) setNavGuest.setText(navGuestName());
        if (swDesktop != null) swDesktop.setChecked(isDesktopMode());
        if (swNavHangar != null) swNavHangar.setChecked(navHangar);
        if (swLogNoDate != null) swLogNoDate.setChecked(logNoDate);
        if (setAlasSerial != null) setAlasSerial.setText(alasSerialNow());
        if (setAdb != null) setAdb.setText(HOST + ":" + adbPort);
        if (setWeb != null) setWeb.setText(HOST + ":" + alasPort);
        if (setOcr != null) setOcr.setText(HOST + ":" + ocrPort);
        if (swAutoStart != null) swAutoStart.setChecked(autoStart);
        if (swWatchdog != null) swWatchdog.setChecked(watchdog);
        if (swKeepAudio != null) swKeepAudio.setChecked(keepAudio);
        if (swKeepOverlay != null) swKeepOverlay.setChecked(keepOverlay);
        refreshLogFollowBtn();
        refreshKeepAliveLabels();
    }

    // ------------------------------------------------------------------ keep-alive status & jumps

    private TextView keepRow(LinearLayout parent, String label, View.OnClickListener jump) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(tv(label, 14, C_TEXT, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = tv("—", 13, C_TEXT, true);
        row.addView(v);
        Button b = btn("去设置", C_CARD2, C_TEXT, jump);
        b.setTextSize(12);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(72), dp(32));
        blp.leftMargin = dp(8);
        row.addView(b, blp);
        parent.addView(row, rowParams());
        return v;
    }

    private static void setState(TextView v, String text, boolean ok) {
        if (v == null) return;
        v.setText(text);
        v.setTextColor(ok ? C_ACCENT : C_DANGER);
    }

    private void refreshKeepAliveLabels() {
        if (stBattery == null) return;
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
            boolean ign = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
            setState(stBattery, ign ? "已加入" : "未加入", ign);
        } catch (Throwable ignored) { }
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            boolean restricted = Build.VERSION.SDK_INT >= 28 && am != null && am.isBackgroundRestricted();
            setState(stBgRestrict, restricted ? "受限制" : "不受限制", !restricted);
        } catch (Throwable ignored) { }
        try {
            boolean ov = Settings.canDrawOverlays(this);
            setState(stOverlay, ov ? "已允许" : "未允许", ov);
        } catch (Throwable ignored) { }
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            boolean n = nm != null && nm.areNotificationsEnabled();
            setState(stNotif, n ? "已允许" : "未允许", n);
        } catch (Throwable ignored) { }
        if (stAutostart != null) {
            stAutostart.setText("手动确认");
            stAutostart.setTextColor(C_ACCENT);
        }
    }

    private void setKeepFlag(boolean audio, boolean on) {
        if (audio) keepAudio = on; else keepOverlay = on;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(audio ? KEY_KEEP_AUDIO : KEY_KEEP_OVERLAY, on).apply();
        if (!audio && on && !Settings.canDrawOverlays(this)) {
            appendLog("悬浮窗保活需要先允许悬浮窗权限");
            jumpOverlayPerm();
        }
        KeepAliveService.sync(this);
        refreshKeepAliveLabels();
    }

    private void setAutoToggle(boolean isAutoStart, boolean on) {
        // Turning the watchdog on: first remind the user to set up ALAS's push notification.
        if (!isAutoStart && on && !watchdog) { confirmWatchdog(); return; }
        applyAutoToggle(isAutoStart, on);
    }

    private void applyAutoToggle(boolean isAutoStart, boolean on) {
        if (isAutoStart) autoStart = on; else watchdog = on;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(isAutoStart ? KEY_AUTO_START : KEY_WATCHDOG, on).apply();
        if (!isAutoStart && on && schedWeb.equals("running")) desiredRunning = true;
    }

    private void revertWatchdogToggle() {
        if (swWatchdog != null) swWatchdog.setChecked(false);
    }

    /** 开看门狗前的提示：去 ALAS 配推送，否则后果自负。 */
    private void confirmWatchdog() {
        new AlertDialog.Builder(this)
                .setTitle("先在 ALAS 里配置推送服务")
                .setMessage("看门狗只会掉线后自动重开挂机，不会通知你。\n\n"
                        + "请到 ALAS 页的配置里找到「调试设置 → 错误推送设置」（OnePushConfig），"
                        + "按 onepush 格式填好推送（例如 pushplus），保存后再开看门狗。\n\n"
                        + "不配推送也照样开的话，掉线、报错你可能收不到任何消息——后果自负。")
                .setNegativeButton("取消", (d, w) -> revertWatchdogToggle())
                .setNeutralButton("去 ALAS 配置", (d, w) -> { revertWatchdogToggle(); showTab(1); })
                .setPositiveButton("仍要开启", (d, w) -> applyAutoToggle(false, true))
                .setOnCancelListener(d -> revertWatchdogToggle())
                .show();
    }

    private void jumpBatteryWhitelist() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) {
            try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (Throwable ignored) { }
        }
    }

    private void jumpOverlayPerm() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
        } catch (Throwable ignored) { }
    }

    private void jumpNotificationSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        } catch (Throwable t) {
            jumpAppDetails();
        }
    }

    private void jumpAppDetails() {
        try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); } catch (Throwable ignored) { }
    }

    /** Opens the vendor's "auto start" manager when it exists; falls back to the app details page. */
    private void jumpAutoStart() {
        String[][] targets = {
                {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                {"com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"},
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                {"com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"},
                {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
        };
        for (String[] t : targets) {
            try {
                Intent i = new Intent();
                i.setComponent(new android.content.ComponentName(t[0], t[1]));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            } catch (Throwable ignored) { }
        }
        jumpAppDetails();
    }

    // ------------------------------------------------------------------ guest sound

    /**
     * The guest's sound is only let through while the control screen is in front (GuestScreen.visible).
     * Droidbox plays the guest audio in this app's process; we mute it inside the guest instead
     * (guest media stream volume 0), so nothing is heard on the hangar / ALAS / settings tabs.
     */
    private void syncGuestVolume() {
        if (Native.state() == 0) { guestVolState = -1; return; }
        if (!ready) return;                       // the guest resets its volumes once boot finishes
        int want = GuestScreen.visible ? 1 : 0;
        long now = System.currentTimeMillis();
        // re-assert the mute every 20 s in case something in the guest raised the volume again
        if (want == guestVolState && (want == 1 || now - guestVolAt < 20000)) return;
        if (guestVolBusy || now - guestVolAt < 1200) return;
        guestVolBusy = true;
        guestVolAt = now;
        new Thread(() -> {
            try (AlasAdb adb = AlasAdb.connect(HOST, adbPort, 4000)) {
                if (want == 0) {
                    String v = adb.shellTrim("settings get system volume_music_speaker");
                    try {
                        int x = Integer.parseInt(v.trim());
                        if (x > 0) guestRestoreVol = Math.min(15, x);
                    } catch (Exception ignored) { }
                    adb.shell("cmd media_session volume --stream 3 --set 0");
                } else {
                    adb.shell("cmd media_session volume --stream 3 --set " + Math.max(1, guestRestoreVol));
                }
                guestVolState = want;
                android.util.Log.i("alas-droidbox", "guest-vol " + (want == 0 ? "muted" : "unmuted to " + guestRestoreVol));
            } catch (Throwable t) {
                // guest adb not ready yet; the next tick tries again
                android.util.Log.i("alas-droidbox", "guest-vol: " + t);
            } finally {
                guestVolBusy = false;
            }
        }, "guest-vol").start();
    }

    // ------------------------------------------------------------------ watchdog

    /** 看门狗：调度器应该运行时却是 idle / 控制台没响应 → 自动拉起。每 30 秒一轮。 */
    private void runWatchdog() {
        if (!ready || proot == null || !webLoaded || schedCtlBusy || autoStartPending || wdEscalating || wdRestartPending) return;
        long now = System.currentTimeMillis();
        if (now - watchdogAt < 30000) return;
        watchdogAt = now;
        if (!watchdog) return;
        if ("idle".equals(schedWeb) && desiredRunning) {
            while (!wdHits.isEmpty() && now - wdHits.get(0) > WD_WINDOW_MS) wdHits.remove(0);
            wdHits.add(now);
            if (wdHits.size() >= WD_ESCALATE_HITS && now - wdEscalateAt > WD_ESCALATE_COOLDOWN_MS) {
                wdEscalateAt = now;
                wdHits.clear();
                escalateWatchdog();
                return;
            }
            appendLog("看门狗：调度器已停止，自动重新开始挂机（" + wdHits.size() + "/" + WD_ESCALATE_HITS + "）");
            schedClick("start");
            return;
        }
        if (schedWeb.isEmpty()) {
            wdEmptyRounds++;
            if (wdEmptyRounds >= 2) {
                wdEmptyRounds = 0;
                try {
                    if (!proot.webuiAlive()) {
                        appendLog("看门狗：ALAS 控制台进程不在，重新启动控制台");
                        new Thread(() -> {
                            try { proot.start(); } catch (Throwable t) { appendLog("重启 ALAS 控制台失败: " + t); }
                        }, "wd-restart").start();
                    } else {
                        appendLog("看门狗：ALAS 页面无响应，重新加载");
                        reloadWebPage();
                    }
                } catch (Throwable ignored) { }
            }
        } else {
            wdEmptyRounds = 0;
        }
    }

    /** 看门狗短时间内多次触发（15 分钟内 3 次）：杀掉游戏（包名取自 ALAS 配置），然后重启 ALAS 调度器。 */
    private void escalateWatchdog() {
        final String pkg = alasGamePackage();
        wdEscalating = true;
        appendLog("看门狗：15 分钟内第 " + WD_ESCALATE_HITS + " 次掉线，杀掉游戏 " + pkg + " 并重启 ALAS");
        new Thread(() -> {
            try (AlasAdb adb = AlasAdb.connect(HOST, adbPort, 6000)) {
                adb.shell("am force-stop " + pkg);
                appendLog("看门狗：已杀掉 " + pkg);
            } catch (Throwable t) {
                appendLog("看门狗：杀游戏失败: " + t);
            }
            ui.post(() -> {
                wdEscalating = false;
                wdRestartAlas();
            });
        }, "wd-escalate").start();
    }

    /** 先点「停止」（清掉可能是僵尸的调度器），等它停下来后再点「启动」。 */
    private void wdRestartAlas() {
        if (wdRestartPending) return;
        if ("idle".equals(schedWeb)) {          // already idle: nothing to stop, just start again
            desiredRunning = true;
            schedClick("start");
            return;
        }
        wdRestartPending = true;
        schedClick("stop");
        ui.postDelayed(new Runnable() {
            int n;
            @Override public void run() {
                if (schedCtlBusy && n++ < 20) { ui.postDelayed(this, 1000); return; }
                desiredRunning = true;
                wdRestartPending = false;
                schedClick("start");
            }
        }, 1500);
    }

    /** 游戏包名取自 ALAS 的 alas.json（不同服务器包名不同），读不到时退回官服。 */
    private String alasGamePackage() {
        String fallback = "com.bilibili.azurlane";
        try {
            if (proot == null || !proot.alasInstalled()) return fallback;
            java.io.File f = new java.io.File(proot.alasDir(), "config/alas.json");
            if (!f.isFile()) return fallback;
            org.json.JSONObject root = new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8));
            String p = root.getJSONObject("Alas").getJSONObject("Emulator").optString("PackageName", "").trim();
            if (!p.matches("[A-Za-z0-9_.]+")) return fallback;
            return p.isEmpty() ? fallback : p;
        } catch (Throwable t) {
            return fallback;
        }
    }

    // ------------------------------------------------------------------ diagnostics export

    /** Packs ALAS log txt files + log/error screenshots + the app log into Download/DroidAlas-logs-*.zip */
    private void exportDiagnostics() {
        if (proot == null || !proot.alasInstalled()) { appendLog("ALAS 源码还没就绪"); return; }
        appendLog("正在打包日志和截图…");
        final String appLog = appLogBuf.toString();
        new Thread(() -> {
            try {
                java.io.File dir = new java.io.File(proot.alasDir(), "log");
                java.io.File outDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS);
                if (!outDir.exists()) outDir.mkdirs();
                String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
                java.io.File out = new java.io.File(outDir, "DroidAlas-logs-" + stamp + ".zip");
                int[] count = {0};
                try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(
                        new java.io.BufferedOutputStream(new java.io.FileOutputStream(out)))) {
                    java.io.File[] fs = dir.listFiles();
                    if (fs != null) for (java.io.File f : fs) {
                        if (f.isFile() && f.getName().endsWith(".txt")) { zipAdd(zos, f, f.getName()); count[0]++; }
                    }
                    zipDir(zos, new java.io.File(dir, "error"), "error", count);
                    zipAddText(zos, appLog, "app_log.txt");
                    count[0]++;
                }
                appendLog("已导出 " + out.getAbsolutePath() + "（" + count[0] + " 个文件）");
                final String msg = "已保存到 下载/" + out.getName();
                ui.post(() -> Toast.makeText(AlasActivity.this, msg, Toast.LENGTH_LONG).show());
            } catch (Throwable t) {
                appendLog("导出失败: " + t);
            }
        }, "export-diag").start();
    }

    private static void zipAdd(java.util.zip.ZipOutputStream zos, java.io.File f, String name) throws IOException {
        zos.putNextEntry(new java.util.zip.ZipEntry(name));
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
        }
        zos.closeEntry();
    }

    private static void zipAddText(java.util.zip.ZipOutputStream zos, String text, String name) throws IOException {
        zos.putNextEntry(new java.util.zip.ZipEntry(name));
        zos.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static void zipDir(java.util.zip.ZipOutputStream zos, java.io.File dir, String prefix, int[] count) throws IOException {
        java.io.File[] kids = dir.listFiles();
        if (kids == null) return;
        for (java.io.File k : kids) {
            if (k.isDirectory()) zipDir(zos, k, prefix + "/" + k.getName(), count);
            else if (k.isFile()) { zipAdd(zos, k, prefix + "/" + k.getName()); count[0]++; }
        }
    }

    /** The Serial currently written in ALAS's alas.json (shown in the settings page). */
    private String alasSerialNow() {
        try {
            if (proot == null || !proot.alasInstalled()) return "—";
            java.io.File f = new java.io.File(proot.alasDir(), "config/alas.json");
            if (!f.isFile()) return "—";
            org.json.JSONObject root = new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8));
            return root.getJSONObject("Alas").getJSONObject("Emulator").optString("Serial", "—");
        } catch (Throwable t) {
            return "—";
        }
    }

    /** Writes the guest ADB address (plus the screenshot/control methods it needs) into ALAS's alas.json and the ports into deploy.yaml. */
    private void pushAlasConfig() {
        if (proot == null || !proot.alasInstalled()) { appendLog("ALAS 源码还没就绪"); return; }
        new Thread(() -> {
            pushPortsToAlas();
            appendLog("调度器正在运行时，停止后重新开始挂机才会用新配置。");
            ui.post(this::refreshSettingsLabels);
            if (webLoaded) ui.post(this::reloadWebPage);
        }, "push-alas-cfg").start();
    }

    /**
     * 把当前用的端口写进 ALAS 配置（每次启动都会调用）：
     *   alas.json    Alas.Emulator.Serial = 127.0.0.1:<adbPort>（并设好 ADB / MaaTouch）
     *   deploy.yaml  Deploy.Webui.WebuiPort = <alasPort>、Deploy.Ocr.OcrServerPort / OcrClientAddress = 127.0.0.1:<ocrPort>
     */
    private boolean pushPortsToAlas() {
        if (proot == null || !proot.alasInstalled()) return false;
        try {
            java.io.File f = new java.io.File(proot.alasDir(), "config/alas.json");
            if (f.isFile()) {
                String text = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
                org.json.JSONObject root = new org.json.JSONObject(text);
                org.json.JSONObject emu = root.getJSONObject("Alas").getJSONObject("Emulator");
                emu.put("Serial", HOST + ":" + adbPort);
                emu.put("ScreenshotMethod", "ADB");
                emu.put("ControlMethod", "MaaTouch");
                java.nio.file.Files.write(f.toPath(), root.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } else {
                appendLog("没找到 ALAS 配置文件：" + f);
            }
            java.io.File d = new java.io.File(proot.alasDir(), "config/deploy.yaml");
            if (d.isFile()) {
                String t = new String(java.nio.file.Files.readAllBytes(d.toPath()), java.nio.charset.StandardCharsets.UTF_8);
                t = yamlSet(t, "WebuiPort", String.valueOf(alasPort));
                t = yamlSet(t, "OcrServerPort", String.valueOf(ocrPort));
                t = yamlSet(t, "OcrClientAddress", HOST + ":" + ocrPort);
                java.nio.file.Files.write(d.toPath(), t.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            appendLog("已写入 ALAS 配置：Serial=" + HOST + ":" + adbPort + "，WebUI 端口 " + alasPort + "，OCR 端口 " + ocrPort);
            return true;
        } catch (Throwable t) {
            appendLog("写入 ALAS 配置失败: " + t);
            return false;
        }
    }

    /** Replaces the value of "  Key: old" lines in the flat deploy.yaml (keeps indentation). */
    private static String yamlSet(String text, String key, String value) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?m)^(\\s*)" + key + ":[^\\r\\n]*$").matcher(text);
        if (!m.find()) return text;
        return m.replaceFirst("$1" + key + ": " + value);
    }

    // ------------------------------------------------------------------ ports

    /** 127.0.0.1 上的这个端口现在能不能 bind（被任何程序占着就是 false）。 */
    private static boolean portBindable(int port) {
        try (java.net.ServerSocket s = new java.net.ServerSocket()) {
            s.setReuseAddress(false);
            s.bind(new java.net.InetSocketAddress(HOST, port));
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    /** 从 preferred 往上找第一个空闲端口；avoid 是另一个已经选走的端口。 */
    private static int pickFreePort(int preferred, int avoid) {
        for (int i = 0; i < 80; i++) {
            int port = preferred + i;
            if (port > 65000) break;
            if (port == avoid) continue;
            if (portBindable(port)) return port;
        }
        for (int i = 0; i < 20; i++) {
            try (java.net.ServerSocket s = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName(HOST))) {
                int port = s.getLocalPort();
                if (port != avoid) return port;
            } catch (java.io.IOException ignored) { }
        }
        return preferred;
    }

    /** 起客机之前选好它的 adbd 端口：默认 5566，被占就沿用上次的或换一个，写进客机的 build.prop。 */
    private void chooseAdbPortBeforeStart() {
        int cur = guest.adbPort();
        int picked;
        if (portBindable(ADB_PORT_DEFAULT)) picked = ADB_PORT_DEFAULT;
        else if (!portBindable(cur)) picked = pickFreePort(ADB_PORT_DEFAULT + 1, -1);
        else picked = cur;
        adbPort = picked;
        guest.setAdbPort(picked);
        if (picked != ADB_PORT_DEFAULT) appendLog("端口 " + ADB_PORT_DEFAULT + " 被占用，客机 ADB 改用 " + picked);
    }

    /** ALAS WebUI 和 OCR 的端口：先清掉上次残留的进程，再各挑一个空闲的。 */
    private void chooseAlasPorts() {
        proot.stopWebui();
        int web = pickFreePort(ALAS_PORT_DEFAULT, -1);
        int ocr = pickFreePort(OCR_PORT_DEFAULT, web);
        if (web != alasPort || ocr != ocrPort) {
            alasPort = web;
            ocrPort = ocr;
        }
        if (web != ALAS_PORT_DEFAULT) appendLog("端口 " + ALAS_PORT_DEFAULT + " 被占用，ALAS WebUI 改用 " + web);
        if (ocr != OCR_PORT_DEFAULT) appendLog("端口 " + OCR_PORT_DEFAULT + " 被占用，OCR 服务改用 " + ocr);
        ui.post(this::refreshSettingsLabels);
    }

    private void setLogNoDateValue(boolean on) {
        logNoDate = on;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_LOG_NODATE, on).apply();
        alasLogLastText = "";
        renderLog();
    }

    private void setNavHangarValue(boolean on) {
        navHangar = on;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_NAV_HANGAR, navHangar).apply();
        if (quickNav != null) quickNav.setVisibility(navHangar ? View.VISIBLE : View.GONE);
    }

    private void pickRes() {
        int cur = 0;
        for (int i = 0; i < RES_VALUES.length; i++) if (RES_VALUES[i].equals(guestRes)) cur = i;
        new AlertDialog.Builder(this).setTitle("客机分辨率")
                .setSingleChoiceItems(RES_NAMES, cur, (d, which) -> {
                    d.dismiss();
                    setGuestResValue(RES_VALUES[which]);
                })
                .setNegativeButton("取消", null).show();
    }

    private void setGuestResValue(String value) {
        if (value.equals(guestRes)) return;
        guestRes = value;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_RES, guestRes).apply();
        refreshSettingsLabels();
        new AlertDialog.Builder(this).setTitle("客机分辨率")
                .setMessage("已设为 " + guestResName() + "，需要重启客机后生效。")
                .setNegativeButton("稍后", null)
                .setPositiveButton("立即重启", (d, w) -> restartGuest()).show();
    }

    private void pickNavGuest() {
        int cur = 0;
        for (int i = 0; i < NAV_GUEST_KEYS.length; i++) if (NAV_GUEST_KEYS[i].equals(navGuest)) cur = i;
        new AlertDialog.Builder(this).setTitle("控制页按键")
                .setSingleChoiceItems(NAV_GUEST_NAMES, cur, (d, which) -> {
                    d.dismiss();
                    navGuest = NAV_GUEST_KEYS[which];
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_NAV_GUEST, navGuest).apply();
                    refreshSettingsLabels();
                })
                .setNegativeButton("取消", null).show();
    }

    private void sendGuestKey(int code) {
        if (Native.state() == 0) { appendLog("客机还没启动"); return; }
        Native.key(KeyEvent.ACTION_DOWN, code, 0, 0, 0);
        Native.key(KeyEvent.ACTION_UP, code, 0, 0, 0);
    }

    private void refreshWebLabels() {
        if (setWebZoom != null) setWebZoom.setText(webZoom + "%");
    }

    private void pickWebMode() {
        new AlertDialog.Builder(this).setTitle("控制台显示模式")
                .setItems(MODE_NAMES, (d, which) -> setWebMode(MODE_KEYS[which]))
                .show();
    }

    private void pickWebZoom() {
        String[] items = new String[ZOOM_VALUES.length];
        for (int i = 0; i < ZOOM_VALUES.length; i++) items[i] = ZOOM_VALUES[i] + "%";
        new AlertDialog.Builder(this).setTitle("控制台缩放比例")
                .setItems(items, (d, which) -> setWebZoom(ZOOM_VALUES[which]))
                .show();
    }

    private static String jsStr(String s) {
        return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    private static String guessFileName(String contentDisposition, String url) {
        String name = "alas-config.json";
        if (contentDisposition != null) {
            int i = contentDisposition.indexOf("filename=");
            if (i >= 0) {
                name = contentDisposition.substring(i + 9).replace("\"", "").trim();
                int semi = name.indexOf(';');
                if (semi > 0) name = name.substring(0, semi);
            }
        }
        return name;
    }

    /** JS bridge: saves a data: URL (from a blob download) into the phone's Download folder. */
    private final class SaveBridge {
        @JavascriptInterface
        public void saveDataUrl(String dataUrl, String name) {
            try {
                int comma = dataUrl.indexOf(',');
                if (comma < 0) return;
                String meta = dataUrl.substring(0, comma);
                String payload = dataUrl.substring(comma + 1);
                byte[] bytes = meta.contains(";base64")
                        ? android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
                        : java.net.URLDecoder.decode(payload, "UTF-8").getBytes("UTF-8");
                java.io.File dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS);
                if (!dir.exists()) dir.mkdirs();
                if (name == null || name.isEmpty()) name = "alas.json";
                java.io.File out = new java.io.File(dir, name.replaceAll("[\\\\/:*?\"<>|]", "_"));
                try (java.io.FileOutputStream fo = new java.io.FileOutputStream(out)) { fo.write(bytes); }
                appendLog("已保存 " + out.getAbsolutePath());
                ui.post(() -> Toast.makeText(AlasActivity.this, "已保存到 下载/" + out.getName(), Toast.LENGTH_SHORT).show());
            } catch (Exception e) {
                appendLog("保存失败: " + e);
            }
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_ALAS_IMPORT) {
            if (res == Activity.RESULT_OK && data != null && data.getData() != null) {
                onAlasImportPicked(data.getData());
            }
            return;
        }
        if (req == REQ_FILE_CHOOSER) {
            if (pendingFileChooser != null) {
                Uri[] out = null;
                if (res == Activity.RESULT_OK && data != null) {
                    Uri u = data.getData();
                    if (u != null) out = new Uri[] { u };
                }
                try { pendingFileChooser.onReceiveValue(out); } catch (Exception ignored) {}
                pendingFileChooser = null;
            }
            return;
        }
        super.onActivityResult(req, res, data);
    }

    // ------------------------------------------------------------------ settings page

    private void addCard(LinearLayout page, View card) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(12);
        page.addView(card, p);
    }

    /** a settings row: title (+ small subtitle) on the left, capsule switch on the right */
    private LinearLayout switchRow(String title, String sub, ToggleView sw) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(tv(title, 14, C_TEXT, false));
        if (sub != null) {
            TextView s = tv(sub, 11, C_MUTED, false);
            s.setPadding(0, dp(2), 0, 0);
            texts.addView(s);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(28));
        lp.leftMargin = dp(10);
        row.addView(sw, lp);
        row.setClickable(true);
        row.setOnClickListener(v -> sw.toggle());
        return row;
    }

    private View buildSettingsPage() {
        ScrollView sc = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(14), dp(18), dp(14));
        page.addView(tv("设置", 22, C_TEXT, true));

        // ---- 运行状态（设备信息）
        LinearLayout env = card();
        env.addView(tv("运行状态", 13, C_MUTED, true));
        Kv sg = kv("客机", "未启动");
        setGuest = sg.value;
        env.addView(sg.root, rowParams());
        Kv sa = kv("ADB 地址", HOST + ":" + adbPort);
        setAdb = sa.value;
        env.addView(sa.root, rowParams());
        Kv sw = kv("ALAS WebUI", HOST + ":" + alasPort);
        setWeb = sw.value;
        env.addView(sw.root, rowParams());
        Kv so = kv("OCR 服务", HOST + ":" + ocrPort);
        setOcr = so.value;
        env.addView(so.root, rowParams());
        Kv ss = kv("ALAS 调度器", "已停止");
        setSched = ss.value;
        env.addView(ss.root, rowParams());
        addCard(page, env);

        // ---- 后台保活：权限状态 + 一键跳转 + 两种保活开关
        LinearLayout keep = card();
        keep.addView(tv("后台保活", 13, C_MUTED, true));
        stBattery = keepRow(keep, "电池优化白名单", v -> jumpBatteryWhitelist());
        stBgRestrict = keepRow(keep, "后台限制", v -> jumpBatteryWhitelist());
        stAutostart = keepRow(keep, "自启动", v -> jumpAutoStart());
        stOverlay = keepRow(keep, "悬浮窗权限", v -> jumpOverlayPerm());
        stNotif = keepRow(keep, "通知权限", v -> jumpNotificationSettings());
        swKeepAudio = new ToggleView(this, keepAudio, on -> setKeepFlag(true, on));
        keep.addView(switchRow("无声音频保活", "循环播放一段静音音频，降低被系统冻结的概率", swKeepAudio), rowParams());
        swKeepOverlay = new ToggleView(this, keepOverlay, on -> setKeepFlag(false, on));
        keep.addView(switchRow("悬浮窗保活", "常驻一个 2×2 像素透明悬浮窗（需要悬浮窗权限）", swKeepOverlay), rowParams());
        addCard(page, keep);

        // ---- 启动与自动化
        LinearLayout auto = card();
        auto.addView(tv("启动与自动化", 13, C_MUTED, true));
        swAutoStart = new ToggleView(this, autoStart, on -> setAutoToggle(true, on));
        auto.addView(switchRow("启动后自动挂机", "环境就绪后自动点「开始挂机」", swAutoStart), rowParams());
        swWatchdog = new ToggleView(this, watchdog, on -> setAutoToggle(false, on));
        auto.addView(switchRow("掉线自动拉起", "看门狗：调度器意外停止时自动重开挂机；需先在 ALAS 里配好推送服务", swWatchdog), rowParams());
        TextView wdHint = tv("看门狗只在你开始挂机后才工作；手动点「停止挂机」后不会自动拉起。", 11, C_MUTED, false);
        wdHint.setPadding(0, dp(6), 0, 0);
        auto.addView(wdHint);
        addCard(page, auto);

        // ---- ALAS 控制台（网页怎么显示）
        LinearLayout web = card();
        web.addView(tv("ALAS 控制台", 13, C_MUTED, true));
        swDesktop = new ToggleView(this, isDesktopMode(), on -> setWebMode(on ? "desktop" : "auto"));
        web.addView(switchRow("桌面版网站", "开 = 按电脑浏览器的排版显示", swDesktop), rowParams());
        Kv wz = kv("缩放比例", webZoom + "%");
        setWebZoom = wz.value;
        wz.value.setTextColor(C_ACCENT);
        wz.root.setOnClickListener(v -> pickWebZoom());
        web.addView(wz.root, rowParams());
        addCard(page, web);

        // ---- 挂机页 / 控制页
        LinearLayout ui = card();
        ui.addView(tv("挂机页", 13, C_MUTED, true));
        swNavHangar = new ToggleView(this, navHangar, on -> setNavHangarValue(on));
        ui.addView(switchRow("导航键", "预览下方显示 最近任务 / 主页 / 返回", swNavHangar), rowParams());
        swLogNoDate = new ToggleView(this, logNoDate, on -> setLogNoDateValue(on));
        ui.addView(switchRow("日志省略日期", "开 = 只显示 时:分:秒，不显示年月日", swLogNoDate), rowParams());
        Kv ngk = kv("控制页导航键", navGuestName());
        setNavGuest = ngk.value;
        ngk.value.setTextColor(C_ACCENT);
        ngk.root.setOnClickListener(v -> pickNavGuest());
        ui.addView(ngk.root, rowParams());
        TextView navHint = tv("悬浮窗：可拖动的小球，点一下从底部弹出按键；侧边栏：按键铺满右侧。", 11, C_MUTED, false);
        navHint.setPadding(0, dp(6), 0, 0);
        ui.addView(navHint);
        addCard(page, ui);

        // ---- 客机
        LinearLayout guest = card();
        guest.addView(tv("客机", 13, C_MUTED, true));
        Kv gr = kv("分辨率", guestResName());
        setRes = gr.value;
        gr.value.setTextColor(C_ACCENT);
        gr.root.setOnClickListener(v -> pickRes());
        guest.addView(gr.root, rowParams());
        LinearLayout gRow = new LinearLayout(this);
        gRow.setOrientation(LinearLayout.HORIZONTAL);
        Button full = btn("查看客机画面", C_CARD2, C_TEXT, v -> {
            if (ready && Native.state() != 0) startActivity(new Intent(this, GuestScreen.class));
            else appendLog("环境还没就绪");
        });
        Button restart = btn("重启客机", C_CARD2, C_TEXT, v -> confirmRestart());
        LinearLayout.LayoutParams r1 = new LinearLayout.LayoutParams(0, dp(42), 1f);
        r1.rightMargin = dp(8);
        gRow.addView(full, r1);
        gRow.addView(restart, new LinearLayout.LayoutParams(0, dp(42), 1f));
        LinearLayout.LayoutParams grp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        grp.topMargin = dp(10);
        guest.addView(gRow, grp);
        addCard(page, guest);

        // ---- ALAS 配置：把模拟器的 ADB 地址写进 ALAS 的 alas.json
        LinearLayout cfg = card();
        cfg.addView(tv("ALAS 配置", 13, C_MUTED, true));
        Kv sk = kv("配置里的 ADB 地址", "—");
        setAlasSerial = sk.value;
        cfg.addView(sk.root, rowParams());
        Button pushCfg = btn("把 ADB 地址写入 ALAS 配置", C_CARD2, C_TEXT, v -> pushAlasConfig());
        LinearLayout.LayoutParams pcp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        pcp.topMargin = dp(10);
        cfg.addView(pushCfg, pcp);
        TextView cfgHint = tv("每次启动都会自动把当前端口写进去（Serial、WebUI 端口、OCR 端口）；截图 ADB、操控 MaaTouch。调度器正在运行时，停止后重新开始挂机才会用新配置。", 11, C_MUTED, false);
        cfgHint.setPadding(0, dp(6), 0, 0);
        cfg.addView(cfgHint);
        addCard(page, cfg);

        // ---- ALAS 源码
        LinearLayout srcCard = card();
        srcCard.addView(tv("ALAS 源码", 13, C_MUTED, true));
        Kv srk = kv("状态", "未就绪");
        setAlasSrc = srk.value;
        srcCard.addView(srk.root, rowParams());
        LinearLayout srcRow = new LinearLayout(this);
        srcRow.setOrientation(LinearLayout.HORIZONTAL);
        Button repullBtn = btn("重新拉取", C_CARD2, C_TEXT, v -> onAlasPull());
        Button importBtn = btn("导入源码包", C_CARD2, C_TEXT, v -> pickAlasPackage());
        LinearLayout.LayoutParams sr1 = new LinearLayout.LayoutParams(0, dp(42), 1f);
        sr1.rightMargin = dp(8);
        srcRow.addView(repullBtn, sr1);
        srcRow.addView(importBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));
        LinearLayout.LayoutParams srp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srp.topMargin = dp(10);
        srcCard.addView(srcRow, srp);
        TextView srcHint = tv("首次启动自动从 GitHub 拉取，失败会自动换 gh-proxy 镜像重试；也可以导入自己的源码包（.zip 或 .tar.gz，来自 GitHub 的 AzurLaneAutoScript 仓库）。", 11, C_MUTED, false);
        srcHint.setPadding(0, dp(6), 0, 0);
        srcCard.addView(srcHint);
        addCard(page, srcCard);

        // ---- 诊断：一键导出 ALAS 日志 + 报错截图
        LinearLayout diag = card();
        diag.addView(tv("诊断", 13, C_MUTED, true));
        Button exportBtn = btn("导出截图和 ALAS 日志（.zip）", C_CARD2, C_TEXT, v -> exportDiagnostics());
        LinearLayout.LayoutParams ebp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        ebp.topMargin = dp(10);
        diag.addView(exportBtn, ebp);
        TextView diagHint = tv("打包 ALAS 的日志 txt、log/error 里的报错截图和本应用日志，保存到 手机存储/Download。", 11, C_MUTED, false);
        diagHint.setPadding(0, dp(6), 0, 0);
        diag.addView(diagHint);
        addCard(page, diag);

        // ---- 关于
        LinearLayout about = card();
        about.addView(tv("关于", 13, C_MUTED, true));
        about.addView(kv("版本", "0.6.7").root, rowParams());
        about.addView(kv("ALAS", "上游原版（未修改）").root, rowParams());
        addCard(page, about);

        // ---- 退出
        LinearLayout quit = card();
        Button exitBtn = btn("退出应用", C_DANGER, 0xFFFFFFFF, v -> confirmExit());
        LinearLayout.LayoutParams qp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        quit.addView(exitBtn, qp);
        TextView exitHint = tv("完全退出 DroidAlas：停止挂机、关闭客机和 ALAS 控制台。只想后台运行的话按返回键即可。", 11, C_MUTED, false);
        exitHint.setPadding(0, dp(8), 0, 0);
        quit.addView(exitHint);
        addCard(page, quit);

        refreshWebLabels();
        refreshSettingsLabels();
        sc.addView(page);
        return sc;
    }

    // ------------------------------------------------------------------ state refresh

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refreshStates();
            pollSchedState();
            pollDashboard();
            if (logTabAlasSel) renderAlasLog();
            runWatchdog();
            syncGuestVolume();
            ui.postDelayed(this, 1000);
        }
    };

    // State comes from the ALAS WebUI page itself (its header shows 运行中 / 闲置), so the
    // hangar tab and the ALAS tab always tell the same story: the scheduler belongs to the
    // ALAS page's own PyWebIO session, and we click that page's 启动 / 停止 button over JS.
    private static final String JS_READ_STATE =
            "(function(){" +
            "if(location.search.indexOf('app=')>=0 && location.search.indexOf('app=index')<0) return 'otherapp';" +
            "var e=document.querySelector('#pywebio-scope-header_status');" +
            "if(!e) return 'nopage';" +
            // the header is on every ALAS page (overview / updater / manage ...): only the overview has the scheduler button
            "if(!document.querySelector('#pywebio-scope-scheduler_btn')) return 'devpage';" +
            "var t=e.innerText||'';" +
            "if(t.indexOf('\u8fd0\u884c\u4e2d')>=0) return 'running';" +   // 运行中
            "if(t.indexOf('\u7b49\u5f85\u66f4\u65b0')>=0) return 'running';" +   // 等待更新
            "return 'idle';})()";

    private void pollSchedState() {
        if (proot == null || !ready || web == null || !webLoaded || schedCtlBusy) return;
        long now = System.currentTimeMillis();
        if (now - schedPollAt < 1500) return;
        schedPollAt = now;
        try {
            web.evaluateJavascript(JS_READ_STATE, v -> {
                String st = jsString(v);
                if ("otherapp".equals(st)) return;   // user is on another ALAS page (e.g. 管理): leave it alone
                if ("devpage".equals(st)) {
                    // ALAS remembers the last sidebar entry (localStorage "aside"); 开发/主页 has the header but no
                    // scheduler button. While the ALAS tab is not in front, click the instance icon to go back to 总览.
                    if (tab != 1 && !schedCtlBusy && System.currentTimeMillis() - overviewNavAt > 3000) {
                        overviewNavAt = System.currentTimeMillis();
                        try {
                            web.evaluateJavascript("(function(){var b=document.querySelector('#pywebio-scope-alas-instance-0 button');" +
                                    "if(b){b.click();return 'ok';}return 'none';})()", null);
                        } catch (Throwable ignored) { }
                    }
                    return;
                }
                if ("nopage".equals(st)) {
                    // page not loaded (webui was still starting when we first loaded it) -> retry
                    if (System.currentTimeMillis() - webReloadAt > 8000) {
                        webReloadAt = System.currentTimeMillis();
                        webLoaded = true;
                        web.loadUrl("http://127.0.0.1:" + alasPort + "/");
                    }
                    return;
                }
                applySchedState(st);
            });
        } catch (Throwable ignored) { }
    }

    private static String jsString(String v) {
        if (v == null) return "";
        v = v.trim();
        if (v.equals("null") || v.equals("undefined")) return "";
        if (v.length() >= 2 && v.charAt(0) == '"' && v.charAt(v.length() - 1) == '"') {
            String s = v.substring(1, v.length() - 1);
            return s.replace("\\\"", "\"").replace("\\\\", "\\");
        }
        return v;
    }

    private void applySchedState(String st) {
        String want = "running".equals(st) ? "running" : ("idle".equals(st) ? "idle" : "");
        if ("running".equals(want)) {
            desiredRunning = true;
            autoStartPending = false;
        }
        if (!want.equals(schedWeb)) {
            schedWeb = want;
            ui.post(this::refreshStates);
        }
        if ("idle".equals(want) && autoStartPending && !schedCtlBusy) {
            autoStartPending = false;
            appendLog("启动后自动挂机");
            schedClick("start");
        }
    }

    private void refreshStates() {
        boolean guestUp = Native.state() != 0;
        boolean sched = "running".equals(schedWeb);
        String schedText = sched ? "运行中" : "已停止";
        if (pill != null) {
            String t;
            if (!ready) t = busy ? "正在启动环境…" : (guestUp ? "环境准备中…" : "环境未启动");
            else t = sched ? "挂机中" : "环境已就绪";
            pill.setText(t);
        }
        if (schedState != null) {
            schedState.setText(schedText);
            schedState.setTextColor(sched ? C_ACCENT : C_TEXT);
        }
        if (setAlasSrc != null) setAlasSrc.setText(alasStateText());
        if (setGuest != null) setGuest.setText(guestUp ? "运行中" : "未启动");
        if (setSched != null) { setSched.setText(schedText); setSched.setTextColor(sched ? C_ACCENT : C_TEXT); }
        if (previewOverlay != null) previewOverlay.setVisibility(guestUp && ready ? View.GONE : View.VISIBLE);
        if (btnStart != null) { btnStart.setEnabled(ready && !sched); btnStart.setAlpha(ready && !sched ? 1f : 0.45f); }
        if (btnStop != null) { btnStop.setEnabled(sched); btnStop.setAlpha(sched ? 1f : 0.45f); }
    }

    @Override protected void onStart() {
        super.onStart();
        if (!tickRunning) {
            tickRunning = true;
            ui.post(tick);
        }
    }

    @Override protected void onStop() {
        super.onStop();
        // keep ticking: the watchdog and the ALAS page keep working while the app is in the background
    }

    /** 返回键只把应用退到后台（挂机继续），不退出；要完全退出用设置里的「退出应用」。 */
    @Override public void onBackPressed() {
        moveTaskToBack(true);
    }

    @Override protected void onDestroy() {
        tickRunning = false;
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override public void onConfigurationChanged(Configuration cfg) {
        super.onConfigurationChanged(cfg);
        rebuildHangarPage();
    }

    /** Rebuilds the hangar page for the new orientation (the activity handles configChanges itself). */
    private void rebuildHangarPage() {
        if (content == null || pageHangar == null) return;
        View old = pageHangar;
        int idx = content.indexOfChild(old);
        content.removeView(old);
        pageHangar = buildHangarPage();
        content.addView(pageHangar, Math.max(0, idx), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        showTab(tab);
    }


    // ------------------------------------------------------------------ logging

    void appendLog(String s) {
        appendLogLine(s, s.startsWith("[alas]"));
    }

    /** writes one line to either the app log or the ALAS log tab */
    private void appendLogLine(String s, boolean alas) {
        String line;
        if (alas) {
            line = s.length() > 6 ? s.substring(6).trim() : s;   // drop the "[alas]" tag; ALAS prints its own time
        } else {
            line = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "  " + s;
        }
        ui.post(() -> {
            StringBuilder buf = alas ? alasLogBuf : appLogBuf;
            buf.append(line).append('\n');
            if (buf.length() > 60000) buf.delete(0, 30000);
            if (alas == logTabAlasSel) renderLog();
        });
        android.util.Log.i("alas-droidbox", s);
    }

    // ------------------------------------------------------------------ boot flow

    private void explainLimit() {
        String how = Build.VERSION.SDK_INT >= 34
                ? "Turn on \"Disable child process restrictions\" in developer options, then come back.\n\nDeveloper options: Settings > About phone > tap build number 7 times."
                : "This Android version has no switch. With a computer:\n\nadb shell settings put global settings_enable_monitor_phantom_procs false";
        new AlertDialog.Builder(this).setTitle("One setting first")
                .setMessage("Android inside has about 60 processes and the phone ends an app's processes past 32.\n\n" + how)
                .setCancelable(false)
                .setPositiveButton("Open settings", (d, w) -> {
                    settingsOpen = true;
                    boolean there = Settings.Global.getInt(getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0;
                    startActivity(new Intent(there ? Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS : Settings.ACTION_DEVICE_INFO_SETTINGS));
                })
                .setNegativeButton("Start anyway", (d, w) -> startAll()).show();
    }

    @Override protected void onResume() {
        super.onResume();
        android.content.SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        guestRes = sp.getString(KEY_RES, RES_DEFAULT);
        navHangar = sp.getBoolean(KEY_NAV_HANGAR, true);
        navGuest = sp.getString(KEY_NAV_GUEST, "float");
        refreshSettingsLabels();
        if (quickNav != null) quickNav.setVisibility(navHangar ? View.VISIBLE : View.GONE);
        if (!settingsOpen) return;
        settingsOpen = false;
        if (guest.limited()) explainLimit(); else startAll();
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        if (asked) return;
        asked = true;
        if (guest.limited()) explainLimit(); else startAll();
    }

    private void startAll() {
        if (busy) return;
        busy = true;
        refreshStates();
        new Thread(() -> {
            try {
                bootGuest();
                startAlasServices();
            } catch (Throwable t) {
                appendLog("启动失败: " + t);
            } finally {
                busy = false;
                ui.post(this::refreshStates);
            }
        }, "alas-boot").start();
    }

    private void bootGuest() throws Exception {
        if (Native.state() == 0) {
            appendLog("解包 / 启动客机…");
            guest.install(p -> appendLog("解包客机 " + p + "%"));
            chooseAdbPortBeforeStart();
            startGuestProcess();
        } else {
            // 已在运行的客机：adbd 端口就是它 build.prop 里写的那个
            adbPort = guest.adbPort();
            if (!guestAdbAlive(9000)) {
                // 客机进程还在，但它的 adbd 已经不响应了（挂着过夜后偶发）：别干等 4 分钟，直接重开客机
                appendLog("客机没有响应，重新启动客机…");
                guest.stop();
                for (int i = 0; i < 30 && Native.state() != 0; i++) Thread.sleep(500);
                chooseAdbPortBeforeStart();
                startGuestProcess();
            } else {
                appendLog("客机已在运行");
            }
        }
        waitBoot();
        configureGuest();
    }

    /** 客机的 adbd 还答不答话（不是只看进程在不在）。 */
    private boolean guestAdbAlive(int ms) {
        long deadline = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < deadline) {
            try (AlasAdb adb = AlasAdb.connect(HOST, adbPort, 2000)) {
                adb.shellTrim("echo ok");
                return true;
            } catch (Exception ignored) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return false; }
            }
        }
        return false;
    }

    private void startGuestProcess() throws IOException {
        int[] res = parseRes(guestRes);
        int width = res[0], height = res[1];
        int dpi = guestDpi(width, height);
        int fps = Math.round(getDisplay().getRefreshRate());
        appendLog("客机分辨率 " + width + "×" + height + " @ " + dpi + " dpi");
        guest.writeScript(width, height, dpi, fps, true);
        LinkerPatch.apply(guest.root);
        if (!guest.start()) appendLog("客机启动失败: " + tail(guest.log));
    }

    private static int[] parseRes(String s) {
        try {
            String[] p = s.toLowerCase(Locale.US).split("x");
            int w = Integer.parseInt(p[0].trim()), h = Integer.parseInt(p[1].trim());
            if (w >= 240 && h >= 240 && w <= 4096 && h <= 4096) return new int[] { w, h };
        } catch (Exception ignored) { }
        return new int[] { 1280, 720 };
    }

    /** Keeps the same logical size as the phone's own screen at the chosen guest resolution. */
    private int guestDpi(int width, int height) {
        android.graphics.Rect size = getWindowManager().getMaximumWindowMetrics().getBounds();
        int phoneDpi = getResources().getConfiguration().densityDpi;
        int phoneMin = Math.min(size.width(), size.height());
        int guestMin = Math.min(width, height);
        if (phoneMin <= 0) return 160;
        return Math.max(60, Math.round(phoneDpi * (float) guestMin / phoneMin));
    }

    private static String tail(java.io.File f) {
        try {
            String s = new String(java.nio.file.Files.readAllBytes(f.toPath())).trim();
            return s.substring(Math.max(0, s.length() - 500));
        } catch (IOException e) { return ""; }
    }

    private void waitBoot() throws Exception {
        long deadline = System.currentTimeMillis() + 240_000;
        int n = 0;
        Exception last = null;
        while (System.currentTimeMillis() < deadline) {
            try (AlasAdb adb = AlasAdb.connect(HOST, adbPort, 4000)) {
                String boot = adb.shellTrim("getprop sys.boot_completed");
                n++;
                if ("1".equals(boot)) { appendLog("客机已开机"); return; }
                if (n % 6 == 0) appendLog("等待客机开机…");
            } catch (Exception e) { last = e; }
            Thread.sleep(2000);
        }
        throw new IOException("等待客机启动超时 " + (last == null ? "" : last));
    }

    private static final String[] GUEST_SETTINGS = {
            "settings put system screen_off_timeout 2147483647",
            "settings put global stay_on_while_plugged_in 7",
            "settings put global captive_portal_mode 0",
            "settings put global captive_portal_http_url http://connect.rom.miui.com/generate_204",
            "settings put global captive_portal_https_url https://connect.rom.miui.com/generate_204",
            "settings put global captive_portal_fallback_url http://connect.rom.miui.com/generate_204",
            "settings put global captive_portal_other_fallback_urls https://connect.rom.miui.com/generate_204",
    };

    private boolean isNetworkValidated() {
        try (AlasAdb adb = AlasAdb.connect(HOST, adbPort, 6000)) {
            return adb.shellTrim("dumpsys connectivity | grep -m1 -o 'everValidated{true}'").contains("everValidated{true}");
        } catch (Exception e) {
            return false;
        }
    }

    private boolean waitValidated(long ms) throws InterruptedException {
        long deadline = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < deadline) {
            if (isNetworkValidated()) return true;
            Thread.sleep(3000);
        }
        return isNetworkValidated();
    }

    /** Applies the guest settings; if the network is not validated yet, restarts the guest so they take effect. */
    private void configureGuest() throws Exception {
        try (AlasAdb adb = AlasAdb.connect(HOST, adbPort, 8000)) {
            for (String s : GUEST_SETTINGS) adb.shell(s);
        }
        if (waitValidated(6000)) {
            appendLog("客机网络已验证");
            return;
        }
        appendLog("网络尚未通过验证，重启客机使设置生效…");
        guest.stop();
        for (int i = 0; i < 40 && Native.state() != 0; i++) Thread.sleep(500);
        startGuestProcess();
        waitBoot();
        if (waitValidated(90_000)) {
            appendLog("客机网络已验证");
            return;
        }
        appendLog("仍未通过验证，重启客机 networkstack…");
        try (AlasAdb adb = AlasAdb.connect(HOST, adbPort, 8000)) {
            String pid = adb.shellTrim("ps -A -o PID,ARGS | grep com.android.networkstack.process | grep -v grep | awk '{print $1}' | head -1");
            if (!pid.isEmpty()) adb.shell("kill " + pid);
        }
        if (waitValidated(120_000)) appendLog("客机网络已验证");
        else appendLog("客机网络验证超时（继续）");
    }

    private AlasProot ensureProot() {
        if (proot == null) proot = new AlasProot(this, this::appendLog, s -> { });
        return proot;
    }

    private void startAlasServices() {
        guestVolState = -1;                       // boot finished: apply the sound rule again
        ready = true;
        ui.post(this::refreshStates);
        try {
            proot = ensureProot();
            proot.prepare();
            chooseAlasPorts();
            pushPortsToAlas();          // 每次启动都把当前端口写进 alas.json / deploy.yaml
            proot.setOcrPort(ocrPort);
            proot.start();
            appendLog("ALAS 控制台已启动");
            if (autoStart) autoStartPending = true;
            // load the ALAS page in the (hidden) ALAS tab right away: its own PyWebIO session
            // is what we read 运行中/闲置 from and click 启动/停止 on for the hangar tab
            ui.postDelayed(() -> {
                if (!webLoaded && web != null) {
                    webLoaded = true;
                    web.loadUrl("http://127.0.0.1:" + alasPort + "/");
                }
            }, 4000);
        } catch (Throwable t) {
            appendLog("ALAS 启动失败: " + t);
            if (proot == null || !proot.alasInstalled()) {
                appendLog("提示：ALAS 源码没有就绪，可到「设置 → ALAS 源码」重新拉取，或导入源码包。");
            }
        }
        ui.post(this::refreshSettingsLabels);
    }

    // ------------------------------------------------------------------ ALAS source (pull / import)

    private void onAlasPull() {
        if (busy) { appendLog("环境正在启动，请稍候"); return; }
        if (alasBusy) return;
        boolean installed = proot != null && proot.alasInstalled();
        if (installed) {
            new AlertDialog.Builder(this).setTitle("重新拉取 ALAS 源码")
                    .setMessage("将从 GitHub 重新克隆 ALAS（失败自动换 gh-proxy 镜像）。现有源码会被替换，配置文件保留。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("重新拉取", (d, w) -> doAlasPull()).show();
        } else {
            doAlasPull();
        }
    }

    private void doAlasPull() {
        alasBusy = true;
        refreshSettingsLabels();
        appendLog("重新拉取 ALAS 源码…");
        new Thread(() -> {
            try {
                AlasProot p = ensureProot();
                p.stopWebui();
                p.repullAlas();
                pushPortsToAlas();
                p.setOcrPort(ocrPort);
                p.start();
                appendLog("ALAS 控制台已启动");
                ui.post(this::reloadWebPage);
            } catch (Throwable t) {
                appendLog("拉取 ALAS 失败: " + t);
                appendLog("可以在本页「导入源码包」，或稍后再点「重新拉取」。");
            } finally {
                alasBusy = false;
                ui.post(this::refreshSettingsLabels);
            }
        }, "alas-pull").start();
    }

    private void pickAlasPackage() {
        if (alasBusy) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(Intent.createChooser(i, "选择 ALAS 源码包"), REQ_ALAS_IMPORT);
    }

    private String uriDisplayName(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.isEmpty()) return n;
            }
        } catch (Throwable ignored) { }
        String s = u.getLastPathSegment();
        return s == null ? "alas-src" : s;
    }

    private void onAlasImportPicked(Uri uri) {
        final String name = uriDisplayName(uri);
        alasBusy = true;
        refreshSettingsLabels();
        appendLog("导入 ALAS 源码包: " + name);
        new Thread(() -> {
            java.io.File tmp = new java.io.File(getFilesDir(), "alas-import.bin");
            try {
                try (InputStream in = getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(tmp)) {
                    if (in == null) throw new java.io.IOException("无法读取文件");
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                AlasProot p = ensureProot();
                p.stopWebui();
                p.ensureRootfs();
                p.writeResolvConf();
                p.importAlasArchive(tmp, name);
                pushPortsToAlas();
                p.setOcrPort(ocrPort);
                p.start();
                appendLog("ALAS 控制台已启动");
                ui.post(this::reloadWebPage);
            } catch (Throwable t) {
                appendLog("导入失败: " + t);
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                alasBusy = false;
                ui.post(this::refreshSettingsLabels);
            }
        }, "alas-import").start();
    }

    private void reloadWebPage() {
        if (webLoaded && web != null) web.reload();
    }

    // ------------------------------------------------------------------ hangar actions

    /** Clicks 启动 (or 停止) on the ALAS WebUI's scheduler button — the same button the ALAS tab shows. */
    private void onStartHangar() { schedClick("start"); }

    private void onStopHangar() { schedClick("stop"); }

    private void schedClick(String mode) {
        if (proot == null || !ready) { appendLog("环境还没就绪"); return; }
        if (web == null) return;
        if (schedCtlBusy) { appendLog("上一个操作还没完成…"); return; }
        if (!webLoaded) {
            webLoaded = true;
            web.loadUrl("http://127.0.0.1:" + alasPort + "/");
            appendLog("ALAS 页面还在加载，请稍候再试");
            return;
        }
        schedCtlBusy = true;
        if (mode.equals("stop")) desiredRunning = false;
        appendLog(mode.equals("start") ? "开始挂机…" : "停止挂机…");
        clickSchedButton(mode, 6);
    }

    /** Clicks the ALAS page's own 启动/停止 button (the same one you'd tap on the ALAS tab). */
    private void clickSchedButton(String mode, int attempt) {
        String label = mode.equals("start") ? "启动" : "停止";
        // JS: click the scheduler button if the overview is on screen; otherwise use ALAS' own way back
        // (总览 in the index menu, 主页 in the 开发/更新器 menu, 返回 on sub pages) and let the app retry.
        String js = "(function(){var label=" + jsStr(label) + ";" +
                "var bs=document.querySelectorAll('#pywebio-scope-scheduler_btn button');" +
                "for(var i=0;i<bs.length;i++){var t=(bs[i].innerText||'').trim();" +
                "if(t===label){bs[i].click();return 'clicked';}" +
                "if(t==='\u542f\u52a8'||t==='\u505c\u6b62') return t==='\u505c\u6b62'?'running':'idle';}" +
                "var ms=document.querySelectorAll('#pywebio-scope-menu button');" +
                "for(var j=0;j<ms.length;j++){var x=(ms[j].innerText||'').trim();" +
                "if(x==='\u603b\u89c8'){ms[j].click();return 'navigated';}}" +
                "var al=document.querySelectorAll('button');" +
                "for(var k=0;k<al.length;k++){if((al[k].innerText||'').trim()==='\u8fd4\u56de'){al[k].click();return 'navigated';}}" +
                "var ab=document.querySelector('#pywebio-scope-alas-instance-0 button');" +
                "if(ab){ab.click();return 'navigated';}" +
                "return 'notoverview';})()";
        try {
            web.evaluateJavascript(js, v -> {
                String res = jsString(v);
                if ("clicked".equals(res)) {
                    waitSchedFlip(mode, System.currentTimeMillis(), 12000);
                } else if ("navigated".equals(res) && attempt > 0) {
                    ui.postDelayed(() -> clickSchedButton(mode, attempt - 1), 2000);
                } else if ("running".equals(res)) {
                    // the overview's button already says 停止 -> the scheduler is running
                    schedCtlBusy = false;
                    schedPollAt = 0;
                    ui.postDelayed(this::pollSchedState, 300);
                    if (mode.equals("start")) desiredRunning = true;
                    appendLog("ALAS 已在运行");
                } else if ("idle".equals(res)) {
                    schedCtlBusy = false;
                    schedPollAt = 0;
                    ui.postDelayed(this::pollSchedState, 300);
                    appendLog("ALAS 已停止");
                } else if ("notoverview".equals(res) && attempt > 0) {
                    // the ALAS page is on another page (开发主页 / 更新器 / 管理 ...): JS is clicking its way back
                    if (attempt == 6) appendLog("ALAS 页面不在总览，切回总览…");
                    ui.postDelayed(() -> clickSchedButton(mode, attempt - 1), 2000);
                } else if ("nopage".equals(res) && attempt > 0) {
                    webLoaded = true;
                    web.loadUrl("http://127.0.0.1:" + alasPort + "/");
                    ui.postDelayed(() -> clickSchedButton(mode, attempt - 1), 2500);
                } else {
                    schedCtlBusy = false;
                    appendLog("没找到 ALAS 的「" + label + "」按钮，请到 ALAS 页面看一眼");
                }
            });
        } catch (Throwable t) {
            schedCtlBusy = false;
            appendLog("操作失败: " + t);
        }
    }

    /** After the click, watch the ALAS header until it flips to the expected state. */
    private void waitSchedFlip(String mode, long t0, int timeoutMs) {
        ui.postDelayed(() -> {
            try {
                web.evaluateJavascript(JS_READ_STATE, v -> {
                    String st = jsString(v);
                    boolean ok = mode.equals("start") ? "running".equals(st) : "idle".equals(st);
                    if (ok || System.currentTimeMillis() - t0 > timeoutMs) {
                        schedCtlBusy = false;
                        schedPollAt = 0;
                        applySchedState(ok ? st : "");
                        appendLog(ok
                                ? (mode.equals("start") ? "已开始挂机（ALAS 调度器运行中）" : "挂机已停止")
                                : (mode.equals("start") ? "点了启动但 ALAS 状态没变，请到 ALAS 页面看一眼" : "点了停止但 ALAS 状态没变，请到 ALAS 页面看一眼"));
                        refreshStates();
                    } else {
                        waitSchedFlip(mode, t0, timeoutMs);
                    }
                });
            } catch (Throwable t) {
                schedCtlBusy = false;
                appendLog("操作失败: " + t);
            }
        }, 700);
    }

    private void confirmRestart() {
        new AlertDialog.Builder(this).setTitle("重启客机")
                .setMessage("将停止客机并重新启动（游戏进程会被关闭，数据保留）。")
                .setNegativeButton("取消", null)
                .setPositiveButton("重启", (d, w) -> restartGuest()).show();
    }

    private void restartGuest() {
        if (busy) return;
        busy = true;
        appendLog("重启客机…");
        new Thread(() -> {
            try {
                if (proot != null) proot.stopScheduler();
                ready = false;
                guestVolState = -1;
                ui.post(this::refreshStates);
                guest.stop();
                for (int i = 0; i < 30 && Native.state() != 0; i++) Thread.sleep(500);
                startGuestProcess();
                waitBoot();
                configureGuest();
                ready = true;
                appendLog("客机已重启");
            } catch (Throwable t) {
                appendLog("重启失败: " + t);
            } finally {
                busy = false;
                ui.post(this::refreshStates);
            }
        }, "alas-restart").start();
    }

    // ------------------------------------------------------------------ exit

    private void confirmExit() {
        new AlertDialog.Builder(this).setTitle("退出应用")
                .setMessage("将停止挂机并关闭客机与 ALAS 控制台，完全退出 DroidAlas。\n\n只想让它去后台继续挂机的话，按返回键就好。")
                .setNegativeButton("取消", null)
                .setPositiveButton("退出", (d, w) -> exitApp())
                .show();
    }

    private void exitApp() {
        if (exiting) return;
        exiting = true;
        tickRunning = false;
        ui.removeCallbacksAndMessages(null);
        watchdog = false;
        desiredRunning = false;
        appendLog("正在退出应用…");
        new Thread(() -> {
            try { if (proot != null) proot.stopWebui(); } catch (Throwable ignored) { }
            try { guest.stop(); } catch (Throwable ignored) { }
            for (int i = 0; i < 24 && Native.state() != 0; i++) {
                try { Thread.sleep(250); } catch (InterruptedException e) { break; }
            }
            try { stopService(new Intent(AlasActivity.this, KeepAliveService.class)); } catch (Throwable ignored) { }
            ui.post(() -> {
                finishAndRemoveTask();
                android.os.Process.killProcess(android.os.Process.myPid());
            });
        }, "alas-exit").start();
    }
}
