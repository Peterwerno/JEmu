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
package org.jemu.micro.vectrex;

/**
 * The General Instrument AY-3-8912 sound chip: three square-wave tone
 * generators, a noise generator, an envelope generator and one 8-bit I/O
 * port (on the Vectrex: the buttons of both controllers).
 * <p>
 * {@link #tick()} is called once per clock cycle of the chip. The output is
 * 16-bit mono at {@link #SAMPLE_RATE}, averaged over the cycles of each
 * sample and collected in a ring buffer; other sound (the Vectrex can also
 * play samples through its DAC) is mixed in with {@link #setExtra}.
 */
public class AY38912 {

    public static final int SAMPLE_RATE = 44_100;

    /** Output level of the 16 volume steps (about 3 dB apart, 0 = silent). */
    private static final double[] LEVELS = new double[16];

    static {
        for (int i = 1; i < 16; i++) {
            LEVELS[i] = Math.pow(10, -(15 - i) * 3.0 / 20.0);
        }
    }

    private final int[] regs = new int[16];
    private final int[] toneCount = new int[3];
    private final boolean[] toneOut = new boolean[3];
    private int prescale;
    private int noiseCount;
    private int noiseLfsr = 1;
    private boolean noiseOut;
    private int envCount;
    private int envStep;
    private boolean envHolding;
    private int envDir;
    private int portInput = 0xFF;
    private double extra;

    private final double cyclesPerSample;
    private double sampleClock;
    private double acc;
    private int accN;
    private final short[] ring = new short[65536];
    private int ringWrite;
    private int ringRead;

    public AY38912(int clock) {
        cyclesPerSample = (double) clock / SAMPLE_RATE;
    }

    public void reset() {
        java.util.Arrays.fill(regs, 0);
        regs[7] = 0xFF;
        envStep = 0;
        envHolding = true;
    }

    public void write(int r, int v) {
        r &= 0x0F;
        regs[r] = v & 0xFF;
        if (r == 13) {                     // a new envelope shape restarts the envelope
            envCount = 0;
            envHolding = false;
            envDir = (v & 0x04) != 0 ? 1 : -1;
            envStep = envDir > 0 ? 0 : 15;
        }
    }

    public int read(int r) {
        r &= 0x0F;
        if (r == 14 && (regs[7] & 0x40) == 0) {
            return portInput;
        }
        if (r == 15 && (regs[7] & 0x80) == 0) {
            return 0xFF;
        }
        int[] mask = {0xFF, 0x0F, 0xFF, 0x0F, 0xFF, 0x0F, 0x1F, 0xFF, 0x1F, 0x1F, 0x1F, 0xFF, 0xFF, 0x0F, 0xFF, 0xFF};
        return regs[r] & mask[r];
    }

    /** What the device on the I/O port drives (bits set = high). */
    public void setPortInput(int v) {
        portInput = v & 0xFF;
    }

    /** Another sound source mixed into the output, -1..1. */
    public void setExtra(double v) {
        extra = v;
    }

    /** One clock cycle. */
    public void tick() {
        if (++prescale >= 8) {             // the generators run at clock / 8 (square wave: clock / 16 / period)
            prescale = 0;
            for (int ch = 0; ch < 3; ch++) {
                int period = regs[2 * ch] | ((regs[2 * ch + 1] & 0x0F) << 8);
                if (++toneCount[ch] >= Math.max(1, period)) {
                    toneCount[ch] = 0;
                    toneOut[ch] = !toneOut[ch];
                }
            }
            int np = regs[6] & 0x1F;
            if (++noiseCount >= Math.max(1, np) * 2) {
                noiseCount = 0;
                int bit = (noiseLfsr ^ (noiseLfsr >> 3)) & 1;
                noiseLfsr = (noiseLfsr >> 1) | (bit << 16);
                noiseOut = (noiseLfsr & 1) != 0;
            }
            int ep = regs[11] | (regs[12] << 8);
            if (++envCount >= Math.max(1, ep) * 2) {
                envCount = 0;
                stepEnvelope();
            }
        }
        double sum = 0;
        int mixer = regs[7];
        for (int ch = 0; ch < 3; ch++) {
            boolean tone = (mixer & (1 << ch)) != 0 || toneOut[ch];
            boolean noise = (mixer & (8 << ch)) != 0 || noiseOut;
            if (tone && noise) {
                int vol = regs[8 + ch];
                int level = (vol & 0x10) != 0 ? envStep : vol & 0x0F;
                sum += LEVELS[level];
            }
        }
        acc += sum / 3.0 + extra;
        accN++;
        sampleClock += 1;
        if (sampleClock >= cyclesPerSample) {
            sampleClock -= cyclesPerSample;
            double v = acc / accN;
            acc = 0;
            accN = 0;
            emit(v);
        }
    }

    private void stepEnvelope() {
        if (envHolding) {
            return;
        }
        envStep += envDir;
        if (envStep >= 0 && envStep <= 15) {
            return;
        }
        int shape = regs[13] & 0x0F;
        boolean cont = (shape & 0x08) != 0;
        boolean attack = (shape & 0x04) != 0;
        boolean alt = (shape & 0x02) != 0;
        boolean hold = (shape & 0x01) != 0;
        if (!cont) {
            envStep = 0;
            envHolding = true;
            return;
        }
        if (hold) {
            envStep = attack != alt ? 15 : 0;
            envHolding = true;
            return;
        }
        if (alt) {
            envDir = -envDir;
            envStep = envDir > 0 ? 0 : 15;
        } else {
            envStep = envDir > 0 ? 0 : 15;
        }
    }

    private synchronized void emit(double v) {
        int s = (int) Math.round((v - 0.25) * 30000);
        s = Math.max(-32768, Math.min(32767, s));
        ring[ringWrite] = (short) s;
        ringWrite = (ringWrite + 1) & (ring.length - 1);
        if (ringWrite == ringRead) {
            ringRead = (ringRead + 1) & (ring.length - 1);
        }
    }

    public synchronized int readSamples(short[] buffer, int max) {
        int n = 0;
        while (n < max && ringRead != ringWrite) {
            buffer[n++] = ring[ringRead];
            ringRead = (ringRead + 1) & (ring.length - 1);
        }
        return n;
    }

    public synchronized void clearSamples() {
        ringRead = ringWrite;
    }

    /** A few lines for the debugger. */
    public String describe() {
        StringBuilder sb = new StringBuilder("PSG ");
        for (int i = 0; i < 16; i++) {
            sb.append(String.format("%02X ", regs[i]));
        }
        int mixer = regs[7];
        for (int ch = 0; ch < 3; ch++) {
            int period = regs[2 * ch] | ((regs[2 * ch + 1] & 0x0F) << 8);
            sb.append(String.format("%n    %c: period %4d%s%s  volume %s", 'A' + ch, period,
                    (mixer & (1 << ch)) == 0 ? " tone" : "", (mixer & (8 << ch)) == 0 ? " noise" : "",
                    (regs[8 + ch] & 0x10) != 0 ? "envelope " + envStep : Integer.toString(regs[8 + ch] & 0x0F)));
        }
        return sb.toString();
    }
}
