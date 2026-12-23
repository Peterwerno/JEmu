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
package org.jemu.micro.z80.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.jemu.micro.asm.AsmResult;
import org.junit.jupiter.api.Test;

public class Z80AsmTest {

    private static List<int[]> allInstructions() {
        List<int[]> out = new ArrayList<>();
        for (int op = 0; op < 256; op++) {
            if (op != 0xCB && op != 0xDD && op != 0xED && op != 0xFD) {
                out.add(new int[] {op, 0x34, 0x12, 0x56});
            }
            out.add(new int[] {0xCB, op, 0, 0});
            out.add(new int[] {0xED, op, 0x34, 0x12});
            for (int prefix : new int[] {0xDD, 0xFD}) {
                if (op != 0xCB) {
                    out.add(new int[] {prefix, op, 0xF0, 0x12});
                }
                out.add(new int[] {prefix, 0xCB, 0x05, op});
            }
        }
        return out;
    }

    /** Every instruction the disassembler knows assembles back to bytes that disassemble the same. */
    @Test
    public void everyInstructionRoundTrips() {
        int documented = 0;
        for (int[] code : allInstructions()) {
            int[] mem = new int[0x10000];
            System.arraycopy(code, 0, mem, 0x8000, code.length);
            Z80Disasm.Decoded d = Z80Disasm.decode(a -> mem[a], 0x8000);
            if (d.template().equals("NOP") && code[0] != 0) {
                continue;
            }
            String text = Z80Disasm.disassemble(a -> mem[a], 0x8000);
            byte[] bytes = Z80Asm.assembleInstruction(text, 0x8000, n -> -1);
            if (!d.undocumented()) {
                assertEquals(d.length(), bytes.length, text);
            }
            int[] back = new int[0x10000];
            for (int i = 0; i < bytes.length; i++) {
                back[0x8000 + i] = bytes[i] & 0xFF;
            }
            assertEquals(text, Z80Disasm.disassemble(a -> back[a], 0x8000), "round trip of " + text);
            if (!d.undocumented()) {
                documented++;
                for (int i = 0; i < bytes.length; i++) {
                    assertEquals(code[i], bytes[i] & 0xFF, text + " byte " + i);
                }
            }
        }
        assertTrue(documented > 690, "documented instructions: " + documented);
    }

    @Test
    public void program() {
        AsmResult r = Z80Asm.assemble("""
                        ORG  8000H
                START:  LD   HL,MSG
                LOOP:   LD   A,(HL)
                        OR   A
                        RET  Z
                        RST  10H
                        INC  HL
                        JR   LOOP
                        LD   (IX+5),A
                        LD   B,(IY-2)
                        LD   (IX+1),7
                        EX   AF,AF'    ; the apostrophe is no quote
                        DJNZ $
                        SET  3,(HL)
                        BIT  7,A
                        IM   1
                        IN   A,(0FEH)
                        OUT  (C),A
                        JP   (IX)
                        LD   SP,(STACK)
                COUNT   SET  2
                MSG:    DEFM "Hi!",13,0
                STACK:  DEFW 0
                        END  START
                """, "z");
        assertTrue(r.isOk(), r.describeProblems());
        int[] want = {0x21, 0x27, 0x80, 0x7E, 0xB7, 0xC8, 0xD7, 0x23, 0x18, 0xF9,
            0xDD, 0x77, 0x05, 0xFD, 0x46, 0xFE, 0xDD, 0x36, 0x01, 0x07, 0x08, 0x10, 0xFE,
            0xCB, 0xDE, 0xCB, 0x7F, 0xED, 0x56, 0xDB, 0xFE, 0xED, 0x79, 0xDD, 0xE9, 0xED, 0x7B, 0x2C, 0x80};
        for (int i = 0; i < want.length; i++) {
            assertEquals(want[i], r.get(0x8000 + i), String.format("byte %04X", 0x8000 + i));
        }
        assertEquals('H', r.get(0x8027));
        assertEquals(2, (int) r.getLabels().get("COUNT"));
        assertEquals(0x8000, r.getEntry());
    }

    @Test
    public void errors() {
        AsmResult r = Z80Asm.assemble("""
                        LD   A,(IX+200)
                        JR   FAR
                        LD   HL,A
                        FOO
                        DS   1000
                FAR:    NOP
                """, "e");
        assertFalse(r.isOk());
        assertEquals(4, r.getErrors().size(), r.describeProblems());
        assertTrue(r.getErrors().get(0).text().contains("displacement"));
        assertTrue(r.getErrors().get(1).text().contains("too far"));
    }

    @Test
    public void lineAssemblerWithNames() {
        byte[] b = Z80Asm.assembleInstruction("call CLS", 0x8000, n -> n.equals("CLS") ? 0x0D6B : -1);
        assertEquals(3, b.length);
        assertEquals(0xCD, b[0] & 0xFF);
        assertEquals(0x6B, b[1] & 0xFF);
        assertEquals(0x0D, b[2] & 0xFF);
        b = Z80Asm.assembleInstruction("jr 8010h", 0x8000, n -> -1);
        assertEquals(0x0E, b[1] & 0xFF);
    }
}
