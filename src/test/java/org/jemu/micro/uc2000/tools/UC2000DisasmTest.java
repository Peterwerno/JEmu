/*
 * Copyright (C) 2026 Peter Werno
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
package org.jemu.micro.uc2000.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;

import org.junit.jupiter.api.Test;

/**
 * Tests for the disassembler {@link UC2000Disasm} and the symbol files.
 */
class UC2000DisasmTest {

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = UC2000DisasmTest.class.getResourceAsStream(name)) {
            return in == null ? null : in.readAllBytes();
        }
    }

    @Test
    void applicationsAreDisassembledToIdenticalSources() throws IOException {
        String[] apps = {"invaders", "connect4", "mines", "ships", "mastermind", "lights", "frog", "hangman", "echo", "reversi", "snake", "blackjack", "backgammon", "breakout", "kniffel", "flappy", "dino", "hanoi", "racer",
                         "tetris", "race", "card", "hit", "amida", "sched", "platformer", "facepack", "graphicmode"};
        int found = 0;
        for (String app : apps) {
            byte[] image = resource("/" + app + ".bin");
            if (image == null) {
                continue;
            }
            found++;
            UC2000Disasm.Result r = UC2000Disasm.disassemble(image, null, app);
            assertTrue(r.isIdentical(), app + " does not assemble back to the same bytes");
            assertTrue(r.getSource().contains("entry: start"), app);
        }
        assertTrue(found >= 9, "applications found: " + found);
    }

    @Test
    void firmwareIsDisassembledToAnIdenticalSource() throws IOException {
        byte[] rom = resource("/UC2000.rom");
        assumeTrue(rom != null, "UC2000.rom not available - skipping");
        UC2000Symbols symbols = UC2000Symbols.firmware();
        assertEquals("[]", symbols.getProblems().toString());
        UC2000Disasm.Result r = UC2000Disasm.disassemble(rom, symbols, "UC2000.rom");
        assertTrue(r.isIdentical(), "the firmware source does not assemble back to the ROM");
        String s = r.getSource();
        assertTrue(s.contains("\nTIME_TICK:\n"), "named routine");
        assertTrue(s.contains("call TIME_TICK"), "calls use the names");
        assertTrue(s.contains("##undef OS_PRINT0"), "predefined names are freed for the labels");
        assertTrue(r.getUnreached() < 100, "unreached: " + r.getUnreached());
    }

    @Test
    void symbolFileFormat() {
        UC2000Symbols s = UC2000Symbols.parse(
                "# comment\n"
              + "0x142  TICK   ; one second\n"
              + "    ; block line 1\n"
              + "    ; block line 2\n"
              + "0x190  -      ; only a comment\n"
              + "0x9C0..0x9C3  data  TEXT\n"
              + "0x2000 WRONG\n"
              + "0x300  9bad\n");
        assertEquals("TICK", s.getNames().get(0x142));
        assertEquals("one second", s.getComments().get(0x142));
        assertEquals(2, s.getBlocks().get(0x142).size());
        assertEquals(null, s.getNames().get(0x190));
        assertEquals("only a comment", s.getComments().get(0x190));
        assertTrue(s.isData(0x9C2));
        assertTrue(!s.isData(0x9C4));
        assertEquals(2, s.getProblems().size());
        assertEquals((Object)0x142, s.getAddresses().get("TICK"));
    }

    @Test
    void dataRangesAndNamesAppearInTheSource() {
        byte[] image = {(byte)0xCC, 0x02, 0x41, 0x42, (byte)0xB0, 0x00};    // jmp 0xC02, data, ret
        UC2000Symbols s = UC2000Symbols.parse("0xC01 data TEXT ; two characters\n0xC02 DONE\n");
        UC2000Disasm.Result r = UC2000Disasm.disassemble(image, s, "t");
        assertTrue(r.isIdentical());
        assertTrue(r.getSource().contains("jmp DONE"), r.getSource());
        assertTrue(r.getSource().contains("dw 0x4142"), r.getSource());
        assertEquals(1, r.getDataWords());
    }
}
