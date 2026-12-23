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
package org.jemu.micro.altair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.jemu.micro.asm.AsmResult;
import org.jemu.micro.i8080.tools.I8080Asm;
import org.junit.jupiter.api.Test;

public class Altair8800Test {

    private final Altair8800 m = new Altair8800();
    private final StringBuilder terminal = new StringBuilder();

    {
        m.setOutput(ch -> terminal.append((char) ch));
        m.powerOn();
    }

    private void load(String example) throws IOException {
        try (InputStream in = Altair8800Test.class.getResourceAsStream("/altair-examples/" + example)) {
            AsmResult r = I8080Asm.assemble(new String(in.readAllBytes(), StandardCharsets.ISO_8859_1), example);
            assertTrue(r.isOk(), r.describeProblems());
            m.load(r.getStart(), r.getBytes());
            m.setAddress(r.getEntry());
        }
    }

    private void seconds(double s) {
        m.run((long) (s * Altair8800.CLOCK));
    }

    /** Toggles the program in with the switches, as in 1975: a loop that counts on the data lamps. */
    @Test
    public void frontPanel() {
        int[] program = {0x3C, 0xD3, 0xFF, 0xC3, 0x00, 0x00};   // INR A / OUT 0FFH / JMP 0
        m.setSwitches(0);
        m.examine();
        m.setSwitches(program[0]);
        m.deposit();
        for (int i = 1; i < program.length; i++) {
            m.setSwitches(program[i]);
            m.depositNext();
        }
        for (int i = 0; i < program.length; i++) {
            assertEquals(program[i], m.peek(i));
        }
        m.setSwitches(0);
        m.examine();
        float[] lamps = m.lamps();
        for (int i = 0; i < 16; i++) {
            assertEquals(0f, lamps[i]);                        // address 0
        }
        assertEquals(1f, lamps[16 + 2]);                        // data 3CH
        assertEquals(1f, lamps[16 + 3]);
        assertEquals(0f, lamps[16 + 0]);
        assertEquals(1f, lamps[24 + Altair8800.Status.M1.ordinal()]);
        assertEquals(1f, lamps[24 + 10]);                       // WAIT

        m.singleStep();
        assertEquals(1, m.getCpu().getA());
        assertEquals(1, m.getCpu().getPC());
        m.examineNext();
        assertEquals(2, m.getCpu().getPC());

        m.examine();                                            // back to 0
        m.run();
        seconds(0.01);
        lamps = m.lamps();
        assertEquals(0f, lamps[24 + 10]);                       // WAIT off while running
        assertTrue(lamps[24 + Altair8800.Status.OUT.ordinal()] > 0.1f);
        m.stop();

        // protected memory cannot be changed
        m.setSwitches(0x0000);
        m.examine();
        m.protect(true);
        m.setSwitches(0x55);
        m.deposit();
        assertEquals(0x3C, m.peek(0));
        m.protect(false);
        m.deposit();
        assertEquals(0x55, m.peek(0));
    }

    @Test
    public void bitHunt() throws IOException {
        load("killbit.asm");
        m.run();
        seconds(0.1);
        float[] lamps = m.lamps();
        assertTrue(lamps[15] > 0.3f, "A15 lit: " + lamps[15]);
        for (int i = 8; i < 15; i++) {
            assertTrue(lamps[i] < 0.05f, "A" + i + " dark");
        }
        // wait until the bit is on A13, then flip sense switch 13
        while (m.getCpu().getD() != 0x20) {
            seconds(0.01);
        }
        m.setSwitches(1 << 13);
        while (m.getCpu().getD() != 0xFF) {                     // it is gone: the panel flashes
            seconds(0.01);
            assertTrue(m.getCpu().getD() == 0x20 || m.getCpu().getD() == 0xFF || m.getCpu().getD() == 0,
                    "D = " + m.getCpu().getD());
        }
    }

    @Test
    public void hello() throws IOException {
        load("hello.asm");
        m.run();
        seconds(0.1);
        assertTrue(terminal.toString().contains("HELLO FROM THE ALTAIR 8800!"), terminal.toString());
        terminal.setLength(0);
        m.type("abc\r");
        seconds(0.1);
        assertEquals("ABC\r\n", terminal.toString());
    }

    @Test
    public void guessTheNumber() throws IOException {
        load("guess.asm");
        m.run();
        seconds(0.1);
        m.type(" ");
        seconds(0.1);
        assertTrue(terminal.toString().contains("FROM 1 TO 100"), terminal.toString());
        int lo = 1;
        int hi = 100;
        for (int tries = 1; tries <= 7; tries++) {
            int guess = (lo + hi) / 2;
            terminal.setLength(0);
            m.type(guess + "\r");
            seconds(0.2);
            String answer = terminal.toString();
            if (answer.contains("RIGHT! YOU NEEDED " + tries + " TRIES")) {
                return;
            }
            if (answer.contains("TOO BIG")) {
                hi = guess - 1;
            } else {
                assertTrue(answer.contains("TOO SMALL"), answer);
                lo = guess + 1;
            }
        }
        throw new AssertionError("not found in 7 tries");
    }

    /** The debugger stops at a label, steps over a call and out of a subroutine. */
    @Test
    public void debugger() throws IOException {
        String src;
        try (InputStream in = Altair8800Test.class.getResourceAsStream("/altair-examples/hello.asm")) {
            src = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
        AsmResult r = I8080Asm.assemble(src, "hello.asm");
        assertTrue(r.isOk(), r.describeProblems());
        assertTrue(r.getAddressLabels().containsKey("GETCH"));
        assertTrue(!r.getAddressLabels().containsKey("SIOST"), "EQU constants are no address labels");
        load("hello.asm");
        int getch = r.getLabels().get("GETCH");
        int putch = r.getLabels().get("PUTCH");
        m.getDebugger().toggleBreakpoint(putch);
        m.run();
        seconds(0.1);
        assertTrue(m.getDebugger().isPaused());
        assertEquals(putch, m.getCpu().getPC());
        m.debugStep();                                      // PUSH PSW
        assertEquals(putch + 1, m.getCpu().getPC());
        m.getDebugger().clearBreakpoints();
        m.getDebugger().stepOut();
        seconds(0.01);
        assertTrue(m.getDebugger().isPaused(), "stopped after PUTCH returned");
        int pc = m.getCpu().getPC();
        assertEquals(0xCD, m.peek(pc - 3), String.format("behind the CALL PUTCH: %04X", pc));
        assertEquals(putch, m.peek(pc - 2) | (m.peek(pc - 1) << 8));
        m.getDebugger().toggleBreakpoint(getch);
        m.getDebugger().resume();
        seconds(0.1);
        assertEquals(getch, m.getCpu().getPC());
    }
}
