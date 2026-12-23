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
package org.jemu.micro.i8080.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import org.jemu.micro.asm.AsmResult;

public class I8080AsmTest {

    @Test
    public void everyOpcodeRoundTrips() {
        for (int op = 0; op < 256; op++) {
            if (I8080Disasm.isUndocumented(op)) {
                continue;
            }
            int[] mem = {op, 0x34, 0x12};
            String text = I8080Disasm.disassemble(a -> mem[a % 3], 0);
            AsmResult r = I8080Asm.assemble("  " + text, "t");
            assertTrue(r.isOk(), text + ": " + r.describeProblems());
            int len = I8080Disasm.length(op);
            assertEquals(len, r.getBytes().length, text);
            for (int i = 0; i < len; i++) {
                assertEquals(mem[i], r.getBytes()[i] & 0xFF, text);
            }
        }
    }

    @Test
    public void program() {
        String src = """
                        ORG  100H
                START:  LXI  SP,STACK    ; set the stack
                LOOP    MVI  A,'*'
                        OUT  11H
                        CALL SUB1
                        JNZ  LOOP
                        JMP  0
                SUB1:   DCR  B
                        RET
                COUNT   EQU  10
                MSG:    DB   'It''s',0DH,0AH,0,COUNT*2
                TABLE:  DW   START, LOOP+3
                BUF:    DS   16
                STACK   EQU  $+100H
                X       =    HIGH STACK
                        END  START
                """;
        AsmResult r = I8080Asm.assemble(src, "p");
        assertTrue(r.isOk(), r.describeProblems());
        assertEquals(0x100, r.getStart());
        assertEquals(0x100, r.getEntry());
        assertEquals(0x103, (int) r.getLabels().get("LOOP"));
        int msg = (int) r.getLabels().get("MSG");
        assertEquals('I', r.get(msg));
        assertEquals('\'', r.get(msg + 2));
        assertEquals(20, r.get(msg + 7));
        int table = (int) r.getLabels().get("TABLE");
        assertEquals(0x00, r.get(table));
        assertEquals(0x01, r.get(table + 1));
        assertEquals(0x06, r.get(table + 2));
        assertEquals((int) r.getLabels().get("BUF") + 16 + 0x100, (int) r.getLabels().get("STACK"));
        assertEquals((int) r.getLabels().get("STACK") >> 8, (int) r.getLabels().get("X"));
        assertEquals(0x31, r.get(0x100));            // LXI SP
        assertTrue(r.toIntelHex().endsWith(":00010001FE" + System.lineSeparator()));
    }

    @Test
    public void numbersAndOperators() {
        AsmResult r = I8080Asm.assemble("""
                 DB 0FFH, $7F, 0x10, 1010B, 17Q, 12D, 'A'+1
                 DB 7 MOD 3, 1 SHL 4, 0F0H AND 3CH, 1 OR 2, NOT 0 AND 0FFH, LOW 1234H, (2+3)*4
                """, "n");
        assertTrue(r.isOk(), r.describeProblems());
        int[] want = {0xFF, 0x7F, 0x10, 10, 15, 12, 'B', 1, 16, 0x30, 3, 0xFF, 0x34, 20};
        for (int i = 0; i < want.length; i++) {
            assertEquals(want[i], r.get(i), "byte " + i);
        }
    }

    @Test
    public void errors() {
        AsmResult r = I8080Asm.assemble("""
                  MOV A
                  FOO B
                  JMP NOWHERE
                  MOV M,M
                  PUSH SP
                """, "e");
        assertFalse(r.isOk());
        assertEquals(5, r.getErrors().size(), r.describeProblems());
        assertEquals(1, r.getErrors().get(0).line());
        assertEquals(3, r.getErrors().get(2).line());
    }

    @Test
    public void disassembler() {
        int[] mem = {0xCD, 0x00, 0x01, 0x3E, 0xF0, 0xCB, 0x00, 0x00};
        assertEquals("CALL START", I8080Disasm.disassemble(a -> mem[a], 0, w -> w == 0x100 ? "START" : null));
        assertEquals("MVI A,0F0H", I8080Disasm.disassemble(a -> mem[a], 3));
        assertEquals("*JMP 0000H", I8080Disasm.disassemble(a -> mem[a], 5));
    }

    @Test
    public void lineAssembler() {
        byte[] b = I8080Asm.assembleInstruction("call print", 0x100, n -> n.equals("PRINT") ? 0x1234 : -1);
        assertEquals(3, b.length);
        assertEquals(0xCD, b[0] & 0xFF);
        assertEquals(0x34, b[1] & 0xFF);
        assertEquals(0x12, b[2] & 0xFF);
        try {
            I8080Asm.assembleInstruction("mov a", 0, n -> -1);
            throw new AssertionError("no error");
        } catch (IllegalArgumentException ex) {
            assertTrue(ex.getMessage().contains("MOV takes 2 operands"), ex.getMessage());
        }
    }
}
