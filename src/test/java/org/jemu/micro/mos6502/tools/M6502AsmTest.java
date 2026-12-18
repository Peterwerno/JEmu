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
package org.jemu.micro.mos6502.tools;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.jemu.micro.mos6502.M6502Opcodes;
import org.jemu.micro.mos6502.M6502Symbols;
import org.junit.jupiter.api.Test;

public class M6502AsmTest {

    private static M6502Asm.Result asm(String source) {
        M6502Asm.Result r = M6502Asm.assemble(source, "test.asm");
        assertTrue(r.isOk(), r.describeProblems());
        return r;
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            sb.append(String.format("%02X ", x & 0xFF));
        }
        return sb.toString().strip();
    }

    private static String resource(String path) throws IOException {
        try (InputStream in = M6502AsmTest.class.getResourceAsStream(path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Every opcode, disassembled and assembled again, gives the same bytes (or an equal opcode). */
    @Test
    public void allOpcodesRoundTrip() {
        for (int op = 0; op < 256; op++) {
            M6502Opcodes.Mode mode = M6502Opcodes.MODE[op];
            int b1 = mode == M6502Opcodes.Mode.REL ? 0x10 : 0x34;
            int b2 = 0x12;
            String text = M6502Opcodes.disassemble(0x2000, op, b1, b2);
            byte[] code = M6502Asm.assembleInstruction(text, 0x2000, n -> -1);
            assertEquals(mode.length, code.length, text);
            int got = code[0] & 0xFF;
            assertEquals(M6502Opcodes.MNEMONIC[op], M6502Opcodes.MNEMONIC[got], text);
            assertEquals(mode, M6502Opcodes.MODE[got], text);
            if (M6502Opcodes.isDocumented(op)) {
                assertEquals(op, got, text);
            }
            for (int i = 1; i < code.length; i++) {
                assertEquals(i == 1 ? b1 : b2, code[i] & 0xFF, text);
            }
        }
    }

    /** The KIM-1 example: the source gives exactly the bytes of the paper tape. */
    @Test
    public void helloExampleMatchesThePaperTape() throws IOException {
        M6502Asm.Result r = asm(resource("/kim1-examples/hello6502.asm"));
        assertEquals(resource("/kim1-examples/hello6502.ptp").replace("\r", ""),
                r.toPaperTape().replace("\r", ""));
        assertEquals(0x0200, r.getStart());
        assertEquals(0x0200, r.getEntry());
        assertEquals(0x0212, (int) r.getLabels().get("FRAME"));
    }

    @Test
    public void addressingModes() {
        M6502Asm.Result r = asm("""
                ptr = $FB
                    * = $C000
                    lda #<text
                    lda #>text
                    lda ptr
                    lda ptr,x
                    ldx ptr,y
                    lda $1234,y
                    lda (ptr),y
                    lda (ptr,x)
                    jmp (vector)
                    asl
                    asl a
                    rol ptr
                    lda later       ; defined after use: absolute
                    lda #'A'
                    lda #%1010
                    lda #$10*2+1
                    rts
                vector .word text
                text .byte 1
                later = $20
                """);
        assertEquals("A9 24 A9 C0 A5 FB B5 FB B6 FB B9 34 12 B1 FB A1 FB 6C 22 C0 0A 0A 26 FB "
                + "AD 20 00 A9 41 A9 0A A9 21 60 24 C0 01", hex(r.toPrg()).substring(6));
        assertEquals(0xC000, r.getStart());
    }

    @Test
    public void labelsLocalAndAnonymous() {
        M6502Asm.Result r = asm("""
                    * = $1000
                one ldx #3
                @loop dex
                    bne @loop
                two: ldy #2
                @loop dey           ; another @loop, local to two
                    bne @loop
                -   inx
                    beq +
                    bne -
                +   rts
                """);
        assertEquals("A2 03 CA D0 FD A0 02 88 D0 FD E8 F0 02 D0 FB 60", hex(r.getBytes()));
        assertEquals(0x1002, (int) r.getLabels().get("one@loop"));
        assertEquals(0x1007, (int) r.getLabels().get("two@loop"));
    }

    @Test
    public void dataDirectives() {
        M6502Asm.Result r = asm("""
                    * = $2000
                    .byte 1, $FF, -1, "Ab"
                    .word $1234, end
                    !byte 7
                    dw 8
                    .text "Hi!", 13
                    .screen "Hi@"
                    .fill 3, $EA
                    .align 4
                end .ascii "a;b"     ; the ; in quotes is no comment
                """);
        assertEquals("01 FF FF 41 62 34 12 18 20 07 08 00 48 49 21 0D 08 09 00 EA EA EA 00 00 61 3B 62",
                hex(r.getBytes()));
    }

    /** .basic: 10 SYS 2061 at $0801, and RUN starts the code after it. */
    @Test
    public void basicStart() {
        M6502Asm.Result r = asm("""
                    * = $0801
                    .basic
                start rts
                """);
        assertEquals("01 08 0B 08 0A 00 9E 32 30 36 31 00 00 00 60", hex(r.toPrg()));
        assertTrue(r.hasBasicStart());
        assertEquals(2061, r.getEntry());
        assertEquals(2061, (int) r.getLabels().get("start"));
    }

    @Test
    public void predefinedNames() {
        M6502Symbols c64 = M6502Symbols.resource("/mos6502/c64.sym");
        M6502Asm.Result r = M6502Asm.assemble("""
                    * = $C000
                    jsr CHROUT
                    sta EXTCOL
                CHRIN = $1234       ; own names win
                    jsr CHRIN
                """, "t", c64);
        assertTrue(r.isOk(), r.describeProblems());
        assertEquals("20 D2 FF 8D 20 D0 20 34 12", hex(r.getBytes()));
    }

    @Test
    public void errorsWithLineNumbers() {
        M6502Asm.Result r = M6502Asm.assemble("""
                    * = $1000
                    lda nowhere
                    bne far
                    ldx $1234,x
                    lda #300
                    foo
                    .fill $100
                far rts
                    lda (ptr)
                """, "bad.asm");
        assertFalse(r.isOk());
        String text = r.describeProblems();
        assertTrue(text.contains("bad.asm:2: undefined name: nowhere"), text);
        assertTrue(text.contains("bad.asm:3: branch too far"), text);
        assertTrue(text.contains("bad.asm:4:"), text);
        assertTrue(text.contains("bad.asm:5: value out of range"), text);
        assertTrue(text.contains("bad.asm:6: unknown instruction"), text);
        assertTrue(text.contains("bad.asm:9:"), text);
        assertEquals(6, r.getErrors().size(), text);
    }

    @Test
    public void noAddressIsAnError() {
        M6502Asm.Result r = M6502Asm.assemble("  lda #1\n", "t");
        assertTrue(r.describeProblems().contains("no start address"), r.describeProblems());
    }

    @Test
    public void jmpIndirectPageBugWarning() {
        M6502Asm.Result r = asm("  * = $1000\n  jmp ($10FF)\n");
        assertEquals(1, r.getWarnings().size());
    }

    @Test
    public void lineAssemblerForTheDebugger() {
        assertArrayEquals(new byte[] {(byte) 0x20, (byte) 0xD2, (byte) 0xFF},
                M6502Asm.assembleInstruction("jsr chrout", 0xC000,
                        M6502Symbols.resource("/mos6502/c64.sym")::address));
        assertArrayEquals(new byte[] {(byte) 0xD0, (byte) 0xFE},
                M6502Asm.assembleInstruction("BNE $C000", 0xC000, n -> -1));
        assertThrows(IllegalArgumentException.class,
                () -> M6502Asm.assembleInstruction("LDA (1)", 0xC000, n -> -1));
        assertThrows(IllegalArgumentException.class,
                () -> M6502Asm.assembleInstruction("FOO", 0xC000, n -> -1));
    }

    @Test
    public void listing() {
        M6502Asm.Result r = asm("  * = $1000\nx lda #1 ; one\n");
        assertTrue(r.getListing().get(1).contains("1000  A9 01"), r.getListing().get(1));
    }
}
