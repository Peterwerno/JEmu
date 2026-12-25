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

/**
 * The colours of the 2C02, computed from its video signal rather than taken
 * from a table: the PPU makes a square wave between two voltage levels whose
 * phase (one of 12) is the hue and whose levels give the brightness. Each
 * colour is "sampled" over the 12 phases of a colour cycle and decoded as
 * YIQ, like a television would. The three emphasis bits darken the signal
 * during part of the cycle. The voltage levels are the measured ones of the
 * NTSC 2C02 (NESdev wiki, "NTSC video").
 */
public final class NesPalette {

    private static final double[] LOW = {0.350, 0.518, 0.962, 1.550};
    private static final double[] HIGH = {1.094, 1.506, 1.962, 1.962};
    private static final double BLACK = 0.518;
    private static final double WHITE = 1.962;
    private static final double ATTENUATION = 0.746;
    /** A little more colour than the plain decoding gives, as television sets were set up. */
    private static final double SATURATION = 1.3;

    /** 512 colours: index = emphasis (3 bits) * 64 + colour. */
    private static final int[] RGB = build();

    private NesPalette() {
    }

    /** The RGB value of a palette entry (0-63) with the emphasis bits of PPUMASK (0-7). */
    public static int rgb(int colour, int emphasis) {
        return RGB[(emphasis & 7) << 6 | (colour & 0x3F)];
    }

    /** All 512 colours. */
    public static int[] table() {
        return RGB.clone();
    }

    private static boolean inColourPhase(int hue, int phase) {
        return (hue + phase) % 12 < 6;
    }

    private static int[] build() {
        int[] out = new int[512];
        for (int emphasis = 0; emphasis < 8; emphasis++) {
            for (int colour = 0; colour < 64; colour++) {
                int hue = colour & 0x0F;
                int level = (colour >> 4) & 3;
                if (hue >= 0x0E) {
                    level = 1;                          // columns E and F are black
                }
                double y = 0;
                double i = 0;
                double q = 0;
                for (int phase = 0; phase < 12; phase++) {
                    double v;
                    if (hue == 0x0D) {
                        v = LOW[level];
                    } else if (hue == 0x00) {
                        v = HIGH[level];
                    } else if (hue >= 0x0E) {
                        v = BLACK;
                    } else {
                        v = inColourPhase(hue, phase) ? HIGH[level] : LOW[level];
                    }
                    if (hue < 0x0E && ((emphasis & 1) != 0 && inColourPhase(0x0C, phase)
                            || (emphasis & 2) != 0 && inColourPhase(0x04, phase)
                            || (emphasis & 4) != 0 && inColourPhase(0x08, phase))) {
                        v *= ATTENUATION;
                    }
                    v = (v - BLACK) / (WHITE - BLACK);
                    double angle = Math.PI * (phase + 4.0) / 6.0;
                    y += v;
                    i += v * Math.cos(angle);
                    q += v * Math.sin(angle);
                }
                y /= 12;
                i *= SATURATION / 12;
                q *= SATURATION / 12;
                double r = y + 0.956 * i + 0.621 * q;
                double g = y - 0.272 * i - 0.647 * q;
                double b = y - 1.106 * i + 1.703 * q;
                out[emphasis << 6 | colour] = 0xFF000000 | channel(r) << 16 | channel(g) << 8 | channel(b);
            }
        }
        return out;
    }

    private static int channel(double v) {
        double c = Math.max(0, Math.min(1, v));
        return (int) Math.round(Math.pow(c, 1 / 1.1) * 255);
    }
}
