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

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The two chip models: combined waveforms, filter curve, digis. */
public class SIDModelTest {

    private static void near(double expected, double actual, double delta) {
        assertTrue(Math.abs(expected - actual) <= delta, "expected " + expected + " but was " + actual);
    }

    private static SID6581 sid(SID6581.Model model) {
        SID6581 s = new SID6581(C64.CLOCK);
        s.setModel(model);
        return s;
    }

    /** Voice 3 with the waveform; average of OSC3 and share of non-zero values over one period. */
    private static double[] osc3(SID6581 s, int control) {
        s.write(0x0E, 0x00);
        s.write(0x0F, 0x10);                  // 4096 per cycle: a period of 4096 cycles
        s.write(0x10, 0x00);
        s.write(0x11, 0x08);                  // pulse width 50 %
        s.write(0x12, control);
        long sum = 0;
        int nonZero = 0;
        for (int i = 0; i < 4096; i++) {
            s.tick();
            int v = s.read(0x1B);
            sum += v;
            if (v != 0) {
                nonZero++;
            }
        }
        return new double[]{sum / 4096.0, nonZero / 4096.0};
    }

    @Test
    public void singleWaveformsAreTheSameOnBothChips() {
        for (int control : new int[]{0x10, 0x20, 0x40}) {
            double[] a = osc3(sid(SID6581.Model.MOS6581), control);
            double[] b = osc3(sid(SID6581.Model.MOS8580), control);
            near(a[0], b[0], 1e-9);
        }
        double[] saw = osc3(sid(SID6581.Model.MOS6581), 0x20);
        near(127.5, saw[0], 1.0);
    }

    @Test
    public void combinedWaveforms() {
        double[] st6581 = osc3(sid(SID6581.Model.MOS6581), 0x30);
        double[] st8580 = osc3(sid(SID6581.Model.MOS8580), 0x30);
        double[] ps6581 = osc3(sid(SID6581.Model.MOS6581), 0x60);
        double[] ps8580 = osc3(sid(SID6581.Model.MOS8580), 0x60);
        // the 6581's triangle + sawtooth: only short spikes near the top
        assertTrue(st6581[1] < 0.06, "6581 T+S non-zero share " + st6581[1]);
        assertTrue(st8580[1] > 3 * st6581[1], "8580 T+S louder");
        // pulse + sawtooth: never more than the plain AND, much quieter on the 6581
        assertTrue(ps6581[0] < ps8580[0] / 3, ps6581[0] + " vs " + ps8580[0]);
        assertTrue(ps8580[0] <= 96 + 1, "at most the AND: the upper half of the sawtooth, avg 96");
    }

    @Test
    public void filterCurves() {
        SID6581 a = sid(SID6581.Model.MOS6581);
        SID6581 b = sid(SID6581.Model.MOS8580);
        double last = 0;
        for (int fc = 0; fc < 2048; fc += 8) {
            a.write(0x15, fc & 7);
            a.write(0x16, fc >> 3);
            double f = a.cutoffHz();
            assertTrue(f >= last, "rising at " + fc);
            last = f;
        }
        a.write(0x16, 0);
        near(220, a.cutoffHz(), 1);
        a.write(0x16, 0x80);                          // 1024: still low on the 6581
        near(800, a.cutoffHz(), 1);
        b.write(0x16, 0x80);
        near(30 + 1024 * 12_000.0 / 2047, b.cutoffHz(), 1);
        a.write(0x15, 7);
        a.write(0x16, 0xFF);
        near(11_000, a.cutoffHz(), 50);
    }

    /** Full resonance at the highest cutoff: the filter must stay stable. */
    @Test
    public void filterStaysStable() {
        for (SID6581.Model m : SID6581.Model.values()) {
            SID6581 s = sid(m);
            s.write(0x00, 0x00);
            s.write(0x01, 0x40);
            s.write(0x05, 0x00);
            s.write(0x06, 0xF0);
            s.write(0x04, 0x21);                      // sawtooth, gate
            s.write(0x15, 7);
            s.write(0x16, 0xFF);
            s.write(0x17, 0xF1);                      // resonance 15, voice 1 filtered
            s.write(0x18, 0x1F);                      // low pass, volume 15
            short[] buf = new short[4096];
            int max = 0;
            for (int i = 0; i < C64.CLOCK / 2; i++) {
                s.tick();
                if ((i & 1023) == 0) {
                    int n = s.readSamples(buf, buf.length);
                    for (int j = 0; j < n; j++) {
                        max = Math.max(max, Math.abs(buf[j]));
                    }
                }
            }
            assertTrue(max > 1000 && max < 32767, m + ": " + max);
        }
    }

    /** Writing the volume register: a loud click on the 6581, nearly nothing on the 8580. */
    @Test
    public void digisNeedThe6581() {
        double[] swing = new double[2];
        int k = 0;
        for (SID6581.Model m : SID6581.Model.values()) {
            SID6581 s = sid(m);
            short[] buf = new short[8192];
            int min = Integer.MAX_VALUE;
            int max = Integer.MIN_VALUE;
            for (int i = 0; i < 40_000; i++) {
                if (i % 200 == 0) {
                    s.write(0x18, (i / 200) % 2 == 0 ? 0x0F : 0x00);
                }
                s.tick();
            }
            int n = s.readSamples(buf, buf.length);
            for (int j = 10; j < n; j++) {
                min = Math.min(min, buf[j]);
                max = Math.max(max, buf[j]);
            }
            swing[k++] = max - min;
        }
        assertTrue(swing[0] > 2000, "6581: " + swing[0]);
        assertTrue(swing[1] < swing[0] / 8, "8580: " + swing[1]);
    }
}
