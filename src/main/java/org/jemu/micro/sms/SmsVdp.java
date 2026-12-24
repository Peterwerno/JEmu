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
package org.jemu.micro.sms;

import java.util.Arrays;

/**
 * The video chip of the Sega Master System (315-5124), in its "mode 4":
 * 256 x 192 pixels from 8 x 8 tiles with 16 colours each, out of a palette
 * of 32 (two palettes of 16) from 64 colours, and 64 sprites.
 * <p>
 * 16 KB of VRAM hold the tiles (32 bytes each, four bit planes per row),
 * the name table (32 x 28 entries of two bytes: tile 0-511, flip horizontal
 * and vertical, palette, priority over sprites) and the sprite attribute
 * table (64 Y positions, then X and tile number pairs). The CPU reaches VRAM
 * and the colour RAM (CRAM) through two ports: the control port takes two
 * bytes (an address and a command: read VRAM, write VRAM, write a register,
 * write CRAM), the data port reads and writes, the address counting up.
 * <p>
 * The picture is made line by line ({@link #line}): the background with
 * horizontal and vertical scrolling (the top two rows can be kept from
 * scrolling sideways, the right eight columns from scrolling up and down,
 * the leftmost column can be blanked), then up to eight sprites per line
 * (8 x 8 or 8 x 16, doubled in size if zoomed; a ninth sets the overflow
 * flag, overlapping sprite pixels the collision flag). The interrupts: one
 * per frame at the start of the bottom border, and a line interrupt every
 * n+1 lines (register 10).
 * <p>
 * The legacy TMS9918 modes of the SG-1000 are not emulated: with mode 4
 * off the screen shows the backdrop colour.
 */
public final class SmsVdp {

    public static final int WIDTH = 256;
    public static final int HEIGHT = 192;

    private final byte[] vram = new byte[0x4000];
    private final int[] cram = new int[32];
    private final int[] reg = new int[16];
    private final int[] screen = new int[WIDTH * HEIGHT];

    private int address;
    private int code;
    private boolean secondByte;
    private int latch;
    private int readBuffer;
    private int status;                   // bit 7 frame interrupt, 6 sprite overflow, 5 collision
    private boolean lineInterrupt;
    private int lineCounter;
    private int vScrollLatched;

    // per line
    private final int[] bgColour = new int[WIDTH];
    private final boolean[] bgOverSprites = new boolean[WIDTH];
    private final boolean[] spriteHere = new boolean[WIDTH];

    /** RGB of the 64 colours: 2 bits each, --BBGGRR. */
    private static final int[] RGB = new int[64];

    static {
        for (int c = 0; c < 64; c++) {
            int r = (c & 3) * 85;
            int g = ((c >> 2) & 3) * 85;
            int b = ((c >> 4) & 3) * 85;
            RGB[c] = (r << 16) | (g << 8) | b;
        }
    }

    public SmsVdp() {
        reset();
    }

    /** Power on: registers as they are commonly found (the BIOS would set them), VRAM cleared. */
    public final void reset() {
        Arrays.fill(vram, (byte) 0);
        Arrays.fill(cram, 0);
        Arrays.fill(reg, 0);
        reg[2] = 0x0E;                     // name table 3800
        reg[5] = 0x7E;                     // sprite table 3F00
        reg[10] = 0xFF;
        address = 0;
        code = 0;
        secondByte = false;
        readBuffer = 0;
        status = 0;
        lineInterrupt = false;
        lineCounter = 0xFF;
        Arrays.fill(screen, 0);
    }

    // ------------------------------------------------------------------
    // the ports
    // ------------------------------------------------------------------

    /** Control port (BF): two bytes, address low, then address high with the command in bits 6-7. */
    public void writeControl(int v) {
        if (!secondByte) {
            latch = v;
            address = (address & 0x3F00) | v;
            secondByte = true;
            return;
        }
        secondByte = false;
        code = (v >> 6) & 3;
        address = ((v & 0x3F) << 8) | latch;
        if (code == 0) {
            readBuffer = vram[address] & 0xFF;          // read: the first byte is fetched now
            address = (address + 1) & 0x3FFF;
        } else if (code == 2) {
            reg[v & 0x0F] = latch;
        }
    }

