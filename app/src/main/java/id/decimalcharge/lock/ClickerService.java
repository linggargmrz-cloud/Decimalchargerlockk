package id.decimalcharge.lock;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/**
 * Auto clicker multi-sentuhan (1 sampai 10 titik). Memakai layanan aksesibilitas hanya untuk
 * mengirim sentuhan yang diatur pengguna. Layanan ini tidak membaca isi layar.
 */
public class ClickerService extends AccessibilityService {
    static volatile ClickerService instance;
    static final int IDLE = 0, RUNNING = 1, PAUSED = 2;
    static volatile int state = IDLE;
    static volatile int cycles = 0;
    static volatile String lastError = "";

    private static final int BASE_FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;

    private final Handler h = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private final List<Marker> markers = new ArrayList<>();
    private Control control;
    private WindowManager.LayoutParams ctlLp;
    private boolean overlayShown = false;
    private boolean editMode = true;
    private int seqIdx = 0, failures = 0;
    private final long[] due = new long[ClickerConfig.MAX];

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    // ---- siklus layanan ----
    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        state = IDLE;
        cycles = 0;
        lastError = "";
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override public void onInterrupt() { }

    @Override public boolean onUnbind(android.content.Intent intent) {
        shutdown();
        instance = null;
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        shutdown();
        instance = null;
        super.onDestroy();
    }

    private void shutdown() {
        state = IDLE;
        h.removeCallbacksAndMessages(null);
        hideOverlay();
    }

    // ---- penampil titik dan kontrol ----
    private int flags() {
        return BASE_FLAGS | (editMode ? 0 : WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
    }

    void showOverlay() {
        if (wm == null || overlayShown) return;
        overlayShown = true;
        editMode = state != RUNNING;
        int n = ClickerConfig.count(this);
        for (int i = 0; i < n; i++) addMarker(i);
        addControl();
        updateControl();
    }

    void hideOverlay() {
        overlayShown = false;
        for (Marker m : markers) {
            try { wm.removeView(m); } catch (Throwable ignored) { }
        }
        markers.clear();
        if (control != null) {
            try { wm.removeView(control); } catch (Throwable ignored) { }
            control = null;
        }
    }

    boolean isOverlayShown() { return overlayShown; }

    private void addMarker(int i) {
        try {
            Marker m = new Marker(this, i);
            float[] p = ClickerConfig.pos(this, i);
            m.lp = new WindowManager.LayoutParams(m.size, m.size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags(), PixelFormat.TRANSLUCENT);
            m.lp.gravity = Gravity.TOP | Gravity.START;
            m.lp.x = Math.round(p[0] - m.size / 2f);
            m.lp.y = Math.round(p[1] - m.size / 2f);
            wm.addView(m, m.lp);
            markers.add(m);
        } catch (Throwable t) {
            lastError = "Gagal menampilkan titik";
        }
    }

    private void addControl() {
        try {
            control = new Control(this);
            ctlLp = new WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                BASE_FLAGS, PixelFormat.TRANSLUCENT);
            ctlLp.gravity = Gravity.TOP | Gravity.START;
            SharedPreferences s = getSharedPreferences("clk", Context.MODE_PRIVATE);
            ctlLp.x = s.getInt("cx", dp(8));
            ctlLp.y = s.getInt("cy", dp(140));
            wm.addView(control, ctlLp);
        } catch (Throwable t) {
            control = null;
            lastError = "Gagal menampilkan kontrol";
        }
    }

    private void refreshFlags() {
        for (Marker m : markers) {
            if (m.lp == null) continue;
            m.lp.flags = flags();
            try { wm.updateViewLayout(m, m.lp); } catch (Throwable ignored) { }
            m.invalidate();
        }
    }

    void syncCount() {
        if (!overlayShown) return;
        int n = ClickerConfig.count(this);
        while (markers.size() > n) {
            Marker m = markers.remove(markers.size() - 1);
            try { wm.removeView(m); } catch (Throwable ignored) { }
        }
        while (markers.size() < n) {
            int before = markers.size();
            addMarker(before);
            if (markers.size() == before) break;
        }
        if (control != null) control.rebuildIv();
        updateControl();
    }

    void relayout() {
        for (int i = 0; i < markers.size(); i++) {
            Marker m = markers.get(i);
            float[] p = ClickerConfig.pos(this, i);
            m.lp.x = Math.round(p[0] - m.size / 2f);
            m.lp.y = Math.round(p[1] - m.size / 2f);
            try { wm.updateViewLayout(m, m.lp); } catch (Throwable ignored) { }
        }
    }

    void updateControl() {
        if (control != null) control.refresh();
        for (Marker m : markers) m.invalidate();
    }

