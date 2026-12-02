package id.decimalcharge.lock;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Tampilan penuh untuk tes layar sentuh T-Sensor: grid, tepi, coret, sentuhan hantu, gestur. */
class TouchTestView extends View {
    static final int GRID = 0, EDGE = 1, DRAW = 2, GHOST = 3, GESTURE = 4;
    private static final int BG = 0xFF0A1128, CELL = 0xFF141E3E, LINE = 0xFF22305A,
        OK = 0xFF2ED573, BLUE = 0xFF3D8BFF, WHITE = 0xFFFFFFFF, GRAY = 0xFFA9B8D8, AMBER = 0xFFFFC107;
    private static final int[] COLORS = {0xFF3D8BFF, 0xFF2ED573, 0xFFFFC107, 0xFFFF4D3D, 0xFFB388FF,
        0xFF22D3EE, 0xFFFF9800, 0xFFEC407A, 0xFF9CCC65, 0xFFFFFFFF};

    private int mode;
    private final float d;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Handler h = new Handler(Looper.getMainLooper());

    // pelacakan jari
    private final float[] lx = new float[20], ly = new float[20];
    private final boolean[] has = new boolean[20];

    // grid dan tepi
    private int cols, rows, total, got;
    private float cw, ch;
    private boolean[] hit, active;

    // coret
    private final Path[] paths = new Path[10];
    private final List<Path> finished = new ArrayList<>();
    private final List<Integer> finishedColor = new ArrayList<>();
    private int maxPointers = 0, curPointers = 0;
    private long moveStart = 0;
    private int moveSamples = 0;
    private float hz = 0, pressure = 0, size = 0;

    // sentuhan hantu
    private int ghostState = 0; // 0 siap, 1 hitung mundur, 2 mengukur, 3 selesai
    private long ghostT0 = 0;
    private int ghostDown = 0, ghostEvents = 0;
    private static final long GHOST_WAIT = 5000L, GHOST_RUN = 60000L;

