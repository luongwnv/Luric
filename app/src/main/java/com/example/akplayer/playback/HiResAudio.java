package com.example.akplayer.playback;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaFormat;
import android.os.Handler;

import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.audio.AudioRendererEventListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider;
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;

import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegAudioRenderer;

import java.util.ArrayList;
import java.util.function.BooleanSupplier;

final class HiResAudio {
    private HiResAudio() {
    }

    static int sourceBits(Format format) {
        if (format == null || !MimeTypes.AUDIO_FLAC.equals(format.sampleMimeType) || format.initializationData.isEmpty()) return 0;
        return streamInfoBits(format.initializationData.get(0));
    }

    static int streamInfoBits(byte[] data) {
        int start;
        if (data.length >= 42 && data[0] == 'f' && data[1] == 'L' && data[2] == 'a' && data[3] == 'C') start = 8;
        else if (data.length == 34) start = 0;
        else return 0;
        return (((data[start + 12] & 1) << 4) | ((data[start + 13] & 0xff) >> 4)) + 1;
    }

    static DefaultRenderersFactory renderers(Context context, BooleanSupplier allowed, java.util.function.Consumer<GainSink> onSink) {
        return new DefaultRenderersFactory(context) {
            @Override
            protected AudioSink buildAudioSink(Context c, boolean enableFloatOutput, boolean enableAudioTrackPlaybackParams) {
                // Shorter than the default so a skip fade starts sooner, long enough that the FiiO never runs dry.
                AudioTrackAudioOutputProvider tracks = new AudioTrackAudioOutputProvider.Builder(c)
                        .setAudioTrackBufferSizeProvider(new DefaultAudioTrackBufferSizeProvider.Builder()
                                .setMinPcmBufferDurationUs(300_000)
                                .setTargetPcmBufferDurationUs(400_000)
                                .setMaxPcmBufferDurationUs(500_000)
                                .build())
                        .build();
                AudioSink sink = new DefaultAudioSink.Builder(c)
                        .setEnableFloatOutput(enableFloatOutput)
                        .setEnableAudioOutputPlaybackParameters(enableAudioTrackPlaybackParams)
                        .setAudioOutputProvider(new OutputPool(tracks))
                        .build();
                GainSink gain = new GainSink(sink);
                onSink.accept(gain);
                return gain;
            }

            @Override
            protected void buildAudioRenderers(Context c, int mode, MediaCodecSelector selector, boolean decoderFallback, AudioSink sink, Handler handler, AudioRendererEventListener listener, ArrayList<Renderer> out) {
                int first = out.size();
                super.buildAudioRenderers(c, mode, selector, decoderFallback, sink, handler, listener, out);
                for (int i = first; i < out.size(); i++) {
                    if (out.get(i).getClass() != MediaCodecAudioRenderer.class) continue;
                    out.set(i, new MediaCodecAudioRenderer(c, getCodecAdapterFactory(), selector, decoderFallback, handler, listener, sink) {
                        @Override
                        protected MediaFormat getMediaFormat(Format format, String codecMimeType, int maxInputSize, float operatingRate) {
                            MediaFormat media = super.getMediaFormat(format, codecMimeType, maxInputSize, operatingRate);
                            // Every song goes out as float, so the DAC keeps one format across songs; skip silence needs 16-bit.
                            if (media.containsKey(MediaFormat.KEY_PCM_ENCODING) && !allowed.getAsBoolean())
                                media.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
                            return media;
                        }
                    });
                }
                // Last in line, so only formats the device has no decoder for (E-AC-3 / Atmos, DTS, TrueHD) reach FFmpeg.
                out.add(new FfmpegAudioRenderer(handler, listener, sink));
            }
        }.setEnableAudioFloatOutput(true);
    }
}
