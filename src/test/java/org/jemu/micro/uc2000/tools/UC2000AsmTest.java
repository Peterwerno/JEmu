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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Tests for the source assembler {@link UC2000Asm}.
 */
class UC2000AsmTest {

    private static UC2000Asm.Result asm(String source) {
        return UC2000Asm.assemble(source, "test.asm", null, null);
    }

    private static int word(UC2000Asm.Result r, int index) {
        byte[] b = r.getImage();
        return (b[index * 2] & 0xFF) << 8 | (b[index * 2 + 1] & 0xFF);
    }

    private static String errors(UC2000Asm.Result r) {
        StringBuilder sb = new StringBuilder();
        r.getErrors().forEach(m -> sb.append(m).append('\n'));
        return sb.toString();
    }

    /** The project directory (Maven runs the tests there). */
    private static Path project() {
        return Path.of(System.getProperty("jemu.basedir", System.getProperty("user.dir")));
    }

    @Test
    void ownApplicationsAreTheSameAsWithAxasm() throws IOException {
        for (String app : new String[] {"invaders", "connect4", "mines", "ships", "mastermind", "lights"}) {
            // the axasm references are older than the reset of the firmware's inactivity
            // counter in the clock blocks (a6296b4): compare without these lines
            String source = Files.readString(project().resolve("apps/" + app + "/" + app + ".asm"))
                    .replaceAll("(?m)^\\s*ldi RC0, 0\\s*;firmware inactivity counter.*\\R", "");
            UC2000Asm.Result r = UC2000Asm.assemble(source, app + ".asm", null, null);
            assertTrue(r.isOk(), app + ":\n" + errors(r));
            assertTrue(r.getWarnings().isEmpty(), app + ": " + r.getWarnings());
            byte[] reference;
            try (InputStream in = UC2000AsmTest.class.getResourceAsStream("/uc2000/axasm/" + app + ".bin")) {
                reference = in.readAllBytes();
            }
            byte[] image = r.getImage();
            // axasm drops the last byte of an image with an odd size
            assertTrue(image.length == reference.length || image.length == reference.length + 1,
                    app + ": " + image.length + " bytes, axasm " + reference.length);
            assertTrue(Arrays.equals(reference, Arrays.copyOf(image, reference.length)), app + " differs from axasm");
        }
    }

    @Test
    void labelsJumpsAndData() {
        UC2000Asm.Result r = asm(String.join("\n",
                "    ##define t0 RA7",
                "    ##define TEXT 0x40",
                "    ##define HI(a) (((a) >> 8) & 0x0F)",
                "start:",
                "    jmp later            ; forward reference",
                "    call 0x243           ; firmware address (a number)",
                "    btjr t0, 1, +1       ; skip one instruction",
                "    jmp $+4              ; $ is a byte address: skips one instruction",
                "    btjr t0, 2, later",
                "    ldi RA2, HI(0x7C0)",
                "    inc RC4, RC6 % 8",
                "    inc RC4, RC6",
                "    psai text",
                "    stli 'A'",
                "    outi SR15, 0b0100",
                "    lcrb B3",
                "    ldi t0, TEXT >> 4",
                "later:",
                "    wfi",
                "text:",
                "    ds \"AB\\x21\"",
                "    db 1, 2,",
                "    ret"));
        assertTrue(r.isOk(), errors(r));
        assertEquals("jmp 0xC0D", UC2000Disassembler.disassemble(word(r, 0), 0xC00));
        assertEquals("call 0x243", UC2000Disassembler.disassemble(word(r, 1), 0xC01));
        assertEquals("btjr RA7, 1, 0xC04", UC2000Disassembler.disassemble(word(r, 2), 0xC02));
        assertEquals("jmp 0xC05", UC2000Disassembler.disassemble(word(r, 3), 0xC03));
        assertEquals("btjr RA7, 2, 0xC0D", UC2000Disassembler.disassemble(word(r, 4), 0xC04));
        assertEquals("ldi RA2, 0x7", UC2000Disassembler.disassemble(word(r, 5), 0xC05));
        assertEquals(word(r, 6), word(r, 7), "inc RC4, RC6 % 8 = inc RC4, RC6");
        assertEquals("psai 0x1C", UC2000Disassembler.disassemble(word(r, 8), 0xC08));
        assertEquals("stli 0x41", UC2000Disassembler.disassemble(word(r, 9), 0xC09));
        assertEquals("outi SR15, 0x4", UC2000Disassembler.disassemble(word(r, 10), 0xC0A));
        assertEquals("lcrb B3", UC2000Disassembler.disassemble(word(r, 11), 0xC0B));
        assertEquals("ldi RA7, 0x4", UC2000Disassembler.disassemble(word(r, 12), 0xC0C));
        assertEquals("wfe", UC2000Disassembler.disassemble(word(r, 13), 0xC0D));
        byte[] b = r.getImage();
        assertEquals("AB!", new String(b, 0x1C, 3, StandardCharsets.ISO_8859_1));
        assertEquals(1, b[0x1F]);
        assertEquals(2, b[0x20]);
        assertEquals("ret", UC2000Disassembler.disassemble(word(r, 0x22 / 2), 0xC11), "instructions start at even bytes");
        assertEquals(0x24, b.length);
        assertEquals(0xC0D, (int)r.getLabels().get("later"));
        assertEquals(0xC0E, (int)r.getLabels().get("text"));
    }