    /** Data port (BE): write VRAM or CRAM. */
    public void writeData(int v) {
        secondByte = false;
        if (code == 3) {
            cram[address & 0x1F] = v & 0x3F;
        } else {
            vram[address] = (byte) v;
        }
        readBuffer = v;
        address = (address + 1) & 0x3FFF;
    }

    /** Data port (BE) read: the byte fetched before; then the next one. */
    public int readData() {
        secondByte = false;
        int v = readBuffer;
        readBuffer = vram[address] & 0xFF;
        address = (address + 1) & 0x3FFF;
        return v;
    }

    /** Status (BF read): the flags; reading clears them and the pending interrupts. */
    public int readStatus() {
        secondByte = false;
        int v = status | 0x1F;
        status = 0;
        lineInterrupt = false;
        return v;
    }

    /** The status without clearing it (debugger). */
    public int peekStatus() {
        return status;
    }

    /** /INT: the frame interrupt (register 1 bit 5) or the line interrupt (register 0 bit 4). */
    public boolean irq() {
        return ((status & 0x80) != 0 && (reg[1] & 0x20) != 0) || (lineInterrupt && (reg[0] & 0x10) != 0);
    }

    public int getRegister(int r) {
        return reg[r & 0x0F];
    }

    public int peekVram(int a) {
        return vram[a & 0x3FFF] & 0xFF;
    }

    public void pokeVram(int a, int v) {
        vram[a & 0x3FFF] = (byte) v;
    }

    public int getCram(int i) {
        return cram[i & 0x1F];
    }

    /** RGB of one of the 64 colours. */
    public static int rgb(int colour) {
        return RGB[colour & 0x3F];
    }

    /** RGB of the backdrop (overscan) colour, register 7 in the sprite palette. */
    public int backdrop() {
        return RGB[cram[16 + (reg[7] & 0x0F)]];
    }

    /** The picture, 256 x 192 RGB, as far as drawn. */
    public int[] getScreen() {
        return screen;
    }

    // ------------------------------------------------------------------
    // a line
    // ------------------------------------------------------------------

    /**
     * The VDP at the start of a line (0 = the first line of the picture):
     * draws it if it is one of the 192, counts the line interrupt, sets the
     * frame interrupt flag at line 193.
     */
    public void line(int y) {
        if (y == 0) {
            vScrollLatched = reg[9];          // vertical scroll changes take effect with the next frame
        }
        if (y < HEIGHT) {
            draw(y);
        }
        if (y <= HEIGHT) {
            if (--lineCounter < 0) {
                lineCounter = reg[10];
                lineInterrupt = true;
            }
        } else {
            lineCounter = reg[10];
        }
        if (y == HEIGHT + 1) {
            status |= 0x80;
        }
    }

