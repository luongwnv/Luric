package com.example.akplayer.playback;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class HiResAudioTest {
    private static byte[] streamInfo(int prefix, int sampleRate, int bits) {
        byte[] data = new byte[prefix + 34];
        if (prefix > 0) System.arraycopy(new byte[]{'f', 'L', 'a', 'C'}, 0, data, 0, 4);
        long packed = ((long) sampleRate << 44) | (1L << 41) | ((long) (bits - 1) << 36);
        for (int i = 0; i < 8; i++) data[prefix + 10 + i] = (byte) (packed >>> (56 - 8 * i));
        return data;
    }

    @Test
    public void readsBitDepthFromStreamInfo() {
        assertEquals(24, HiResAudio.streamInfoBits(streamInfo(8, 48000, 24)));
        assertEquals(16, HiResAudio.streamInfoBits(streamInfo(8, 44100, 16)));
        assertEquals(24, HiResAudio.streamInfoBits(streamInfo(0, 96000, 24)));
        assertEquals(0, HiResAudio.streamInfoBits(new byte[5]));
    }
}
