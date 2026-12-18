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

/**
 * The MOS 6569 VIC-II (PAL): 312 lines of 63 cycles, emulated cycle by
 * cycle after Christian Bauer's description "The MOS 6567/6569 video
 * controller (VIC-II) and its application in the Commodore 64".
 * <p>
 * Every call of {@link #cycle()} does the work of one system cycle: the
 * memory accesses of the VIC (c-, g- and later s-accesses), the bad line
 * logic that stops the CPU (BA), the raster interrupt, the border and the
 * eight pixels drawn in that cycle. The CPU's accesses fall into the second
 * half of the cycle, after {@code cycle()}.
 * <p>
 * X coordinates are the VIC's sprite coordinates: the 40 columns are at X
 * 24..343. Cycle 14 draws X 0..7, cycle 63 X 392..399, cycles 1..13 the
 * rest of the line (X 400..503, the left border of the next line on screen).
 */
public class VIC6569 {

    /** What the VIC sees: 16 KB of memory in the bank CIA 2 selects. */
    public interface Memory {
        /** Reads from the VIC's 14-bit address space (bank applied by the machine). */
        int vicRead(int address);

        /** The colour RAM (4 bits) at 0..1023. */
        int colorRam(int index);
    }

    public static final int CYCLES_PER_LINE = 63;
    public static final int LINES = 312;

    /** The visible part of the picture: X -8..375, lines 14..285 (32 pixels of border left and right). */
    public static final int SCREEN_WIDTH = 384;
    public static final int SCREEN_HEIGHT = 272;
    public static final int SCREEN_X0 = -8;
    public static final int SCREEN_Y0 = 14;

    /** The 16 colours (RGB), after Philip "Pepto" Timmermann's measurements. */
    public static final int[] PALETTE = {
        0x000000, 0xFFFFFF, 0x68372B, 0x70A4B2, 0x6F3D86, 0x588D43, 0x352879, 0xB8C76F,
        0x6F4F25, 0x433900, 0x9A6759, 0x444444, 0x6C6C6C, 0x9AD284, 0x6C5EB5, 0x959595
    };

    private final Memory mem;
    private final int[] screen = new int[SCREEN_WIDTH * SCREEN_HEIGHT];
    private final int[] shown = new int[SCREEN_WIDTH * SCREEN_HEIGHT];
    private long frames;

    // registers
    private final int[] reg = new int[0x40];
    private int rasterCompare;
    private int irqFlags;
    private int irqMask;

    // position
    private int raster;
    private int cyc = 1;

    // display logic
    private int vc;
    private int vcBase;
    private int rc;
    private int vmli;
    private boolean displayState;
    private boolean badLine;
    private boolean badLinesEnabled;
    private boolean ba = true;
    private final int[] matrix = new int[40];
    private final int[] colors = new int[40];
    /** Graphics data per column of the current line (g-accesses). */
    private final int[] gdata = new int[40];
    private final int[] gchar = new int[40];
    private final int[] gcolor = new int[40];
    private final boolean[] gvalid = new boolean[40];

    // border
    private boolean mainBorder = true;
    private boolean verticalBorder = true;

    // sprites
    private int spriteSpriteCollision;
    private int spriteDataCollision;
    private final boolean[] spriteDma = new boolean[8];
    private final boolean[] spriteDisplay = new boolean[8];
    private final boolean[] spriteExpandY = new boolean[8];
    private final int[] spriteMc = new int[8];
    private final int[] spriteMcBase = new int[8];
    private final int[] spriteFetch = new int[8];
    /** The 24 bits of each sprite for the line being drawn, and whether it shows. */
    private final int[] spriteData = new int[8];
    private int spriteActive;
    /** Set by pixel(): the graphics pixel is foreground (sprites with priority go behind it). */
    private boolean foreground;

    public VIC6569(Memory mem) {
        this.mem = mem;
        reset();
    }

    public void reset() {
        java.util.Arrays.fill(reg, 0);
        rasterCompare = 0;
        irqFlags = 0;
        irqMask = 0;
        raster = 0;
        cyc = 1;
        vc = vcBase = rc = vmli = 0;
        displayState = false;
        badLine = false;
        ba = true;
        spriteSpriteCollision = spriteDataCollision = 0;
        spriteActive = 0;
        for (int n = 0; n < 8; n++) {
            spriteDma[n] = spriteDisplay[n] = false;
            spriteExpandY[n] = true;
            spriteMc[n] = spriteMcBase[n] = spriteData[n] = 0;
        }
    }