    private void draw(int y) {
        int row = y * WIDTH;
        int backdrop = backdrop();
        if ((reg[1] & 0x40) == 0 || (reg[0] & 0x04) == 0) {
            Arrays.fill(screen, row, row + WIDTH, backdrop);       // display off (or a legacy mode)
            return;
        }
        // background
        int nameBase = (reg[2] & 0x0E) << 10;
        int hScroll = (reg[0] & 0x40) != 0 && y < 16 ? 0 : reg[8];
        for (int x = 0; x < WIDTH; x++) {
            int vScroll = (reg[0] & 0x80) != 0 && x >= 192 ? 0 : vScrollLatched;
            int by = (y + vScroll) % 224;
            int bx = (x - hScroll) & 0xFF;
            int entry = nameBase + ((by >> 3) * 32 + (bx >> 3)) * 2;
            int lo = vram[entry] & 0xFF;
            int hi = vram[entry + 1] & 0xFF;
            int tile = lo | ((hi & 1) << 8);
            int py = (hi & 4) != 0 ? 7 - (by & 7) : by & 7;
            int px = (hi & 2) != 0 ? 7 - (bx & 7) : bx & 7;
            int c = pixel((tile * 32 + py * 4) & 0x3FFF, px);
            bgOverSprites[x] = (hi & 0x10) != 0 && c != 0;
            bgColour[x] = RGB[cram[((hi & 8) << 1) + c]];
        }
        // sprites
        Arrays.fill(spriteHere, false);
        int satBase = (reg[5] & 0x7E) << 7;
        int patternBase = (reg[6] & 4) << 11;
        boolean tall = (reg[1] & 2) != 0;
        boolean zoom = (reg[1] & 1) != 0;
        int height = (tall ? 16 : 8) * (zoom ? 2 : 1);
        int found = 0;
        for (int i = 0; i < 64; i++) {
            int sy = vram[satBase + i] & 0xFF;
            if (sy == 0xD0) {
                break;                          // the end of the list (192-line mode)
            }
            int dy = (y - sy - 1) & 0xFF;
            if (dy >= height) {
                continue;
            }
            if (++found > 8) {
                status |= 0x40;                 // a ninth sprite on this line: overflow
                break;
            }
            int sx = vram[satBase + 0x80 + i * 2] & 0xFF;
            int n = vram[satBase + 0x81 + i * 2] & 0xFF;
            if ((reg[0] & 8) != 0) {
                sx -= 8;
            }
            if (tall) {
                n &= 0xFE;
            }
            int r = zoom ? dy >> 1 : dy;
            int pattern = (patternBase + (n + (r >> 3)) * 32 + (r & 7) * 4) & 0x3FFF;
            for (int p = 0; p < (zoom ? 16 : 8); p++) {
                int x = sx + p;
                if (x < 0 || x >= WIDTH) {
                    continue;
                }
                int c = pixel(pattern, zoom ? p >> 1 : p);
                if (c == 0) {
                    continue;
                }
                if (spriteHere[x]) {
                    status |= 0x20;             // two sprites meet: collision (the first one stays)
                    continue;
                }
                spriteHere[x] = true;
                if (!bgOverSprites[x]) {
                    bgColour[x] = RGB[cram[16 + c]];
                }
            }
        }
        System.arraycopy(bgColour, 0, screen, row, WIDTH);
        if ((reg[0] & 0x20) != 0) {
            Arrays.fill(screen, row, row + 8, backdrop);       // the leftmost column blanked
        }
    }

    /** Colour index 0-15 of pixel px (0 = left) in the four bit planes at address a. */
    private int pixel(int a, int px) {
        int bit = 7 - px;
        return ((vram[a] >> bit) & 1) | (((vram[a + 1] >> bit) & 1) << 1)
                | (((vram[a + 2] >> bit) & 1) << 2) | (((vram[a + 3] >> bit) & 1) << 3);
    }

    /** A few lines for the debugger. */
    public String describe() {
        StringBuilder sb = new StringBuilder("VDP registers:");
        for (int r = 0; r <= 10; r++) {
            sb.append(String.format(" R%d=%02X", r, reg[r]));
        }
        sb.append(String.format("%n  address %04X, command %d, status %02X, line counter %d%s%s",
                address, code, status, lineCounter, lineInterrupt ? ", line interrupt" : "",
                irq() ? ", /INT active" : ""));
        sb.append(String.format("%n  mode 4 %s, display %s, name table %04X, sprites %04X / patterns %04X, "
                + "scroll x %d y %d", (reg[0] & 4) != 0 ? "on" : "off", (reg[1] & 0x40) != 0 ? "on" : "off",
                (reg[2] & 0x0E) << 10, (reg[5] & 0x7E) << 7, (reg[6] & 4) << 11, reg[8], reg[9]));
        return sb.toString();
    }
}
