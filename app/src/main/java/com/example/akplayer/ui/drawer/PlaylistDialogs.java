package com.example.akplayer.ui.drawer;

import android.content.Context;
import android.graphics.Typeface;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.akplayer.app.HostComponent;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.playback.OnlineStore;
import com.example.akplayer.playback.Song;
import com.example.akplayer.ui.Palette;

import java.util.List;
import java.util.function.Consumer;

public final class PlaylistDialogs extends HostComponent {
    public PlaylistDialogs(ScreenHost host) {
        super(host);
    }

    public void playlistOptions(String id) {
        OnlineStore.Playlist p = pb.store.playlist(id);
        if (p == null) return;
        LinearLayout d = host.drawers.open(p.name);
        if (!p.songs.isEmpty()) {
            host.drawers.item(d, "Play", () -> nav.playList(p.songs, 0));
            host.drawers.item(d, "Add to queue", () -> {
                for (Song s : p.songs) pb.enqueue(s);
                host.toast("Added to queue");
            });
        }
        host.drawers.item(d, "Rename", () -> namePlaylist("RENAME PLAYLIST", p.name, "SAVE", name -> {
            pb.store.editPlaylist(id, x -> x.name = name);
            refreshPlaylistScreen(id);
        }));
        boolean online = false;
        for (Song s : p.songs) if (s.online() && !pb.isDownloaded(s)) online = true;
        if (online) host.drawers.item(d, "Download all", () -> {
            pb.download(p.songs);
            host.toast("Downloading " + p.name);
        });
        host.drawers.item(d, "Delete playlist", () -> {
            LinearLayout c = host.drawers.open("DELETE PLAYLIST");
            TextView q = ui.text("Delete \"" + p.name + "\"? The songs stay in your library.", 15, Palette.WHITE);
            q.setPadding(ui.dp(24), ui.dp(18), ui.dp(24), ui.dp(12));
            ui.add(c, q, -1, -2);
            host.drawers.item(c, "Delete", () -> {
                pb.store.deletePlaylist(id);
                host.toast("Playlist deleted");
                if (nav.isHomeShown()) nav.showLibrary();
                else {
                    nav.clearBackStack();
                    nav.showCategory("PLAYLISTS");
                }
            });
            host.drawers.item(c, "Cancel", () -> {
            });
        });
    }

    public void playlistSongOptions(String id, int index, Song s) {
        LinearLayout d = host.drawers.open(s.title);
        host.drawers.item(d, "Play next", () -> {
            pb.playNext(s);
            host.toast("Plays next");
        });
        host.drawers.item(d, "Add to queue", () -> {
            pb.enqueue(s);
            host.toast("Added to queue");
        });
        host.drawers.item(d, "Move up", () -> {
            pb.store.editPlaylist(id, p -> {
                if (index > 0 && index < p.songs.size())
                    p.songs.add(index - 1, p.songs.remove(index));
            });
            nav.showPlaylist(id);
        });
        host.drawers.item(d, "Move down", () -> {
            pb.store.editPlaylist(id, p -> {
                if (index + 1 < p.songs.size()) p.songs.add(index + 1, p.songs.remove(index));
            });
            nav.showPlaylist(id);
        });
        host.drawers.item(d, "Remove from playlist", () -> {
            pb.store.editPlaylist(id, p -> {
                if (index < p.songs.size()) p.songs.remove(index);
            });
            nav.showPlaylist(id);
        });
        host.drawers.item(d, "Add to another playlist", () -> addToPlaylist(java.util.Collections.singletonList(s)));
        host.songOptions.downloadItem(d, s);
        if (s.online() && s.artistId != null)
            host.drawers.item(d, "Go to artist", () -> nav.openBrowse(s.artistId, null, s.artist));
    }

    private void refreshPlaylistScreen(String id) {
        if (nav.isHomeShown()) nav.showLibrary();
        else nav.showPlaylist(id);
    }

    public void addToPlaylist(List<Song> songs) {
        LinearLayout d = host.drawers.open("ADD TO PLAYLIST");
        host.drawers.item(d, "+  New playlist", () -> namePlaylist("NEW PLAYLIST", "", "CREATE", name -> {
            pb.store.createPlaylist(name, songs);
            host.toast("Added to " + name);
            if (nav.isHomeShown() && nav.library().category().equals("PLAYLISTS"))
                nav.showLibrary();
        }));
        for (OnlineStore.Playlist p : pb.store.playlists())
            host.drawers.item(d, p.name + "  (" + p.songs.size() + ")", () -> {
                int n = pb.store.addToPlaylist(p.id, songs);
                host.toast(n == 0 ? "Already in " + p.name : "Added to " + p.name);
            });
    }

    public void namePlaylist(String title, String initial, String action, Consumer<String> done) {
        LinearLayout d = host.drawers.open(title);
        EditText name = new EditText(activity);
        name.setSingleLine();
        name.setTextColor(Palette.WHITE);
        name.setHintTextColor(Palette.MUTED);
        name.setTextSize(16);
        name.setHint("Playlist name");
        name.setText(initial);
        name.setSelection(name.getText().length());
        name.setBackground(ui.shape(Palette.PANEL, 20));
        name.setPadding(ui.dp(16), 0, ui.dp(16), 0);
        name.setImeOptions(EditorInfo.IME_ACTION_DONE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, ui.dp(48));
        lp.setMargins(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(8));
        d.addView(name, lp);
        android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        Runnable submit = () -> {
            String value = name.getText().toString().trim();
            if (value.isEmpty()) {
                host.toast("Enter a playlist name");
                return;
            }
            if (im != null) im.hideSoftInputFromWindow(name.getWindowToken(), 0);
            host.drawers.close(() -> done.accept(value));
        };
        name.setOnEditorActionListener((v, a, e) -> {
            submit.run();
            return true;
        });
        TextView go = ui.button(action, 14, submit);
        go.setTextColor(Palette.BG);
        go.setTypeface(null, Typeface.BOLD);
        go.setLetterSpacing(.08f);
        go.setBackground(ui.shape(Palette.PLAYER_TEXT, 20));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-1, ui.dp(44));
        gp.setMargins(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(8));
        d.addView(go, gp);
        name.requestFocus();
        host.handler.postDelayed(() -> {
            if (im != null) im.showSoftInput(name, 0);
        }, 280);
    }
}
