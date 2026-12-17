package com.example.akplayer.playback;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Fragmented MP4 (how Tidal ships FLAC) carries no index, so media3 cannot seek in it and restarts from the top.
 * This scans the fragments and serves the file with a generated sidx box in front of the first one.
 */
final class FragmentIndex {
    final long insertAt;
    final byte[] sidx;

    private FragmentIndex(long insertAt, byte[] sidx) {
        this.insertAt = insertAt;
        this.sidx = sidx;
    }

    private static final int CHUNK = 8192;

    /** Null when the file is not fragmented MP4 or already has an index. */
    private static FragmentIndex scan(Reader r, long length) {
        try {
            if (length <= 0) return null;
            byte[] moov = null;
            List<Long> moofs = new ArrayList<>();
            List<byte[]> moofBoxes = new ArrayList<>();
            byte[] buf = new byte[0];
            long bufAt = 0, pos = 0;
            while (pos + 8 <= length) {
                // One read usually covers a moof and the following mdat header, so each fragment costs a single read.
                if (pos < bufAt || pos + 16 > bufAt + buf.length) {
                    buf = r.read(pos, (int) Math.min(CHUNK, length - pos));
                    bufAt = pos;
                    if (buf.length < 8) return null;
                }
                int o = (int) (pos - bufAt);
                long size = u32(buf, o);
                int type = (int) u32(buf, o + 4);
                int header = 8;
                if (size == 1) {
                    if (o + 16 > buf.length) return null;
                    size = u64(buf, o + 8);
                    header = 16;
                } else if (size == 0) size = length - pos;
                if (size < header) return null;
                if (type == type("sidx") || type == type("mfra")) return null;
                if (type == type("moov") || type == type("moof")) {
                    byte[] box = o + size <= buf.length ? java.util.Arrays.copyOfRange(buf, o, (int) (o + size)) : r.read(pos, (int) size);
                    if (type == type("moov")) moov = box;
                    else {
                        moofs.add(pos);
                        moofBoxes.add(box);
                    }
                }
                pos += size;
            }
            if (moov == null || moofs.isEmpty()) return null;
            Track track = Track.parse(moov);
            if (track == null || track.timescale <= 0) return null;
            int n = moofs.size();
            long[] sizes = new long[n];
            long[] durations = new long[n];
            long earliest = -1;
            for (int i = 0; i < n; i++) {
                long at = moofs.get(i);
                long next = i + 1 < n ? moofs.get(i + 1) : length;
                sizes[i] = next - at;
                long[] frag = fragment(moofBoxes.get(i), track);
                if (frag == null) return null;
                if (earliest < 0) earliest = frag[0];
                durations[i] = frag[1];
            }
            return new FragmentIndex(moofs.get(0), sidx(track.id, track.timescale, Math.max(0, earliest), sizes, durations));
        } catch (Exception e) {
            return null;
        }
    }

    /** {tfdt, duration} of the track's run in one moof. */
    private static long[] fragment(byte[] moof, Track track) {
        long tfdt = 0, duration = 0;
        for (int[] traf : children(moof, 8, moof.length)) {
            if (traf[2] != type("traf")) continue;
            long defaultDuration = track.defaultDuration;
            for (int[] box : children(moof, traf[0] + 8, traf[0] + traf[1])) {
                int at = box[0] + 8;
                if (box[2] == type("tfhd")) {
                    int flags = (int) (u32(moof, at) & 0xffffff);
                    int p = at + 8;
                    if ((flags & 0x1) != 0) p += 8;
                    if ((flags & 0x2) != 0) p += 4;
                    if ((flags & 0x8) != 0) defaultDuration = u32(moof, p);
                } else if (box[2] == type("tfdt")) {
                    tfdt = (moof[at] & 0xff) == 1 ? u64(moof, at + 4) : u32(moof, at + 4);
                }
            }
            for (int[] box : children(moof, traf[0] + 8, traf[0] + traf[1])) {
                if (box[2] != type("trun")) continue;
                int at = box[0] + 8;
                int flags = (int) (u32(moof, at) & 0xffffff);
                long count = u32(moof, at + 4);
                int p = at + 8;
                if ((flags & 0x1) != 0) p += 4;
                if ((flags & 0x4) != 0) p += 4;
                if ((flags & 0x100) == 0) {
                    duration += count * defaultDuration;
                    continue;
                }
                int stride = 4 * Integer.bitCount(flags & 0xf00);
                for (long i = 0; i < count; i++, p += stride) duration += u32(moof, p);
            }
        }
        return duration > 0 ? new long[]{tfdt, duration} : null;
    }

