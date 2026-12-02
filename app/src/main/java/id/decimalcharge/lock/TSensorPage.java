package id.decimalcharge.lock;

import android.content.Intent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import static id.decimalcharge.lock.Ui.*;

/** Ruang T-Sensor: kumpulan tes layar sentuh. */
class TSensorPage extends Page {
    private static final String[] NAMES = {"Grid seluruh layar", "Tepi layar", "Coret dan multi-sentuh", "Sentuhan hantu", "Gestur"};
    private final TextView[] res = new TextView[5];

    TSensorPage(MainActivity a) { super(a); }

    private void start(int mode) {
        Intent i = new Intent(a, TouchTestActivity.class);
        i.putExtra("mode", mode);
        a.startActivity(i);
    }

    @Override View build() {
        ScrollView sv = pageScroll();
        LinearLayout root = column();
        sv.addView(root);

        LinearLayout intro = card();
        intro.addView(header(IconView.TOUCH, "T-Sensor: Tes Layar Sentuh"));
        TextView it = text("Pilih satu tes. Layar akan penuh. Keluar dengan tombol Kembali, lalu hasil terakhir tersimpan di sini.", TXT2, 12, false);
        it.setPadding(0, dp(10), 0, 0);
        intro.addView(it);
        root.addView(intro);

        String[] desc = {
            "Layar dibagi kotak-kotak. Sapukan jari sampai semua hijau. Kotak yang tidak mau hijau berarti area mati.",
            "Memeriksa pinggir layar, tempat sentuhan paling sering bermasalah.",
            "Coret dengan 1 sampai 10 jari. Lihat jumlah jari maksimal, laju sampel sentuh, dan apakah garis mulus.",
            "Letakkan HP 60 detik tanpa disentuh. Menghitung sentuhan yang muncul sendiri.",
            "Ketuk, ketuk dua kali, tahan, geser cepat, dan cubit."
        };
        for (int i = 0; i < 5; i++) {
            final int mode = i;
            LinearLayout c = card();
            c.addView(header(IconView.TOUCH, NAMES[i]));
            TextView dt = text(desc[i], TXT2, 12, false);
            dt.setPadding(0, dp(8), 0, 0);
            c.addView(dt);
            res[i] = text("", TXT3, 12, false);
            res[i].setPadding(0, dp(8), 0, 0);
            c.addView(res[i]);
            c.addView(button(IconView.PLAY, "Mulai tes", true, v -> start(mode)));
            root.addView(c);
        }

        LinearLayout note = card();
        TextView nt = text("Catatan: hasil tes ini hanya petunjuk. Laju sampel sentuh adalah perkiraan, dan layar yang rusak fisik tetap perlu dicek teknisi.", TXT3, 11, false);
        note.addView(nt);
        root.addView(note);
        refresh();
        return sv;
    }

    void refresh() {
        SimpleDateFormat f = new SimpleDateFormat("d MMM HH:mm", new Locale("id", "ID"));
        for (int i = 0; i < 5; i++) {
            if (res[i] == null) continue;
            String r = a.getSharedPreferences("ts", android.content.Context.MODE_PRIVATE).getString("r" + i, null);
            if (r == null) { res[i].setText("Belum pernah dites"); continue; }
            int k = r.lastIndexOf('|');
            String when = "";
            try { when = " (" + f.format(new Date(Long.parseLong(r.substring(k + 1)))) + ")"; } catch (Throwable ignored) { }
            res[i].setText("Terakhir: " + (k > 0 ? r.substring(0, k) : r) + when);
        }
    }
}