    // ---- mesin klik ----
    void start() {
        if (state == RUNNING) return;
        if (state == IDLE) {
            cycles = 0;
            seqIdx = 0;
        }
        failures = 0;
        lastError = "";
        for (int i = 0; i < due.length; i++) due[i] = 0;
        state = RUNNING;
        editMode = false;
        refreshFlags();
        updateControl();
        h.removeCallbacksAndMessages(null);
        h.post(tick);
    }

    void pause() {
        if (state != RUNNING) return;
        state = PAUSED;
        h.removeCallbacksAndMessages(null);
        updateControl();
    }

    void stop() {
        state = IDLE;
        h.removeCallbacksAndMessages(null);
        editMode = true;
        refreshFlags();
        updateControl();
    }

    private void fail(String msg) {
        stop();
        lastError = msg;
        toast(msg);
    }

    private GestureDescription.StrokeDescription stroke(int i, int hold) {
        float[] p = ClickerConfig.pos(this, i);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float x = Math.max(1f, Math.min(dm.widthPixels - 1f, p[0]));
        float y = Math.max(1f, Math.min(dm.heightPixels - 1f, p[1]));
        Path path = new Path();
        path.moveTo(x, y);
        return new GestureDescription.StrokeDescription(path, 0, Math.max(1, hold));
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (state != RUNNING) return;
            final ClickerService me = ClickerService.this;
            final int n = ClickerConfig.count(me);
            final int hold = ClickerConfig.hold(me);
            final int repeat = ClickerConfig.repeat(me);
            final boolean sim = ClickerConfig.simultaneous(me);
            if (repeat > 0 && cycles >= repeat) {
                stop();
                return;
            }
            final long now = SystemClock.uptimeMillis();
            final int[] fired = new int[ClickerConfig.MAX];
            int fc = 0;
            GestureDescription.Builder b = new GestureDescription.Builder();
            try {
                if (sim) {
                    // Tiap titik punya jadwal sendiri: hanya titik yang sudah waktunya yang ditekan.
                    long next = Long.MAX_VALUE;
                    for (int i = 0; i < n; i++) {
                        if (due[i] <= now) fired[fc++] = i;
                        else next = Math.min(next, due[i]);
                    }
                    if (fc == 0) {
                        h.postDelayed(this, Math.max(1, next - now));
                        return;
                    }
                    for (int k = 0; k < fc; k++) b.addStroke(stroke(fired[k], hold));
                } else {
                    if (seqIdx >= n) seqIdx = 0;
                    fired[fc++] = seqIdx;
                    b.addStroke(stroke(seqIdx, hold));
                }
            } catch (Throwable t) {
                fail("Gagal membuat sentuhan: " + t.getMessage());
                return;
            }
            final int firedCount = fc;
            boolean ok = me.dispatchGesture(b.build(), new AccessibilityService.GestureResultCallback() {
                @Override public void onCompleted(GestureDescription g) {
                    failures = 0;
                    if (state != RUNNING) return;
                    long t = SystemClock.uptimeMillis();
                    int cnt = ClickerConfig.count(me);
                    if (sim) {
                        cycles++;
                        for (int k = 0; k < firedCount; k++) due[fired[k]] = t + ClickerConfig.intervalAt(me, fired[k]);
                        long next = Long.MAX_VALUE;
                        for (int i = 0; i < cnt; i++) next = Math.min(next, due[i]);
                        updateControl();
                        h.postDelayed(tick, Math.max(1, next == Long.MAX_VALUE ? 1 : next - t));
                    } else {
                        int tapped = fired[0];
                        seqIdx++;
                        if (seqIdx >= cnt) {
                            seqIdx = 0;
                            cycles++;
                        }
                        updateControl();
                        h.postDelayed(tick, Math.max(1, ClickerConfig.intervalAt(me, tapped)));
                    }
                }

                @Override public void onCancelled(GestureDescription g) {
                    failures++;
                    if (failures >= 5) fail("Sentuhan dibatalkan berulang kali");
                    else if (state == RUNNING) h.postDelayed(tick, Math.max(ClickerConfig.interval(me), 100));
                }
            }, null);
            if (!ok) {
                failures++;
                if (failures >= 5) fail("Sistem menolak sentuhan");
                else h.postDelayed(tick, Math.max(ClickerConfig.interval(me), 100));
            } else {
                for (Marker m : markers) {
                    for (int k = 0; k < firedCount; k++) {
                        if (m.idx == fired[k]) { m.pulse(); break; }
                    }
                }
            }
        }
    };

    // ---- titik sentuh ----
    private class Marker extends View {
        final int idx;
        final int size;
        WindowManager.LayoutParams lp;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float sx, sy;
        private int slx, sly;

        Marker(Context c, int idx) {
            super(c);
            this.idx = idx;
            this.size = dp(46);
        }

        void pulse() {
            animate().scaleX(1.35f).scaleY(1.35f).setDuration(70)
                .withEndAction(() -> animate().scaleX(1f).scaleY(1f).setDuration(110).start()).start();
        }

        @Override protected void onDraw(Canvas cv) {
            float r = getWidth() / 2f;
            int col = state == RUNNING ? 0xFF2ED573 : (editMode ? 0xFF4D9BFF : 0xFF22D3EE);
            p.setStyle(Paint.Style.FILL);
            p.setColor((col & 0x00FFFFFF) | 0x55000000);
            cv.drawCircle(r, r, r - dp(2), p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2));
            p.setColor(col);
            cv.drawCircle(r, r, r - dp(2), p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFFFFFF);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(dp(15));
            p.setFakeBoldText(true);
            cv.drawText(String.valueOf(idx + 1), r, r + dp(5), p);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (!editMode || lp == null) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    sx = e.getRawX();
                    sy = e.getRawY();
                    slx = lp.x;
                    sly = lp.y;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    lp.x = slx + Math.round(e.getRawX() - sx);
                    lp.y = sly + Math.round(e.getRawY() - sy);
                    try { wm.updateViewLayout(this, lp); } catch (Throwable ignored) { }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    ClickerConfig.setPos(ClickerService.this, idx, lp.x + size / 2f, lp.y + size / 2f);
                    return true;
                default:
                    return true;
            }
        }
    }

    // ---- panel kontrol melayang ----
    private class Control extends LinearLayout {
        private final IconView play, pause, edit;
        private final TextView status;
        private final LinearLayout ivBox;
        private boolean ivOpen = false;

        Control(Context c) {
            super(c);
            setOrientation(VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(16));
            bg.setColor(0xEE0C1430);
            bg.setStroke(dp(1), 0xFF1C2B58);
            setBackground(bg);
            setPadding(dp(8), dp(6), dp(8), dp(6));

            LinearLayout row = new LinearLayout(c);
            row.setOrientation(HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            IconView grip = new IconView(c, IconView.GRIP, 0xFF9AA5AB);
            row.addView(grip, new LinearLayout.LayoutParams(dp(26), dp(40)));

            play = new IconView(c, IconView.PLAY, 0xFF2ED573);
            pause = new IconView(c, IconView.PAUSE, 0xFFFFC107);
            FrameLayout pb = circle();
            pb.addView(play, center(dp(20)));
            pb.addView(pause, center(dp(20)));
            pb.setOnClickListener(v -> { if (state == RUNNING) pause(); else start(); });
            row.addView(pb, cp());

            FrameLayout sb = circle();
            sb.addView(new IconView(c, IconView.STOP, 0xFFFF5252), center(dp(20)));
            sb.setOnClickListener(v -> stop());
            row.addView(sb, cp());

            edit = new IconView(c, IconView.EDIT, 0xFF4D9BFF);
            FrameLayout eb = circle();
            eb.addView(edit, center(dp(20)));
            eb.setOnClickListener(v -> {
                if (state == RUNNING) return;
                editMode = !editMode;
                refreshFlags();
                updateControl();
            });
            row.addView(eb, cp());

            FrameLayout ab = circle();
            ab.addView(new IconView(c, IconView.PLUS, 0xFFFFFFFF), center(dp(20)));
            ab.setOnClickListener(v -> {
                if (state == RUNNING) return;
                int n = ClickerConfig.count(ClickerService.this);
                if (n < ClickerConfig.MAX) {
                    ClickerConfig.setCount(ClickerService.this, n + 1);
                    syncCount();
                }
            });
            row.addView(ab, cp());

            FrameLayout mb = circle();
            mb.addView(new IconView(c, IconView.MINUS, 0xFFFFFFFF), center(dp(20)));
            mb.setOnClickListener(v -> {
                if (state == RUNNING) return;
                int n = ClickerConfig.count(ClickerService.this);
                if (n > 1) {
                    ClickerConfig.setCount(ClickerService.this, n - 1);
                    syncCount();
                }
            });
            row.addView(mb, cp());

            FrameLayout gb = circle();
            gb.addView(new IconView(c, IconView.GEAR, 0xFFFFC107), center(dp(20)));
            gb.setOnClickListener(v -> {
                ivOpen = !ivOpen;
                rebuildIv();
            });
            row.addView(gb, cp());

            FrameLayout xb = circle();
            xb.addView(new IconView(c, IconView.CLOSE, 0xFF9AA5AB), center(dp(18)));
            xb.setOnClickListener(v -> {
                stop();
                hideOverlay();
            });
            row.addView(xb, cp());

            addView(row);
            status = new TextView(c);
            status.setTextSize(11);
            status.setTextColor(0xFFA9B8D8);
            status.setPadding(dp(4), dp(2), 0, 0);
            addView(status);
            ivBox = new LinearLayout(c);
            ivBox.setOrientation(VERTICAL);
            ivBox.setVisibility(View.GONE);
            addView(ivBox);

            final float[] st = new float[4];
            grip.setOnTouchListener((v, e) -> {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        st[0] = e.getRawX();
                        st[1] = e.getRawY();
                        st[2] = ctlLp.x;
                        st[3] = ctlLp.y;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        ctlLp.x = (int) (st[2] + e.getRawX() - st[0]);
                        ctlLp.y = (int) (st[3] + e.getRawY() - st[1]);
                        try { wm.updateViewLayout(Control.this, ctlLp); } catch (Throwable ignored) { }
                        return true;
                    case MotionEvent.ACTION_UP:
                        getSharedPreferences("clk", Context.MODE_PRIVATE).edit()
                            .putInt("cx", ctlLp.x).putInt("cy", ctlLp.y).commit();
                        return true;
                    default:
                        return true;
                }
            });
            refresh();
        }

        private FrameLayout circle() {
            FrameLayout f = new FrameLayout(getContext());
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(0xFF141E3E);
            f.setBackground(g);
            return f;
        }

        private LinearLayout.LayoutParams cp() {
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(dp(34), dp(34));
            l.setMargins(dp(2), 0, dp(2), 0);
            return l;
        }

        private FrameLayout.LayoutParams center(int s) {
            return new FrameLayout.LayoutParams(s, s, Gravity.CENTER);
        }

        /** Panel kecepatan tiap titik: jeda (ms) sebelum titik itu ditekan lagi. */
        void rebuildIv() {
            ivBox.removeAllViews();
            ivBox.setVisibility(ivOpen ? View.VISIBLE : View.GONE);
            if (!ivOpen) return;
            Context c = getContext();
            TextView head = new TextView(c);
            head.setText("Jeda tiap titik (ms)");
            head.setTextSize(11);
            head.setTextColor(0xFFA9B8D8);
            head.setPadding(dp(4), dp(8), 0, dp(2));
            ivBox.addView(head);
            int n = ClickerConfig.count(ClickerService.this);
            for (int i = 0; i < n; i++) ivBox.addView(ivRow(c, i));
        }

        private int stepFor(int ref) {
            if (ref < 100) return 10;
            if (ref < 1000) return 50;
            if (ref < 5000) return 100;
            return 500;
        }

        private View ivRow(Context c, final int i) {
            LinearLayout r = new LinearLayout(c);
            r.setOrientation(HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(3), 0, dp(3));
            TextView lb = new TextView(c);
            lb.setText("Titik " + (i + 1));
            lb.setTextSize(13);
            lb.setTextColor(0xFFFFFFFF);
            lb.setPadding(dp(4), 0, 0, 0);
            r.addView(lb, new LinearLayout.LayoutParams(dp(62), LinearLayout.LayoutParams.WRAP_CONTENT));

            final TextView val = new TextView(c);
            val.setTextSize(14);
            val.setTextColor(0xFFFFFFFF);
            val.setGravity(Gravity.CENTER);
            val.setText(ClickerConfig.intervalAt(ClickerService.this, i) + " ms");

            FrameLayout m = circle();
            m.addView(new IconView(c, IconView.MINUS, 0xFFFFFFFF), center(dp(18)));
            m.setOnClickListener(v -> {
                int cur = ClickerConfig.intervalAt(ClickerService.this, i);
                int nv = Math.max(10, cur - stepFor(cur - 1));
                ClickerConfig.setIntervalAt(ClickerService.this, i, nv);
                val.setText(nv + " ms");
            });
            r.addView(m, new LinearLayout.LayoutParams(dp(32), dp(32)));
            r.addView(val, new LinearLayout.LayoutParams(dp(76), LinearLayout.LayoutParams.WRAP_CONTENT));
            FrameLayout p = circle();
            p.addView(new IconView(c, IconView.PLUS, 0xFFFFFFFF), center(dp(18)));
            p.setOnClickListener(v -> {
                int cur = ClickerConfig.intervalAt(ClickerService.this, i);
                int nv = Math.min(600000, cur + stepFor(cur));
                ClickerConfig.setIntervalAt(ClickerService.this, i, nv);
                val.setText(nv + " ms");
            });
            r.addView(p, new LinearLayout.LayoutParams(dp(32), dp(32)));
            return r;
        }

        void refresh() {
            play.setVisibility(state == RUNNING ? View.GONE : View.VISIBLE);
            pause.setVisibility(state == RUNNING ? View.VISIBLE : View.GONE);
            edit.setColor(editMode ? 0xFF4D9BFF : 0xFF9AA5AB);
            String s = state == RUNNING ? "BERJALAN" : (state == PAUSED ? "JEDA" : "SIAP");
            status.setText(s + " · siklus " + cycles + " · " + ClickerConfig.count(ClickerService.this) + " titik"
                + (editMode && state != RUNNING ? " · atur posisi" : ""));
        }
    }
}
