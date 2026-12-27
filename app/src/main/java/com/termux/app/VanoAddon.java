package com.termux.app;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.widget.TextView;

import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_SERVICE;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;

/** Wake lock, indikator internet melayang, dan setup tmux otomatis. */
public final class VanoAddon {
    private static boolean shown, asked;

    static void start(Context activity) {
        writeBashrc(activity);
        activity.startService(new Intent(activity, TermuxService.class)
                .setAction(TERMUX_SERVICE.ACTION_WAKE_LOCK));
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(activity)) {
            if (!asked) {
                asked = true;
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + activity.getPackageName())));
            }
            return;
        }
        showBubble(activity.getApplicationContext());
        remind(activity);
    }

    private static boolean dialogOpen;

    private static void remind(Context activity) {
        SharedPreferences prefs = activity.getSharedPreferences("vano", Context.MODE_PRIVATE);
        if (dialogOpen || prefs.getBoolean("done", false)) return;
        dialogOpen = true;
        Uri app = Uri.parse("package:" + activity.getPackageName());
        new AlertDialog.Builder(activity)
                .setTitle("Biar tetap jalan")
                .setMessage("Aktifkan \"Mulai otomatis\" dan set Baterai ke \"Tanpa batas\" untuk Termux.")
                .setPositiveButton("Baterai", (d, w) -> open(activity,
                        new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)))
                .setNeutralButton("Mulai otomatis", (d, w) -> open(activity,
                        new Intent(Settings.ACTION_SETTINGS)))
                .setNegativeButton("Sudah", (d, w) -> prefs.edit().putBoolean("done", true).apply())
                .setOnDismissListener(d -> dialogOpen = false)
                .show();
    }

    private static void open(Context context, Intent intent) {
        try {
            context.startActivity(intent);
        } catch (ActivityNotFoundException ignored) {
            // menu tidak ada di HP ini
        }
    }

    /** Dipanggil saat HP selesai restart, atau saat Android menghidupkan ulang service. */
    public static void boot(Context context) {
        File bash = new File(context.getFilesDir(), "usr/bin/bash");
        if (!bash.exists()) return;
        send(context, new Intent(context, TermuxService.class)
                .setAction(TERMUX_SERVICE.ACTION_WAKE_LOCK));
        Intent run = new Intent(context, TermuxService.class)
                .setAction(TERMUX_SERVICE.ACTION_SERVICE_EXECUTE)
                .setData(new Uri.Builder().scheme(TERMUX_SERVICE.URI_SCHEME_SERVICE_EXECUTE)
                        .path(bash.getAbsolutePath()).build())
                .putExtra(TERMUX_SERVICE.EXTRA_BACKGROUND, true)
                .putExtra(TERMUX_SERVICE.EXTRA_ARGUMENTS, new String[]{"-c",
                        "command -v tmux >/dev/null || exit 0; "
                        + "tmux has-session -t main 2>/dev/null && exit 0; "
                        + "cd /storage/emulated/0 2>/dev/null || cd ~; "
                        + "tmux new-session -d -s main -c \"$PWD\"; "
                        + "tmux split-window -v -t main -c \"$PWD\"; "
                        + "[ -f ~/mulai.sh ] && tmux send-keys -t main 'bash ~/mulai.sh' Enter"});
        send(context, run);
        if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(context)) {
            showBubble(context.getApplicationContext());
        }
    }

    private static void send(Context context, Intent intent) {
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
        else context.startService(intent);
    }

    private static void showBubble(Context context) {
        if (shown) return;
        WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        TextView bubble = new TextView(context);
        bubble.setTextColor(Color.WHITE);
        bubble.setPadding(24, 12, 24, 12);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-2, -2,
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.y = 200;
        float[] touch = new float[2];
        bubble.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                touch[0] = e.getRawX() - lp.x;
                touch[1] = e.getRawY() - lp.y;
            } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                lp.x = (int) (e.getRawX() - touch[0]);
                lp.y = (int) (e.getRawY() - touch[1]);
                wm.updateViewLayout(v, lp);
            }
            return true;
        });
        wm.addView(bubble, lp);
        shown = true;
        Handler handler = new Handler(Looper.getMainLooper());
        handler.post(new Runnable() {
            @Override
            public void run() {
                NetworkInfo info = cm.getActiveNetworkInfo();
                boolean on = info != null && info.isConnected();
                bubble.setText(on ? "● ONLINE" : "● OFFLINE");
                bubble.setBackgroundColor(on ? 0xCC15803D : 0xCCB91C1C);
                handler.postDelayed(this, 3000);
            }
        });
    }

    private static void writeBashrc(Context context) {
        File home = new File(context.getFilesDir(), "home");
        File script = new File(home, ".vanorc");
        if (!home.isDirectory() && !home.mkdirs()) return;
        // dua file ini selalu diperbarui supaya perbaikan ikut terpasang
        write(new File(home, "jalan.sh"), "cd /storage/emulated/0\n"
                        + "export NODE_PATH=$HOME/node_modules\n"
                        + "[ -f \"$1\" ] || { echo \"File $1 belum ada\"; exit 1; }\n"
                        + "node -v >/dev/null 2>&1 || { echo 'Node rusak. Jalankan: pkg upgrade -y'; exit 1; }\n"
                        + "while true; do\n"
                        + "  until curl -sI -m 5 https://google.com >/dev/null; do sleep 5; done\n"
                        + "  node \"$1\"\n"
                        + "  echo 'Script berhenti, mulai lagi 10 detik (Ctrl+C untuk batal)'\n"
                        + "  sleep 10 || break\n"
                        + "done\n");
        write(script, "case $- in *i*) ;; *) return ;; esac\n"
                        + "[ -n \"$TMUX\" ] || [ -n \"$VANO_DONE\" ] && return\n"
                        + "VANO_DONE=1\n"
                        + "if ! ls /storage/emulated/0 >/dev/null 2>&1; then\n"
                        + "  termux-setup-storage\n"
                        + "  read -p 'Beri izin file, lalu tekan Enter '\n"
                        + "fi\n"
                        + "# cek benar-benar bisa jalan, bukan cuma ada filenya\n"
                        + "if ! tmux -V >/dev/null 2>&1 || ! node -v >/dev/null 2>&1; then\n"
                        + "  echo 'Memasang paket, tunggu sampai selesai...'\n"
                        + "  if ! apt-get update -o APT::Update::Error-Mode=any; then\n"
                        + "    echo 'deb https://packages.termux.dev/apt/termux-main stable main' > \"$PREFIX/etc/apt/sources.list\"\n"
                        + "    apt-get update\n"
                        + "  fi\n"
                        + "  DEBIAN_FRONTEND=noninteractive apt-get -y -o Dpkg::Options::=--force-confold dist-upgrade\n"
                        + "  apt-get install -y openssl tmux nodejs npm\n"
                        + "fi\n"
                        + "if node -v >/dev/null 2>&1; then\n"
                        + "  [ -d ~/node_modules/axios ] || (cd ~ && npm install axios)\n"
                        + "else\n"
                        + "  echo 'Node gagal dipasang. Cek internet, lalu buka ulang aplikasi.'\n"
                        + "  return\n"
                        + "fi\n"
                        + "cd /storage/emulated/0 2>/dev/null\n"
                        + "if ! tmux has-session -t main 2>/dev/null; then\n"
                        + "  tmux new-session -d -s main -c \"$PWD\"\n"
                        + "  tmux split-window -v -t main -c \"$PWD\"\n"
                        + "  [ -f ~/mulai.sh ] && tmux send-keys -t main 'bash ~/mulai.sh' Enter\n"
                        + "fi\n"
                        + "tmux attach -t main\n");
        create(new File(home, "mulai.sh"),
                "tmux send-keys -t 'main:.{top}' 'bash ~/jalan.sh index.js' Enter\n"
                + "tmux send-keys -t 'main:.{bottom}' 'bash ~/jalan.sh fii.js' Enter\n");
        for (String name : new String[]{".bashrc", ".bash_profile"}) {
            File profile = new File(home, name);
            try {
                if (profile.exists() && mentionsVanorc(profile)) continue;
                try (FileWriter w = new FileWriter(profile, true)) {
                    w.write("\n. ~/.vanorc\n");
                }
            } catch (IOException ignored) {
                // shell tetap bisa dipakai tanpa setup otomatis
            }
        }
    }

    private static void write(File file, String text) {
        try (FileWriter w = new FileWriter(file)) {
            w.write(text);
        } catch (IOException ignored) {
            // bisa dibuat manual
        }
    }

    private static void create(File file, String text) {
        if (!file.exists()) write(file, text);
    }

    private static boolean mentionsVanorc(File file) throws IOException {
        try (BufferedReader r = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = r.readLine()) != null) if (line.contains(".vanorc")) return true;
        }
        return false;
    }
}
