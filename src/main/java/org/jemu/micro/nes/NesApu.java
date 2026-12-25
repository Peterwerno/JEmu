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
package org.jemu.micro.nes;

import java.util.function.IntUnaryOperator;

/**
 * The sound part of the 2A03: two pulse channels, a triangle, noise and the
 * delta modulation channel (DMC), with the frame counter that clocks the
 * envelopes, sweeps and length counters, and its interrupt. Clocked once per
 * CPU cycle; the channels are mixed with the non-linear formulas of the
 * real DAC and resampled to 44.1 kHz.
 */
public final class NesApu {

    public static final int SAMPLE_RATE = 44_100;

    private static final int[] LENGTHS = {
        10, 254, 20, 2, 40, 4, 80, 6, 160, 8, 60, 10, 14, 12, 26, 14,
        12, 16, 24, 18, 48, 20, 96, 22, 192, 24, 72, 26, 16, 28, 32, 30};
    private static final int[][] DUTY = {
        {0, 1, 0, 0, 0, 0, 0, 0}, {0, 1, 1, 0, 0, 0, 0, 0}, {0, 1, 1, 1, 1, 0, 0, 0}, {1, 0, 0, 1, 1, 1, 1, 1}};
    private static final int[] TRIANGLE = {
        15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15};
    private static final int[] NOISE_NTSC = {4, 8, 16, 32, 64, 96, 128, 160, 202, 254, 380, 508, 762, 1016, 2034, 4068};
    private static final int[] NOISE_PAL = {4, 8, 14, 30, 60, 88, 118, 148, 188, 236, 354, 472, 708, 944, 1890, 3778};
    private static final int[] DMC_NTSC = {428, 380, 340, 320, 286, 254, 226, 214, 190, 160, 142, 128, 106, 84, 72, 54};
    private static final int[] DMC_PAL = {398, 354, 316, 298, 276, 236, 210, 198, 176, 148, 132, 118, 98, 78, 66, 50};
    private static final float[] PULSE_MIX = new float[31];
    private static final float[] TND_MIX = new float[203];

    static {
        for (int i = 1; i < PULSE_MIX.length; i++) {
            PULSE_MIX[i] = (float) (95.52 / (8128.0 / i + 100));
        }
        for (int i = 1; i < TND_MIX.length; i++) {
            TND_MIX[i] = (float) (163.67 / (24329.0 / i + 100));
        }
    }

    /** Reads memory for the DMC; the machine stalls the CPU for it. */
    private IntUnaryOperator dmcMemory = a -> 0;
    private Runnable dmcStall = () -> { };

    private boolean pal;
    private final Pulse pulse1 = new Pulse(true);
    private final Pulse pulse2 = new Pulse(false);
    private final Triangle triangle = new Triangle();
    private final Noise noise = new Noise();
    private final Dmc dmc = new Dmc();

    // frame counter
    private boolean fiveStep;
    private boolean irqInhibit;
    private boolean frameIrq;
    private long frameCycle;
    private int resetDelay = -1;
    private boolean resetFiveStep;
    private long cycles;

    // output
    private final double clock;
    private double sampleTime;
    private double sampleSum;
    private int sampleCount;
    private double hpIn;
    private double hpOut;
    private double hp2In;
    private double hp2Out;
    private double lp;
    private final short[] ring = new short[65536];
    private int ringWrite;
    private int ringRead;

    public NesApu(double cpuClock, boolean pal) {
        this.clock = cpuClock;
        this.pal = pal;
        reset(true);
    }

    public void setDmcMemory(IntUnaryOperator memory, Runnable stall) {
        this.dmcMemory = memory;
        this.dmcStall = stall;
    }

    public void reset(boolean power) {
        if (power) {
            pulse1.reset();
            pulse2.reset();
            triangle.reset();
            noise.reset();
            dmc.reset();
            fiveStep = false;
            irqInhibit = false;
        }
        writeStatus(0);
        frameIrq = false;
        dmc.irq = false;
        frameCycle = 0;
        resetDelay = -1;
        // as if $4017 had been written (with its last value) shortly before the first instruction
        resetFiveStep = fiveStep;
        resetDelay = 4;
    }

    // ------------------------------------------------------------------ registers

