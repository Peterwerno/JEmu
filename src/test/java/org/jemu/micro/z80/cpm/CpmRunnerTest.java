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
package org.jemu.micro.z80.cpm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class CpmRunnerTest {

    /** Reads a line (BDOS 10) and prints it again (BDOS 9). */
    private static final byte[] ECHO_LINE = bytes(
            0x11, 0x20, 0x01,       // LD DE,0120h
            0x0E, 0x0A,             // LD C,10
            0xCD, 0x05, 0x00,       // CALL 5
            0x21, 0x21, 0x01,       // LD HL,0121h
            0x5E,                   // LD E,(HL)
            0x16, 0x00,             // LD D,0
            0x19,                   // ADD HL,DE
            0x23,                   // INC HL
            0x36, '$',              // LD (HL),'$'
            0x11, 0x22, 0x01,       // LD DE,0122h
            0x0E, 0x09,             // LD C,9
            0xCD, 0x05, 0x00,       // CALL 5
            0xC3, 0x00, 0x00,       // JP 0
            0x00, 0x00, 0x00,
            0x10);                  // 0120h: buffer for 16 characters

    private static byte[] bytes(int... values) {
        byte[] b = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            b[i] = (byte) values[i];
        }
        return b;
    }

    @Test
    public void lineInputWaitsForReturn() throws Exception {
        StringBuilder out = new StringBuilder();
        CpmRunner runner = new CpmRunner(ECHO_LINE, out);
        runner.setBlockingInput(true);
        assertFalse(runner.run(1_000_000));
        assertTrue(runner.isWaitingForInput());

        runner.type("Hx\bi");
        assertFalse(runner.run(1_000_000));
        assertTrue(runner.isWaitingForInput());
        assertEquals("Hx\b \bi", out.toString());

        runner.type("\r");
        assertTrue(runner.run(1_000_000));
        assertEquals("Hx\b \bi\r\nHi", out.toString());
    }

    @Test
    public void withoutBlockingTheInputEndsAtOnce() throws Exception {
        StringBuilder out = new StringBuilder();
        CpmRunner runner = new CpmRunner(ECHO_LINE, out);
        runner.type("ok\r");
        assertTrue(runner.run(1_000_000));
        assertEquals("ok\r\nok", out.toString());
    }
}
