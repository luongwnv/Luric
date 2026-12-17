package com.example.akplayer.playback;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Reads codec, bit depth, sample rate and channels from the head and tail bytes of a downloaded file. */
public final class DownloadProbe {
    private DownloadProbe() {
    }

    public static final class Info {
        public final String codec;
        public final int bits, rate, channels, kbps;
        public final long bytes;

        Info(String codec, int bits, int rate, int channels, int kbps, long bytes) {
            this.codec = codec;
            this.bits = bits;
            this.rate = rate;
            this.channels = channels;
            this.kbps = kbps;
            this.bytes = bytes;
        }

        public boolean lossless() {
            return codec.equals("FLAC") || codec.equals("ALAC") || codec.equals("WAV");
        }

        public String badge() {
            if (lossless()) return bits > 16 || rate > 48000 ? "HI-RES" : "LOSSLESS";
            if (codec.equals("DOLBY ATMOS")) return "ATMOS";
            if (codec.startsWith("DOLBY")) return "DOLBY";
            if (kbps <= 0) return null;
            return kbps >= 192 ? "HD" : "SD";
        }

        public String format() {
            StringBuilder b = new StringBuilder(codec);
            if (bits > 0) b.append("  -  ").append(bits).append("BIT");
            if (rate > 0) b.append(bits > 0 ? " " : "  -  ").append(khz(rate));
            if (channels > 0 && !codec.startsWith("DOLBY"))
                b.append("  -  ").append(channels == 1 ? "MONO" : channels == 2 ? "STEREO" : channels + "CH");
            return b.toString();
        }

        public java.util.List<String[]> details() {
            java.util.List<String[]> out = new java.util.ArrayList<>();
            String b = badge();
            if (b != null) out.add(new String[]{"Quality", b.equals("HI-RES") ? "Hi-Res Lossless" : b.equals("LOSSLESS") ? "Lossless"
                    : b.equals("ATMOS") ? "Dolby Atmos" : b.equals("DOLBY") ? "Dolby surround" : b.equals("HD") ? "High (compressed)" : "Standard (compressed)"});
            out.add(new String[]{"Format", codec.equals("DOLBY ATMOS") ? "Dolby Digital Plus" : pretty(codec)});
            if (bits > 0) out.add(new String[]{"Bit depth", bits + "-bit"});
            if (rate > 0) out.add(new String[]{"Sample rate", khz(rate).replace("KHZ", " kHz")});
            if (channels > 0) out.add(new String[]{"Channels", channels == 1 ? "Mono" : channels == 2 ? "Stereo" : channels == 6 ? "5.1 surround" : channels == 8 ? "7.1 surround" : channels + " channels"});
            if (kbps > 0) out.add(new String[]{"Bitrate", String.format(Locale.US, "%,d kbps", kbps)});
            if (bytes > 0) out.add(new String[]{"File size", String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0)});
            return out;
        }

        private static String pretty(String codec) {
            StringBuilder b = new StringBuilder();
            for (String w : codec.split(" ")) {
                if (b.length() > 0) b.append(' ');
                b.append(w.length() <= 4 && !w.equals("OPUS") ? w : w.charAt(0) + w.substring(1).toLowerCase(Locale.ROOT));
            }
            return b.toString();
        }

        public String size() {
            String mb = String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
            return kbps > 0 ? kbps + " KBPS  -  " + mb : mb;
        }

        String encode() {
            return codec + "|" + bits + "|" + rate + "|" + channels + "|" + kbps + "|" + bytes;
        }

