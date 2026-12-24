/*
 * Copyright (C) 2026 peter.
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 2.1 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this library; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston,
 * MA 02110-1301  USA
 */
package org.jemu.micro.busicom;

import java.util.ArrayList;
import java.util.List;

/**
 * The sound of the drum printer, made from what the printer does: the
 * hammers strike (louder the more of them fire at once), the paper advances
 * (the ratchet, then its lever going back), and while printing the drum
 * mechanism whirrs.
 * <p>
 * Each sound is a few damped resonances and a short burst of filtered
 * noise - a model, not a recording. Events come with the time in
 * instruction cycles of the calculator; {@link #render} turns the time up
 * to a cycle into 16-bit samples at 44.1 kHz.
 */
public final class PrinterSound {

    public static final int SAMPLE_RATE = 44_100;
    private static final double CYCLES_PER_SAMPLE = Busicom141PF.CYCLES_PER_SECOND / SAMPLE_RATE;
    /** The whirr goes on this long after the last hammer or feed. */
    private static final int WHIRR_TAIL = SAMPLE_RATE * 15 / 100;

    /** A damped sine: frequency, start amplitude, decay time (s), start (samples after the event). */
    private record Mode(double freq, double amp, double decay, int delay) { }

    /** A burst of noise: amplitude, decay time (s), low-pass and high-pass coefficient, delay. */
    private record Noise(double amp, double decay, double lowPass, double highPass, int delay) { }

    private static final Mode[] HAMMER_MODES = {
        new Mode(2_350, 0.30, 0.0035, 0), new Mode(3_900, 0.18, 0.0022, 0), new Mode(1_150, 0.20, 0.0090, 0),
    };
    private static final Noise[] HAMMER_NOISE = {new Noise(0.55, 0.0018, 0.55, 0.90, 0)};

    private static final Mode[] FEED_MODES = {
        new Mode(190, 0.45, 0.030, 0), new Mode(620, 0.25, 0.012, 0), new Mode(1_700, 0.10, 0.006, 0),
        // the lever goes back a little later
        new Mode(260, 0.20, 0.018, SAMPLE_RATE * 38 / 1000), new Mode(1_400, 0.10, 0.004, SAMPLE_RATE * 38 / 1000),
    };
    private static final Noise[] FEED_NOISE = {
        new Noise(0.35, 0.004, 0.35, 0.80, 0), new Noise(0.18, 0.003, 0.45, 0.85, SAMPLE_RATE * 38 / 1000),
    };

    /** A sound playing: its parts and when it started. */
    private static final class Voice {
        final Mode[] modes;
        final Noise[] noise;
        final double gain;
        final long start;
        final double[] lp;
        final double[] hp;
        final double[] last;
        final long end;

        Voice(Mode[] modes, Noise[] noise, double gain, long start) {
            this.modes = modes;
            this.noise = noise;
            this.gain = gain;
            this.start = start;
            this.lp = new double[noise.length];
            this.hp = new double[noise.length];
            this.last = new double[noise.length];
            double longest = 0;
            for (Mode m : modes) {
                longest = Math.max(longest, m.delay() + 7 * m.decay() * SAMPLE_RATE);
            }
            for (Noise n : noise) {
                longest = Math.max(longest, n.delay() + 7 * n.decay() * SAMPLE_RATE);
            }
            this.end = start + (long) longest;
        }
    }

    private final List<Voice> voices = new ArrayList<>();
    private final short[] buffer = new short[1 << 16];
    private int written;
    private int read;
    private long sample;                 // samples rendered so far
    private long lastActivity = Long.MIN_VALUE / 2;
    private long seed = 0x2545F4914F6CDD1DL;
    private double whirrPhase;
    private double whirrLevel;
    private double volume = 0.8;

    private long sampleAt(long cycle) {
        return (long) (cycle / CYCLES_PER_SAMPLE);
    }

