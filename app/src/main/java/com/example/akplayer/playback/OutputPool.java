package com.example.akplayer.playback;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import androidx.media3.common.util.Util;
import androidx.media3.exoplayer.audio.AudioOutput;
import androidx.media3.exoplayer.audio.AudioOutputProvider;
import androidx.media3.exoplayer.audio.ForwardingAudioOutput;
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider;

import java.nio.ByteBuffer;
import java.util.ArrayList;

// Hands a finished song's AudioTrack to the next song: the FiiO power-cycles the headphone output whenever no track is playing or a new one opens.
final class OutputPool extends ForwardingAudioOutputProvider {
    private static final long KEEP_MS = 5_000, QUEUE_MS = 250, LEAD_IN_MS = 350, PAUSED_FEED_MS = 75;
    private static final Object lock = new Object();
    private static final Handler worker;
    private static final ByteBuffer zeros = ByteBuffer.allocateDirect(32 * 1024);
    private static volatile long handoverUntil, softPauseUntil, softPauseKeepMs;
    private static Track idle;

    static {
        HandlerThread thread = new HandlerThread("Playback", Process.THREAD_PRIORITY_AUDIO);
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    // Every player runs on this thread: an AudioTrack output only accepts listeners from the thread it was made on.
    static Looper looper() {
        return worker.getLooper();
    }

    private static final Runnable expire = () -> {
        Track old;
        synchronized (lock) {
            old = idle;
            idle = null;
        }
        if (old != null) old.out.release();
    };

    private static final Runnable feed = new Runnable() {
        @Override
        public void run() {
            synchronized (lock) {
                if (idle == null || !idle.live) return;
                try {
                    idle.fill();
                } catch (Exception e) {
                    return;
                }
            }
            worker.postDelayed(this, 10);
        }
    };

    private static final class Track {
        final AudioOutput out;
        final OutputConfig config;
        final int frameSize;
        long frames;
        boolean playing, live;

        Track(AudioOutput out, OutputConfig config) {
            this.out = out;
            this.config = config;
            frameSize = Util.getPcmFrameSize(config.encoding, Integer.bitCount(config.channelMask));
        }

        long playedFrames() {
            return out.getPositionUs() * config.sampleRate / 1_000_000L;
        }

        void fill() throws AudioOutput.WriteException {
            long target = config.sampleRate * QUEUE_MS / 1000;
            long queued = frames - playedFrames();
            while (queued < target) {
                int want = (int) Math.min(target - queued + config.sampleRate / 100, zeros.capacity() / frameSize);
                zeros.clear();
                zeros.limit(want * frameSize);
                out.write(zeros, 1, 0);
                int done = (want * frameSize - zeros.remaining()) / frameSize;
                if (done <= 0) break;
                frames += done;
                queued += done;
            }
        }
    }

    OutputPool(AudioOutputProvider inner) {
        super(inner);
    }

    // While set, a song that is finishing keeps its track playing so the next song can continue on it.
    static void handover(long ms) {
        handoverUntil = SystemClock.uptimeMillis() + ms;
    }

    // The next pause keeps the track running on silence for up to keepMs, so resuming does not restart the output.
    static void softPause(long keepMs) {
        softPauseKeepMs = keepMs;
        softPauseUntil = SystemClock.uptimeMillis() + 1_000;
    }

    static boolean hasIdle() {
        synchronized (lock) {
            return idle != null;
        }
    }

    private static boolean handingOver() {
        return SystemClock.uptimeMillis() < handoverUntil;
    }

    @Override
    public AudioOutput getAudioOutput(OutputConfig config) throws InitializationException {
        Track track = null, stale = null;
        synchronized (lock) {
            if (idle != null) {
                if (config.equals(idle.config)) track = idle;
                else stale = idle;
                idle = null;
                worker.removeCallbacks(expire);
                worker.removeCallbacks(feed);
            }
        }
        boolean fresh = track == null;
        if (fresh) track = new Track(super.getAudioOutput(config), config);
        // Released only after the new track exists, so the output never sits without a track.
        if (stale != null) stale.out.release();
        handoverUntil = 0;
        long lead = 0;
        // A FiiO output re-clocks when it opens or restarts after a pause; silence goes first so that happens unheard.
        if ((fresh || !track.live) && track.frameSize > 0) {
            long want = config.sampleRate * LEAD_IN_MS / 1000;
            ByteBuffer silence = ByteBuffer.allocateDirect((int) want * track.frameSize);
            try {
                while (lead < want) {
                    silence.clear();
                    silence.limit((int) (want - lead) * track.frameSize);
                    track.out.write(silence, 1, 0);
                    long done = (silence.limit() - silence.remaining()) / track.frameSize;
                    if (done <= 0) break;
                    lead += done;
                }
            } catch (AudioOutput.WriteException e) {
                lead = 0;
            }
            track.frames = lead;
        }
        return new Lease(track);
    }

    private static void park(Track track) {
        Track old;
        synchronized (lock) {
            old = idle;
            idle = track;
            worker.removeCallbacks(expire);
            worker.postDelayed(expire, KEEP_MS);
            worker.removeCallbacks(feed);
            if (track.live) worker.post(feed);
        }
        if (old != null) old.out.release();
    }

    private static final class Lease extends ForwardingAudioOutput {
        private final Track track;
        private long offsetFrames, sinkFrames, frozenFrames, pausedAt;
        private boolean softPaused;
        private final Runnable feedPaused = new Runnable() {
            @Override
            public void run() {
                if (!softPaused || released) return;
                if (SystemClock.uptimeMillis() - pausedAt > softPauseKeepMs) {
                    // Count the silence written while paused as non-sink frames, so the position stays right and resume works.
                    offsetFrames = track.frames - sinkFrames;
                    softPaused = false;
                    track.playing = false;
                    track.out.pause();
                    return;
                }
                try {
                    track.fill();
                } catch (Exception e) {
                    return;
                }
                worker.postDelayed(this, PAUSED_FEED_MS);
            }
        };
        private final ArrayList<Listener> listeners = new ArrayList<>();
        private boolean released;

        Lease(Track track) {
            super(track.out);
            this.track = track;
            track.live = false;
            offsetFrames = track.frames;
        }

        private long sinkPlayed() {
            return Math.max(frozenFrames, track.playedFrames() - offsetFrames);
        }

        @Override
        public boolean write(ByteBuffer buffer, int encodedAccessUnitCount, long presentationTimeUs) throws WriteException {
            int before = buffer.remaining();
            boolean done = super.write(buffer, encodedAccessUnitCount, presentationTimeUs);
            if (track.frameSize > 0) {
                long n = (before - buffer.remaining()) / track.frameSize;
                track.frames += n;
                sinkFrames += n;
            }
            return done;
        }

        @Override
        public long getPositionUs() {
            long frames = softPaused ? frozenFrames : sinkPlayed();
            return Math.max(0, frames) * 1_000_000L / track.config.sampleRate;
        }

        @Override
        public void play() {
            if (softPaused) {
                // Silence played while paused sits between the sink's frames; shift the mapping past it.
                softPaused = false;
                worker.removeCallbacks(feedPaused);
                offsetFrames = track.frames - sinkFrames;
            }
            track.playing = true;
            super.play();
        }

        @Override
        public void pause() {
            if (handingOver()) return;
            if (track.playing && SystemClock.uptimeMillis() < softPauseUntil && track.frameSize > 0) {
                softPauseUntil = 0;
                frozenFrames = sinkPlayed();
                softPaused = true;
                pausedAt = SystemClock.uptimeMillis();
                worker.post(feedPaused);
                return;
            }
            track.playing = false;
            super.pause();
        }

        @Override
        public void flush() {
            if (softPaused) {
                softPaused = false;
                worker.removeCallbacks(feedPaused);
                super.pause();
            }
            super.flush();
            track.frames = 0;
            sinkFrames = 0;
            offsetFrames = 0;
            frozenFrames = 0;
        }

        @Override
        public void addListener(Listener listener) {
            listeners.add(listener);
            super.addListener(listener);
        }

        @Override
        public void removeListener(Listener listener) {
            listeners.remove(listener);
            super.removeListener(listener);
        }

        @Override
        public void release() {
            if (released) return;
            released = true;
            worker.removeCallbacks(feedPaused);
            if (softPaused) {
                softPaused = false;
                track.live = true;
                for (Listener l : listeners) track.out.removeListener(l);
                listeners.clear();
                park(track);
                return;
            }
            for (Listener l : listeners) track.out.removeListener(l);
            listeners.clear();
            OutputConfig c = track.config;
            if (c.isOffload || c.isTunneling || !Util.isEncodingLinearPcm(c.encoding) || track.frameSize <= 0) {
                track.out.release();
                return;
            }
            try {
                track.out.setVolume(1f);
                if (handingOver() && track.playing) {
                    track.live = true;
                } else {
                    track.out.pause();
                    track.out.flush();
                    track.playing = false;
                    track.frames = 0;
                }
            } catch (RuntimeException e) {
                track.out.release();
                return;
            }
            park(track);
        }
    }
}
