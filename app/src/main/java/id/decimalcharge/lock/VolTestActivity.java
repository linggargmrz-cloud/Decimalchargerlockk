package id.decimalcharge.lock;

import android.app.Activity;
import android.graphics.Color;
import android.media.audiofx.DynamicsProcessing;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PERCOBAAN: menurunkan volume satu aplikasi (mis. pemutar musik) agar suara lain lebih jelas.
 * Untuk menghapus fitur ini: hapus file ini dan entri VolTestActivity + izin DUMP,
 * MODIFY_AUDIO_SETTINGS, QUERY_ALL_PACKAGES di AndroidManifest.xml.
 * Butuh izin DUMP (sekali lewat ADB): pm grant id.decimalcharge.lock android.permission.DUMP
 */
public class VolTestActivity extends Activity {
    private static final Map<Integer, DynamicsProcessing> FX = new HashMap<>();
    private LinearLayout list;
    private TextView info;

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private TextView tv(String t, int size, int color) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(size);
        v.setTextColor(color);
        return v;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF0B1020);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(32), dp(16), dp(24));
        sv.addView(root);

        root.addView(tv("Tes Volume Per Aplikasi (percobaan)", 18, Color.WHITE));
        TextView how = tv("1. Putar musik di aplikasi pemutar.\n2. Ketuk Cari pemutar aktif.\n3. Geser slider untuk menurunkan volume aplikasi itu (dalam dB). Aplikasi lain tidak berubah.\n\nButuh izin DUMP sekali lewat aShell:\npm grant id.decimalcharge.lock android.permission.DUMP", 12, 0xFFA9B8D8);
        how.setPadding(0, dp(8), 0, dp(12));
        root.addView(how);

        Button scan = new Button(this);
        scan.setText("Cari pemutar aktif");
        scan.setOnClickListener(v -> scan());
        root.addView(scan);

        Button clear = new Button(this);
        clear.setText("Hapus semua efek");
        clear.setOnClickListener(v -> {
            releaseAll();
            list.removeAllViews();
            info.setText("Semua efek dihapus. Volume kembali normal.");
        });
        root.addView(clear);

        info = tv("", 13, 0xFFFFC107);
        info.setPadding(0, dp(12), 0, dp(8));
        root.addView(info);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);
        setContentView(sv);
    }

    private void releaseAll() {
        for (DynamicsProcessing d : FX.values()) {
            try { d.setEnabled(false); d.release(); } catch (Throwable ignored) { }
        }
        FX.clear();
    }

    private void scan() {
        info.setText("Mencari...");
        list.removeAllViews();
        new Thread(() -> {
            final List<int[]> found = new ArrayList<>();
            final String[] err = {null};
            try {
                Process p = Runtime.getRuntime().exec(new String[]{"dumpsys", "audio"});
                BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
                Pattern pu = Pattern.compile("u/pid:(\\d+)/(\\d+)");
                Pattern ps = Pattern.compile("session(?:Id)?:(\\d+)");
                Pattern pst = Pattern.compile("state:(\\w+)");
                Set<Integer> seen = new HashSet<>();
                boolean denied = false;
                String ln;
                while ((ln = r.readLine()) != null) {
                    if (ln.contains("Permission Denial")) denied = true;
                    if (!ln.contains("AudioPlaybackConfiguration")) continue;
                    Matcher mu = pu.matcher(ln), ms = ps.matcher(ln), mt = pst.matcher(ln);
                    if (!mu.find() || !ms.find()) continue;
                    int uid = Integer.parseInt(mu.group(1));
                    int sess = Integer.parseInt(ms.group(1));
                    boolean started = mt.find() && "started".equals(mt.group(1));
                    if (sess <= 0 || !seen.add(sess)) continue;
                    found.add(new int[]{uid, sess, started ? 1 : 0});
                }
                r.close();
                if (denied) err[0] = "Izin DUMP belum diberikan. Jalankan di aShell:\npm grant id.decimalcharge.lock android.permission.DUMP";
            } catch (Throwable t) {
                err[0] = "Gagal membaca: " + t.getClass().getSimpleName() + " " + t.getMessage();
            }
            runOnUiThread(() -> show(found, err[0]));
        }).start();
    }

    private void show(List<int[]> found, String err) {
        list.removeAllViews();
        if (err != null) { info.setText(err); return; }
        if (found.isEmpty()) {
            info.setText("Tidak ada pemutar terdeteksi. Pastikan musik sedang diputar dan izin DUMP sudah diberikan.");
            return;
        }
        info.setText("Ditemukan " + found.size() + " pemutar. Geser slider untuk menurunkan volume.");
        for (int[] f : found) {
            final int uid = f[0], sess = f[1];
            String[] pk = getPackageManager().getPackagesForUid(uid);
            String name = (pk != null && pk.length > 0) ? pk[0] : "uid " + uid;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.setBackgroundColor(0xFF141E3E);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(8);
            card.setLayoutParams(lp);
            card.addView(tv(name + (f[2] == 1 ? "  (sedang berbunyi)" : "  (diam)"), 13, Color.WHITE));
            final TextView val = tv("Penurunan: 0 dB", 12, 0xFFA9B8D8);
            card.addView(val);
            SeekBar sb = new SeekBar(this);
            sb.setMax(40);
            sb.setProgress(0);
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                    if (!user) return;
                    String e = apply(sess, -p);
                    val.setText(e == null ? "Penurunan: " + p + " dB" : "Gagal: " + e);
                }
                @Override public void onStartTrackingTouch(SeekBar s) { }
                @Override public void onStopTrackingTouch(SeekBar s) { }
            });
            card.addView(sb);
            list.addView(card);
        }
    }

    /** Mengembalikan null bila berhasil, atau pesan error. */
    private String apply(int sess, float db) {
        if (Build.VERSION.SDK_INT < 28) return "Butuh Android 9 atau lebih baru";
        try {
            DynamicsProcessing dp = FX.get(sess);
            if (dp == null) {
                dp = new DynamicsProcessing(sess);
                FX.put(sess, dp);
            }
            dp.setInputGainAllChannelsTo(db);
            dp.setEnabled(true);
            return null;
        } catch (Throwable t) {
            return t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }
}
