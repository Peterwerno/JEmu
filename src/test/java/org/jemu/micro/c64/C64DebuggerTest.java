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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import org.jemu.micro.mos6502.M6502Debugger;
import org.jemu.micro.mos6502.M6502Symbols;
import org.junit.jupiter.api.Test;

/** The 6502 debugger on the C64: breakpoints, stepping, side-effect-free reading. */
public class C64DebuggerTest {

    /** C000: JSR C010 / NOP / JMP C003 ; C010: INX / INX / RTS */
    private static C64 withProgram() throws IOException {
        C64 c = C64Test.boot();
        int[] code = {0x20, 0x10, 0xC0, 0xEA, 0x4C, 0x03, 0xC0};
        for (int i = 0; i < code.length; i++) {
            c.pokeRam(0xC000 + i, code[i]);
        }
        c.pokeRam(0xC010, 0xE8);
        c.pokeRam(0xC011, 0xE8);
        c.pokeRam(0xC012, 0x60);
        c.getDebugger().pause();
        c.getCpu().setPC(0xC000);
        c.getCpu().setP(c.getCpu().getP() | 0x04);       // no interrupts in between
        c.getCpu().setX(0);
        return c;
    }

    @Test
    public void breakpointStopsTheMachine() throws IOException {
        C64 c = C64Test.boot();
        M6502Debugger d = c.getDebugger();
        int[] hit = {-1};
        d.setBreakListener(pc -> hit[0] = pc);
        d.toggleBreakpoint(0xFFD2);                       // CHROUT
        c.type("PRINT 1\n");
        for (int i = 0; i < 60 && !d.isPaused(); i++) {
            c.runFrame();
        }
        assertTrue(d.isPaused());
        assertEquals(0xFFD2, c.getCpu().getPC());
        assertEquals(0xFFD2, hit[0]);
        long cycles = c.getCycles();
        c.runFrame();
        assertEquals(cycles, c.getCycles(), "nothing runs while paused");
        // a single step goes on, Run does not stop at the same breakpoint again at once
        c.stepInstruction();
        assertTrue(c.getCpu().getPC() != 0xFFD2);
        d.clearBreakpoints();
        d.resume();
        C64Test.frames(c, 20);
        assertFalse(d.isPaused());
        assertTrue(c.getScreenText().contains(" 1 "), c.getScreenText());
    }

    @Test
    public void stepOverRunsTheSubroutine() throws IOException {
        C64 c = withProgram();
        M6502Debugger d = c.getDebugger();
        assertTrue(d.stepOver(c.peek(0xC000)));          // JSR: runs
        c.runFrame();
        assertTrue(d.isPaused());
        assertEquals(0xC003, c.getCpu().getPC());
        assertEquals(2, c.getCpu().getX());
        assertFalse(d.stepOver(c.peek(0xC003)));         // NOP: a single step is up to the caller
    }

    @Test
    public void stepOutReturnsToTheCaller() throws IOException {
        C64 c = withProgram();
        M6502Debugger d = c.getDebugger();
        c.stepInstruction();                               // JSR
        assertEquals(0xC010, c.getCpu().getPC());
        c.stepInstruction();                               // INX
        d.stepOut();
        c.runFrame();
        assertTrue(d.isPaused());
        assertEquals(0xC003, c.getCpu().getPC());
        assertEquals(2, c.getCpu().getX());
    }

    @Test
    public void runToAddress() throws IOException {
        C64 c = withProgram();
        c.getDebugger().runTo(0xC012);
        c.runFrame();
        assertTrue(c.getDebugger().isPaused());
        assertEquals(0xC012, c.getCpu().getPC());
    }

    /** Looking at the CIA's interrupt register must not acknowledge the interrupt. */
    @Test
    public void peekHasNoSideEffects() throws IOException {
        C64 c = C64Test.boot();
        c.getDebugger().pause();
        c.getCia2().write(0x4, 5);
        c.getCia2().write(0x5, 0);
        c.getCia2().write(0xE, 0x19);                    // one-shot, start
        for (int i = 0; i < 20; i++) {
            c.getCia2().tick();
        }
        assertEquals(0x01, c.peek(0xDD0D) & 0x01);
        assertEquals(0x01, c.peek(0xDD0D) & 0x01, "still set after looking");
        assertEquals(0x01, c.read(0xDD0D) & 0x01);
        assertEquals(0x00, c.read(0xDD0D) & 0x01, "a real read clears it");
        assertTrue(c.getDebugState().contains("Raster line"));
        assertTrue(c.getMemoryMap().startsWith("0000 RAM  A000 BASIC"), c.getMemoryMap());
    }

    @Test
    public void symbols() {
        M6502Symbols c64 = M6502Symbols.resource("/mos6502/c64.sym");
        assertEquals("CHROUT", c64.name(0xFFD2));
        assertEquals(0xD020, c64.address("extcol"));
        assertTrue(c64.note(0xFFD2).contains("character"));
        M6502Symbols kim = M6502Symbols.resource("/mos6502/kim1.sym");
        assertEquals(0x1C4F, kim.address("START"));
        assertEquals("SCAND", kim.name(0x1F19));
        assertEquals("POINTL", kim.name(0xFA));
    }
}
