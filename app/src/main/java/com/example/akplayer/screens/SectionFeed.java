package com.example.akplayer.screens;

import com.example.akplayer.app.HostComponent;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.online.OnlineItem;
import com.example.akplayer.online.Section;
import com.example.akplayer.playback.Song;
import com.example.akplayer.ui.Rows;

import java.util.ArrayList;
import java.util.List;

final class SectionFeed extends HostComponent {
    boolean showSource;

    SectionFeed(ScreenHost host) {
        super(host);
    }

    void songShelf(Rows rows, String title, List<Song> list) {
        ArrayList<OnlineItem> items = new ArrayList<>();
        for (Song s : list)
            items.add(new OnlineItem(OnlineItem.SONG, s.videoId, null, null, s.title, s.artist, s.artist, s.artistId, s.album, s.albumBrowseId, s.duration, s.artUrl, null));
        Runnable[] clicks = new Runnable[list.size()];
        for (int i = 0; i < list.size(); i++) {
            final int n = i;
            clicks[i] = () -> nav.tapSong(list, n);
        }
        rows.header(title);
        rows.lazy(() -> host.shelves.carousel(new Section(title, items, true), clicks));
    }

    void sections(Rows rows, List<Section> sections, boolean radioOnTap) {
        sections(rows, sections, radioOnTap, null);
    }

    void sections(Rows rows, List<Section> sections, boolean radioOnTap, String omit) {
        for (Section section : sections) {
            ArrayList<Song> playable = new ArrayList<>();
            for (OnlineItem item : section.items)
                if (item.isPlayable()) playable.add(Song.from(item));
            Runnable[] clicks = new Runnable[section.items.size()];
            int songIndex = 0;
            for (int i = 0; i < section.items.size(); i++) {
                OnlineItem item = section.items.get(i);
                if (item.isPlayable()) {
                    final int n = songIndex++;
                    final Song song = playable.get(n);
                    clicks[i] = radioOnTap || section.rows ? () -> {
                        if (nav.isCurrent(song)) {
                            nav.openPlayer();
                            return;
                        }
                        boolean busy = pb.isPlaying();
                        pb.startRadio(song);
                        if (!busy) nav.openPlayer();
                    } : () -> nav.tapSong(playable, n);
                } else
                    clicks[i] = () -> nav.openBrowse(item.browseId, item.params, item.title);
            }
            if (section.moreBrowseId != null && !section.title.isEmpty())
                rows.view(host.shelves.sectionHeader(section.title, "SEE ALL", () -> nav.openBrowse(section.moreBrowseId, section.moreParams, section.title)));
            else rows.header(section.title);
            if (section.rows) {
                rows.lazy(() -> host.shelves.rowGrid(section, clicks));
                continue;
            }
            if (section.carousel) {
                rows.lazy(() -> host.shelves.carousel(section, clicks));
                continue;
            }
            for (int i = 0; i < section.items.size(); i++) {
                OnlineItem item = section.items.get(i);
                Runnable more = item.isPlayable() ? songMenu(Song.from(item)) : null;
                String sub = trimSub(item.subtitle.isEmpty() ? typeLabel(item) : item.subtitle, omit, item.isPlayable() ? item.title : null);
                if (showSource) {
                    String source = com.example.akplayer.online.ExtensionManager.sourceName(item);
                    sub = sub == null || sub.isEmpty() ? source : source + "  -  " + sub;
                }
                rows.item(item.title, sub, null, item.thumbnail, clicks[i], more);
            }
        }
    }

    private String trimSub(String sub, String omit, String title) {
        if (title != null && sub != null) {
            StringBuilder b = new StringBuilder();
            for (String part : sub.split("  -  ")) {
                if (part.trim().equalsIgnoreCase(title.trim())) continue;
                if (b.length() > 0) b.append("  -  ");
                b.append(part);
            }
            if (b.length() > 0) sub = b.toString();
        }
        return trimSub(sub, omit);
    }

    private String trimSub(String sub, String omit) {
        if (omit == null || omit.isEmpty() || sub == null) return sub;
        StringBuilder b = new StringBuilder();
        for (String part : sub.split("  -  ")) {
            if (part.trim().equalsIgnoreCase(omit)) continue;
            if (b.length() > 0) b.append("  -  ");
            b.append(part);
        }
        return b.length() == 0 ? sub : b.toString();
    }

    private Runnable songMenu(Song s) {
        return () -> host.songOptions.show(s);
    }

    private String typeLabel(OnlineItem item) {
        switch (item.type) {
            case OnlineItem.ALBUM:
                return "Album";
            case OnlineItem.ARTIST:
                return "Artist";
            case OnlineItem.PLAYLIST:
                return "Playlist";
            case OnlineItem.CATEGORY:
                return "";
            default:
                return item.artist == null ? "" : item.artist;
        }
    }
}
