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
package org.jemu.micro.zx81;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jemu.micro.asm.AsmResult;
import org.jemu.micro.z80.tools.Z80Asm;
import org.junit.jupiter.api.Test;

/**
 * Hi-res on the ZX81 with a WRX display driver of its own: per scan line
 * I and R point at a line of a bitmap and 32 NOPs are executed in the echo
 * of the RAM; the RAM answers the refresh address. No ROM needed.
 */
public class ZX81HiResTest {

    static final int LINES = 48;

    /** The bitmap byte j of line k. */
    static int bitmap(int k, int j) {
        return ((k * 37 + j * 11) ^ (k << 2)) & 0xFF;
    }

    private static final String DRIVER = """
                    ORG $4100
            start:  DI
            frame:  IN A,($FE)          ; vertical sync on (the NMI generator is off)
                    LD B,100
            vs:     DJNZ vs
                    OUT ($FF),A         ; and off
                    LD DE,318           ; about 40 empty lines
            top:    DEC DE
                    LD A,D
                    OR E
                    JR NZ,top
                    LD SP,table
                    LD HL,$C800         ; the row of NOPs, executed in the echo of $4800
                    LD E,48
                    ; synchronise with the ULA's line timing: an interrupt (IM 2, vector at $4FFF)
                    LD A,$4F
                    LD I,A
                    IM 2
                    XOR A
                    LD R,A              ; R bit 6 = 0: the ULA pulls /INT
                    EI
                    NOP                 ; the interrupt comes here
            hold:   JR hold
            sync:   POP AF              ; the return address; from here on fixed to the line
            line:   POP BC              ; B = I, C = R - 1: the bitmap line
                    LD A,B
                    LD I,A
                    LD A,C
                    LD R,A
                    JP (HL)             ; 32 NOPs show I*256+R ... +31, then JP back
            back:   NOP
                    NOP
                    LD A,0
                    DEC E
                    JP NZ,line          ; 207 T-states per line, exactly one scan line
                    LD DE,1700          ; the rest of the frame
            bottom: DEC DE
                    LD A,D
                    OR E
                    JR NZ,bottom
                    JP frame
                    DW 0                ; room for the return address the interrupt pushes
            table:
            """;

    private static ZX81 machine(boolean wrx) {
        ZX81 m = new ZX81(new byte[8192], 16);
        m.setWrx(wrx);
        StringBuilder src = new StringBuilder(DRIVER);
        int[] lows = {0x00, 0x20, 0x40, 0x80, 0xA0, 0xC0};      // R - 1; R counts 7 bits, so 6 lines a page
        for (int k = 0; k < LINES; k++) {
            int page = 0x50 + k / 6;
            int low = lows[k % 6];
            src.append(String.format("        DW $%04X%n", (page << 8) | low));
            for (int j = 0; j < 32; j++) {
                m.poke((page << 8) | (low + 1 + j), bitmap(k, j));
            }
        }
        AsmResult r = Z80Asm.assemble(src.toString(), "wrx.asm");
        assertTrue(r.isOk(), r.describeProblems());
        byte[] code = r.getBytes();
        for (int i = 0; i < code.length; i++) {
            m.poke(r.getStart() + i, code[i] & 0xFF);
        }
        for (int i = 0; i < 32; i++) {
            m.poke(0x4800 + i, 0x00);                            // NOP
        }
        int sync = r.getLabels().get("SYNC");
        m.poke(0x4FFF, sync & 0xFF);                             // the IM 2 vector
        m.poke(0x5000, sync >> 8);
        int back = r.getLabels().get("BACK");
        m.poke(0x4820, 0xC3);                                    // JP back
        m.poke(0x4821, back & 0xFF);
        m.poke(0x4822, back >> 8);
        m.getCpu().setPC(r.getStart());
        // three frames, then stop just before the next vertical sync: the raster is complete
        int frameAddress = r.getLabels().get("FRAME");
        int frames = 0;
        for (int steps = 0; frames < 4; steps++) {
            if (steps > 2_000_000) {
                throw new AssertionError(String.format("the driver does not come round (PC %04X)",
                        m.getCpu().getPC()));
            }
            m.step();
            if (m.getCpu().getPC() == frameAddress) {
                frames++;
            }
        }
        return m;
    }

    private static int lineAt(ZX81 m, int x, int y, int k) {
        int wrong = 0;
        for (int j = 0; j < 32; j++) {
            int v = bitmap(k, j);
            for (int b = 0; b < 8; b++) {
                boolean black = m.rasterPixel(x + j * 8 + b, y) == ZX81.BLACK;
                if (black != ((v & (0x80 >> b)) != 0)) {
                    wrong++;
                }
            }
        }
        return wrong;
    }

    @Test
    public void wrxBitmap() {
        ZX81 m = machine(true);
        // find the first line in the raster
        int x0 = -1;
        int y0 = -1;
        for (int y = 0; y < ZX81.RASTER_HEIGHT && x0 < 0; y++) {
            for (int x = 0; x + 256 <= ZX81.RASTER_WIDTH; x++) {
                if (lineAt(m, x, y, 0) == 0) {
                    x0 = x;
                    y0 = y;
                    break;
                }
            }
        }
        assertTrue(x0 >= 0, "line 0 of the bitmap is not in the picture");
        for (int k = 1; k < LINES; k++) {
            assertEquals(0, lineAt(m, x0, y0 + k, k), "bitmap line " + k);
        }
    }

    /** A RAM pack that does not answer during refresh: no picture from RAM. */
    @Test
    public void withoutWrxNothingFromRam() {
        ZX81 m = machine(false);
        for (int y = 0; y < ZX81.RASTER_HEIGHT; y++) {
            for (int x = 0; x < ZX81.RASTER_WIDTH; x++) {
                if (m.rasterPixel(x, y) == ZX81.BLACK) {
                    throw new AssertionError("black at " + x + "," + y);
                }
            }
        }
    }

    /** I in the ROM: the ULA's address (I, character code, line counter) - pseudo hi-res. */
    @Test
    public void patternsFromTheRom() {
        byte[] rom = new byte[8192];
        for (int i = 0; i < rom.length; i++) {
            rom[i] = (byte) (i * 7);
        }
        ZX81 m = new ZX81(rom, 16);
        m.setRam8k(true);
        m.poke(0x2345, 0x99);
        assertEquals(0x99, m.peek(0x2345));
        assertEquals(0x99, m.peek(0xA345));                      // its echo
        m.setRam8k(false);
        assertEquals(rom[0x0345] & 0xFF, m.peek(0x2345));
    }
}
