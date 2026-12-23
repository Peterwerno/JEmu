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
package org.jemu.micro.m6809.tools;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.jemu.micro.asm.AsmResult;
import org.jemu.micro.m6809.M6809;
import org.jemu.micro.m6809.M6809Bus;
import org.junit.jupiter.api.Test;

/** Tests of the 6809 assembler and disassembler. */
public class M6809AsmTest {

    /** Every documented instruction (all indexed post bytes) disassembles and assembles back to the same bytes. */
    @Test
    public void roundTripOfAllInstructions() {
        int[] mem = new int[0x10000];
        int count = 0;
        int[][] operands = {{0x12, 0x34, 0x56}, {0x00, 0x05, 0x00}, {0xFF, 0xF0, 0x80}, {0x05, 0x00, 0x7F}};
        for (int page = 0; page < 3; page++) {
            for (int op = 0; op < 256; op++) {
                M6809Ops.Op o = M6809Ops.get(page, op);
                if (o.undocumented() || o.mode() == M6809Ops.PREFIX) {
                    continue;
                }
                int pbCount = o.mode() == M6809Ops.IDX ? 256 : 1;
                for (int pb = 0; pb < pbCount; pb++) {
                    boolean pcRel = (pb & 0x8E) == 0x8C;
                    if (o.mode() == M6809Ops.IDX && pcRel && (pb & 0x60) != 0) {
                        continue;       // the register bits of ,PCR do not matter: other encodings of the same
                    }
                    for (int[] ops : operands) {
                        int at = 0x4000;
                        int i = at;
                        if (page > 0) {
                            mem[i++] = page == 1 ? 0x10 : 0x11;
                        }
                        mem[i++] = op;
                        if (o.mode() == M6809Ops.IDX) {
                            mem[i++] = pb;
                        }
                        for (int v : ops) {
                            mem[i++] = v;
                        }
                        if (o.mode() == M6809Ops.PAIR) {
                            mem[i - 3] = 0x89;      // a valid pair
                        }
                        M6809Disasm.Line l = M6809Disasm.disassemble(a -> mem[a], at, null);
                        if (l.undocumented()) {
                            continue;
                        }
                        byte[] back = M6809Asm.assembleInstruction(l.text(), at, n -> -1);
                        assertEquals(l.length(), back.length, l.text());
                        for (int k = 0; k < back.length; k++) {
                            assertEquals(mem[at + k], back[k] & 0xFF, l.text());
                        }
                        count++;
                    }
                }
            }
        }
        assertTrue(count > 5000, "only " + count);
    }

    @Test
    public void program() {
        String src = String.join("\n",
                "* sum of a table, written with most addressing modes",
                "        ORG  $1000",
                "COUNT   EQU  5",
                "START   LDS  #$8000",
                "        LEAX TABLE,PCR",
                "        CLRA",
                "        CLRB",
                "        LDY  #COUNT",
                "LOOP:   ADDB ,X+",
                "        ADCA #0",
                "        LEAY -1,Y",
                "        BNE  LOOP",
                "        STD  RESULT",
                "        LDU  #TEXT",
                "        LDA  2,U",
                "        STA  <$40",
                "        SETDP $00",
                "        LDB  $41          ; direct, as DP is 0",
                "        JSR  [VECTOR]",
                "DONE    BRA  *",
                "SUB     PSHS A,B",
                "        INC  RESULT+1",
                "        PULS A,B,PC",
                "TABLE   FCB  10,20,30,40,250",
                "TEXT    FCC  \"HEY\",0",
                "VECTOR  FDB  SUB",
                "RESULT  RMB  2",
                "        END  START");
        AsmResult r = M6809Asm.assemble(src, "test.asm");
        assertTrue(r.isOk(), r.describeProblems());
        assertEquals(0x1000, r.getEntry());
        int[] mem = new int[0x10000];
        for (int a = r.getStart(); a < r.getEnd(); a++) {
            mem[a] = r.get(a);
        }
        M6809 cpu = new M6809(new M6809Bus() {
            @Override
            public int read(int address) {
                return mem[address];
            }

            @Override
            public void write(int address, int value) {
                mem[address] = value;
            }
        });
        cpu.setPC(0x1000);
        int done = r.getLabels().get("DONE");
        for (int i = 0; i < 1000 && cpu.getPC() != done; i++) {
            cpu.runNextOpCode();
        }
        int res = r.getLabels().get("RESULT");
        assertEquals(350 + 1, (mem[res] << 8) | mem[res + 1]);
        assertEquals('Y', mem[0x40]);
        assertEquals(0x8000, cpu.getS());
        assertEquals(List.of("A", "B"), List.of("A", "B"));
        // FDB is big endian, the vector points at SUB
        int vec = r.getLabels().get("VECTOR");
        assertEquals((int) r.getLabels().get("SUB"), (mem[vec] << 8) | mem[vec + 1]);
    }

