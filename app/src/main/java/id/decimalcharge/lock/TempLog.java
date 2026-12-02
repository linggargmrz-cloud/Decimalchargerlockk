package id.decimalcharge.lock;

import android.content.Context;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

final class TempLog {
    static final class Sample {
        final long t;
        final int level10;   // persen baterai dalam persepuluh (823 = 82,3%)
        final int temp;      // suhu dalam persepuluh derajat (352 = 35,2 C)
        final boolean chg;
        Sample(long t, int level10, int temp, boolean chg) {
            this.t = t; this.level10 = level10; this.temp = temp; this.chg = chg;
        }
    }

    static volatile int rev = 0;
    private static final long KEEPALIVE_MS = 300000L;
    private static final long FUTURE_MS = 60000L;
    private static final List<Sample> cache = new ArrayList<>();
    private static boolean loaded = false;
    private static boolean dirty = false;
    private static int appended = 0;
    private static long lastRewrite = 0;

    // Awal hari ini (pukul 00.00 waktu HP). Catatan sebelum itu dibuang.
    private static long dayStart(long now) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private static File file(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), "templog.csv");
    }

    private static String line(Sample s) {
        return s.t + "," + Math.round(s.level10 / 10f) + "," + s.temp + "," + (s.chg ? "1" : "0") + "," + s.level10 + "\n";
    }

    private static Sample parse(String ln) {
        try {
            String[] p = ln.split(",");
            if (p.length < 4) return null;
            int l10 = p.length >= 5 ? Integer.parseInt(p[4]) : Integer.parseInt(p[1]) * 10;
            return new Sample(Long.parseLong(p[0]), l10, Integer.parseInt(p[2]), "1".equals(p[3]));
        } catch (Throwable t) {
            return null;
        }
    }

    static String pct(int level10) {
        return String.format(new Locale("id", "ID"), "%.1f%%", level10 / 10.0);
    }

    private static void ensure(Context c) {
        if (loaded) return;
        loaded = true;
        File f = file(c);
        if (!f.exists()) return;
        long now = System.currentTimeMillis();
        long cutoff = dayStart(now);
        boolean bad = false;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String ln;
            long prev = 0;
            while ((ln = br.readLine()) != null) {
                Sample s = parse(ln);
                if (s == null) { bad = true; continue; }
                if (s.t < cutoff) { bad = true; continue; }
                if (s.t > now + FUTURE_MS) { bad = true; continue; } // bertanggal masa depan: buang
                if (s.t < prev) bad = true;
                prev = Math.max(prev, s.t);
                cache.add(s);
            }
        } catch (Throwable ignored) { }
        if (bad) {
            Collections.sort(cache, new Comparator<Sample>() {
                @Override public int compare(Sample a, Sample b) { return Long.compare(a.t, b.t); }
            });
            dirty = true;
        }
    }

    // Membuang catatan yang bertanggal di masa depan (jam HP sempat berubah).
    private static void purgeFuture(long now) {
        boolean removed = false;
        while (!cache.isEmpty() && cache.get(cache.size() - 1).t > now + FUTURE_MS) {
            cache.remove(cache.size() - 1);
            removed = true;
        }
        if (removed) dirty = true;
    }

    // Membersihkan otomatis semua catatan sebelum pukul 00.00 hari ini.
    private static void prune(long now) {
        long cutoff = dayStart(now);
        int k = 0;
        while (k < cache.size() && cache.get(k).t < cutoff) k++;
        if (k > 0) {
            cache.subList(0, k).clear();
            dirty = true;
            rev++;
        }
    }

    private static void rewrite(Context c, long now) {
        prune(now);
        try (FileWriter w = new FileWriter(file(c), false)) {
            for (Sample s : cache) w.write(line(s));
            dirty = false;
            lastRewrite = now;
        } catch (Throwable t) {
            dirty = true;
        }
    }

    // Dicatat setiap suhu, level (0,1%), atau status charger berubah, atau 5 menit sejak catatan terakhir.
    // Catatan lebih dulu masuk ke memori; kegagalan menulis file tidak lagi membuang catatan.
    static synchronized void record(Context c, int level10, int temp, boolean charging) {
        if (temp == Integer.MIN_VALUE || temp < -300 || temp > 1000 || level10 < 0 || level10 > 1000) return;
        ensure(c);
        long now = System.currentTimeMillis();
        purgeFuture(now);
        prune(now);
        Sample last = cache.isEmpty() ? null : cache.get(cache.size() - 1);
        if (last != null) {
            if (now <= last.t) now = last.t + 1;
            boolean changed = temp != last.temp || level10 != last.level10 || charging != last.chg;
            if (!changed && now - last.t < KEEPALIVE_MS) return;
        }
        Sample s = new Sample(now, level10, temp, charging);
        cache.add(s);
        rev++;
        // File ditulis ulang bila rusak, tiap 500 catatan, atau tiap satu jam (membuang catatan sebelum 00.00).
        if (dirty || ++appended >= 500 || now - lastRewrite > 3600000L) {
            appended = 0;
            rewrite(c, now);
        } else {
            try (FileWriter w = new FileWriter(file(c), true)) {
                w.write(line(s));
            } catch (Throwable t) {
                dirty = true;
            }
        }
    }

    static synchronized List<Sample> load(Context c, long fromMs) {
        ensure(c);
        prune(System.currentTimeMillis());
        List<Sample> out = new ArrayList<>();
        for (Sample s : cache) {
            if (s.t >= fromMs) out.add(s);
        }
        return out;
    }

    static synchronized int count(Context c) {
        ensure(c);
        return cache.size();
    }

    static synchronized long lastTime(Context c) {
        ensure(c);
        return cache.isEmpty() ? 0L : cache.get(cache.size() - 1).t;
    }

    static synchronized void clear(Context c) {
        ensure(c);
        cache.clear();
        file(c).delete();
        dirty = false;
        rev++;
    }
}
