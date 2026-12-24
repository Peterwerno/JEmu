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
package org.jemu.micro.sms;

/**
 * The sound chip of the Master System (the SN76489 inside the VDP): three
 * square wave tone channels and a noise channel, each with a volume of 16
 * steps of 2 dB (15 = silent).
 * <p>
 * The CPU writes single bytes: with bit 7 set a "latch" byte - channel
 * (bits 5-6), tone/noise or volume (bit 4) and the low 4 bits of the value;
 * without it a data byte with the upper 6 bits of a tone period (or a new
 * volume). The chip counts at the CPU clock / 16: a tone flips its output
 * every "period" counts (a period of 0 or 1 holds the output high - used to
 * play samples through the volume). The noise is a 16-bit shift register,
 * white (taps 0 and 3) or periodic, clocked at a fixed rate or by tone
 * channel 2.
 */
public final class Sn76489 {

    public static final int SAMPLE_RATE = 44_100;

    private static final int[] VOLUME = new int[16];

    static {
        for (int i = 0; i < 15; i++) {
            VOLUME[i] = (int) Math.round(6_000 * Math.pow(10, -0.1 * i));   // 2 dB per step
        }
    }

    private final double countsPerSample;
    private final int[] period = new int[3];
    private final int[] counter = new int[3];
    private final int[] output = {1, 1, 1};
    private final int[] volume = {15, 15, 15, 15};
    private int noiseControl;
    private int noiseCounter;
    private boolean noiseToggle;
    private int lfsr = 0x8000;
    private int latchedChannel;
    private boolean latchedVolume;

    private double phase;
    private double acc;
    private int accCount;
    private final short[] buffer = new short[1 << 15];
    private int written;
    private int read;
    private int cycleRest;

    /** @param cpuClock the CPU clock in Hz (the chip counts at a 16th of it) */
    public Sn76489(int cpuClock) {
        countsPerSample = cpuClock / 16.0 / SAMPLE_RATE;
    }

    public void reset() {
        for (int i = 0; i < 3; i++) {
            period[i] = 0;
            counter[i] = 0;
            output[i] = 1;
        }
        java.util.Arrays.fill(volume, 15);
        noiseControl = 0;
        noiseCounter = 0;
        lfsr = 0x8000;
        latchedChannel = 0;
        latchedVolume = false;
    }

    /** A byte from the CPU (ports 7E/7F). */
    public void write(int v) {
        if ((v & 0x80) != 0) {
            latchedChannel = (v >> 5) & 3;
            latchedVolume = (v & 0x10) != 0;
            if (latchedVolume) {
                volume[latchedChannel] = v & 0x0F;
            } else if (latchedChannel == 3) {
                noiseControl = v & 7;
                lfsr = 0x8000;
            } else {
                period[latchedChannel] = (period[latchedChannel] & 0x3F0) | (v & 0x0F);
            }
            return;
        }
        if (latchedVolume) {
            volume[latchedChannel] = v & 0x0F;
        } else if (latchedChannel == 3) {
            noiseControl = v & 7;
            lfsr = 0x8000;
        } else {
            period[latchedChannel] = (period[latchedChannel] & 0x0F) | ((v & 0x3F) << 4);
        }
    }

    /** Runs for the given CPU cycles, making samples. */
    public void advance(int cycles) {
        cycleRest += cycles;
        while (cycleRest >= 16) {
            cycleRest -= 16;
            count();
            acc += mix();
            accCount++;
            phase += 1;
            if (phase >= countsPerSample) {
                phase -= countsPerSample;
                buffer[written & (buffer.length - 1)] = (short) Math.max(-32768, Math.min(32767, acc / accCount));
                written++;
                acc = 0;
                accCount = 0;
            }
        }
    }

    /** One count of the chip: the tone counters, then the noise. */
    private void count() {
        for (int i = 0; i < 3; i++) {
            if (--counter[i] <= 0) {
                counter[i] = period[i];
                output[i] = period[i] <= 1 ? 1 : output[i] ^ 1;
            }
        }
        if (--noiseCounter <= 0) {
            int rate = noiseControl & 3;
            noiseCounter = rate == 3 ? Math.max(1, period[2]) : 0x10 << rate;
            noiseToggle = !noiseToggle;
            if (noiseToggle) {                         // the register shifts on every second flip
                int feedback = (noiseControl & 4) != 0 ? ((lfsr ^ (lfsr >> 3)) & 1) : (lfsr & 1);
                lfsr = (lfsr >> 1) | (feedback << 15);
            }
        }
    }

    private int mix() {
        int s = 0;
        for (int i = 0; i < 3; i++) {
            s += output[i] != 0 ? VOLUME[volume[i]] : -VOLUME[volume[i]];
        }
        s += (lfsr & 1) != 0 ? VOLUME[volume[3]] : -VOLUME[volume[3]];
        return s;
    }

    /** Takes up to {@code max} samples (44.1 kHz). */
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

    public int getPeriod(int channel) {
        return period[channel];
    }

    public int getVolume(int channel) {
        return volume[channel];
    }

    public String describe() {
        return String.format("PSG: tone %03X/%X %03X/%X %03X/%X, noise %X/%X", period[0], volume[0], period[1],
                volume[1], period[2], volume[2], noiseControl, volume[3]);
    }
}
