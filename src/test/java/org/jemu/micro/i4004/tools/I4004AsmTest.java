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
package org.jemu.micro.i4004.tools;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;

import org.jemu.micro.busicom.Busicom141PF;
import org.jemu.micro.i4004.Intel4004Debugger;
import org.junit.jupiter.api.Test;

public class I4004AsmTest {

    private static I4004Asm.Result asm(String... lines) {
        return I4004Asm.assemble(String.join("\n", lines), "test.asm");
    }

    private static int[] bytes(I4004Asm.Result r) {
        assertTrue(r.isOk(), r.getErrors().toString());
        int[] b = new int[r.getImage().length];
        for (int i = 0; i < b.length; i++) {
            b[i] = r.getImage()[i] & 0xFF;
        }
        return b;
    }

    @Test
    void instructionsLabelsAndDirectives() {
        I4004Asm.Result r = asm(
                "COUNT   EQU 5",
                "LIMIT = COUNT * 2 + 1",
                "start:  FIM P1, $20            ; comment",
                "        FIM 2P, TABLE & $FF",
                "loop:   ISZ R3, loop",
                "        JCN NZ, start",
                "        JCN TZ $004             ; Busicom style: blank instead of comma",
                "        ld 13",
                "        XCHG R1",
                "        LDM LIMIT",
                "        SRC P1",
                "        JMS sub",
                "        JUN $",
                "sub:    BBL COUNT",
                "        ORG $100",
                "TABLE:  DB 1, 2, 'A', \"Hi\"",
                "        DS 2",
                "        DB $FF");
        assertArrayEquals(new int[] {
            0x22, 0x20, 0x24, 0x00, 0x73, 0x04, 0x1C, 0x00, 0x11, 0x04, 0xAD, 0xB1, 0xDB, 0x23, 0x50, 0x12,
            0x40, 0x10, 0xC5}, java.util.Arrays.copyOf(bytes(r), 19));
        assertEquals(0x100, (int)r.getLabels().get("TABLE"));
        assertEquals(11, (int)r.getLabels().get("LIMIT"));
        byte[] image = r.getImage();
        assertEquals(0x108, image.length);
        assertEquals('A', image[0x102]);
        assertEquals('i', image[0x104]);
        assertEquals(0, image[0x106]);
        assertEquals(0xFF, image[0x107] & 0xFF);
        assertTrue(r.isData(0x100) && !r.isData(0x000), "DB bytes are data");
    }

    @Test
    void everyOpcodeAssemblesAsDisassembled() {
        for (int op = 0; op < 256; op++) {
            String text = Intel4004Debugger.disassemble(0x100, op, 0x37);
            if (text.startsWith("DB")) {
                continue;
            }
            int len = Intel4004Debugger.instructionLength(op);
            I4004Asm.Result r = asm("ORG $100", "  " + text);
            assertTrue(r.isOk(), text + ": " + r.getErrors());
            assertEquals(op, r.getImage()[0x100] & 0xFF, text);
            if (len == 2) {
                assertEquals(0x37, r.getImage()[0x101] & 0xFF, text);
            }
        }
    }

    @Test
    void jumpsOutsideThePageAreErrors() {
        I4004Asm.Result r = asm("ORG $0F0", "x: JCN AZ, $120");
        assertTrue(!r.isOk());
        assertTrue(r.getErrors().get(0).text().contains("page"), r.getErrors().toString());
        // at the end of a page the next page is the current one
        assertTrue(asm("ORG $0FE", "JCN AZ, $120").isOk());
        assertTrue(!asm("ORG $0FE", "JCN AZ, $020").isOk());
        assertTrue(!asm("ISZ R16, 0").isOk(), "register range");
        assertTrue(!asm("FIM P8, 0").isOk(), "pair range");
        assertTrue(!asm("LDM 16").isOk());
        assertTrue(!asm("JUN nowhere").isOk(), "undefined label");
        assertTrue(!asm("a: NOP", "a: NOP").isOk(), "label twice");
        assertTrue(!asm("ORG 0", "NOP", "ORG 0", "NOP").isOk(), "address used twice");
        I4004Asm.Result bad = asm("NOP", "FOO R1");
        assertEquals(2, bad.getErrors().get(0).line());
    }

    @Test
    void theBusicomRomSurvivesTheRoundTrip() throws Exception {
        byte[] rom = Busicom141PF.loadRom();
        String source = I4004Disasm.disassemble(rom, I4004Symbols.busicom(), "Busicom 141-PF");
        assertTrue(source.contains("MAIN_LOOP:") && source.contains("JMS KEYBOARD"), "names are used");
        I4004Asm.Result r = I4004Asm.assemble(source, "busicom.asm");
        assertTrue(r.isOk(), r.getErrors().toString());
        assertArrayEquals(rom, r.getImage(), "assembled again: the same bytes");
    }

    @Test
    void theExamplesAssemble() throws Exception {
        for (String name : new String[] {"zahlenraten.asm", "mastermind.asm"}) {
            try (InputStream in = I4004AsmTest.class.getResourceAsStream("/i4004/" + name)) {
                I4004Asm.Result r = I4004Asm.assemble(new String(in.readAllBytes(), "UTF-8"), name);
                assertTrue(r.isOk(), name + ": " + r.getErrors());
                assertTrue(r.getWarnings().isEmpty(), r.getWarnings().toString());
                assertTrue(r.isData(0x2E0), name + ": the key table");
            }
        }
    }
}
