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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;

import org.jemu.micro.busicom.Busicom141PF.PrintedLine;
import org.jemu.micro.busicom.Busicom141PF.Rounding;
import org.junit.jupiter.api.Test;

/**
 * The original Busicom 141-PF program on the emulated 4004: calculations
 * typed on the keyboard, checked on the printed paper.
 */
public class Busicom141PFTest {

    private final Busicom141PF calc;

    public Busicom141PFTest() throws IOException {
        this.calc = new Busicom141PF();
        this.calc.runSeconds(0.5);
    }

    /** Types the keys and waits until the printer is done. */
    private void type(String keys) {
        this.calc.type(keys);
        this.calc.runSeconds(2.5);
    }

    /** The printed lines (number and symbols, e.g. "46.00 ◇"), empty lines left out. */
    private List<String> printed() {
        return this.calc.getPaper().stream()
                .filter(l -> !l.number().isEmpty() || !l.symbols().isEmpty())
                .map(l -> (l.number() + " " + l.symbols()).trim())
                .toList();
    }

    private String last() {
        List<String> p = printed();
        return p.get(p.size() - 1);
    }

    @Test
    void theRomIsTheOriginalProgram() throws Exception {
        byte[] rom = Busicom141PF.loadRom();
        assertEquals(1280, rom.length);
        assertEquals(0xF0, rom[0] & 0xFF, "CLB at 000");
        assertEquals(0x11, rom[1] & 0xFF, "JCN TZ (wait for the drum)");
        // MD5 of busicom-141pf.bin, extracted from the 4004.com listing (release 1.0.1)
        byte[] md5 = java.security.MessageDigest.getInstance("MD5").digest(rom);
        assertEquals("c23862e28d76bb6b3246089861e787df", java.util.HexFormat.of().formatHex(md5));
    }

    @Test
    void addingPrintsTheItemsAndTheSubtotal() {
        type("12+");
        type("34+");
        type("#");
        assertEquals(List.of("12.00 +", "34.00 +", "46.00 ◇"), printed());
    }

    @Test
    void multiplyAndDivide() {
        type("24*");
        type("3=");
        assertEquals("72 *", last());
        type("100/");
        type("7=");
        assertEquals("14.28571428571 *", last(), "floating point: 14 digits");
    }

    @Test
    void negativeNumbersArePrintedInRed() {
        type("5-");
        type("8-");
        type("#");
        PrintedLine total = this.calc.lastLine();
        assertEquals("13.00", total.number());
        assertTrue(total.isRed(), "red ribbon");
        assertTrue(this.calc.isMinusLamp());
        assertTrue(!this.calc.getPaper().get(0).isRed(), "5 - is printed in black");
    }

    @Test
    void squareRoot() {
        type("2Q");
        assertEquals("1.4142135623730 √", last());
    }

    @Test
    void memory() {
        type("123M");
        assertTrue(this.calc.isMemoryLamp());
        type("23m");
        type("R");
        assertEquals("100.00 R M", last());
    }

    @Test
    void digitPointAndRoundingSwitches() {
        this.calc.setDigitPoint(3);
        this.calc.setRounding(Rounding.ROUND);
        type("2/");
        type("3=");
        assertEquals("0.667 ^ *", last(), "rounded up: ^");
        this.calc.setRounding(Rounding.TRUNCATE);
        type("2/");
        type("3=");
        assertEquals("0.666 *", last());
    }

    @Test
    void overflowAndDivisionByZero() {
        type("99999999999999*");
        type("99=");
        assertEquals("...............", last());
        assertTrue(this.calc.isOverflowLamp());
        type("1");                      // blocked: only C and CE work after an overflow
        type("C");
        assertTrue(!this.calc.isOverflowLamp());
        type("5/");
        type("0=");
        assertEquals("...............", last());
    }

    @Test
    void theDrumKeepsTurningWithTheCpu() {
        // 13 rows of 28 ms: the TEST pin toggles 26 times in 364 ms
        int changes = 0;
        boolean test = this.calc.getCpu().getTestPin();
        long end = this.calc.getCycles() + Busicom141PF.DRUM_ROWS * Busicom141PF.SECTOR_CYCLES;
        while (this.calc.getCycles() < end) {
            this.calc.runCycles(1);
            if (this.calc.getCpu().getTestPin() != test) {
                test = !test;
                changes++;
            }
        }
        assertEquals(26, changes, "sector signal edges per drum turn");
    }

    @Test
    void breakpointsAndStepping() {
        this.calc.toggleBreakpoint(0x294);              // digit entry
        this.calc.pressKey(Busicom141PF.Key.D7);
        this.calc.runSeconds(0.5);
        assertTrue(this.calc.isPaused(), "the breakpoint stops the calculator");
        assertEquals(0x294, this.calc.getCpu().getPC());
        long cycles = this.calc.getCycles();
        this.calc.runSeconds(1);
        assertEquals(cycles, this.calc.getCycles(), "nothing runs while paused");
        this.calc.step();
        assertEquals(0x295, this.calc.getCpu().getPC());
        this.calc.releaseKey(Busicom141PF.Key.D7);
        this.calc.toggleBreakpoint(0x294);
        this.calc.runTo(0x000);                         // back in the main loop
        this.calc.runSeconds(1);
        assertTrue(this.calc.isPaused());
        assertEquals(0x000, this.calc.getCpu().getPC());
        // step over a JMS (main loop: JMS $0B0 at 0x003)
        this.calc.step();
        while (this.calc.getCpu().getPC() != 0x003) {   // JCN TZ waits for the drum
            this.calc.step();
        }
        assertTrue(this.calc.stepOver(), "JMS");
        this.calc.runSeconds(0.2);
        assertEquals(0x005, this.calc.getCpu().getPC());
        this.calc.resume();
        this.calc.runSeconds(2.5);
        type("=");
        assertEquals("7 =", printed().get(0), "the 7 went into WR");
    }
}