    private static byte[] sidx(long trackId, long timescale, long earliest, long[] sizes, long[] durations) {
        int n = sizes.length;
        ByteBuffer b = ByteBuffer.allocate(44 + 12 * n);
        b.putInt(44 + 12 * n).put("sidx".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        b.putInt(1 << 24);
        b.putInt((int) trackId).putInt((int) timescale);
        b.putLong(earliest).putLong(0);
        b.putShort((short) 0).putShort((short) n);
        for (int i = 0; i < n; i++) {
            b.putInt((int) (sizes[i] & 0x7fffffff));
            b.putInt((int) durations[i]);
            b.putInt(0x90000000);
        }
        return b.array();
    }

    private static final class Track {
        long id, timescale, defaultDuration;

        static Track parse(byte[] moov) {
            Track t = new Track();
            for (int[] box : children(moov, 8, moov.length)) {
                if (box[2] == type("trak") && t.timescale == 0) {
                    for (int[] c : children(moov, box[0] + 8, box[0] + box[1])) {
                        int at = c[0] + 8;
                        if (c[2] == type("tkhd")) t.id = u32(moov, at + ((moov[at] & 0xff) == 1 ? 20 : 12));
                        if (c[2] == type("mdia"))
                            for (int[] m : children(moov, c[0] + 8, c[0] + c[1]))
                                if (m[2] == type("mdhd")) t.timescale = u32(moov, m[0] + 8 + ((moov[m[0] + 8] & 0xff) == 1 ? 20 : 12));
                    }
                } else if (box[2] == type("mvex")) {
                    for (int[] c : children(moov, box[0] + 8, box[0] + box[1]))
                        if (c[2] == type("trex")) t.defaultDuration = u32(moov, c[0] + 8 + 12);
                }
            }
            return t.id > 0 ? t : null;
        }
    }

    /** {offset, size, type} of each box in [from, to). */
    private static List<int[]> children(byte[] b, int from, int to) {
        List<int[]> out = new ArrayList<>();
        int p = from;
        while (p + 8 <= to && p + 8 <= b.length) {
            int size = (int) u32(b, p);
            if (size < 8 || p + size > to) break;
            out.add(new int[]{p, size, (int) u32(b, p + 4)});
            p += size;
        }
        return out.isEmpty() ? Collections.emptyList() : out;
    }

    private static int type(String s) {
        return (s.charAt(0) << 24) | (s.charAt(1) << 16) | (s.charAt(2) << 8) | s.charAt(3);
    }

    private static long u32(byte[] b, int at) {
        return ((b[at] & 0xffL) << 24) | ((b[at + 1] & 0xffL) << 16) | ((b[at + 2] & 0xffL) << 8) | (b[at + 3] & 0xffL);
    }

    private static long u64(byte[] b, int at) {
        return (u32(b, at) << 32) | u32(b, at + 4);
    }

    private static final class Reader {
        private final DataSource source;
        private final Uri uri;
        private final String key;

        Reader(DataSource source, Uri uri, String key) {
            this.source = source;
            this.uri = uri;
            this.key = key;
        }

        long length() throws IOException {
            try {
                return source.open(spec(0, C.LENGTH_UNSET));
            } finally {
                source.close();
            }
        }

        byte[] read(long pos, int len) throws IOException {
            byte[] out = new byte[len];
            try {
                source.open(spec(pos, len));
                int done = 0;
                while (done < len) {
                    int n = source.read(out, done, len - done);
                    if (n == C.RESULT_END_OF_INPUT) break;
                    done += n;
                }
                if (done < len) return java.util.Arrays.copyOf(out, done);
                return out;
            } finally {
                source.close();
            }
        }

        private DataSpec spec(long pos, long len) {
            return new DataSpec.Builder().setUri(uri).setKey(key).setPosition(pos).setLength(len).build();
        }
    }

    private static final FragmentIndex NONE = new FragmentIndex(-1, new byte[0]);
    private static final Map<String, FragmentIndex> found = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile java.io.File store;

    static void init(java.io.File dir) {
        store = dir;
    }

    /** Builds and saves the index ahead of playback, e.g. right after a download finishes. */
    static void prepare(DataSource.Factory source, Uri uri, String key) {
        lookup(source, uri, key);
    }

    private static FragmentIndex lookup(DataSource.Factory source, Uri uri, String key) {
        String id = key != null ? key : uri.toString();
        FragmentIndex index = found.get(id);
        if (index != null) return index;
        Reader r = new Reader(source.createDataSource(), uri, key);
        long length;
        try {
            length = r.length();
        } catch (IOException e) {
            return NONE;
        }
        java.io.File file = saved(id, length);
        index = load(file);
        if (index == null) {
            FragmentIndex scanned = scan(r, length);
            index = scanned != null ? scanned : NONE;
            save(file, index);
        }
        found.put(id, index);
        return index;
    }

    private static java.io.File saved(String id, long length) {
        java.io.File dir = store;
        if (dir == null || length <= 0) return null;
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-1").digest((id + "|" + length).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder s = new StringBuilder();
            for (byte b : h) s.append(String.format("%02x", b));
            return new java.io.File(dir, s.toString());
        } catch (Exception e) {
            return null;
        }
    }