    public void write(int address, int value) {
        switch (address) {
            case 0x4000, 0x4001, 0x4002, 0x4003 -> pulse1.write(address & 3, value);
            case 0x4004, 0x4005, 0x4006, 0x4007 -> pulse2.write(address & 3, value);
            case 0x4008 -> {
                triangle.control = (value & 0x80) != 0;
                triangle.reload = value & 0x7F;
            }
            case 0x400A -> triangle.period = (triangle.period & 0x700) | value;
            case 0x400B -> {
                triangle.period = (triangle.period & 0xFF) | (value & 7) << 8;
                if (triangle.enabled) {
                    triangle.length = LENGTHS[value >> 3];
                }
                triangle.reloadFlag = true;
            }
            case 0x400C -> {
                noise.halt = (value & 0x20) != 0;
                noise.env.loop = noise.halt;
                noise.env.constant = (value & 0x10) != 0;
                noise.env.volume = value & 0x0F;
            }
            case 0x400E -> {
                noise.mode = (value & 0x80) != 0;
                noise.period = (pal ? NOISE_PAL : NOISE_NTSC)[value & 0x0F];
            }
            case 0x400F -> {
                if (noise.enabled) {
                    noise.length = LENGTHS[value >> 3];
                }
                noise.env.start = true;
            }
            case 0x4010 -> {
                dmc.irqEnabled = (value & 0x80) != 0;
                dmc.loop = (value & 0x40) != 0;
                dmc.period = (pal ? DMC_PAL : DMC_NTSC)[value & 0x0F];
                if (!dmc.irqEnabled) {
                    dmc.irq = false;
                }
            }
            case 0x4011 -> dmc.output = value & 0x7F;
            case 0x4012 -> dmc.address = 0xC000 | value << 6;
            case 0x4013 -> dmc.sampleLength = (value << 4) + 1;
            case 0x4015 -> writeStatus(value);
            case 0x4017 -> {
                resetFiveStep = (value & 0x80) != 0;
                irqInhibit = (value & 0x40) != 0;
                if (irqInhibit) {
                    frameIrq = false;
                }
                resetDelay = (cycles & 1) == 0 ? 2 : 3;
            }
            default -> {
            }
        }
    }

    private void writeStatus(int value) {
        pulse1.setEnabled((value & 1) != 0);
        pulse2.setEnabled((value & 2) != 0);
        triangle.enabled = (value & 4) != 0;
        if (!triangle.enabled) {
            triangle.length = 0;
        }
        noise.enabled = (value & 8) != 0;
        if (!noise.enabled) {
            noise.length = 0;
        }
        dmc.irq = false;
        if ((value & 0x10) == 0) {
            dmc.remaining = 0;
        } else if (dmc.remaining == 0) {
            dmc.restart();
        }
    }

    /** $4015: lengths running, frame and DMC interrupts; reading clears the frame interrupt. */
    public int readStatus() {
        int value = peekStatus();
        frameIrq = false;
        return value;
    }

    public int peekStatus() {
        int value = 0;
        if (pulse1.length > 0) {
            value |= 1;
        }
        if (pulse2.length > 0) {
            value |= 2;
        }
        if (triangle.length > 0) {
            value |= 4;
        }
        if (noise.length > 0) {
            value |= 8;
        }
        if (dmc.remaining > 0) {
            value |= 0x10;
        }
        if (frameIrq) {
            value |= 0x40;
        }
        if (dmc.irq) {
            value |= 0x80;
        }
        return value;
    }

    public boolean irq() {
        return frameIrq || dmc.irq;
    }

    // ------------------------------------------------------------------ running

    /** One CPU cycle. */
    public void tick() {
        cycles++;
        frameCounter();
        triangle.clock();
        if ((cycles & 1) == 0) {
            pulse1.clock();
            pulse2.clock();
            noise.clock();
        }
        dmc.clock();
        output();
    }

    private void frameCounter() {
        if (resetDelay >= 0 && --resetDelay < 0) {
            fiveStep = resetFiveStep;
            frameCycle = 0;
            if (fiveStep) {
                quarterFrame();
                halfFrame();
            }
            return;
        }
        frameCycle++;
        // NTSC steps (in CPU cycles after the reset of the counter); PAL is a little slower
        int s1 = pal ? 8313 : 7457;
        int s2 = pal ? 16627 : 14913;
        int s3 = pal ? 24939 : 22371;
        int s4 = pal ? 33252 : 29829;
        int s5 = pal ? 41565 : 37281;
        if (frameCycle == s1 || frameCycle == s3) {
            quarterFrame();
        } else if (frameCycle == s2) {
            quarterFrame();
            halfFrame();
        } else if (!fiveStep) {
            if (frameCycle == s4 - 1 || frameCycle == s4 + 1) {
                setFrameIrq();
            } else if (frameCycle == s4) {
                setFrameIrq();
                quarterFrame();
                halfFrame();
            } else if (frameCycle == s4 + 1 + 1) {
                frameCycle = 1;
            }
        } else if (frameCycle == s5) {
            quarterFrame();
            halfFrame();
        } else if (frameCycle == s5 + 2) {
            frameCycle = 1;                             // the 5-step sequence is one cycle longer
        }
    }

