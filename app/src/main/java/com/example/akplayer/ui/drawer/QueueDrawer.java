package com.example.akplayer.ui.drawer;

import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.example.akplayer.app.HostComponent;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.playback.Song;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.PlayerIcon;

public final class QueueDrawer extends HostComponent {
    public QueueDrawer(ScreenHost host) {
        super(host);
    }

    public void show() {
        if (pb.queue.isEmpty()) {
            host.toast("The queue is empty");
            return;
        }
        LinearLayout list = host.drawers.open(pb.radio ? "RADIO" : "NOW PLAYING");
        int from = Math.max(0, pb.current - 3);
        for (int i = from; i < pb.queue.size(); i++) {
            final int index = i;
            Song s = pb.queue.get(i);
            boolean now = i == pb.current;
            LinearLayout r = ui.row();
            r.setPadding(ui.dp(18), ui.dp(8), ui.dp(12), ui.dp(8));
            r.setBackground(now ? ui.shape(0xff2a2d30, 0) : ui.pressable());
            FrameLayout artBox = new FrameLayout(activity);
            ImageView art = new ImageView(activity);
            art.setBackground(ui.shape(0xff29282a, 2));
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            artBox.addView(art, new FrameLayout.LayoutParams(-1, -1));
            images.load(art, s, ui.dp(48));
            if (now) {
                View shade = new View(activity);
                shade.setBackgroundColor(0x99000000);
                artBox.addView(shade, new FrameLayout.LayoutParams(-1, -1));
                PlayerIcon playing = ui.icon(pb.isPlaying() ? "pause" : "play", true, () -> {
                }, "Playing");
                playing.setIconScale(0.6f);
                playing.setClickable(false);
                artBox.addView(playing, new FrameLayout.LayoutParams(-1, -1));
            }
            ui.add(r, artBox, 48, 48);
            LinearLayout labels = ui.column();
            labels.setPadding(ui.dp(12), 0, 0, 0);
            TextView t = ui.text(s.title, 15, now ? Palette.PLAYER_TEXT : Palette.WHITE);
            t.setSingleLine();
            t.setEllipsize(TextUtils.TruncateAt.END);
            if (now) t.setTypeface(null, Typeface.BOLD);
            labels.addView(t);
            TextView a = ui.text(s.artist == null ? "" : s.artist, 13, Palette.MUTED);
            a.setSingleLine();
            a.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(a);
            r.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
            r.setOnClickListener(v -> host.drawers.close(() -> {
                if (index != pb.current) pb.play(index);
                nav.showPlayer();
            }));
            marqueeOnHold(r, t);
            ui.add(list, r, -1, 64);
            if (now) {
                ScrollView sv = (ScrollView) list.getParent();
                int offset = (index - from);
                sv.post(() -> sv.scrollTo(0, Math.max(0, offset * ui.dp(64) - ui.dp(64))));
            }
        }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private void marqueeOnHold(View row, TextView title) {
        row.setOnLongClickListener(v -> {
            title.setEllipsize(TextUtils.TruncateAt.MARQUEE);
            title.setMarqueeRepeatLimit(-1);
            title.setSelected(true);
            return true;
        });
        row.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL) {
                title.setSelected(false);
                title.setEllipsize(TextUtils.TruncateAt.END);
            }
            return false;
        });
    }
}
