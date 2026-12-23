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
package org.jemu.micro.c1541;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import org.jemu.micro.c64.C64;
import org.jemu.micro.c64.D64;
import org.jemu.micro.mos6502.tools.M6502Asm;
import org.junit.jupiter.api.Test;

/**
 * The 1541 drive: GCR encoding and decoding, and - with the C64 ROMs and the
 * 1541 ROM in src/main/resources/c64 - Commodore DOS on the real drive.
 */
public class Drive1541Test {

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = Drive1541Test.class.getResourceAsStream(name)) {
            return in == null ? null : in.readAllBytes();
        }
    }

    private static D64 demoDisk() throws IOException {
        return new D64(resource("/c64-examples/jemu-demos.d64"));
    }

    @Test
    public void gcrRoundTrip() throws IOException {
        D64 d = demoDisk();
        byte[] before = d.getImage();
        GcrDisk g = new GcrDisk(d);
        assertEquals(7692, g.length(1));
        assertEquals(6250, g.length(35));
        // a sync mark, then the header block of track 1, sector 0: 08 -> GCR 52 ...
        assertEquals(0xFF, g.get(1, 0));
        assertEquals(0x52, g.get(1, 5));
        for (int t = 1; t <= 35; t++) {
            g.put(t, 0, g.get(t, 0));               // mark every track as written
        }
        g.flush();
        assertArrayEquals(before, d.getImage());
        assertFalse(d.isModified());

        int[] four = {0x12, 0x34, 0xAB, 0xFF};
        byte[] five = new byte[5];
        GcrDisk.encode4(four, 0, five, 0);
        int[] back = new int[4];
        assertTrue(GcrDisk.decode5(five, 0, back, 0));
        assertArrayEquals(four, back);
    }

    /** A C64 with a real 1541 and the demo disk; null without ROMs. */
    private static C64 machine(D64 disk) throws IOException {
        byte[] basic = resource("/c64/basic.901226-01.bin");
        byte[] kernal = resource("/c64/kernal.901227-03.bin");
        byte[] chars = resource("/c64/characters.901225-01.bin");
        byte[] dos = resource("/c64/1541.rom");
        assumeTrue(basic != null && kernal != null && chars != null && dos != null,
                "no C64 or 1541 ROMs in src/main/resources/c64 - skipping");
        C64 c = new C64(basic, kernal, chars);
        c.setDisk(disk);
        c.setDrive(dos);
        c.reset();
        frames(c, 150);
        return c;
    }

    private static void frames(C64 c, int n) {
        for (int i = 0; i < n; i++) {
            c.runFrame();
        }
    }

    private static void type(C64 c, String text, int afterwards) {
        c.type(text);
        while (c.isTyping()) {
            c.runFrame();
        }
        frames(c, afterwards);
    }

    /** The screen with the spaces at the ends of the lines removed. */
    private static String lines(C64 c) {
        return c.getScreenText().replaceAll(" +\n", "\n");
    }

    @Test
    public void commodoreDosOnTheRealDrive() throws IOException {
        D64 disk = demoDisk();
        C64 c = machine(disk);
        type(c, "LOAD\"$\",8\nLIST\n", 500);
        String text = c.getScreenText();
        assertTrue(text.contains("\"JEMU DEMOS      \" 64 2A"), text);
        assertTrue(text.contains("\"SPRITES\"          PRG"), text);
        assertTrue(text.contains("BLOCKS FREE."), text);

        type(c, "NEW\n10 PRINT\"ECHTE 1541\"\nSAVE\"ECHT\",8\n", 900);
        c.flushDisk();
        assertTrue(disk.isModified());
        List<String> names = disk.directory().stream().map(D64.Entry::name).toList();
        assertTrue(names.contains("ECHT"), names.toString());

        type(c, "NEW\nLOAD\"ECHT\",8\nRUN\n", 600);
        text = c.getScreenText();
        assertTrue(lines(c).contains("RUN\nECHTE 1541\n"), text);
    }

    @Test
    public void memoryReadThroughTheCommandChannel() throws IOException {
        C64 c = machine(demoDisk());
        // M-R $C000: the first byte of the drive's ROM
        type(c, "10 OPEN15,8,15,\"M-R\"+CHR$(0)+CHR$(192)+CHR$(1)\n20 GET#15,A$:PRINTASC(A$+CHR$(0))\n"
                + "30 CLOSE15\nRUN\n", 300);
        assertTrue(lines(c).contains("\n 151\n"), c.getScreenText());
        assertTrue(c.getDrive().describe().startsWith("1541:"), c.getDrive().describe());
    }

    /**
     * A fast loader of our own: code in the drive (started with M-E) sends
     * each byte as four pairs of bits on CLK and DATA, 20 cycles apart,
     * without a handshake per pair; the C64 samples the bus at fixed times.
     * This only works if computer and drive run in step, cycle for cycle.
     */
    @Test
    public void twoBitFastLoader() throws IOException {
        C64 c = machine(demoDisk());
        StringBuilder drive = new StringBuilder(String.join("\n",
                "        * = $0300",
                "        SEI",
                "        LDA #$00",
                "        STA $1800",
                "        LDX #0",
                "WAIT    BIT $1800       ; wait for ATN",
                "        BPL WAIT"));
        for (int p = 0; p < 4; p++) {
            drive.append(String.format("%n        LDA $%04X,X%n        STA $1800", 0x400 + 64 * p));
            if (p < 3) {
                drive.append("\n        NOP".repeat(6));          // 20 cycles per pair
            }
        }
        drive.append("\n" + String.join("\n",
                "REL     BIT $1800       ; wait until ATN is released",
                "        BMI REL",
                "        LDA #$00",
                "        STA $1800",
                "        INX",
                "        CPX #64",
                "        BNE WAIT",
                "        CLI",
                "        RTS"));
        StringBuilder host = new StringBuilder(String.join("\n",
                "        * = $C000",
                "        SEI",
                "        LDA #$0B        ; screen off: no bad lines",
                "        STA $D011",
                "        LDX #0",
                "        LDY #0",
                "BYTE    LDA $DD00",
                "        ORA #$08        ; ATN",
                "        STA $DD00"));
        for (int p = 0; p < 4; p++) {
            host.append("\n        NOP".repeat(p == 0 ? 11 : 4));
            host.append("\n        LDA $DD00\n        STA $C400,X\n        INX");
        }
        host.append("\n" + String.join("\n",
                "        LDA $DD00",
                "        AND #$F7",
                "        STA $DD00") + "\n        NOP".repeat(10) + "\n" + String.join("\n",
                "        INY",
                "        CPY #64",
                "        BNE BYTE",
                "        LDA #$1B",
                "        STA $D011",
                "        CLI",
                "        RTS"));
        M6502Asm.Result d = M6502Asm.assemble(drive.toString(), "drive.asm");
        M6502Asm.Result h = M6502Asm.assemble(host.toString(), "host.asm");
        assertTrue(d.isOk() && h.isOk(), d.getErrors() + " " + h.getErrors());
        for (int a = d.getStart(); a < d.getEnd(); a++) {
            c.getDrive().poke(a, d.get(a));
        }
        for (int v = 0; v < 64; v++) {
            for (int p = 0; p < 4; p++) {
                int pair = (v >> (2 * p)) & 3;
                c.getDrive().poke(0x400 + 64 * p + v, ((pair & 1) != 0 ? 0x02 : 0) | ((pair & 2) != 0 ? 0x08 : 0) | 0x10);
            }
        }
        for (int a = h.getStart(); a < h.getEnd(); a++) {
            c.pokeRam(a, h.get(a));
        }
        type(c, "OPEN15,8,15,\"M-E\"+CHR$(0)+CHR$(3)\nSYS49152\n", 100);
        for (int v = 0; v < 64; v++) {
            int r = 0;
            for (int p = 0; p < 4; p++) {
                int sample = c.peekRam(0xC400 + 4 * v + p);
                int pair = ((sample & 0x80) == 0 ? 1 : 0) | ((sample & 0x40) == 0 ? 2 : 0);
                r |= pair << (2 * p);
            }
            assertEquals(v, r, "byte " + v);
        }
    }
}
