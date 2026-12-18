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
package org.jemu.micro.c64;

/**
 * The MOS 6581 SID: three voices (oscillator, waveform, envelope), ring
 * modulation and sync, a multimode filter and the master volume.
 * <p>
 * Oscillators and envelopes are clocked every system cycle, as on the
 * chip, so the registers OSC3 and ENV3 read back exactly. The structure
 * follows Dag Lem's reSID: 24-bit phase accumulators, the 23-bit noise
 * shift register, the ADSR rate counter with the period table of the chip
 * (and its "ADSR bug" when the rate is lowered) and the exponential decay.
 * Combined waveforms are approximated by AND; the filter is a two-pole
 * state variable filter computed at the output sample rate.
 * <p>
 * The output is 16-bit mono at {@link #SAMPLE_RATE}, collected in a ring
 * buffer and taken with {@link #readSamples(short[], int)}.
 */
public class SID6581 {

    public static final int SAMPLE_RATE = 44_100;

    /** Rate counter periods for attack (and, with the exponential counter, decay/release). */
    private static final int[] RATE_PERIOD = {
        9, 32, 63, 95, 149, 220, 267, 313, 392, 977, 1954, 3126, 3907, 11720, 19532, 31251};

    private final Voice[] voices = {new Voice(), new Voice(), new Voice()};
    private final int[] regs = new int[32];
    private int busLatch;

    // filter and mixer
    private int filterCutoff;
    private int filterResonance;
    private int filterRouting;
    private int modeVolume;
    private double lp;
    private double bp;

    // output
    private final double cyclesPerSample;
    private double sampleClock;
    private double sumFiltered;
    private double sumDirect;
    private int sumCycles;
    private final short[] ring = new short[65536];
    private int ringWrite;
    private int ringRead;

    public SID6581(int clock) {
        cyclesPerSample = (double) clock / SAMPLE_RATE;
        voices[0].syncSource = voices[2];
        voices[1].syncSource = voices[0];
        voices[2].syncSource = voices[1];
        reset();
    }

    public void reset() {
        java.util.Arrays.fill(regs, 0);
        for (Voice v : voices) {
            v.reset();
        }
        filterCutoff = filterResonance = filterRouting = modeVolume = 0;
        lp = bp = 0;
    }

    // ------------------------------------------------------------------
    // registers
    // ------------------------------------------------------------------

    public void write(int r, int value) {
        r &= 0x1F;
        value &= 0xFF;
        busLatch = value;
        if (r < 21) {
            Voice v = voices[r / 7];
            switch (r % 7) {
                case 0:
                    v.freq = (v.freq & 0xFF00) | value;
                    break;
                case 1:
                    v.freq = (v.freq & 0x00FF) | (value << 8);
                    break;
                case 2:
                    v.pw = (v.pw & 0xF00) | value;
                    break;
                case 3:
                    v.pw = (v.pw & 0x0FF) | ((value & 0x0F) << 8);
                    break;
                case 4:
                    v.writeControl(value);
                    break;
                case 5:
                    v.attack = value >> 4;
                    v.decay = value & 0x0F;
                    v.updateRate();
                    break;
                default:
                    v.sustain = value >> 4;
                    v.release = value & 0x0F;
                    v.updateRate();
                    break;
            }
        } else {
            switch (r) {
                case 0x15:
                    filterCutoff = (filterCutoff & 0x7F8) | (value & 7);
                    break;
                case 0x16:
                    filterCutoff = (filterCutoff & 7) | (value << 3);
                    break;
                case 0x17:
                    filterResonance = value >> 4;
                    filterRouting = value & 0x0F;
                    break;
                case 0x18:
                    modeVolume = value;
                    break;
                default:
                    break;
            }
        }
        regs[r] = value;
    }

    public int read(int r) {
        switch (r & 0x1F) {
            case 0x19:
            case 0x1A:
                return 0xFF;                      // paddles: nothing connected
            case 0x1B:
                return voices[2].output() >> 4;   // OSC3
            case 0x1C:
                return voices[2].envelope;        // ENV3
            default:
                return busLatch;                  // write-only registers
        }
    }

    // ------------------------------------------------------------------
    // clock
    // ------------------------------------------------------------------

    /** One system cycle. */
    public void tick() {
        for (Voice v : voices) {
            v.clockOscillator();
        }
        for (Voice v : voices) {
            v.applySync();
            v.clockEnvelope();
        }
        // mix: voices through the filter or directly to the output
        double filtered = 0;
        double direct = 0;
        for (int i = 0; i < 3; i++) {
            Voice v = voices[i];
            if (v.envelope == 0) {
                continue;                         // silent: nothing to add
            }
            double out = (v.output() - 0x800) * v.envelope / 255.0;
            if ((filterRouting & (1 << i)) != 0) {
                filtered += out;
            } else if (i != 2 || (modeVolume & 0x80) == 0) {
                direct += out;                    // 3 OFF mutes voice 3 unless filtered
            }
        }
        sumFiltered += filtered;
        sumDirect += direct;
        sumCycles++;
        sampleClock += 1;
        if (sampleClock >= cyclesPerSample) {
            sampleClock -= cyclesPerSample;
            produceSample();
        }
    }