    // ------------------------------------------------------------------
    // registers
    // ------------------------------------------------------------------

    public int read(int r) {
        r &= 0x3F;
        switch (r) {
            case 0x11:
                return (reg[0x11] & 0x7F) | ((raster & 0x100) >> 1);
            case 0x12:
                return raster & 0xFF;
            case 0x16:
                return reg[0x16] | 0xC0;
            case 0x18:
                return reg[0x18] | 0x01;
            case 0x19:
                return irqFlags | ((irqFlags & irqMask) != 0 ? 0x80 : 0) | 0x70;
            case 0x1A:
                return irqMask | 0xF0;
            case 0x1E: {
                int v = spriteSpriteCollision;
                spriteSpriteCollision = 0;
                return v;
            }
            case 0x1F: {
                int v = spriteDataCollision;
                spriteDataCollision = 0;
                return v;
            }
            default:
                if (r >= 0x20 && r <= 0x2E) {
                    return reg[r] | 0xF0;
                }
                if (r >= 0x2F) {
                    return 0xFF;
                }
                return reg[r];
        }
    }

    public void write(int r, int v) {
        r &= 0x3F;
        v &= 0xFF;
        switch (r) {
            case 0x11:
                reg[0x11] = v;
                rasterCompare = (rasterCompare & 0xFF) | ((v & 0x80) << 1);
                checkRasterCompare();
                updateBadLine();
                break;
            case 0x12:
                rasterCompare = (rasterCompare & 0x100) | v;
                checkRasterCompare();
                break;
            case 0x19:
                irqFlags &= ~(v & 0x0F);
                break;
            case 0x1A:
                irqMask = v & 0x0F;
                break;
            case 0x1E:
            case 0x1F:
                break;
            default:
                if (r < 0x2F) {
                    reg[r] = v;
                }
                break;
        }
    }

    /** The /IRQ output. */
    public boolean isIrq() {
        return (irqFlags & irqMask) != 0;
    }

    /** BA: false while the VIC needs the bus (the CPU stops at its next read). */
    public boolean isBa() {
        return ba;
    }

    public int getRasterCompare() {
        return rasterCompare;
    }

    public int getRaster() {
        return raster;
    }

    /** The cycle in the line that the next {@link #cycle()} call does (1..63). */
    public int getCycle() {
        return cyc;
    }

    public int peekRegister(int r) {
        r &= 0x3F;
        return r == 0x19 ? read(0x19) : r == 0x1E ? spriteSpriteCollision
                : r == 0x1F ? spriteDataCollision : read(r);
    }

    // ------------------------------------------------------------------
    // the cycle
    // ------------------------------------------------------------------

    private void checkRasterCompare() {
        // the comparison happens at the start of each line; a write that makes
        // the compare value equal to the current line triggers at once
        if (raster == rasterCompare && (cyc > 1 || raster != 0)) {
            irqFlags |= 0x01;
        }
    }

    private void updateBadLine() {
        badLine = badLinesEnabled && raster >= 0x30 && raster <= 0xF7
                && (raster & 7) == (reg[0x11] & 7);
        if (badLine) {
            displayState = true;
        }
    }

    /** Does one cycle and draws its eight pixels. */
    public void cycle() {
        // the raster interrupt: line 0 compares in cycle 2, the others in cycle 1
        if (cyc == 1 && raster != 0 && raster == rasterCompare) {
            irqFlags |= 0x01;
        }
        if (cyc == 2 && raster == 0 && rasterCompare == 0) {
            irqFlags |= 0x01;
        }
        if (raster == 0x30 && cyc == 1) {
            badLinesEnabled = false;
        }
        if (raster == 0x30 && (reg[0x11] & 0x10) != 0) {
            badLinesEnabled = true;
        }
        updateBadLine();

        spritesBeforeAccess();

        // BA: low from 3 cycles before the c-accesses (cycle 12) to cycle 54,
        // and around the s-accesses of every sprite with DMA
        boolean low = badLine && cyc >= 12 && cyc <= 54;
        for (int n = 0; n < 8 && !low; n++) {
            if (spriteDma[n]) {
                int d = (cyc - SPRITE_P_CYCLE[n] + 3 + 63) % 63;   // 0..4 = BA low
                low = d <= 4;
            }
        }
        ba = !low;

        spriteAccess();

        if (cyc == 14) {
            vc = vcBase;
            vmli = 0;
            if (badLine) {
                rc = 0;
            }
        }
        // first half of the cycle: g-access, second half: c-access for the next column
        if (cyc >= 16 && cyc <= 55) {
            gAccess(cyc - 16);
        }
        if (cyc >= 15 && cyc <= 54 && badLine) {
            cAccess();
        }
        if (cyc == 58) {
            if (rc == 7) {
                displayState = false;
                vcBase = vc;
            }
            if (displayState || badLine) {
                rc = (rc + 1) & 7;
            }
        }

        draw();

        if (++cyc > CYCLES_PER_LINE) {
            cyc = 1;
            endOfLine();
        }
    }