    @Test
    void errorsNameTheLine() {
        UC2000Asm.Result r = asm(String.join("\n",
                "start:",
                "    ldi RA0, 16",
                "    btjr RA0, 1, far",
                "    jz 0x800",
                "    jmp nowhere",
                "    inc RC4, RD6",
                "    foo RA0",
                "start:",
                "    ds \"ABC"));
        assertTrue(!r.isOk());
        String e = errors(r);
        assertTrue(e.contains("test.asm:2: "), e);
        assertTrue(e.contains("test.asm:3: ") && e.contains("unknown name: far"), e);
        assertTrue(e.contains("test.asm:4: ") && e.contains("1K page"), e);
        assertTrue(e.contains("test.asm:5: unknown name: nowhere"), e);
        assertTrue(e.contains("test.asm:6: ") && e.contains("not in the register group"), e);
        assertTrue(e.contains("test.asm:7: unknown instruction: foo"), e);
        assertTrue(e.contains("test.asm:8: label start already defined in line 1"), e);
        assertTrue(e.contains("test.asm:9: ") && e.contains("quote"), e);
        assertEquals(0, r.getImage().length, "no image with errors");

        StringBuilder far = new StringBuilder("    btjr RA0, 1, far\n");
        for (int i = 0; i < 32; i++) {
            far.append("    ret\n");
        }
        far.append("far:\n    ret\n");
        r = asm(far.toString());
        assertTrue(errors(r).contains("32 instructions ahead, at most 31"), errors(r));
    }

    @Test
    void axasmOperandQuirkIsReproducedWithAWarning() {
        // axasm: ldi R, (x * 2) & 0x0F  becomes  ... | ((x * 2) & 0x0F << 1)
        UC2000Asm.Result r = asm("    ldi RA0, (0x2AC * 2) & 0x0F\n    ldi RA1, (((0x2AC * 2) & 0x0F))\n");
        assertTrue(r.isOk(), errors(r));
        assertEquals(0x8818, word(r, 0), "axasm value (C: 0x8810)");
        assertEquals(1, r.getWarnings().size());
        assertTrue(r.getWarnings().get(0).toString().startsWith("test.asm:1: warning"), r.getWarnings().toString());
        assertEquals(0x8830, word(r, 1), "in parentheses: the C value");
    }

    @Test
    void includesConditionsAndDefines() {
        UC2000Asm.SourceReader reader = (name, including) -> {
            assertEquals("defs.inc", name);
            return "##define VALUE 5\n";
        };
        UC2000Asm.Result r = UC2000Asm.assemble(String.join("\n",
                "##include \"defs.inc\"",
                "##ifdef BIG",
                "    ldi RA0, VALUE + 9",
                "##else",
                "    ldi RA0, VALUE",
                "##endif",
                "    call OS_PRINT0-5"), "main.asm", reader, Map.of("BIG", "1"));
        assertTrue(r.isOk(), errors(r));
        assertEquals("ldi RA0, 0xE", UC2000Disassembler.disassemble(word(r, 0), 0xC00));
        assertEquals("call 0xBCB", UC2000Disassembler.disassemble(word(r, 1), 0xC01));
    }

    @Test
    void commandLine() throws IOException {
        Path dir = Files.createTempDirectory("uc2000asm");
        Path src = dir.resolve("demo.asm");
        Files.writeString(src, "start:\n    jmp start\n");
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        int code = UC2000Asm.run(new String[] {"-l", dir.resolve("demo.lst").toString(), src.toString()},
                new PrintStream(text, true, StandardCharsets.UTF_8));
        assertEquals(0, code, text.toString(StandardCharsets.UTF_8));
        assertEquals(2L, Files.size(dir.resolve("demo.bin")));
        assertTrue(Files.readString(dir.resolve("demo.lst")).contains("C00  CC00"), Files.readString(dir.resolve("demo.lst")));

        Path out = dir.resolve("out");
        Files.writeString(dir.resolve("bad.asm"), "    nop\n");
        code = UC2000Asm.run(new String[] {"-d", out.toString(), dir.toString()},
                new PrintStream(text, true, StandardCharsets.UTF_8));
        assertEquals(1, code, "one file has errors");
        assertTrue(Files.exists(out.resolve("demo.bin")));
        assertTrue(text.toString(StandardCharsets.UTF_8).contains("bad.asm:1: unknown instruction: nop"));
    }
}