    private void produceSample() {
        double in = sumFiltered / sumCycles;
        double dry = sumDirect / sumCycles;
        sumFiltered = sumDirect = 0;
        sumCycles = 0;

        // cutoff: about 30 Hz .. 12 kHz over the 11-bit register
        double fc = 30 + filterCutoff * (12_000.0 / 2047);
        double f = 2 * Math.sin(Math.PI * Math.min(fc, SAMPLE_RATE / 4.0) / SAMPLE_RATE);
        double q = 1.0 / (0.707 + filterResonance * (1.7 / 15));    // damping
        double hp = in - lp - q * bp;
        bp += f * hp;
        lp += f * bp;
        double out = 0;
        if ((modeVolume & 0x10) != 0) {
            out += lp;
        }
        if ((modeVolume & 0x20) != 0) {
            out += bp;
        }
        if ((modeVolume & 0x40) != 0) {
            out += hp;
        }
        // the 6581 has a DC offset at the output: volume changes are audible ("digis")
        double mix = (out + dry + 0x380) * (modeVolume & 0x0F) / 15.0;
        int sample = (int) (mix * 3.2);
        sample = Math.max(-32768, Math.min(32767, sample - 0x380 * 3));
        ring[ringWrite] = (short) sample;
        ringWrite = (ringWrite + 1) & (ring.length - 1);
        if (ringWrite == ringRead) {
            ringRead = (ringRead + 1) & (ring.length - 1);   // nobody listens: drop the oldest
        }
    }

    /** Takes up to max samples from the output buffer; returns their number. */
    public synchronized int readSamples(short[] buffer, int max) {
        int n = 0;
        while (n < max && ringRead != ringWrite) {
            buffer[n++] = ring[ringRead];
            ringRead = (ringRead + 1) & (ring.length - 1);
        }
        return n;
    }

    /** Discards the samples produced so far. */
    public void clearSamples() {
        ringRead = ringWrite;
    }

    public int getEnvelope(int voice) {
        return voices[voice].envelope;
    }

