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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import org.junit.jupiter.api.Test;

/** The printer's sound follows the hammers and the paper. */
public class PrinterSoundTest {

    private static final long SECOND = (long) Busicom141PF.CYCLES_PER_SECOND;

    private static int peak(PrinterSound s, long untilCycle) {
        s.render(untilCycle);
        short[] buf = new short[1 << 16];
        int peak = 0;
        int n;
        while ((n = s.readSamples(buf, buf.length)) > 0) {
            for (int i = 0; i < n; i++) {
                peak = Math.max(peak, Math.abs(buf[i]));
            }
        }
        return peak;
    }

    @Test
    public void silentWithoutEvents() {
        PrinterSound s = new PrinterSound();
        assertEquals(0, peak(s, SECOND));
        assertTrue(s.isQuiet());
    }

    @Test
    public void moreHammersAreLouder() {
        PrinterSound one = new PrinterSound();
        one.hammers(SECOND / 10, 1);
        PrinterSound all = new PrinterSound();
        all.hammers(SECOND / 10, 18);
        int a = peak(one, SECOND / 5);
        int b = peak(all, SECOND / 5);
        assertTrue(a > 1000, "one hammer " + a);
        assertTrue(b > a * 3 / 2, a + " vs " + b);
        // and then it is quiet again
        assertTrue(peak(all, SECOND) < 1500, "the whirr fades");
        peak(all, 3 * SECOND);
        assertTrue(all.isQuiet());
    }

    @Test
    public void paperFeed() {
        PrinterSound s = new PrinterSound();
        s.feed(SECOND / 10);
        assertFalse(s.isQuiet());
        assertTrue(peak(s, SECOND / 5) > 3000);
    }

    @Test
    public void theCalculatorPrintsAudibly() throws IOException {
        Busicom141PF c = new Busicom141PF();
        PrinterSound s = new PrinterSound();
        c.setPrinterSound(s);
        c.runSeconds(0.5);
        assertEquals(0, peak(s, c.getCycles()));
        c.type("42+");
        int loudest = peak(s, c.getCycles());
        for (int i = 0; i < 15; i++) {          // in steps, as the window does it 50 times a second
            c.runSeconds(0.1);
            loudest = Math.max(loudest, peak(s, c.getCycles()));
        }
        assertTrue(c.toString().contains("42"), c.toString());
        assertTrue(loudest > 3000, "peak " + loudest);
    }
}
