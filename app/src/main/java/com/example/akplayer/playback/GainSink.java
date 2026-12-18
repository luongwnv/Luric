package com.example.akplayer.playback;

import android.os.SystemClock;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.ForwardingAudioSink;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Fades by scaling the PCM samples themselves, so the ramp is click-free on any output. */
final class GainSink extends ForwardingAudioSink {
    private static final class Request {
        final float from, to;
        final long ms, at = SystemClock.uptimeMillis();

        Request(float from, float to, long ms) {
            this.from = from;
            this.to = to;
            this.ms = Math.max(0, ms);
        }
    }

    private volatile Request request = new Request(1f, 1f, 0);
    private volatile long writtenUs = C.TIME_UNSET, playingUs = C.TIME_UNSET;
    private volatile boolean gated, closed = true;
    private Request applied;
    private float gain = 1f, from = 1f, to = 1f;
    private long rampFrames, rampDone;
    private int encoding = C.ENCODING_INVALID, channels, rate;
    private ByteBuffer pending, pendingOut, copy;
    private float user = 1f, volumeApplied = -1f;
    private int seed = 0x2545F491;
    private StereoFold fold;

    GainSink(AudioSink sink) {
        super(sink);
    }

    /** Keeps the output closed: on bit-perfect players a new output stream re-clocks the DAC and cuts any other sound. */
    void gate(boolean value) {
        gated = value;
    }

    boolean closed() {
        return closed;
    }

    void set(float value) {
        request = new Request(value, value, 0);
    }

    /** Ramps to target starting from the next audio written; from may be NaN to start at the current gain. */
    void ramp(float from, float target, long ms) {
        request = new Request(from, target, ms);
    }

    /** How long the audio already handed to the output will keep playing. */
    long queuedMs() {
        long written = writtenUs, playing = playingUs;
        if (written == C.TIME_UNSET || playing == C.TIME_UNSET) return 300;
        return Math.max(0, Math.min(1500, (written - playing) / 1000));
    }

    private boolean pcm() {
        return encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_24BIT
                || encoding == C.ENCODING_PCM_32BIT || encoding == C.ENCODING_PCM_FLOAT;
    }

    private int frameBytes() {
        return channels * (encoding == C.ENCODING_PCM_16BIT ? 2 : encoding == C.ENCODING_PCM_24BIT ? 3 : 4);
    }

    private float noise() {
        seed ^= seed << 13;
        seed ^= seed >>> 17;
        seed ^= seed << 5;
        return (seed & 0xffff) / 65536f;
    }

    // Triangular dither: scaling integer samples without it leaves gritty distortion at low levels.
    private float dither() {
        if (gain == 0f) return 0f;
        return noise() - noise();
    }

    private static float curve(float from, float to, float t) {
        if (to >= from) return from + (to - from) * (float) Math.sin(t * Math.PI / 2);
        float left = 1 - t;
        return to + (from - to) * left * left;
    }

    private void sync() {
        Request r = request;
        if (r == applied) return;
        applied = r;
        from = Float.isNaN(r.from) ? gain : r.from;
        to = r.to;
        rampFrames = rate > 0 ? r.ms * rate / 1000 : 0;
        rampDone = 0;
        if (rampFrames == 0) gain = to;
    }

    private void tick() {
        sync();
        float g = user;
        if (!pcm()) {
            Request r = applied;
            float t = r.ms == 0 ? 1f : Math.min(1f, (SystemClock.uptimeMillis() - r.at) / (float) r.ms);
            gain = t >= 1f ? to : curve(from, to, t);
            g *= gain;
        }
        if (g != volumeApplied) {
            volumeApplied = g;
            super.setVolume(g);
        }
    }