    /** One line per voice and one for filter and volume, for the debugger. */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        String[] waves = {"-", "TRI", "SAW", "TRI+SAW", "PUL", "TRI+PUL", "SAW+PUL", "T+S+P", "NOI"};
        for (int i = 0; i < 3; i++) {
            Voice v = voices[i];
            int w = v.control >> 4;
            sb.append(String.format("  voice %d: freq %04X  pw %03X  %-7s %s%s%s  ADSR %X%X%X%X  envelope %3d%n",
                    i + 1, v.freq, v.pw, w <= 8 ? waves[w] : "NOI+", (v.control & 1) != 0 ? "gate" : "    ",
                    (v.control & 2) != 0 ? " sync" : "", (v.control & 4) != 0 ? " ring" : "",
                    v.attack, v.decay, v.sustain, v.release, v.envelope));
        }
        sb.append(String.format("  filter: cutoff %03X resonance %X routing %X  %s%s%s%s  volume %d",
                filterCutoff, filterResonance, filterRouting,
                (modeVolume & 0x10) != 0 ? "LP " : "", (modeVolume & 0x20) != 0 ? "BP " : "",
                (modeVolume & 0x40) != 0 ? "HP " : "", (modeVolume & 0x80) != 0 ? "3OFF " : "", modeVolume & 0x0F));
        return sb.toString();
    }

    public int peekRegister(int r) {
        return regs[r & 0x1F];
    }

    // ------------------------------------------------------------------
    // a voice
    // ------------------------------------------------------------------

    private static final int ATTACK = 0;
    private static final int DECAY_SUSTAIN = 1;
    private static final int RELEASE = 2;

    private static final class Voice {
        Voice syncSource;

        // oscillator
        int freq;
        int pw;
        int control;
        int accumulator;
        int shift = 0x7FFFF8;
        boolean msbRising;

        // envelope
        int attack;
        int decay;
        int sustain;
        int release;
        int envelope;
        int state = RELEASE;
        int rateCounter;
        int ratePeriod = RATE_PERIOD[0];
        int exponentialCounter;
        int exponentialPeriod = 1;
        boolean holdZero = true;

        void reset() {
            freq = pw = control = accumulator = 0;
            shift = 0x7FFFF8;
            attack = decay = sustain = release = 0;
            envelope = 0;
            state = RELEASE;
            rateCounter = 0;
            ratePeriod = RATE_PERIOD[0];
            exponentialCounter = 0;
            exponentialPeriod = 1;
            holdZero = true;
        }

        void writeControl(int value) {
            boolean gateOld = (control & 0x01) != 0;
            boolean gateNew = (value & 0x01) != 0;
            if (!gateOld && gateNew) {
                state = ATTACK;
                holdZero = false;
            } else if (gateOld && !gateNew) {
                state = RELEASE;
            }
            if ((value & 0x08) != 0) {
                accumulator = 0;                  // test bit
                shift = 0x7FFFF8;
            }
            control = value;
            updateRate();
        }

        void updateRate() {
            ratePeriod = RATE_PERIOD[state == ATTACK ? attack : state == DECAY_SUSTAIN ? decay : release];
        }

        void clockOscillator() {
            if ((control & 0x08) != 0) {
                msbRising = false;
                return;
            }
            int old = accumulator;
            accumulator = (accumulator + freq) & 0xFFFFFF;
            msbRising = (old & 0x800000) == 0 && (accumulator & 0x800000) != 0;
            // the noise shift register is clocked by bit 19
            if ((old & 0x080000) == 0 && (accumulator & 0x080000) != 0) {
                int bit0 = ((shift >> 22) ^ (shift >> 17)) & 1;
                shift = ((shift << 1) & 0x7FFFFF) | bit0;
            }
        }

        /** Hard sync: reset by the oscillator before it when that one's MSB rises. */
        void applySync() {
            if ((control & 0x02) != 0 && syncSource.msbRising) {
                accumulator = 0;
            }
        }

        /** The 12-bit waveform output. */
        int output() {
            int wave = control >> 4;
            if (wave == 0) {
                return 0x800;                     // silent (mid level)
            }
            int out = 0xFFF;
            if ((wave & 1) != 0) {                // triangle
                int m = (control & 0x04) != 0 ? accumulator ^ syncSource.accumulator : accumulator;
                boolean msb = (m & 0x800000) != 0;    // ring modulation flips with voice before
                int t = ((msb ? ~accumulator : accumulator) >> 11) & 0xFFF;
                out &= t;
            }
            if ((wave & 2) != 0) {                // sawtooth
                out &= accumulator >> 12;
            }
            if ((wave & 4) != 0) {                // pulse
                boolean high = (control & 0x08) != 0 || (accumulator >> 12) >= pw;
                out &= high ? 0xFFF : 0;
            }
            if ((wave & 8) != 0) {                // noise
                // bits 22 20 16 13 11 7 4 2 of the shift register
                out &= ((shift & 0x400000) >> 11) | ((shift & 0x100000) >> 10) | ((shift & 0x010000) >> 7)
                        | ((shift & 0x002000) >> 5) | ((shift & 0x000800) >> 4) | ((shift & 0x000080) >> 1)
                        | ((shift & 0x000010) << 1) | ((shift & 0x000004) << 2);
            }
            return out;
        }

        void clockEnvelope() {
            // the 15-bit rate counter; on a missed period it runs through 0x8000 (ADSR bug)
            if ((++rateCounter & 0x8000) != 0) {
                rateCounter = (rateCounter + 1) & 0x7FFF;
            }
            if (rateCounter != ratePeriod) {
                return;
            }
            rateCounter = 0;
            if (state != ATTACK && ++exponentialCounter != exponentialPeriod) {
                return;
            }
            exponentialCounter = 0;
            if (holdZero) {
                return;
            }
            switch (state) {
                case ATTACK:
                    envelope = (envelope + 1) & 0xFF;
                    if (envelope == 0xFF) {
                        state = DECAY_SUSTAIN;
                        ratePeriod = RATE_PERIOD[decay];
                    }
                    break;
                case DECAY_SUSTAIN:
                    if (envelope != sustain * 0x11) {
                        envelope--;
                    }
                    break;
                default:
                    envelope = (envelope - 1) & 0xFF;
                    break;
            }
            switch (envelope) {
                case 0xFF:
                    exponentialPeriod = 1;
                    break;
                case 0x5D:
                    exponentialPeriod = 2;
                    break;
                case 0x36:
                    exponentialPeriod = 4;
                    break;
                case 0x1A:
                    exponentialPeriod = 8;
                    break;
                case 0x0E:
                    exponentialPeriod = 16;
                    break;
                case 0x06:
                    exponentialPeriod = 30;
                    break;
                case 0x00:
                    exponentialPeriod = 1;
                    holdZero = true;
                    break;
                default:
                    break;
            }
        }
    }
}