    /** The cycle of the p-access (sprite pointer) of each sprite; s-accesses follow. */
    private static final int[] SPRITE_P_CYCLE = {58, 60, 62, 1, 3, 5, 7, 9};

    /** The sprite logic of Bauer's section 3.8.1, steps 1-4, 6 and 7. */
    private void spritesBeforeAccess() {
        int enable = reg[0x15];
        int expandY = reg[0x17];
        for (int n = 0; n < 8; n++) {
            int bit = 1 << n;
            if ((expandY & bit) == 0) {
                spriteExpandY[n] = true;                    // 1.
            }
            if (cyc == 55 && (expandY & bit) != 0) {
                spriteExpandY[n] = !spriteExpandY[n];       // 2.
            }
            if ((cyc == 55 || cyc == 56) && (enable & bit) != 0
                    && reg[2 * n + 1] == (raster & 0xFF) && !spriteDma[n]) {
                spriteDma[n] = true;                        // 3.
                spriteMcBase[n] = 0;
                if ((expandY & bit) != 0) {
                    spriteExpandY[n] = false;
                }
            }
            if (cyc == 58) {                                // 4.
                spriteMc[n] = spriteMcBase[n];
                if (spriteDma[n] && reg[2 * n + 1] == (raster & 0xFF)) {
                    spriteDisplay[n] = true;
                }
            }
            if (cyc == 15 && spriteExpandY[n]) {            // 6.
                spriteMcBase[n] = (spriteMcBase[n] + 2) & 0x3F;
            }
            if (cyc == 16) {                                // 7.
                if (spriteExpandY[n]) {
                    spriteMcBase[n] = (spriteMcBase[n] + 1) & 0x3F;
                }
                if (spriteMcBase[n] == 63) {
                    spriteDma[n] = false;
                    spriteDisplay[n] = false;
                }
            }
        }
        if (cyc == 1) {
            // the data fetched at the end of the last line (sprites 0-2) shows from now on
            for (int n = 0; n < 3; n++) {
                latchSprite(n);
            }
        }
    }

    /** p- and s-accesses (step 5): pointer and first byte, then two more bytes. */
    private void spriteAccess() {
        for (int n = 0; n < 8; n++) {
            int p = SPRITE_P_CYCLE[n];
            if (cyc != p && cyc != (p % 63) + 1) {
                continue;
            }
            if (!spriteDma[n]) {
                if (cyc == p) {
                    spriteFetch[n] = -1;
                } else if (n >= 3) {
                    latchSprite(n);                         // nothing to show in this line
                }
                continue;
            }
            int vm = (reg[0x18] & 0xF0) << 6;
            if (cyc == p) {
                int pointer = mem.vicRead(vm | 0x3F8 | n);
                spriteFetch[n] = (pointer << 6);
                spriteData[n] = mem.vicRead(spriteFetch[n] | spriteMc[n]) << 16;
                spriteMc[n] = (spriteMc[n] + 1) & 0x3F;
            } else {
                spriteData[n] |= mem.vicRead(spriteFetch[n] | spriteMc[n]) << 8;
                spriteMc[n] = (spriteMc[n] + 1) & 0x3F;
                spriteData[n] |= mem.vicRead(spriteFetch[n] | spriteMc[n]);
                spriteMc[n] = (spriteMc[n] + 1) & 0x3F;
                if (n >= 3) {
                    latchSprite(n);                         // fetched in the new line
                }
            }
        }
    }

    private final int[] spriteLine = new int[8];