        static Info decode(String value) {
            if (value == null) return null;
            String[] p = value.split("\\|");
            if (p.length != 6) return null;
            try {
                return new Info(p[0], Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]), Integer.parseInt(p[4]), Long.parseLong(p[5]));
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }

    private static String khz(int rate) {
        return (rate % 1000 == 0 ? String.valueOf(rate / 1000) : String.valueOf(Math.round(rate / 100f) / 10f)) + "KHZ";
    }

    static Info probe(byte[] head, byte[] tail, long bytes, long durationMs) {
        String codec = null;
        int bits = 0, rate = 0, channels = 0;
        byte[] b = null;
        int s = -1;
        if (startsWith(head, "fLaC")) {
            b = head;
            s = 8;
        } else if (find(head, "dfLa") >= 0) {
            b = head;
            s = find(head, "dfLa") + 12;
        } else if (find(tail, "dfLa") >= 0) {
            b = tail;
            s = find(tail, "dfLa") + 12;
        }
        if (b != null) {
            codec = "FLAC";
            if (s + 18 <= b.length) {
                rate = ((b[s + 10] & 0xff) << 12) | ((b[s + 11] & 0xff) << 4) | ((b[s + 12] & 0xff) >> 4);
                channels = ((b[s + 12] & 0xff) >> 1 & 7) + 1;
                bits = (((b[s + 12] & 1) << 4) | ((b[s + 13] & 0xff) >> 4)) + 1;
                long samples = ((long) (b[s + 13] & 0x0f) << 32) | (b[s + 14] & 0xffL) << 24 | (b[s + 15] & 0xffL) << 16 | (b[s + 16] & 0xffL) << 8 | (b[s + 17] & 0xffL);
                if (rate > 0 && samples > 0) durationMs = samples * 1000 / rate;
            }
        } else if (startsWith(head, "RIFF") && find(head, "WAVE") == 8 && head.length >= 36) {
            codec = "WAV";
            channels = u16le(head, 22);
            rate = (int) u32le(head, 24);
            bits = u16le(head, 34);
        } else if (entry(head, tail, "ec-3")) {
            codec = "DOLBY ATMOS";
            rate = entryRate(head, tail, "ec-3");
        } else if (entry(head, tail, "ac-4")) {
            codec = "DOLBY ATMOS";
            rate = entryRate(head, tail, "ac-4");
        } else if (entry(head, tail, "ac-3")) {
            codec = "DOLBY DIGITAL";
            rate = entryRate(head, tail, "ac-3");
        } else if (entry(head, tail, "alac")) {
            codec = "ALAC";
            rate = entryRate(head, tail, "alac");
            byte[] a = find(head, "alac") >= 0 ? head : tail;
            int i = find(a, "alac");
            if (i + 24 <= a.length) {
                channels = u16(a, i + 20);
                bits = u16(a, i + 22);
            }
        } else if (entry(head, tail, "mp4a")) {
            codec = "AAC";
            rate = entryRate(head, tail, "mp4a");
        } else if (entry(head, tail, "Opus")) {
            codec = "OPUS";
            rate = 48000;
        } else if (startsWith(head, new byte[]{0x1a, 0x45, (byte) 0xdf, (byte) 0xa3})) {
            if (find(head, "A_OPUS") >= 0) {
                codec = "OPUS";
                rate = 48000;
            } else if (find(head, "A_AAC") >= 0) codec = "AAC";
            else if (find(head, "A_VORBIS") >= 0) codec = "VORBIS";
            else if (find(head, "A_FLAC") >= 0) codec = "FLAC";
        } else if (startsWith(head, "ID3") || head.length > 1 && (head[0] & 0xff) == 0xff && (head[1] & 0xe0) == 0xe0) {
            codec = "MP3";
        } else if (startsWith(head, "OggS")) {
            codec = find(head, "OpusHead") >= 0 ? "OPUS" : "VORBIS";
        }
        if (codec == null) return null;
        int kbps = durationMs > 0 && bytes > 0 ? (int) (bytes * 8 / durationMs) : 0;
        return new Info(codec, bits, rate, channels, kbps, bytes);
    }

    private static boolean entry(byte[] head, byte[] tail, String fourCc) {
        return find(head, fourCc) >= 0 || find(tail, fourCc) >= 0;
    }

    private static int entryRate(byte[] head, byte[] tail, String fourCc) {
        for (byte[] b : new byte[][]{head, tail}) {
            int i = find(b, fourCc);
            if (i < 0 || i + 30 > b.length) continue;
            int rate = u16(b, i + 28);
            if (rate >= 8000 && rate <= 384000) return rate;
        }
        return 0;
    }

    private static boolean startsWith(byte[] b, String s) {
        return startsWith(b, s.getBytes(StandardCharsets.US_ASCII));
    }

    private static boolean startsWith(byte[] b, byte[] p) {
        if (b.length < p.length) return false;
        for (int i = 0; i < p.length; i++) if (b[i] != p[i]) return false;
        return true;
    }

    static int find(byte[] b, String s) {
        byte[] p = s.getBytes(StandardCharsets.US_ASCII);
        outer:
        for (int i = 0; i + p.length <= b.length; i++) {
            for (int j = 0; j < p.length; j++) if (b[i + j] != p[j]) continue outer;
            return i;
        }
        return -1;
    }

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xff) << 8 | (b[i + 1] & 0xff);
    }

    private static int u16le(byte[] b, int i) {
        return (b[i] & 0xff) | (b[i + 1] & 0xff) << 8;
    }

    private static long u32le(byte[] b, int i) {
        return (b[i] & 0xffL) | (b[i + 1] & 0xffL) << 8 | (b[i + 2] & 0xffL) << 16 | (b[i + 3] & 0xffL) << 24;
    }
}
