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
package org.jemu.micro.c64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;

import org.junit.jupiter.api.Test;

/**
 * Tests of the C64. They need the ROMs in src/main/resources/c64 and are
 * skipped without them.
 */
public class C64Test {

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = C64Test.class.getResourceAsStream("/c64/" + name)) {
            return in == null ? null : in.readAllBytes();
        }
    }

    /** A booted C64 (READY.). */
    static C64 boot() throws IOException {
        byte[] basic = resource("basic.901226-01.bin");
        byte[] kernal = resource("kernal.901227-03.bin");
        byte[] chars = resource("characters.901225-01.bin");
        assumeTrue(basic != null && kernal != null && chars != null,
                "no C64 ROMs in src/main/resources/c64 - skipping");
        C64 c = new C64(basic, kernal, chars);
        frames(c, 150);
        return c;
    }

    static void frames(C64 c, int n) {
        for (int i = 0; i < n; i++) {
            c.runFrame();
        }
    }

    private static void poke(C64 c, int address, int... bytes) {
        for (int i = 0; i < bytes.length; i++) {
            c.pokeRam(address + i, bytes[i]);
        }
    }

    @Test
    public void bootsToReady() throws IOException {
        C64 c = boot();
        String text = c.getScreenText();
        assertTrue(text.contains("**** COMMODORE 64 BASIC V2 ****"), text);
        assertTrue(text.contains("64K RAM SYSTEM  38911 BASIC BYTES FREE"), text);
        assertTrue(text.contains("READY."), text);
        // border light blue, background blue
        assertEquals(14, c.getVic().read(0x20) & 0x0F);
        assertEquals(6, c.getVic().read(0x21) & 0x0F);
        assertEquals(VIC6569.PALETTE[14], c.getVic().getScreen()[0]);
    }

    @Test
    public void basic() throws IOException {
        C64 c = boot();
        c.type("PRINT 2+3\n10 FOR I=1 TO 3:PRINT I*I;:NEXT\nRUN\n");
        frames(c, 100);
        String text = c.getScreenText();
        assertTrue(text.contains("\n 5 "), text);
        assertTrue(text.contains(" 1  4  9"), text);
    }

    /** The keyboard matrix: the KERNAL scans it and puts the key into its buffer. */
    @Test
    public void keyboardMatrix() throws IOException {
        C64 c = boot();
        c.press(C64.Key.LSHIFT);
        c.press(C64.Key.K2);
        frames(c, 3);
        c.releaseAll();
        frames(c, 3);
        assertTrue(c.getScreenText().contains("\"\n") || c.getScreenText().contains("\" "),
                "Shift+2 gives a quote: " + c.getScreenText());
    }

    /** A .prg with a BASIC program: loaded at 0801, BASIC pointers set, RUN works. */
    @Test
    public void loadPrg() throws IOException {
        C64 c = boot();
        // 10 PRINT "OK";5*7
        int[] prog = {0x01, 0x08,
            0x0F, 0x08, 0x0A, 0x00, 0x99, 0x20, 0x22, 0x4F, 0x4B, 0x22, 0x3B, 0x35, 0xAC, 0x37, 0x00,
            0x00, 0x00};
        byte[] prg = new byte[prog.length];
        for (int i = 0; i < prg.length; i++) {
            prg[i] = (byte) prog[i];
        }
        assertEquals(0x0801, c.loadPrg(prg));
        c.type("LIST\nRUN\n");
        frames(c, 60);
        String text = c.getScreenText();
        assertTrue(text.contains("10 PRINT \"OK\";5*7"), text);
        assertTrue(text.contains("OK 35"), text);
    }

    /**
     * Bad lines: the VIC takes the bus for the 40 character pointers, the
     * CPU stops 3 cycles before. A loop of NOPs (only reads) loses 43 cycles
     * in each of the 25 bad lines of a frame.
     */
    @Test
    public void badLinesStealCycles() throws IOException {
        C64 c = boot();
        // SEI, then NOPs in a loop: C000 78 EA EA ... 4C 01 C0
        c.pokeRam(0xC000, 0x78);
        for (int i = 1; i <= 0x40; i++) {
            c.pokeRam(0xC000 + i, 0xEA);
        }
        poke(c, 0xC041, 0x4C, 0x01, 0xC0);
        c.getCpu().setPC(0xC000);
        frames(c, 2);
        long cpu0 = c.getCpu().getCycles();
        long sys0 = c.getCycles();
        frames(c, 10);
        long lost = (c.getCycles() - sys0) - (c.getCpu().getCycles() - cpu0);
        assertEquals(10 * 25 * 43, lost);
        // without the display (DEN = 0) there are no bad lines
        c.write(0xD011, c.read(0xD011) & ~0x10);
        frames(c, 2);
        cpu0 = c.getCpu().getCycles();
        sys0 = c.getCycles();
        frames(c, 10);
        assertEquals(0, (c.getCycles() - sys0) - (c.getCpu().getCycles() - cpu0));
    }

    /** A raster interrupt at line 100 (the KERNAL's IRQ vector 0314 points to the handler). */
    @Test
    public void rasterInterrupt() throws IOException {
        C64 c = boot();
        poke(c, 0xC000,
                0x78,                   // SEI
                0xA9, 0x7F, 0x8D, 0x0D, 0xDC, // CIA 1: no timer interrupts
                0xAD, 0x0D, 0xDC,
                0xA9, 0x64, 0x8D, 0x12, 0xD0, // raster 100
                0xAD, 0x11, 0xD0, 0x29, 0x7F, 0x8D, 0x11, 0xD0,
                0xA9, 0x01, 0x8D, 0x1A, 0xD0, // raster IRQ on
                0xA9, 0x40, 0x8D, 0x14, 0x03, 0xA9, 0xC0, 0x8D, 0x15, 0x03,
                0x58,                   // CLI
                0x4C, 0x26, 0xC0);      // JMP *
        // handler: store the raster line, count, acknowledge
        poke(c, 0xC040,
                0xAD, 0x12, 0xD0, 0x8D, 0x00, 0xC1,
                0xEE, 0x01, 0xC1,
                0xA9, 0xFF, 0x8D, 0x19, 0xD0,
                0x4C, 0x81, 0xEA);
        c.pokeRam(0xC101, 0);
        c.getCpu().setPC(0xC000);
        frames(c, 10);
        assertEquals(100, c.peekRam(0xC100));
        int count = c.peekRam(0xC101);
        assertTrue(count >= 9 && count <= 11, "one interrupt per frame: " + count);
    }

    /** Colours and a character written straight into screen and colour RAM. */
    @Test
    public void screenMemory() throws IOException {
        C64 c = boot();
        c.type("POKE 1024,1:POKE 55296,2:POKE 53280,0\n");
        frames(c, 20);
        int[] px = c.getVic().getScreen();
        // the A at row 0, column 0: X 24.., line 51.. ; screen X0 = -8, Y0 = 14
        int x = 24 - VIC6569.SCREEN_X0;
        int y = 51 - VIC6569.SCREEN_Y0;
        boolean red = false;
        for (int dy = 0; dy < 8; dy++) {
            for (int dx = 0; dx < 8; dx++) {
                red |= px[(y + dy) * VIC6569.SCREEN_WIDTH + x + dx] == VIC6569.PALETTE[2];
            }
        }
        assertTrue(red, "a red A in the top left corner");
        assertEquals(VIC6569.PALETTE[0], px[0], "black border");
    }

    // ------------------------------------------------------------------
    // sprites
    // ------------------------------------------------------------------

    /** Sprite 0..7 with a solid 24x21 block (block 13 at 832), colour, position. */
    private static void sprite(C64 c, int n, int x, int y, int color) {
        for (int i = 0; i < 63; i++) {
            c.pokeRam(832 + i, 0xFF);
        }
        c.pokeRam(2040 + n, 13);
        c.write(0xD000 + 2 * n, x & 0xFF);
        int msb = c.read(0xD010);
        c.write(0xD010, (x & 0x100) != 0 ? msb | (1 << n) : msb & ~(1 << n));
        c.write(0xD001 + 2 * n, y);
        c.write(0xD027 + n, color);
        c.write(0xD015, c.read(0xD015) | (1 << n));
    }

    /** The bounding box of the pixels in a colour: {x, y, width, height} in VIC coordinates. */
    private static int[] box(C64 c, int color) {
        int[] px = c.getVic().getScreen();
        int x0 = Integer.MAX_VALUE;
        int y0 = Integer.MAX_VALUE;
        int x1 = -1;
        int y1 = -1;
        for (int i = 0; i < px.length; i++) {
            if (px[i] == VIC6569.PALETTE[color]) {
                int x = i % VIC6569.SCREEN_WIDTH;
                int y = i / VIC6569.SCREEN_WIDTH;
                x0 = Math.min(x0, x);
                y0 = Math.min(y0, y);
                x1 = Math.max(x1, x);
                y1 = Math.max(y1, y);
            }
        }
        return x1 < 0 ? null : new int[] {x0 + VIC6569.SCREEN_X0, y0 + VIC6569.SCREEN_Y0, x1 - x0 + 1, y1 - y0 + 1};
    }

    /** Sprite with Y = y starts in raster line y + 1; 24 x 21 pixels, doubled when expanded. */
    @Test
    public void spritePositionAndExpansion() throws IOException {
        C64 c = boot();
        sprite(c, 0, 100, 100, 7);
        frames(c, 2);
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] {100, 101, 24, 21}, box(c, 7));
        c.write(0xD017, 1);
        c.write(0xD01D, 1);
        frames(c, 2);
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] {100, 101, 48, 42}, box(c, 7));
        // X > 255 with the MSB in D010
        c.write(0xD017, 0);
        c.write(0xD01D, 0);
        sprite(c, 0, 300, 100, 7);
        frames(c, 2);
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] {300, 101, 24, 21}, box(c, 7));
    }

    /** In the border the sprite is covered; in front of or behind the text by D01B. */
    @Test
    public void spriteBorderAndPriority() throws IOException {
        C64 c = boot();
        sprite(c, 0, 12, 100, 7);           // half in the left border (X < 24)
        frames(c, 2);
        int[] b = box(c, 7);
        assertEquals(24, b[0]);
        assertEquals(12, b[2]);
        // a sprite on the text "READY." (row 5 = lines 91..98, columns 0..5)
        c = boot();
        sprite(c, 1, 24, 90, 7);
        frames(c, 2);
        int front = count(c, 7);
        c.write(0xD01B, 2);                 // sprite 1 behind the graphics
        frames(c, 2);
        int behind = count(c, 7);
        assertEquals(24 * 21, front);
        assertTrue(behind < front && behind > 24 * 21 / 2, "the letters cover part of it: " + behind);
    }

    private static int count(C64 c, int color) {
        int n = 0;
        for (int p : c.getVic().getScreen()) {
            if (p == VIC6569.PALETTE[color]) {
                n++;
            }
        }
        return n;
    }

    /** Multicolour sprite: pairs of pixels, 01 = D025, 10 = own colour, 11 = D026. */
    @Test
    public void multicolourSprite() throws IOException {
        C64 c = boot();
        sprite(c, 2, 100, 150, 7);
        for (int i = 0; i < 63; i += 3) {
            c.pokeRam(832 + i, 0x1B);        // 00 01 10 11
            c.pokeRam(833 + i, 0x00);
            c.pokeRam(834 + i, 0x00);
        }
        c.write(0xD01C, 4);
        c.write(0xD025, 2);
        c.write(0xD026, 5);
        frames(c, 2);
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] {102, 151, 2, 21}, box(c, 2));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] {104, 151, 2, 21}, box(c, 7));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] {106, 151, 2, 21}, box(c, 5));
    }

    /** Collisions: registers, cleared by reading, with an interrupt flag. */
    @Test
    public void spriteCollisions() throws IOException {
        C64 c = boot();
        sprite(c, 0, 100, 150, 7);
        sprite(c, 3, 110, 160, 1);
        frames(c, 2);
        assertEquals(0x09, c.read(0xD01E));
        assertEquals(0x00, c.read(0xD01E), "cleared by reading");
        assertTrue((c.read(0xD019) & 0x04) != 0);
        assertEquals(0x00, c.read(0xD01F) & 0x09, "nothing on the empty screen below");
        // sprites 3-7 end like 0-2: nothing left over after their 21 lines
        frames(c, 3);
        assertEquals(0x00, c.read(0xD01F) & 0x09);
        sprite(c, 0, 24, 90, 7);            // on READY.
        frames(c, 2);
        assertEquals(0x01, c.read(0xD01F) & 0x01);
        assertTrue((c.read(0xD019) & 0x02) != 0);
    }

    /** Sprite DMA: 2 cycles for the accesses plus 3 for BA ahead - 5 per line. */
    @Test
    public void spritesStealCycles() throws IOException {
        C64 c = boot();
        c.pokeRam(0xC000, 0x78);
        for (int i = 1; i <= 0x40; i++) {
            c.pokeRam(0xC000 + i, 0xEA);
        }
        poke(c, 0xC041, 0x4C, 0x01, 0xC0);
        c.getCpu().setPC(0xC000);
        // lines 251..271 in the lower border, no bad lines there. (The VIC compares
        // Y with bits 0-7 of the raster line: Y = 16 would start again in line 272.)
        sprite(c, 0, 100, 250, 7);
        sprite(c, 4, 100, 250, 7);
        frames(c, 2);
        long cpu0 = c.getCpu().getCycles();
        long sys0 = c.getCycles();
        frames(c, 10);
        long lost = (c.getCycles() - sys0) - (c.getCpu().getCycles() - cpu0);
        assertEquals(10 * (25 * 43 + 2 * 21 * 5), lost);
    }
}