    private void latchSprite(int n) {
        if (spriteDisplay[n] && spriteFetch[n] >= 0) {
            spriteLine[n] = spriteData[n];
            spriteActive |= 1 << n;
        } else {
            spriteActive &= ~(1 << n);
        }
    }

    private void endOfLine() {
        if (raster == bottomLine()) {
            verticalBorder = true;
        } else if (raster == topLine() && (reg[0x11] & 0x10) != 0) {
            verticalBorder = false;
        }
        raster++;
        if (raster == LINES) {
            raster = 0;
            vcBase = 0;
            frames++;
            System.arraycopy(screen, 0, shown, 0, screen.length);
        }
    }

    private int topLine() {
        return (reg[0x11] & 0x08) != 0 ? 51 : 55;
    }

    private int bottomLine() {
        return (reg[0x11] & 0x08) != 0 ? 250 : 246;
    }

    private void cAccess() {
        int vm = (reg[0x18] & 0xF0) << 6;
        matrix[vmli] = mem.vicRead(vm | vc);
        colors[vmli] = mem.colorRam(vc) & 0x0F;
    }

    private void gAccess(int column) {
        int ctrl1 = reg[0x11];
        boolean ecm = (ctrl1 & 0x40) != 0;
        boolean bmm = (ctrl1 & 0x20) != 0;
        if (!displayState) {
            gdata[column] = mem.vicRead(ecm ? 0x39FF : 0x3FFF);
            gchar[column] = 0;
            gcolor[column] = 0;
            gvalid[column] = false;
            return;
        }
        int c = matrix[vmli];
        int addr;
        if (bmm) {
            addr = ((reg[0x18] & 0x08) << 10) | (vc << 3) | rc;
        } else {
            addr = ((reg[0x18] & 0x0E) << 10) | ((ecm ? c & 0x3F : c) << 3) | rc;
        }
        if (ecm) {
            addr &= 0x39FF;
        }
        gdata[column] = mem.vicRead(addr);
        gchar[column] = c;
        gcolor[column] = colors[vmli];
        gvalid[column] = true;
        vc = (vc + 1) & 0x3FF;
        vmli = (vmli + 1) & 0x3F;
    }

    // ------------------------------------------------------------------
    // pixels
    // ------------------------------------------------------------------

    private void draw() {
        int x0 = cyc >= 14 ? (cyc - 14) * 8 : 400 + (cyc - 1) * 8;
        int y = raster - SCREEN_Y0;
        boolean visibleLine = y >= 0 && y < SCREEN_HEIGHT;
        int xs = x0 >= 400 ? x0 - 504 : x0;        // cycles 1-13: left of X 0 on the screen
        int base = y * SCREEN_WIDTH - SCREEN_X0;
        int border = reg[0x20] & 0x0F;
        int ctrl2 = reg[0x16];
        int left = (ctrl2 & 0x08) != 0 ? 24 : 31;
        int right = (ctrl2 & 0x08) != 0 ? 344 : 335;
        for (int i = 0; i < 8; i++) {
            int x = x0 + i;
            // the main border flip-flop
            if (x == right) {
                mainBorder = true;
            }
            if (x == left) {
                if (raster == bottomLine()) {
                    verticalBorder = true;
                } else if (raster == topLine() && (reg[0x11] & 0x10) != 0) {
                    verticalBorder = false;
                }
                if (!verticalBorder) {
                    mainBorder = false;
                }
            }
            int color;
            if (mainBorder) {
                foreground = false;
                color = border;
            } else {
                color = pixel(x);
            }
            if (spriteActive != 0) {
                int sprite = sprites(x, mainBorder);
                if (sprite >= 0 && !mainBorder) {
                    int n = sprite >> 4;
                    if (!(foreground && (reg[0x1B] & (1 << n)) != 0)) {
                        color = sprite & 0x0F;
                    }
                }
            }
            if (!visibleLine) {
                continue;
            }
            int sx = xs + i;
            if (sx < SCREEN_X0 || sx >= SCREEN_X0 + SCREEN_WIDTH) {
                continue;
            }
            screen[base + sx] = PALETTE[color];
        }
    }

