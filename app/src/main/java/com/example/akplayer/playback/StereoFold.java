package com.example.akplayer.playback;

import androidx.media3.common.C;

import com.google.common.primitives.ImmutableIntArray;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Folds a 5.1 or 7.1 bed down to stereo for headphones, keeping the center, surrounds and LFE, with a soft limiter on top. */
final class StereoFold {
    private static final float SIDE = 0.7071f;
    // Surround mixes sit about 7 dB below stereo masters; +4 dB brings them close without reaching the limiter on typical songs.
    private static final float GAIN = 1.6f;

    private final int channels, bytes;
    private final int[] map;
    private ByteBuffer out;

    static boolean handles(int channels, int encoding) {
        return (channels == 6 || channels == 8) && (encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT);
    }

    StereoFold(int channels, int encoding, ImmutableIntArray mapping) {
        this.channels = channels;
        bytes = encoding == C.ENCODING_PCM_16BIT ? 2 : 4;
        map = new int[channels];
        for (int i = 0; i < channels; i++) map[i] = mapping != null && mapping.length() == channels ? mapping.get(i) : i;
    }

    ByteBuffer fold(ByteBuffer in) {
        ByteBuffer src = in.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        int frameIn = channels * bytes, count = src.remaining() / frameIn, base = src.position();
        int size = count * 2 * bytes;
        if (out == null || out.capacity() < size) out = ByteBuffer.allocateDirect(Math.max(size, 32 * 1024)).order(ByteOrder.nativeOrder());
        out.clear();
        float[] s = new float[channels];
        for (int f = 0; f < count; f++) {
            int at = base + f * frameIn;
            for (int c = 0; c < channels; c++) {
                int p = at + map[c] * bytes;
                s[c] = bytes == 2 ? src.getShort(p) / 32768f : src.getFloat(p);
            }
            float common = SIDE * (s[2] + s[3]);
            float l = s[0] + common + SIDE * s[4], r = s[1] + common + SIDE * s[5];
            if (channels == 8) {
                l += SIDE * s[6];
                r += SIDE * s[7];
            }
            l = limit(l * GAIN);
            r = limit(r * GAIN);
            if (bytes == 2) {
                out.putShort((short) Math.round(l * 32767f));
                out.putShort((short) Math.round(r * 32767f));
            } else {
                out.putFloat(l);
                out.putFloat(r);
            }
        }
        out.flip();
        return out;
    }

    // Soft knee above -1 dBFS instead of hard clipping when the folded channels add up.
    private static float limit(float x) {
        float a = Math.abs(x);
        if (a <= 0.89f) return x;
        return Math.copySign(0.89f + 0.11f * (float) Math.tanh((a - 0.89f) / 0.11f), x);
    }
}