    /** The hammers strike: {@code count} of them at once. */
    public void hammers(long cycle, int count) {
        if (count <= 0) {
            return;
        }
        long at = Math.max(sample, sampleAt(cycle));
        voices.add(new Voice(HAMMER_MODES, HAMMER_NOISE, 0.35 + 0.65 * Math.sqrt(count / 18.0), at));
        lastActivity = at;
    }

    /** The paper advances by a line. */
    public void feed(long cycle) {
        long at = Math.max(sample, sampleAt(cycle));
        voices.add(new Voice(FEED_MODES, FEED_NOISE, 1.0, at));
        lastActivity = at;
    }

    /** 0 (silent) to 1. */
    public void setVolume(double v) {
        volume = Math.max(0, Math.min(1, v));
    }

    /** Is anything still sounding? */
    public boolean isQuiet() {
        return voices.isEmpty() && whirrLevel < 1e-4 && sample - lastActivity > WHIRR_TAIL;
    }

    /** Makes the samples up to the given cycle of the calculator. */
    public void render(long cycle) {
        long target = sampleAt(cycle);
        if (target - sample > SAMPLE_RATE) {
            sample = target - SAMPLE_RATE;          // far behind (paused, debugger): don't catch up a whole minute
        }
        while (sample < target) {
            buffer[written & (buffer.length - 1)] = (short) Math.round(32_767 * Math.tanh(next() * volume));
            written++;
            sample++;
        }
        voices.removeIf(v -> v.end < sample);
    }

    /** The next sample, -1 .. 1 (before the soft limit). */
    private double next() {
        double x = 0;
        for (Voice v : voices) {
            long t = sample - v.start;
            if (t < 0) {
                continue;
            }
            for (Mode m : v.modes) {
                long u = t - m.delay();
                if (u >= 0) {
                    double s = u / (double) SAMPLE_RATE;
                    x += v.gain * m.amp() * Math.exp(-s / m.decay()) * Math.sin(2 * Math.PI * m.freq() * s);
                }
            }
            for (int i = 0; i < v.noise.length; i++) {
                Noise n = v.noise[i];
                long u = t - n.delay();
                if (u >= 0) {
                    double white = random();
                    v.lp[i] += n.lowPass() * (white - v.lp[i]);             // a little duller
                    double high = n.highPass() * (v.hp[i] + v.lp[i] - v.last[i]);
                    v.last[i] = v.lp[i];
                    v.hp[i] = high;                                          // no rumble
                    x += v.gain * n.amp() * Math.exp(-(u / (double) SAMPLE_RATE) / n.decay()) * high;
                }
            }
        }
        // the whirr of the drum while printing: a buzz around 95 Hz with some roughness
        double want = sample - lastActivity < WHIRR_TAIL ? 1 : 0;
        whirrLevel += (want - whirrLevel) * (want > whirrLevel ? 0.002 : 0.0008);
        if (whirrLevel > 1e-4) {
            whirrPhase += 95.0 / SAMPLE_RATE;
            double p = whirrPhase - Math.floor(whirrPhase);
            double buzz = (p < 0.5 ? 4 * p - 1 : 3 - 4 * p) * 0.6 + random() * 0.4;
            x += 0.035 * whirrLevel * buzz;
        }
        return x;
    }

    private double random() {
        seed ^= seed << 13;
        seed ^= seed >>> 7;
        seed ^= seed << 17;
        return (seed >>> 11) * (2.0 / (1L << 53)) - 1;
    }

    /** Takes up to {@code max} samples made so far. */
    public int readSamples(short[] out, int max) {
        int n = Math.min(max, written - read);
        if (n > buffer.length) {
            read = written - buffer.length;
            n = Math.min(max, buffer.length);
        }
        for (int i = 0; i < n; i++) {
            out[i] = buffer[(read + i) & (buffer.length - 1)];
        }
        read += n;
        return n;
    }
}