    /** Decoder output is read-only, so a scaled copy is handed on instead. */
    private ByteBuffer scale(ByteBuffer buffer) {
        int bytes = encoding == C.ENCODING_PCM_16BIT ? 2 : encoding == C.ENCODING_PCM_24BIT ? 3 : 4;
        int frame = frameBytes();
        if (frame <= 0 || (rampDone >= rampFrames && gain == 1f && to == 1f)) return buffer;
        int size = buffer.remaining();
        if (copy == null || copy.capacity() < size) copy = ByteBuffer.allocateDirect(Math.max(size, 64 * 1024)).order(ByteOrder.nativeOrder());
        copy.clear();
        copy.put(buffer.duplicate());
        copy.flip();
        ByteBuffer b = copy.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i + frame <= size; i += frame) {
            gain = rampDone < rampFrames ? curve(from, to, ++rampDone / (float) rampFrames) : to;
            if (gain == 1f) continue;
            for (int c = 0, at = i; c < channels; c++, at += bytes) {
                switch (encoding) {
                    case C.ENCODING_PCM_16BIT:
                        b.putShort(at, (short) Math.max(-32768, Math.min(32767, Math.round(b.getShort(at) * gain + dither()))));
                        break;
                    case C.ENCODING_PCM_24BIT: {
                        int s = (b.get(at) & 0xff) | ((b.get(at + 1) & 0xff) << 8) | (b.get(at + 2) << 16);
                        s = Math.max(-8388608, Math.min(8388607, Math.round(s * gain + dither())));
                        b.put(at, (byte) s);
                        b.put(at + 1, (byte) (s >> 8));
                        b.put(at + 2, (byte) (s >> 16));
                        break;
                    }
                    case C.ENCODING_PCM_32BIT:
                        b.putInt(at, (int) Math.round(b.getInt(at) * (double) gain));
                        break;
                    default:
                        b.putFloat(at, b.getFloat(at) * gain);
                }
            }
        }
        return copy;
    }

    @Override
    public void configure(AudioSinkConfig config) throws ConfigurationException {
        Format inputFormat = config.format;
        encoding = MimeTypes.AUDIO_RAW.equals(inputFormat.sampleMimeType) ? inputFormat.pcmEncoding : C.ENCODING_INVALID;
        channels = inputFormat.channelCount;
        rate = inputFormat.sampleRate;
        fold = null;
        if (StereoFold.handles(channels, encoding)) {
            // Fold surround to stereo here, so headphones get a proper mix instead of the system's.
            fold = new StereoFold(channels, encoding, config.outputChannelMapping);
            channels = 2;
            config = new AudioSinkConfig.Builder(inputFormat.buildUpon().setChannelCount(2).build())
                    .setPreferredBufferSizeOverride(config.preferredBufferSizeOverride)
                    .setTimeline(config.timeline)
                    .setMediaPeriodId(config.mediaPeriodId)
                    .build();
        }
        pending = pendingOut = null;
        applied = null;
        closed = false;
        super.configure(config);
        volumeApplied = -1f;
        tick();
    }

    @Override
    public void setVolume(float volume) {
        user = volume;
        volumeApplied = -1f;
        tick();
    }

    @Override
    public boolean handleBuffer(ByteBuffer buffer, long presentationTimeUs, int encodedAccessUnitCount) throws InitializationException, WriteException {
        if (gated) return false;
        tick();
        // Once faded out, stop feeding so the output drains and the next song can take it over sooner.
        if (buffer != pending && pcm() && to == 0f && gain == 0f && rampDone >= rampFrames) return false;
        if (buffer != pending) {
            pending = buffer;
            pendingOut = buffer;
            int frame = frameBytes();
            if (pcm() && frame > 0 && rate > 0) {
                ByteBuffer source = fold != null ? fold.fold(buffer) : buffer;
                writtenUs = presentationTimeUs + (source.remaining() / frame) * 1_000_000L / rate;
                pendingOut = scale(source);
            }
        }
        boolean done = super.handleBuffer(pendingOut, presentationTimeUs, encodedAccessUnitCount);
        if (done) {
            if (pendingOut != buffer) buffer.position(buffer.limit());
            pending = pendingOut = null;
        }
        return done;
    }

    @Override
    public long getCurrentPositionUs(boolean sourceEnded) {
        tick();
        long position = super.getCurrentPositionUs(sourceEnded);
        if (position != CURRENT_POSITION_NOT_SET) playingUs = position;
        return position;
    }

    @Override
    public void flush() {
        pending = pendingOut = null;
        writtenUs = playingUs = C.TIME_UNSET;
        super.flush();
    }

    @Override
    public void reset() {
        closed = true;
        pending = pendingOut = null;
        writtenUs = playingUs = C.TIME_UNSET;
        super.reset();
    }
}