    // gestur
    private final boolean[] gdone = new boolean[5];
    private static final String[] GNAMES = {"Ketuk", "Ketuk dua kali", "Tahan lama", "Geser cepat", "Cubit atau zoom (2 jari)"};
    private GestureDetector gd;
    private ScaleGestureDetector sg;
    private float tapX = -1, tapY = -1;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (mode == GHOST && ghostState >= 1 && ghostState < 3) {
                long el = SystemClock.uptimeMillis() - ghostT0;
                if (ghostState == 1 && el >= GHOST_WAIT) { ghostState = 2; ghostT0 = SystemClock.uptimeMillis(); }
                else if (ghostState == 2 && el >= GHOST_RUN) ghostState = 3;
                invalidate();
                if (ghostState < 3) h.postDelayed(this, 250);
            }
        }
    };

    TouchTestView(Context c, int mode) {
        super(c);
        this.mode = mode;
        d = c.getResources().getDisplayMetrics().density;
        tp.setColor(WHITE);
        tp.setTextSize(15 * d);
        if (mode == GESTURE) {
            gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onSingleTapConfirmed(MotionEvent e) { gdone[0] = true; invalidate(); return true; }
                @Override public boolean onDoubleTap(MotionEvent e) { gdone[1] = true; invalidate(); return true; }
                @Override public void onLongPress(MotionEvent e) { gdone[2] = true; invalidate(); }
                @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) { gdone[3] = true; invalidate(); return true; }
            });
            sg = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector s) {
                    if (Math.abs(s.getScaleFactor() - 1f) > 0.02f) { gdone[4] = true; invalidate(); }
                    return true;
                }
            });
        }
    }

    @Override protected void onDetachedFromWindow() {
        h.removeCallbacksAndMessages(null);
        super.onDetachedFromWindow();
    }

    @Override protected void onSizeChanged(int w, int hh, int ow, int oh) {
        super.onSizeChanged(w, hh, ow, oh);
        if (mode != GRID && mode != EDGE) return;
        cols = mode == GRID ? 8 : 10;
        cw = w / (float) cols;
        rows = Math.max(1, (int) Math.ceil(hh / cw));
        ch = hh / (float) rows;
        hit = new boolean[cols * rows];
        active = new boolean[cols * rows];
        total = 0;
        got = 0;
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                boolean on = mode == GRID || c == 0 || c == cols - 1 || r == 0 || r == rows - 1;
                active[r * cols + c] = on;
                if (on) total++;
            }
        }
    }

    // ---------- hasil untuk disimpan ----------
    String summary() {
        switch (mode) {
            case GRID: case EDGE:
                if (total == 0 || got == 0) return null;
                int pc = Math.round(100f * got / total);
                return pc + "% area tersentuh" + (got < total ? ", " + (total - got) + " kotak belum merespons" : ", semua area merespons");
            case DRAW:
                if (maxPointers == 0) return null;
                return "Maks " + maxPointers + " jari sekaligus" + (hz > 0 ? ", laju sampel sekitar " + Math.round(hz) + " Hz" : "");
            case GHOST:
                if (ghostState != 3) return null;
                return ghostDown == 0 && ghostEvents == 0 ? "0 sentuhan tak diminta dalam 60 detik (normal)"
                    : ghostDown + " sentuhan dan " + ghostEvents + " event tak diminta dalam 60 detik";
            default:
                int n = 0;
                for (boolean b : gdone) if (b) n++;
                return n == 0 ? null : n + " dari 5 gestur berhasil dikenali";
        }
    }

    // ---------- sentuhan ----------
    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (mode) {
            case GRID: case EDGE: feedGrid(e); break;
            case DRAW: feedDraw(e); break;
            case GHOST: feedGhost(e); break;
            default:
                tapX = e.getX();
                tapY = e.getY();
                gd.onTouchEvent(e);
                sg.onTouchEvent(e);
                if (e.getActionMasked() == MotionEvent.ACTION_UP) { tapX = -1; }
                invalidate();
        }
        return true;
    }

    private void markCell(float x, float y) {
        if (hit == null || cw <= 0) return;
        int c = (int) (x / cw), r = (int) (y / ch);
        if (c < 0 || r < 0 || c >= cols || r >= rows) return;
        int i = r * cols + c;
        if (active[i] && !hit[i]) { hit[i] = true; got++; }
    }

    private void sweep(int id, float x, float y) {
        if (id >= 20) return;
        if (has[id]) {
            float dx = x - lx[id], dy = y - ly[id];
            float dist = (float) Math.sqrt(dx * dx + dy * dy);
            int steps = (int) Math.ceil(dist / (Math.min(cw, ch) / 2f));
            for (int s = 1; s < steps; s++) markCell(lx[id] + dx * s / steps, ly[id] + dy * s / steps);
        }
        markCell(x, y);
        lx[id] = x; ly[id] = y; has[id] = true;
    }

    private void feedGrid(MotionEvent e) {
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_POINTER_DOWN) {
            int i = e.getActionIndex();
            has[Math.min(19, e.getPointerId(i))] = false;
            sweep(e.getPointerId(i), e.getX(i), e.getY(i));
        } else if (act == MotionEvent.ACTION_MOVE) {
            for (int i = 0; i < e.getPointerCount(); i++) {
                int id = e.getPointerId(i);
                for (int k = 0; k < e.getHistorySize(); k++) sweep(id, e.getHistoricalX(i, k), e.getHistoricalY(i, k));
                sweep(id, e.getX(i), e.getY(i));
            }
        } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_POINTER_UP) {
            int id = e.getPointerId(e.getActionIndex());
            if (id < 20) has[id] = false;
        } else if (act == MotionEvent.ACTION_CANCEL) {
            Arrays.fill(has, false);
        }
        invalidate();
    }

    private void feedDraw(MotionEvent e) {
        int act = e.getActionMasked();
        curPointers = e.getPointerCount();
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) curPointers = 0;
        maxPointers = Math.max(maxPointers, e.getPointerCount());
        if (act == MotionEvent.ACTION_DOWN && e.getX() > getWidth() - 96 * d && e.getY() < 56 * d) {
            paths[0] = null;
            finished.clear();
            finishedColor.clear();
            maxPointers = 0;
            hz = 0;
            invalidate();
            return;
        }
        if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_POINTER_DOWN) {
            int i = e.getActionIndex();
            int id = e.getPointerId(i);
            if (id < 10) {
                paths[id] = new Path();
                paths[id].moveTo(e.getX(i), e.getY(i));
            }
            if (act == MotionEvent.ACTION_DOWN) { moveStart = 0; moveSamples = 0; }
        } else if (act == MotionEvent.ACTION_MOVE) {
            for (int i = 0; i < e.getPointerCount(); i++) {
                int id = e.getPointerId(i);
                if (id >= 10 || paths[id] == null) continue;
                for (int k = 0; k < e.getHistorySize(); k++) paths[id].lineTo(e.getHistoricalX(i, k), e.getHistoricalY(i, k));
                paths[id].lineTo(e.getX(i), e.getY(i));
            }
            pressure = e.getPressure();
            size = e.getSize();
            long now = e.getEventTime();
            if (moveStart == 0) moveStart = now;
            moveSamples += e.getHistorySize() + 1;
            long el = now - moveStart;
            if (el > 300) hz = moveSamples * 1000f / el;
        } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_POINTER_UP) {
            int id = e.getPointerId(e.getActionIndex());
            if (id < 10 && paths[id] != null) {
                finished.add(paths[id]);
                finishedColor.add(COLORS[id]);
                paths[id] = null;
                if (finished.size() > 150) { finished.remove(0); finishedColor.remove(0); }
            }
        }
        invalidate();
    }

    private void feedGhost(MotionEvent e) {
        if (ghostState == 0 && e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            ghostState = 1;
            ghostT0 = SystemClock.uptimeMillis();
            h.postDelayed(ticker, 250);
        } else if (ghostState == 2) {
            ghostEvents++;
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) ghostDown++;
        } else if (ghostState == 3 && e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            ghostState = 0; ghostDown = 0; ghostEvents = 0;
        }
        invalidate();
    }

    // ---------- gambar ----------
    private void text(Canvas cv, String s, float x, float y, int color, float sizeSp) {
        tp.setColor(color);
        tp.setTextSize(sizeSp * d);
        cv.drawText(s, x, y, tp);
    }

    private void center(Canvas cv, String s, float y, int color, float sizeSp) {
        tp.setColor(color);
        tp.setTextSize(sizeSp * d);
        tp.setTextAlign(Paint.Align.CENTER);
        cv.drawText(s, getWidth() / 2f, y, tp);
        tp.setTextAlign(Paint.Align.LEFT);
    }

    @Override protected void onDraw(Canvas cv) {
        cv.drawColor(BG);
        switch (mode) {
            case GRID: case EDGE: drawGrid(cv); break;
            case DRAW: drawDraw(cv); break;
            case GHOST: drawGhost(cv); break;
            default: drawGesture(cv);
        }
    }

    private void drawGrid(Canvas cv) {
        if (hit == null) return;
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int i = r * cols + c;
                if (!active[i]) continue;
                p.setStyle(Paint.Style.FILL);
                p.setColor(hit[i] ? OK : CELL);
                cv.drawRect(c * cw + 1, r * ch + 1, (c + 1) * cw - 1, (r + 1) * ch - 1, p);
            }
        }
        float y = mode == GRID ? getHeight() / 2f : getHeight() / 2f;
        int pc = total == 0 ? 0 : Math.round(100f * got / total);
        center(cv, pc + "%", y, WHITE, 40);
        String msg = got == total && total > 0 ? "Semua area merespons"
            : (mode == GRID ? "Sapukan jari ke semua kotak sampai hijau" : "Sapukan jari menyusuri semua tepi layar");
        center(cv, msg, y + 34 * d, GRAY, 14);
        if (got < total) center(cv, "Kotak abu yang tak mau hijau berarti area bermasalah", y + 58 * d, AMBER, 12);
        center(cv, "Tekan tombol Kembali untuk keluar", y + 84 * d, GRAY, 12);
    }

    private void drawDraw(Canvas cv) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(4 * d);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        for (int i = 0; i < finished.size(); i++) {
            p.setColor(finishedColor.get(i));
            cv.drawPath(finished.get(i), p);
        }
        for (int i = 0; i < 10; i++) {
            if (paths[i] == null) continue;
            p.setColor(COLORS[i]);
            cv.drawPath(paths[i], p);
        }
        p.setStyle(Paint.Style.FILL);
        text(cv, "Jari sekarang: " + curPointers + "   Maksimal: " + maxPointers, 14 * d, 28 * d, WHITE, 14);
        text(cv, "Laju sampel sentuh: " + (hz > 0 ? "sekitar " + Math.round(hz) + " Hz" : "geser satu jari dulu"), 14 * d, 50 * d, GRAY, 12);
        text(cv, "Tekanan " + String.format(java.util.Locale.US, "%.2f", pressure) + "   Ukuran " + String.format(java.util.Locale.US, "%.2f", size), 14 * d, 70 * d, GRAY, 12);
        p.setColor(CELL);
        cv.drawRect(getWidth() - 90 * d, 8 * d, getWidth() - 8 * d, 48 * d, p);
        text(cv, "Hapus", getWidth() - 74 * d, 34 * d, WHITE, 14);
        if (finished.isEmpty() && curPointers == 0) {
            center(cv, "Coret layar dengan 1 sampai 10 jari", getHeight() / 2f, GRAY, 14);
            center(cv, "Garis harus mulus, tidak putus atau bergerigi", getHeight() / 2f + 24 * d, GRAY, 12);
        }
    }

    private void drawGhost(Canvas cv) {
        float y = getHeight() / 2f;
        if (ghostState == 0) {
            center(cv, "Tes sentuhan hantu", y - 40 * d, WHITE, 20);
            center(cv, "Ketuk layar untuk mulai, lalu letakkan HP", y, GRAY, 14);
            center(cv, "dan jangan disentuh selama 60 detik.", y + 24 * d, GRAY, 14);
        } else if (ghostState == 1) {
            long left = Math.max(0, (GHOST_WAIT - (SystemClock.uptimeMillis() - ghostT0)) / 1000 + 1);
            center(cv, "Lepaskan HP, jangan disentuh", y - 20 * d, AMBER, 16);
            center(cv, "Mulai dalam " + left + " dtk", y + 20 * d, WHITE, 28);
        } else if (ghostState == 2) {
            long left = Math.max(0, (GHOST_RUN - (SystemClock.uptimeMillis() - ghostT0)) / 1000);
            center(cv, "Mengukur... jangan disentuh", y - 40 * d, GRAY, 14);
            center(cv, left + " dtk", y, WHITE, 40);
            center(cv, "Sentuhan masuk: " + ghostDown, y + 36 * d, ghostDown > 0 ? AMBER : OK, 16);
        } else {
            center(cv, ghostDown == 0 && ghostEvents == 0 ? "Normal" : "Ada sentuhan hantu", y - 40 * d, ghostDown == 0 && ghostEvents == 0 ? OK : AMBER, 24);
            center(cv, ghostDown + " sentuhan, " + ghostEvents + " event dalam 60 dtk", y, WHITE, 14);
            center(cv, "Ketuk layar untuk mengulang", y + 36 * d, GRAY, 12);
        }
    }

    private void drawGesture(Canvas cv) {
        int n = 0;
        for (boolean b : gdone) if (b) n++;
        center(cv, "Tes gestur: " + n + " dari 5", 70 * d, WHITE, 20);
        for (int i = 0; i < 5; i++) {
            text(cv, (gdone[i] ? "✓  " : "○  ") + GNAMES[i], 40 * d, (120 + i * 38) * d, gdone[i] ? OK : GRAY, 16);
        }
        center(cv, "Lakukan tiap gestur di layar mana saja", getHeight() - 70 * d, GRAY, 12);
        center(cv, "Tekan tombol Kembali untuk keluar", getHeight() - 48 * d, GRAY, 12);
        if (tapX >= 0) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x553D8BFF);
            cv.drawCircle(tapX, tapY, 36 * d, p);
        }
    }
}