    /**
     * The sprites at X: collisions are registered, the result is the
     * sprite with the highest priority (lowest number) as n * 16 + colour,
     * or -1.
     */
    private int sprites(int x, boolean inBorder) {
        int result = -1;
        int hits = 0;
        int msb = reg[0x10];
        int expandX = reg[0x1D];
        int multi = reg[0x1C];
        for (int n = 0; n < 8; n++) {
            int bit = 1 << n;
            if ((spriteActive & bit) == 0) {
                continue;
            }
            int sx = reg[2 * n] | ((msb & bit) != 0 ? 0x100 : 0);
            int rel = x - sx;
            if (rel < 0) {
                rel += 504;
            }
            int idx = (expandX & bit) != 0 ? rel >> 1 : rel;
            if (idx >= 24) {
                continue;
            }
            int data = spriteLine[n];
            int color;
            if ((multi & bit) != 0) {
                int bits = (data >> (22 - (idx & ~1))) & 3;
                if (bits == 0) {
                    continue;
                }
                color = bits == 1 ? reg[0x25] : bits == 2 ? reg[0x27 + n] : reg[0x26];
            } else {
                if (((data >> (23 - idx)) & 1) == 0) {
                    continue;
                }
                color = reg[0x27 + n];
            }
            hits |= bit;
            if (result < 0) {
                result = (n << 4) | (color & 0x0F);
            }
        }
        if (hits != 0) {
            if ((hits & (hits - 1)) != 0) {
                if (spriteSpriteCollision == 0) {
                    irqFlags |= 0x04;
                }
                spriteSpriteCollision |= hits;
            }
            if (foreground && !inBorder) {
                if (spriteDataCollision == 0) {
                    irqFlags |= 0x02;
                }
                spriteDataCollision |= hits;
            }
        }
        return result;
    }

    /** The colour of the graphics (and background) at X; sets {@link #foreground}. */
    private int pixel(int x) {
        foreground = false;
        int xscroll = reg[0x16] & 7;
        int px = x - 24 - xscroll;
        int bg0 = reg[0x21] & 0x0F;
        if (px < 0 || px >= 320) {
            return bg0;
        }
        int col = px >> 3;
        int bit = px & 7;
        int data = gdata[col];
        int ctrl1 = reg[0x11];
        int mode = ((ctrl1 & 0x60) | (reg[0x16] & 0x10)) >> 4;   // ECM BMM MCM
        int c = gchar[col];
        int color = gcolor[col];
        switch (mode) {
            case 0: // standard text
                foreground = ((data << bit) & 0x80) != 0;
                return foreground ? color : bg0;
            case 1: // multicolour text
                if ((color & 0x08) == 0) {
                    foreground = ((data << bit) & 0x80) != 0;
                    return foreground ? color & 7 : bg0;
                }
                return mcFg((data >> (6 - (bit & 6))) & 3, bg0, reg[0x22] & 0x0F,
                        reg[0x23] & 0x0F, color & 7);
            case 2: // standard bitmap
                foreground = ((data << bit) & 0x80) != 0;
                return foreground ? c >> 4 : c & 0x0F;
            case 3: // multicolour bitmap
                return mcFg((data >> (6 - (bit & 6))) & 3, bg0, c >> 4, c & 0x0F, color);
            case 4: { // extended background colour
                if (((data << bit) & 0x80) != 0) {
                    foreground = true;
                    return color;
                }
                return reg[0x21 + (c >> 6)] & 0x0F;
            }
            default: { // invalid modes: black, but the foreground still counts
                if ((mode & 1) != 0 && (mode != 5 || (color & 8) != 0)) {
                    foreground = ((data >> (6 - (bit & 6))) & 2) != 0;
                } else {
                    foreground = ((data << bit) & 0x80) != 0;
                }
                return 0;
            }
        }
    }

    /** Multicolour pixel: 10 and 11 are foreground (for sprite priority and collisions). */
    private int mcFg(int bits, int c0, int c1, int c2, int c3) {
        foreground = bits >= 2;
        return mc(bits, c0, c1, c2, c3);
    }

    private static int mc(int bits, int c0, int c1, int c2, int c3) {
        switch (bits) {
            case 0:
                return c0;
            case 1:
                return c1;
            case 2:
                return c2;
            default:
                return c3;
        }
    }

    /** The last complete picture (RGB, SCREEN_WIDTH x SCREEN_HEIGHT). */
    public int[] getScreen() {
        return shown;
    }

    public long getFrames() {
        return frames;
    }
}
