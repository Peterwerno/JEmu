/*
 * Copyright (C) 2021, 2026 peter.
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
package org.jemu.micro.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class CpuDebuggerTest {

    private int pc;
    private int sp;
    private final CpuDebugger d = new CpuDebugger(() -> pc, () -> sp);

    @Test
    public void breakpointsAndRunTo() {
        assertFalse(d.check(0x100));
        d.toggleBreakpoint(0x105);
        assertFalse(d.check(0x104));
        assertTrue(d.check(0x105));
        assertTrue(d.isPaused());
        pc = 0x105;
        d.resume();
        assertFalse(d.check(0x105), "the breakpoint at the PC does not stop at once");
        assertTrue(d.check(0x105), "but the next time");
        d.toggleBreakpoint(0x105);
        pc = 0x200;
        d.runTo(0x210);
        assertFalse(d.check(0x205));
        assertTrue(d.check(0x210));
        assertFalse(d.isBreakpoint(0x210), "run to leaves no breakpoint");
    }

    @Test
    public void stepOverAndOut() {
        pc = 0x300;
        d.pause();
        d.stepOver(3);                       // CALL at 300
        assertFalse(d.check(0x1000));
        assertTrue(d.check(0x303));
        // step out: stops once the stack pointer is above where it was
        sp = 0x0000;                         // stack at the top of memory: wraps
        pc = 0x1000;
        d.stepOut();
        sp = 0xFFFE;                         // a PUSH inside
        assertFalse(d.check(0x1001));
        sp = 0x0000;                         // POP
        assertFalse(d.check(0x1002));
        sp = 0x0002;                         // RET
        assertTrue(d.check(0x0303));
        assertEquals(0x0002, sp);
    }
}