    private static FragmentIndex load(java.io.File file) {
        if (file == null || !file.isFile()) return null;
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(file))) {
            long at = in.readLong();
            if (at < 0) return NONE;
            byte[] sidx = new byte[in.readInt()];
            in.readFully(sidx);
            return new FragmentIndex(at, sidx);
        } catch (IOException e) {
            return null;
        }
    }

    private static void save(java.io.File file, FragmentIndex index) {
        if (file == null) return;
        file.getParentFile().mkdirs();
        java.io.File tmp = new java.io.File(file.getPath() + "." + Thread.currentThread().getId() + ".tmp");
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(new java.io.FileOutputStream(tmp))) {
            out.writeLong(index.insertAt);
            out.writeInt(index.sidx.length);
            out.write(index.sidx);
        } catch (IOException e) {
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(file)) tmp.delete();
    }

    static DataSource.Factory wrap(DataSource.Factory upstream) {
        return () -> new Source(upstream.createDataSource(), upstream);
    }

    /** Serves the upstream bytes, with a generated sidx box spliced in when the file is unindexed fragmented MP4. */
    static final class Source implements DataSource {
        private final DataSource upstream;
        private final DataSource.Factory scanner;
        private FragmentIndex index;
        private long sidxLeft, beforeSidx;
        private boolean open;

        Source(DataSource upstream, DataSource.Factory scanner) {
            this.upstream = upstream;
            this.scanner = scanner;
        }

        @Override
        public void addTransferListener(TransferListener listener) {
            upstream.addTransferListener(listener);
        }

        @Override
        public long open(DataSpec spec) throws IOException {
            index = lookup(scanner, spec.uri, spec.key);
            if (index == NONE) {
                beforeSidx = sidxLeft = 0;
                long got = upstream.open(spec);
                open = true;
                return got;
            }
            long at = spec.position, extra = index.sidx.length;
            long real;
            if (at <= index.insertAt) {
                real = at;
                beforeSidx = index.insertAt - at;
                sidxLeft = extra;
            } else if (at < index.insertAt + extra) {
                real = index.insertAt;
                beforeSidx = 0;
                sidxLeft = index.insertAt + extra - at;
            } else {
                real = at - extra;
                beforeSidx = 0;
                sidxLeft = 0;
            }
            long length = spec.length == C.LENGTH_UNSET ? C.LENGTH_UNSET : Math.max(0, spec.length - sidxLeft);
            long got = upstream.open(spec.buildUpon().setPosition(real).setLength(length).build());
            open = true;
            if (got == C.LENGTH_UNSET) return C.LENGTH_UNSET;
            return spec.length != C.LENGTH_UNSET ? spec.length : got + sidxLeft;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (length == 0) return 0;
            if (beforeSidx > 0) {
                int n = upstream.read(buffer, offset, (int) Math.min(length, beforeSidx));
                if (n > 0) beforeSidx -= n;
                return n;
            }
            if (sidxLeft > 0) {
                int from = (int) (index.sidx.length - sidxLeft);
                int n = (int) Math.min(length, sidxLeft);
                System.arraycopy(index.sidx, from, buffer, offset, n);
                sidxLeft -= n;
                return n;
            }
            return upstream.read(buffer, offset, length);
        }

        @Override
        public Uri getUri() {
            return upstream.getUri();
        }

        @Override
        public Map<String, List<String>> getResponseHeaders() {
            return upstream.getResponseHeaders();
        }

        @Override
        public void close() throws IOException {
            if (!open) return;
            open = false;
            upstream.close();
        }
    }
}
