package com.termux.app;

import android.content.Context;
import android.content.Intent;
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

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

/** Wake lock, indikator internet melayang, dan setup tmux otomatis. */
final class VanoAddon {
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
        if (script.exists() || (!home.isDirectory() && !home.mkdirs())) return;
        try {
            try (FileWriter w = new FileWriter(script)) {
                w.write("case $- in *i*) ;; *) return ;; esac\n"
                        + "[ -n \"$TMUX\" ] || [ -n \"$VANO_DONE\" ] && return\n"
                        + "VANO_DONE=1\n"
                        + "if ! ls /storage/emulated/0 >/dev/null 2>&1; then\n"
                        + "  termux-setup-storage\n"
                        + "  read -p 'Beri izin file, lalu tekan Enter '\n"
                        + "fi\n"
                        + "if ! command -v tmux >/dev/null || ! command -v node >/dev/null; then\n"
                        + "  pkg update -y && pkg install -y tmux nodejs\n"
                        + "fi\n"
                        + "if command -v npm >/dev/null && [ ! -d ~/node_modules/axios ]; then\n"
                        + "  (cd ~ && npm install axios)\n"
                        + "fi\n"
                        + "cd /storage/emulated/0 2>/dev/null\n"
                        + "command -v tmux >/dev/null || return\n"
                        + "if ! tmux has-session -t main 2>/dev/null; then\n"
                        + "  tmux new-session -d -s main -c \"$PWD\"\n"
                        + "  tmux split-window -v -t main -c \"$PWD\"\n"
                        + "fi\n"
                        + "tmux attach -t main\n");
            }
            for (String name : new String[]{".bashrc", ".bash_profile"}) {
                try (FileWriter w = new FileWriter(new File(home, name), true)) {
                    w.write("\n. ~/.vanorc\n");
                }
            }
        } catch (IOException ignored) {
            // shell tetap bisa dipakai tanpa setup otomatis
        }
    }
}