    private void setFrameIrq() {
        if (!irqInhibit) {
            frameIrq = true;
        }
    }

    private void quarterFrame() {
        pulse1.env.clock();
        pulse2.env.clock();
        noise.env.clock();
        triangle.clockLinear();
    }

    private void halfFrame() {
        pulse1.clockLength();
        pulse2.clockLength();
        pulse1.clockSweep();
        pulse2.clockSweep();
        if (!triangle.control && triangle.length > 0) {
            triangle.length--;
        }
        if (!noise.halt && noise.length > 0) {
            noise.length--;
        }
    }

    private void output() {
        float p = PULSE_MIX[pulse1.output() + pulse2.output()];
        float tnd = TND_MIX[3 * triangle.output() + 2 * noise.output() + dmc.output];
        sampleSum += p + tnd;
        sampleCount++;
        sampleTime += SAMPLE_RATE;
        if (sampleTime >= clock) {
            sampleTime -= clock;
            double x = sampleSum / sampleCount;
            sampleSum = 0;
            sampleCount = 0;
            // the console's filters: high-pass at 90 Hz and 440 Hz, low-pass at 14 kHz
            hpOut = 0.98727 * (hpOut + x - hpIn);
            hpIn = x;
            hp2Out = 0.93929 * (hp2Out + hpOut - hp2In);
            hp2In = hpOut;
            lp += 0.86 * (hp2Out - lp);
            int s = (int) Math.round(lp * 40000);
            ring[ringWrite] = (short) Math.max(-32768, Math.min(32767, s));
            ringWrite = (ringWrite + 1) & 0xFFFF;
            if (ringWrite == ringRead) {
                ringRead = (ringRead + 1) & 0xFFFF;
            }
        }
    }

    public int readSamples(short[] out, int max) {
        int n = 0;
        while (n < max && ringRead != ringWrite) {
            out[n++] = ring[ringRead];
            ringRead = (ringRead + 1) & 0xFFFF;
        }
        return n;
    }

    // ------------------------------------------------------------------ channels

    private static final class Envelope {
        boolean start;
        boolean loop;
        boolean constant;
        int volume;
        int divider;
        int decay;

        void clock() {
            if (start) {
                start = false;
                decay = 15;
                divider = volume;
            } else if (divider == 0) {
                divider = volume;
                if (decay > 0) {
                    decay--;
                } else if (loop) {
                    decay = 15;
                }
            } else {
                divider--;
            }
        }

        int level() {
            return constant ? volume : decay;
        }
    }

    private static final class Pulse {
        final boolean first;
        final Envelope env = new Envelope();
        boolean enabled;
        int duty;
        int step;
        int period;
        int timer;
        int length;
        boolean halt;
        boolean sweepEnabled;
        int sweepPeriod;
        boolean sweepNegate;
        int sweepShift;
        int sweepDivider;
        boolean sweepReload;

        Pulse(boolean first) {
            this.first = first;
        }

        void reset() {
            enabled = false;
            length = 0;
            period = 0;
            duty = 0;
            step = 0;
        }

        void setEnabled(boolean on) {
            enabled = on;
            if (!on) {
                length = 0;
            }
        }

        void write(int reg, int value) {
            switch (reg) {
                case 0 -> {
                    duty = value >> 6;
                    halt = (value & 0x20) != 0;
                    env.loop = halt;
                    env.constant = (value & 0x10) != 0;
                    env.volume = value & 0x0F;
                }
                case 1 -> {
                    sweepEnabled = (value & 0x80) != 0;
                    sweepPeriod = (value >> 4) & 7;
                    sweepNegate = (value & 8) != 0;
                    sweepShift = value & 7;
                    sweepReload = true;
                }
                case 2 -> period = (period & 0x700) | value;
                default -> {
                    period = (period & 0xFF) | (value & 7) << 8;
                    if (enabled) {
                        length = LENGTHS[value >> 3];
                    }
                    step = 0;
                    env.start = true;
                }
            }
        }

        void clock() {
            if (timer == 0) {
                timer = period;
                step = (step - 1) & 7;
            } else {
                timer--;
            }
        }

        int target() {
            int change = period >> sweepShift;
            if (sweepNegate) {
                return period - change - (first ? 1 : 0);
            }
            return period + change;
        }

        boolean muted() {
            return period < 8 || target() > 0x7FF;
        }

