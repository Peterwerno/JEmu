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
package org.jemu.micro.kim1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import org.jemu.micro.kim1.KIM1.Key;
import org.junit.jupiter.api.Test;

/**
 * Tests of the KIM-1. The machine tests need the ROMs in
 * src/main/resources/kim1 and are skipped without them.
 */
public class KIM1Test {

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = KIM1Test.class.getResourceAsStream("/kim1/" + name)) {
            return in == null ? null : in.readAllBytes();
        }
    }

    private static KIM1 kim() throws IOException {
        byte[] r002 = resource("6530-002.bin");
        byte[] r003 = resource("6530-003.bin");
        assumeTrue(r002 != null && r003 != null, "no KIM-1 ROMs in src/main/resources/kim1 - skipping");
        KIM1 kim = new KIM1(r002, r003);
        kim.run(200_000);
        return kim;
    }

    /** Presses and releases a key, 60 ms each (the monitor debounces). */
    private static void key(KIM1 kim, Key key) {
        kim.press(key);
        kim.run(60_000);
        kim.release(key);
        kim.run(60_000);
    }

    private static void hex(KIM1 kim, String digits) {
        for (char c : digits.toCharArray()) {
            key(kim, Key.hex(Character.digit(c, 16)));
        }
    }

    @Test
    public void monitorShowsAddressAndData() throws IOException {
        KIM1 kim = kim();
        assertEquals("0000" + String.format("%02X", kim.peek(0)), kim.getDisplayText());
        key(kim, Key.AD);
        hex(kim, "0200");
        key(kim, Key.DA);
        hex(kim, "A9");
        assertEquals("0200A9", kim.getDisplayText());
        key(kim, Key.PLUS);
        assertEquals("020100", kim.getDisplayText());
        assertEquals(0xA9, kim.peek(0x0200));
    }

    @Test
    public void programRunsAndBrkReturnsToTheMonitor() throws IOException {
        KIM1 kim = kim();
        key(kim, Key.AD);
        hex(kim, "0200");
        key(kim, Key.DA);
        hex(kim, "A9");                         // LDA #$42
        for (String b : List.of("42", "85", "10", "00")) {   // STA $10, BRK
            key(kim, Key.PLUS);
            hex(kim, b);
        }
        key(kim, Key.AD);
        hex(kim, "0200");
        key(kim, Key.GO);
        kim.run(200_000);
        assertEquals(0x42, kim.peek(0x0010));
        assertTrue(kim.getDisplayText().startsWith("0206"), kim.getDisplayText()); // PC after BRK
    }

    @Test
    public void stStopsAnEndlessLoop() throws IOException {
        KIM1 kim = kim();
        KIM1Program.load(kim, List.of(new KIM1Program.Block(0x0300, new byte[] {0x4C, 0x00, 0x03})));
        key(kim, Key.AD);
        hex(kim, "0300");
        key(kim, Key.GO);
        kim.run(100_000);
        assertEquals(0x0300, kim.getCpu().getPC() & 0xFFFC);
        assertEquals("      ", kim.getDisplayText());   // the program does not drive the display
        key(kim, Key.ST);
        kim.run(200_000);
        assertEquals("03004C", kim.getDisplayText());
    }

    @Test
    public void singleStep() throws IOException {
        KIM1 kim = kim();
        // INX; INX; INX; BRK
        KIM1Program.load(kim, List.of(new KIM1Program.Block(0x0200, new byte[] {(byte) 0xE8, (byte) 0xE8,
            (byte) 0xE8, 0x00})));
        kim.setSingleStep(true);
        key(kim, Key.AD);
        hex(kim, "0200");
        key(kim, Key.GO);
        kim.run(100_000);
        assertEquals("0201E8", kim.getDisplayText());     // one instruction, then back
        key(kim, Key.GO);
        kim.run(100_000);
        assertEquals("0202E8", kim.getDisplayText());
        assertEquals(2, kim.peek(0x00F5));                // X as saved by the monitor
    }

    @Test
    public void paperTapeRoundTrip() throws IOException {
        KIM1 kim = kim();
        for (int i = 0; i < 40; i++) {
            kim.poke(0x0200 + i, i * 7);
        }
        String tape = KIM1Program.toPaperTape(kim, 0x0200, 0x0227);
        assertTrue(tape.startsWith(";180200"), tape);
        List<KIM1Program.Block> blocks = KIM1Program.parsePaperTape(tape);
        assertEquals(2, blocks.size());
        assertEquals(0x0218, blocks.get(1).address());
        assertEquals((byte) (24 * 7), blocks.get(1).data()[0]);
    }

    @Test
    public void timer() {
        long[] clock = {0};
        MOS6530 riot = new MOS6530(new byte[1024], () -> clock[0]);
        riot.writeIo(0x05, 0x10);                         // 16 x 8 cycles, no interrupt
        clock[0] = 8 * 3 + 2;
        assertEquals(0x0D, riot.readIo(0x06));
        assertFalse(riot.isFlagSet());
        clock[0] = 8 * 17;
        assertTrue(riot.isFlagSet());
        assertEquals(0x80, riot.readIo(0x07));
        clock[0] = 8 * 17 + 5;
        assertEquals(0xFF - 5, riot.readIo(0x06));        // after zero: 1 per cycle
        assertFalse(riot.isFlagSet());                    // reading the timer cleared the flag
        riot.writeIo(0x0C, 0x02);                         // with interrupt
        clock[0] += 3;
        assertTrue(riot.isIrq());
    }

    @Test
    public void intelHex() {
        List<KIM1Program.Block> blocks = KIM1Program.parseIntelHex(":0302000000E8E82B\n:00000001FF\n");
        assertEquals(0x0200, blocks.get(0).address());
        assertEquals(3, blocks.get(0).data().length);
    }

    /** The example HELLO 6502 scrolls its message: H E L L O 0 (O) 6 5 0 2. */
    @Test
    public void helloExampleScrolls() throws IOException {
        byte[] tape;
        try (InputStream in = KIM1Test.class.getResourceAsStream("/kim1-examples/hello6502.ptp")) {
            assertTrue(in != null, "example missing");
            tape = in.readAllBytes();
        }
        List<KIM1Program.Block> blocks = KIM1Program.parse(tape, 0x0200);
        assertEquals(0x0200, blocks.get(0).address());
        KIM1 kim = kim();
        KIM1Program.load(kim, blocks);
        kim.poke(0xFA, 0x00);
        kim.poke(0xFB, 0x02);
        key(kim, Key.GO);
        // the message moves one digit about every 0.27 s; collect what the left digit shows
        StringBuilder left = new StringBuilder();
        for (int i = 0; i < 14; i++) {
            kim.run(270_000);
            left.append(KIM1.segmentsToChar(kim.getSegments(0)));
        }
        assertTrue(left.toString().contains("650"), "left digit showed " + left);
        assertTrue(kim.getCpu().getPC() >= 0x0200 && kim.getCpu().getPC() < 0x0246);
        key(kim, Key.ST);
        assertTrue(kim.getCpu().getPC() >= 0x1800, "ST returns to the monitor");
    }

    /** The debugger stops the KIM-1 in the monitor's display routine. */
    @Test
    public void debuggerBreakpoint() throws IOException {
        KIM1 kim = kim();
        kim.getDebugger().toggleBreakpoint(0x1F19);      // SCAND
        kim.run(100_000);
        assertTrue(kim.getDebugger().isPaused());
        assertEquals(0x1F19, kim.getCpu().getPC());
        assertEquals(0, kim.run(100_000), "nothing runs while paused");
        kim.step();
        assertTrue(kim.getCpu().getPC() != 0x1F19);
    }
}
