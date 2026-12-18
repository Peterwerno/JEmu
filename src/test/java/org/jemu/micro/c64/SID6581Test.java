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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Tests of the SID without a machine around it. */
public class SID6581Test {

    private static void ticks(SID6581 sid, int n) {
        for (int i = 0; i < n; i++) {
            sid.tick();
        }
    }

    /** Attack 0: one step every 9 cycles, 255 steps to the top. */
    @Test
    public void attackRate() {
        SID6581 sid = new SID6581(C64.CLOCK);
        sid.write(0x13, 0x00);              // voice 3: attack 0, decay 0
        sid.write(0x14, 0xF0);              // sustain 15
        sid.write(0x12, 0x01);              // gate
        ticks(sid, 9 * 254);
        assertTrue(sid.read(0x1C) >= 253 && sid.read(0x1C) < 255, "ENV3 " + sid.read(0x1C));
        ticks(sid, 30);
        assertEquals(255, sid.read(0x1C));
        ticks(sid, 10_000);
        assertEquals(255, sid.read(0x1C), "sustain 15 holds the top");
    }

    /** Decay to the sustain level, release to zero, then it stays there. */
    @Test
    public void decayAndRelease() {
        SID6581 sid = new SID6581(C64.CLOCK);
        sid.write(0x13, 0x00);
        sid.write(0x14, 0x80);              // sustain 8 = 0x88, release 0
        sid.write(0x12, 0x01);
        ticks(sid, 200_000);
        assertEquals(0x88, sid.read(0x1C));
        sid.write(0x12, 0x00);              // gate off
        ticks(sid, 200_000);
        assertEquals(0, sid.read(0x1C));
        ticks(sid, 200_000);
        assertEquals(0, sid.read(0x1C));
    }

    /** OSC3 follows the sawtooth: the upper 8 bits of the accumulator. */
    @Test
    public void osc3Sawtooth() {
        SID6581 sid = new SID6581(C64.CLOCK);
        sid.write(0x0E, 0x00);
        sid.write(0x0F, 0x10);              // frequency 0x1000: +1 in OSC3 every 16 cycles
        sid.write(0x12, 0x20);              // sawtooth, no gate
        int a = sid.read(0x1B);
        ticks(sid, 16 * 10);
        assertEquals((a + 10) & 0xFF, sid.read(0x1B));
        sid.write(0x12, 0x28);              // test bit: oscillator stops at 0
        ticks(sid, 100);
        assertEquals(0, sid.read(0x1B));
    }

    /** Noise as a random generator, as many games use it (voice 3, frequency FFFF). */
    @Test
    public void noise() {
        SID6581 sid = new SID6581(C64.CLOCK);
        sid.write(0x0E, 0xFF);
        sid.write(0x0F, 0xFF);
        sid.write(0x12, 0x80);
        int[] seen = new int[256];
        int different = 0;
        for (int i = 0; i < 1000; i++) {
            ticks(sid, 37);
            if (seen[sid.read(0x1B)]++ == 0) {
                different++;
            }
        }
        assertTrue(different > 150, "many different values: " + different);
    }

    /** A 440 Hz triangle: about 880 zero crossings per second in the output. */
    @Test
    public void toneFrequency() {
        SID6581 sid = new SID6581(C64.CLOCK);
        int freq = (int) Math.round(440.0 * (1 << 24) / C64.CLOCK);
        sid.write(0x00, freq & 0xFF);
        sid.write(0x01, freq >> 8);
        sid.write(0x05, 0x00);
        sid.write(0x06, 0xF0);
        sid.write(0x18, 0x0F);              // volume 15
        sid.write(0x04, 0x11);              // triangle, gate
        ticks(sid, C64.CLOCK / 10);         // attack
        short[] buf = new short[SID6581.SAMPLE_RATE];
        sid.readSamples(buf, buf.length);
        ticks(sid, C64.CLOCK);
        int n = sid.readSamples(buf, buf.length);
        assertTrue(Math.abs(n - SID6581.SAMPLE_RATE) < 3, "samples per second: " + n);
        long mean = 0;
        int max = 0;
        for (int i = 0; i < n; i++) {
            mean += buf[i];
        }
        mean /= n;
        int crossings = 0;
        for (int i = 1; i < n; i++) {
            max = Math.max(max, Math.abs(buf[i] - (int) mean));
            if ((buf[i - 1] < mean) != (buf[i] < mean)) {
                crossings++;
            }
        }
        assertTrue(Math.abs(crossings - 880) <= 4, "zero crossings: " + crossings);
        assertTrue(max > 5000, "loud enough: " + max);
    }

    /** Volume 0: silence, whatever the voices do; the filter keeps lows of a noise. */
    @Test
    public void volumeAndFilter() {
        SID6581 sid = new SID6581(C64.CLOCK);
        sid.write(0x01, 0x40);
        sid.write(0x06, 0xF0);
        sid.write(0x04, 0x81);              // noise, gate
        sid.write(0x18, 0x00);
        ticks(sid, C64.CLOCK / 10);
        short[] buf = new short[8000];
        int n = sid.readSamples(buf, buf.length);
        int first = buf[n - 1];
        for (int i = n / 2; i < n; i++) {
            assertEquals(first, buf[i], "silent at volume 0");
        }
        sid.write(0x18, 0x0F);
        ticks(sid, C64.CLOCK / 10);
        n = sid.readSamples(buf, buf.length);
        double open = roughness(buf, n);
        sid.write(0x15, 0x00);
        sid.write(0x16, 0x08);              // low cutoff
        sid.write(0x17, 0x01);              // voice 1 through the filter
        sid.write(0x18, 0x1F);              // low pass, volume 15
        ticks(sid, C64.CLOCK / 10);
        n = sid.readSamples(buf, buf.length);
        double filtered = roughness(buf, n);
        assertTrue(filtered < open / 4, "low pass smooths the noise: " + open + " -> " + filtered);
        assertTrue(open > 0);
    }

    /** Mean absolute difference between neighbouring samples. */
    private static double roughness(short[] b, int n) {
        double sum = 0;
        for (int i = n / 2 + 1; i < n; i++) {
            sum += Math.abs(b[i] - b[i - 1]);
        }
        return sum / (n / 2);
    }
}