        void clockSweep() {
            if (sweepDivider == 0 && sweepEnabled && sweepShift > 0 && !muted()) {
                period = Math.max(0, target());
            }
            if (sweepDivider == 0 || sweepReload) {
                sweepDivider = sweepPeriod;
                sweepReload = false;
            } else {
                sweepDivider--;
            }
        }

        void clockLength() {
            if (!halt && length > 0) {
                length--;
            }
        }

        int output() {
            if (length == 0 || muted() || DUTY[duty][step] == 0) {
                return 0;
            }
            return env.level();
        }
    }

    private static final class Triangle {
        boolean enabled;
        boolean control;
        int reload;
        boolean reloadFlag;
        int linear;
        int length;
        int period;
        int timer;
        int step;

        void reset() {
            enabled = false;
            length = 0;
            linear = 0;
            step = 0;
            period = 0;
        }

        void clock() {
            if (timer == 0) {
                timer = period;
                if (length > 0 && linear > 0 && period >= 2) {
                    step = (step + 1) & 31;             // periods below 2 are ultrasonic: hold
                }
            } else {
                timer--;
            }
        }

        void clockLinear() {
            if (reloadFlag) {
                linear = reload;
            } else if (linear > 0) {
                linear--;
            }
            if (!control) {
                reloadFlag = false;
            }
        }

        int output() {
            return TRIANGLE[step];
        }
    }

    private static final class Noise {
        final Envelope env = new Envelope();
        boolean enabled;
        boolean halt;
        boolean mode;
        int period = 4;
        int timer;
        int length;
        int shift = 1;

        void reset() {
            enabled = false;
            length = 0;
            shift = 1;
        }

        void clock() {
            if (timer == 0) {
                timer = period / 2 - 1;
                int bit = (shift & 1) ^ ((shift >> (mode ? 6 : 1)) & 1);
                shift = (shift >> 1) | (bit << 14);
            } else {
                timer--;
            }
        }

        int output() {
            if (length == 0 || (shift & 1) != 0) {
                return 0;
            }
            return env.level();
        }
    }

    private final class Dmc {
        boolean irqEnabled;
        boolean loop;
        boolean irq;
        int period = 428;
        int timer;
        int output;
        int address = 0xC000;
        int sampleLength = 1;
        int current;
        int remaining;
        int buffer;
        boolean bufferFull;
        int shift;
        int bits = 8;
        boolean silent = true;

        void reset() {
            irq = false;
            remaining = 0;
            output = 0;
            bufferFull = false;
            bits = 8;
            silent = true;
            period = pal ? DMC_PAL[0] : DMC_NTSC[0];
        }

        void restart() {
            current = address;
            remaining = sampleLength;
        }

        void clock() {
            if (!bufferFull && remaining > 0) {
                fetch();
            }
            if (timer > 0) {
                timer--;
                return;
            }
            timer = period - 1;
            if (!silent) {
                if ((shift & 1) != 0) {
                    if (output <= 125) {
                        output += 2;
                    }
                } else if (output >= 2) {
                    output -= 2;
                }
            }
            shift >>= 1;
            if (--bits == 0) {
                bits = 8;
                if (bufferFull) {
                    silent = false;
                    shift = buffer;
                    bufferFull = false;
                } else {
                    silent = true;
                }
            }
        }

        void fetch() {
            dmcStall.run();
            buffer = dmcMemory.applyAsInt(current);
            bufferFull = true;
            current = current == 0xFFFF ? 0x8000 : current + 1;
            if (--remaining == 0) {
                if (loop) {
                    restart();
                } else if (irqEnabled) {
                    irq = true;
                }
            }
        }
    }

    public String describe() {
        return String.format("APU: pulse 1 period %d vol %d len %d, pulse 2 period %d vol %d len %d%n"
                + "  triangle period %d len %d lin %d, noise period %d %s len %d, DMC %s level %d left %d%n"
                + "  frame counter %s step %d%s%s",
                pulse1.period, pulse1.env.level(), pulse1.length, pulse2.period, pulse2.env.level(), pulse2.length,
                triangle.period, triangle.length, triangle.linear, noise.period, noise.mode ? "short" : "long",
                noise.length, dmc.remaining > 0 ? "playing" : "idle", dmc.output, dmc.remaining,
                fiveStep ? "5-step" : "4-step", frameCycle, irqInhibit ? ", IRQ off" : "", frameIrq ? ", IRQ!" : "");
    }

    public int getPeriod(int channel) {
        return switch (channel) {
            case 0 -> pulse1.period;
            case 1 -> pulse2.period;
            case 2 -> triangle.period;
            default -> noise.period;
        };
    }
}