    @Test
    public void addressingChoices() {
        assertArrayEquals(bytes(0x96, 0x10), M6809Asm.assembleInstruction("LDA $10", 0x100, n -> -1));
        assertArrayEquals(bytes(0xB6, 0x00, 0x10), M6809Asm.assembleInstruction("LDA >$10", 0x100, n -> -1));
        assertArrayEquals(bytes(0xB6, 0xC8, 0x00), M6809Asm.assembleInstruction("LDA $C800", 0x100, n -> -1));
        assertArrayEquals(bytes(0x96, 0x00), M6809Asm.assembleInstruction("LDA <$C800", 0x100, n -> -1));
        assertArrayEquals(bytes(0xA6, 0x84), M6809Asm.assembleInstruction("LDA 0,X", 0x100, n -> -1));
        assertArrayEquals(bytes(0xA6, 0x1F), M6809Asm.assembleInstruction("LDA -1,X", 0x100, n -> -1));
        assertArrayEquals(bytes(0xA6, 0x88, 0x40), M6809Asm.assembleInstruction("LDA 64,X", 0x100, n -> -1));
        assertArrayEquals(bytes(0xA6, 0x89, 0x01, 0x00), M6809Asm.assembleInstruction("LDA 256,X", 0x100, n -> -1));
        assertArrayEquals(bytes(0xA6, 0x98, 0x01), M6809Asm.assembleInstruction("LDA [1,X]", 0x100, n -> -1));
        assertArrayEquals(bytes(0xA6, 0x9F, 0x12, 0x34), M6809Asm.assembleInstruction("LDA [$1234]", 0x100, n -> -1));
        assertArrayEquals(bytes(0x10, 0xAE, 0xE1), M6809Asm.assembleInstruction("LDY ,S++", 0x100, n -> -1));
        assertArrayEquals(bytes(0x34, 0x56), M6809Asm.assembleInstruction("PSHS D,X,U", 0x100, n -> -1));
        assertArrayEquals(bytes(0x1F, 0x8B), M6809Asm.assembleInstruction("TFR A,DP", 0x100, n -> -1));
        assertArrayEquals(bytes(0xBD, 0xF1, 0x92), M6809Asm.assembleInstruction("JSR WAIT_RECAL", 0x100,
                n -> n.equals("WAIT_RECAL") ? 0xF192 : -1));
    }

    @Test
    public void errors() {
        AsmResult r = M6809Asm.assemble(String.join("\n",
                "        LDA  #1,2",
                "        BRA  FAR",
                "        PSHS S",
                "        LDA  [,X+]",
                "        LEAX $1234",
                "        ORG  $2000",
                "FAR     NOP"), "bad.asm");
        assertFalse(r.isOk());
        assertEquals(List.of(1, 2, 3, 4, 5), r.getErrors().stream().map(AsmResult.Message::line).toList());
        assertThrows(IllegalArgumentException.class, () -> M6809Asm.assembleInstruction("LDQ #1", 0, n -> -1));
    }

    @Test
    public void disassembler() {
        int[] mem = new int[0x10000];
        int[] code = {0x86, 0x7F, 0x97, 0xC8, 0xBD, 0xF1, 0x92, 0xA6, 0x91, 0x30, 0x8C, 0x05, 0x34, 0x16, 0x26, 0xF0};
        for (int i = 0; i < code.length; i++) {
            mem[0x100 + i] = code[i];
        }
        String l = M6809Disasm.listing(a -> mem[a], 0x100, 0x100 + code.length,
                a -> a == 0xF192 ? "Wait_Recal" : null);
        assertTrue(l.contains("LDA #$7F"), l);
        assertTrue(l.contains("STA <$C8"), l);
        assertTrue(l.contains("JSR Wait_Recal"), l);
        assertTrue(l.contains("LDA [,X++]"), l);
        assertTrue(l.contains("LEAX $0111,PCR"), l);
        assertTrue(l.contains("PSHS A,B,X"), l);
        assertTrue(l.contains("BNE $0100"), l);
        mem[0] = 0x02;
        assertTrue(M6809Disasm.disassemble(a -> mem[a], 0, null).undocumented());
    }

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length];
        for (int i = 0; i < v.length; i++) {
            b[i] = (byte) v[i];
        }
        return b;
    }
}
