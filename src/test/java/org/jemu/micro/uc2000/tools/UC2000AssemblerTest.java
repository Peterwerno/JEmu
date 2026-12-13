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

import java.io.IOException;
import java.io.InputStream;

import org.jemu.micro.SyntaxErrorException;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link UC2000Disassembler} and {@link UC2000Assembler}.
 */
class UC2000AssemblerTest {

    private static int asm(String line, int pc) {
        try {
            return UC2000Assembler.assemble(line, pc);
        }
        catch (SyntaxErrorException ex) {
            throw new AssertionError(line + ": " + ex.getMessage(), ex);
        }
    }

    private static boolean rejected(String line, int pc) {
        try {
            UC2000Assembler.assemble(line, pc);
            return false;
        }
        catch (SyntaxErrorException ex) {
            return true;
        }
    }

    @Test
    void everyOpcodeSurvivesDisassemblyAndAssembly() {
        for (int pc : new int[] {0x000, 0x5A3, 0xC10, 0xFFE}) {
            for (int op = 0; op < 0x10000; op++) {
                String text = UC2000Disassembler.disassemble(op, pc);
                assertEquals(text, UC2000Disassembler.disassemble(asm(text, pc), pc),
                        String.format("opcode %04X at %03X", op, pc));
            }
        }
    }

    @Test
    void applicationCodeIsReassembledExactly() throws IOException {
        // the jump table and the first instructions of Space Invaders, assembled by axasm
        byte[] image;
        try (InputStream in = UC2000AssemblerTest.class.getResourceAsStream("/invaders.bin")) {
            image = in.readAllBytes();
        }
        for (int i = 0; i < 64; i += 2) {
            int op = ((image[i] & 0xFF) << 8) | (image[i + 1] & 0xFF);
            int pc = 0xC00 + i / 2;
            assertEquals(op, asm(UC2000Disassembler.disassemble(op, pc), pc), String.format("word %03X", pc));
        }
    }

    @Test
    void axasmStyleInput() {
        assertEquals("ldi RA2, 0x7", UC2000Disassembler.disassemble(asm("ldi ra2, 7", 0xC20), 0xC20));
        assertEquals(asm("inc RC4, RC6", 0), asm("inc RC4, RC6 % 8", 0));
        assertEquals(asm("inc RC4, RC6", 0), asm("inc rc4, 6", 0));
        assertEquals(asm("btjr RA0, 1, 0xC24", 0xC20), asm("btjr RA0, 1, +3", 0xC20));
        assertEquals(asm("jmp 0xC22", 0xC20), asm("jmp $+2", 0xC20));
        assertEquals(asm("stli 0x41", 0), asm("stli 'A'", 0));
        assertEquals(asm("outi SR15, 4", 0), asm("outi SR15, 0b0100", 0));
        assertEquals(asm("plai 0x43", 0), asm("plai 0x40+3", 0));
        assertEquals(asm("lcrb 3", 0), asm("lcrb B3", 0));
        assertEquals(asm("cpi RA1, 15", 0), asm("cpi RA1, 0x0F ; comment", 0));
        assertEquals(asm("psai 0x7FF", 0), asm("psai $7FF", 0));
        assertEquals(0xACFE, asm("call 0xCFE", 0xC4B));
    }

    @Test
    void invalidInputIsRejected() {
        assertTrue(rejected("nop", 0), "unknown instruction");
        assertTrue(rejected("ldi RA2", 0), "missing operand");
        assertTrue(rejected("ldi RA2, 16", 0), "immediate too large");
        assertTrue(rejected("ldi RE2, 1", 0), "no such register");
        assertTrue(rejected("inc RC4, RD6", 0), "last register in another group");
        assertTrue(rejected("jz 0x800", 0xC00), "conditional jump to another 1K page");
        assertTrue(rejected("btjr RA0, 1, 0xC00", 0xC20), "relative jump backwards");
        assertTrue(rejected("btjr RA0, 1, 0xC50", 0xC20), "relative jump too far");
        assertTrue(rejected("", 0), "empty line");
    }
}
