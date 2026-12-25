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
package org.jemu.micro.nes;

/**
 * The Ricoh 2C02, the NES's picture processing unit, dot by dot: 341 dots
 * per line, 262 lines (NTSC), three dots per CPU cycle.
 * <p>
 * The background is fetched eight dots per tile (nametable, attribute,
 * pattern low and high) into 16-bit shift registers, scrolled with the
 * internal registers v, t, x and w ("loopy" registers). Sprites are found
 * at the end of each line for the next one (eight at most, with the
 * hardware's faulty overflow search) and their patterns fetched at dots
 * 257-320. Sprite 0 hit, the vertical blank flag and its NMI, the read
 * buffer of $2007, the skipped dot of odd frames and the open bus of the
 * registers behave as on the chip. Every address the PPU puts on its bus is
 * reported to the mapper (the MMC3 counts lines with A12).
 */
public final class NesPpu {

    public static final int WIDTH = 256;
    public static final int HEIGHT = 240;
    public static final int DOTS = 341;

    private Mapper mapper;
    private final byte[] vram = new byte[0x1000];     // 2 KB in the console, 4 KB with four screens
    private final int[] palette = new int[32];
    private final int[] oam = new int[256];
    private final int[] screen = new int[WIDTH * HEIGHT];
    private final int[] rgb = NesPalette.table();
    private int lines = 262;

    // registers
    private int ctrl;
    private int mask;
    private int status;
    private int oamAddr;
    private int v;
    private int t;
    private int fineX;
    private boolean w;
    private int readBuffer;
    private int openBus;

    // position
    private int scanline;
    private int dot;
    private boolean oddFrame;
    private long frame;
    private long dotCount;
    private boolean suppressVbl;
    private boolean frameDone;
    private boolean skipDot;

    // background pipeline
    private int ntByte;
    private int atBits;
    private int patLo;
    private int patHi;
    private int shiftLo;
    private int shiftHi;
    private int atShiftLo;
    private int atShiftHi;

    // sprites of the current line
    private final int[] spX = new int[8];
    private final int[] spAttr = new int[8];
    private final int[] spLo = new int[8];
    private final int[] spHi = new int[8];
    private int spCount;
    private boolean spZeroInLine;
    // found for the next line
    private final int[] found = new int[8 * 4];
    private int foundCount;
    private boolean foundZero;
    private int overflowDot = -1;

    public NesPpu() {
        reset();
    }

    public void setMapper(Mapper mapper) {
        this.mapper = mapper;
    }

    /** 262 lines (NTSC) or 312 (PAL). */
    public void setLines(int lines) {
        this.lines = lines;
    }

    public void reset() {
        ctrl = 0;
        mask = 0;
        status = 0;
        w = false;
        t = 0;
        fineX = 0;
        readBuffer = 0;
        oddFrame = false;
        scanline = 0;
        dot = 0;
    }

    // ------------------------------------------------------------------
    // registers ($2000-$2007)
    // ------------------------------------------------------------------

    /** About 600 ms: a bit of the PPU's open bus not refreshed with 1 for that long reads 0. */
    private static final long DECAY = 600L * 5_369_318 / 1000;
    private final long[] refreshed = new long[8];

    /** Sets the bits in mask of the open-bus latch from value and refreshes them. */
    private void refresh(int value, int bits) {
        openBus = (openBus & ~bits) | (value & bits);
        for (int i = 0; i < 8; i++) {
            if ((bits >> i & 1) != 0) {
                refreshed[i] = dotCount;
            }
        }
    }

    /** The open-bus latch with the decayed bits cleared. */
    private int decayed() {
        for (int i = 0; i < 8; i++) {
            if ((openBus >> i & 1) != 0 && dotCount - refreshed[i] > DECAY) {
                openBus &= ~(1 << i);
            }
        }
        return openBus;
    }

    public int readRegister(int reg) {
        switch (reg & 7) {
            case 2 -> {
                int value = (status & 0xE0) | (decayed() & 0x1F);
                if (scanline == 241 && dot == 1) {
                    suppressVbl = true;                 // read just as the flag is set
                }
                status &= ~0x80;
                w = false;
                refresh(value, 0xE0);
                return value;
            }
            case 4 -> {
                int value = oam[oamAddr];
                if ((oamAddr & 3) == 2) {
                    value &= 0xE3;
                }
                refresh(value, 0xFF);
                return value;
            }
            case 7 -> {
                int value;
                int a = v & 0x3FFF;
                int bits;
                if (a >= 0x3F00) {
                    value = (readPalette(a) & 0x3F) | (decayed() & 0xC0);
                    readBuffer = read(a - 0x1000);
                    bits = 0x3F;
                } else {
                    value = readBuffer;
                    readBuffer = read(a);
                    bits = 0xFF;
                }
                incrementAfterAccess();
                refresh(value, bits);
                return value;
            }
            default -> {
                return decayed();
            }
        }
    }

    public void writeRegister(int reg, int value) {
        refresh(value, 0xFF);
        switch (reg & 7) {
            case 0 -> {
                ctrl = value;
                t = (t & ~0x0C00) | ((value & 3) << 10);
            }
            case 1 -> mask = value;
            case 3 -> oamAddr = value;
            case 4 -> {
                oam[oamAddr] = value;
                oamAddr = (oamAddr + 1) & 0xFF;
            }
            case 5 -> {
                if (!w) {
                    t = (t & ~0x001F) | (value >> 3);
                    fineX = value & 7;
                } else {
                    t = (t & ~0x73E0) | ((value & 7) << 12) | ((value & 0xF8) << 2);
                }
                w = !w;
            }
            case 6 -> {
                if (!w) {
                    t = (t & 0x00FF) | ((value & 0x3F) << 8);
                } else {
                    t = (t & 0xFF00) | value;
                    v = t;
                    mapper.ppuAddress(v & 0x3FFF, dotCount);
                }
                w = !w;
            }
            case 7 -> {
                write(v & 0x3FFF, value);
                incrementAfterAccess();
            }
            default -> {
            }
        }
    }

    /** $4014: a byte of sprite DMA. */
    public void writeOam(int value) {
        oam[oamAddr] = value;
        oamAddr = (oamAddr + 1) & 0xFF;
    }

    private void incrementAfterAccess() {
        if (renderingOn() && (scanline < 240 || scanline == lines - 1)) {
            incrementX();                               // the glitch during rendering
            incrementY();
        } else {
            v = (v + ((ctrl & 4) != 0 ? 32 : 1)) & 0x7FFF;
        }
        mapper.ppuAddress(v & 0x3FFF, dotCount);
    }

    /** The NMI output: vertical blank and enabled in PPUCTRL. */
    public boolean nmiLine() {
        return (status & 0x80) != 0 && (ctrl & 0x80) != 0;
    }

    // ------------------------------------------------------------------
    // memory
    // ------------------------------------------------------------------

    private int read(int a) {
        a &= 0x3FFF;
        if (a < 0x2000) {
            mapper.ppuAddress(a, dotCount);
            return mapper.ppuRead(a);
        }
        if (a < 0x3F00) {
            return vram[ntAddress(a)] & 0xFF;
        }
        return readPalette(a);
    }

    private void write(int a, int value) {
        a &= 0x3FFF;
        if (a < 0x2000) {
            mapper.ppuWrite(a, value);
        } else if (a < 0x3F00) {
            vram[ntAddress(a)] = (byte) value;
        } else {
            palette[paletteIndex(a)] = value & 0x3F;
        }
    }

    private int ntAddress(int a) {
        int table = (a >> 10) & 3;
        return mapper.nametablePage(table) << 10 | (a & 0x3FF);
    }

    private static int paletteIndex(int a) {
        int i = a & 0x1F;
        if ((i & 0x13) == 0x10) {
            i &= 0x0F;                                  // 3F10/14/18/1C mirror 3F00/04/08/0C
        }
        return i;
    }

    private int readPalette(int a) {
        int value = palette[paletteIndex(a)];
        return (mask & 1) != 0 ? value & 0x30 : value;
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    private boolean renderingOn() {
        return (mask & 0x18) != 0;
    }

    /** One dot. */
    public void tick() {
        dotCount++;
        int pre = lines - 1;
        boolean rendering = renderingOn();
        if (scanline < 240 || scanline == pre) {
            if (rendering) {
                renderDot(scanline == pre);
            }
            if (scanline < 240 && dot >= 1 && dot <= 256) {
                pixel(dot - 1);
            }
        }
        if (!rendering && dot == 257 && scanline < 240) {
            spCount = 0;                                // nothing was fetched
        }
        if (scanline == 241 && dot == 1) {
            if (!suppressVbl) {
                status |= 0x80;
            }
            suppressVbl = false;
            frameDone = true;
        } else if (scanline == pre && dot == 1) {
            status &= ~0xE0;
        }
        // next dot
        if (scanline == pre && dot == 338) {
            skipDot = oddFrame && rendering;            // decided a dot before
        }
        if (scanline == pre && dot == 339 && skipDot) {
            dot = 340;                                  // odd frames skip the last dot of the pre-render line
        }
        if (++dot > 340) {
            dot = 0;
            if (++scanline >= lines) {
                scanline = 0;
                oddFrame = !oddFrame;
                frame++;
            }
        }
    }

    private void renderDot(boolean preLine) {
        if ((dot >= 2 && dot <= 257) || (dot >= 322 && dot <= 337)) {
            shiftLo <<= 1;
            shiftHi <<= 1;
            atShiftLo <<= 1;
            atShiftHi <<= 1;
        }
        if ((dot >= 1 && dot <= 256) || (dot >= 321 && dot <= 336)) {
            switch (dot & 7) {
                case 1 -> {
                    reloadShifters();
                    ntByte = read(0x2000 | (v & 0x0FFF));
                }
                case 3 -> {
                    int at = read(0x23C0 | (v & 0x0C00) | ((v >> 4) & 0x38) | ((v >> 2) & 0x07));
                    int shift = ((v >> 4) & 4) | (v & 2);
                    atBits = (at >> shift) & 3;
                }
                case 5 -> patLo = read(bgAddress());
                case 7 -> patHi = read(bgAddress() + 8);
                case 0 -> {
                    incrementX();
                    if (dot == 256) {
                        incrementY();
                    }
                }
                default -> {
                }
            }
        } else if (dot == 257) {
            reloadShifters();
            v = (v & ~0x041F) | (t & 0x041F);
        }
        if (dot == 65) {
            evaluateSprites(preLine);
        }
        if (dot == overflowDot) {
            status |= 0x20;
            overflowDot = -1;
        } else if (dot == 337 || dot == 339) {
            read(0x2000 | (v & 0x0FFF));                // the two extra nametable fetches
        }
        if (preLine && dot >= 280 && dot <= 304) {
            v = (v & ~0x7BE0) | (t & 0x7BE0);
        }
        if (dot >= 257 && dot <= 320) {
            oamAddr = 0;
            int slot = (dot - 257) >> 3;
            int step = (dot - 257) & 7;
            if (step == 4 || step == 6) {
                fetchSprite(slot, step == 6);
            }
        }
    }

    private int bgAddress() {
        return ((ctrl & 0x10) << 8) | (ntByte << 4) | ((v >> 12) & 7);
    }

    private void reloadShifters() {
        shiftLo = (shiftLo & 0xFF00) | patLo;
        shiftHi = (shiftHi & 0xFF00) | patHi;
        atShiftLo = (atShiftLo & 0xFF00) | ((atBits & 1) != 0 ? 0xFF : 0);
        atShiftHi = (atShiftHi & 0xFF00) | ((atBits & 2) != 0 ? 0xFF : 0);
    }

    private void incrementX() {
        if ((v & 0x001F) == 31) {
            v &= ~0x001F;
            v ^= 0x0400;
        } else {
            v++;
        }
    }

    private void incrementY() {
        if ((v & 0x7000) != 0x7000) {
            v += 0x1000;
        } else {
            v &= ~0x7000;
            int y = (v & 0x03E0) >> 5;
            if (y == 29) {
                y = 0;
                v ^= 0x0800;
            } else if (y == 31) {
                y = 0;
            } else {
                y++;
            }
            v = (v & ~0x03E0) | (y << 5);
        }
    }

    // ------------------------------------------------------------------
    // sprites
    // ------------------------------------------------------------------

    private int spriteHeight() {
        return (ctrl & 0x20) != 0 ? 16 : 8;
    }

    /**
     * Dots 65-256: the sprites of the next line. A sprite out of range takes
     * two dots, one in range eight; after the eighth the PPU looks for a
     * ninth with the hardware's bug (it checks the wrong byte as Y) and sets
     * the overflow flag at the dot where it finds one.
     */
    private void evaluateSprites(boolean preLine) {
        foundCount = 0;
        foundZero = false;
        overflowDot = -1;
        if (preLine) {
            return;
        }
        int h = spriteHeight();
        int n = 0;
        int time = 65;
        for (; n < 64 && foundCount < 8; n++) {
            int y = oam[n * 4];
            int row = scanline - y;
            if (row >= 0 && row < h) {
                if (n == 0) {
                    foundZero = true;
                }
                System.arraycopy(oam, n * 4, found, foundCount * 4, 4);
                foundCount++;
                time += 8;
            } else {
                time += 2;
            }
        }
        int m = 0;
        while (n < 64 && time <= 256) {
            int y = oam[(n * 4 + m) & 0xFF];
            int row = scanline - y;
            time += 2;
            if (row >= 0 && row < h) {
                overflowDot = Math.min(time, 256);
                break;
            }
            n++;
            m = (m + 1) & 3;
        }
    }

    /** Dots 257-320: the pattern of one sprite slot (an empty slot fetches tile FF). */
    private void fetchSprite(int slot, boolean high) {
        int h = spriteHeight();
        int y;
        int tile;
        int attr;
        int x;
        if (slot < foundCount) {
            y = found[slot * 4];
            tile = found[slot * 4 + 1];
            attr = found[slot * 4 + 2];
            x = found[slot * 4 + 3];
        } else {
            y = 0xFF;
            tile = 0xFF;
            attr = 0;
            x = 0xFF;
        }
        int row = (scanline - y) & 0xFF;
        if (slot >= foundCount) {
            row = 0;
        }
        if ((attr & 0x80) != 0) {
            row = h - 1 - row;
        }
        int address;
        if (h == 16) {
            address = ((tile & 1) << 12) | ((tile & 0xFE) << 4);
            if (row >= 8) {
                address += 16;
            }
        } else {
            address = ((ctrl & 0x08) << 9) | (tile << 4);
        }
        address += (row & 7) + (high ? 8 : 0);
        int bits = read(address);
        if (slot >= foundCount) {
            bits = 0;
        } else if ((attr & 0x40) != 0) {
            bits = Integer.reverse(bits) >>> 24;
        }
        if (high) {
            spHi[slot] = bits;
            spAttr[slot] = attr;
            spX[slot] = x;
            if (slot == 7) {
                spCount = foundCount;
                spZeroInLine = foundZero;
            }
        } else {
            spLo[slot] = bits;
        }
    }

    // ------------------------------------------------------------------
    // pixels
    // ------------------------------------------------------------------

    private void pixel(int x) {
        int colour;
        if (!renderingOn()) {
            int a = v & 0x3FFF;
            colour = a >= 0x3F00 ? palette[paletteIndex(a)] : palette[0];
        } else {
            int bg = 0;
            int bgPal = 0;
            if ((mask & 0x08) != 0 && (x >= 8 || (mask & 0x02) != 0)) {
                int bit = 15 - fineX;
                bg = ((shiftLo >> bit) & 1) | (((shiftHi >> bit) & 1) << 1);
                bgPal = ((atShiftLo >> bit) & 1) | (((atShiftHi >> bit) & 1) << 1);
            }
            int sp = 0;
            int spPal = 0;
            boolean behind = false;
            if ((mask & 0x10) != 0 && (x >= 8 || (mask & 0x04) != 0) && scanline > 0) {
                for (int i = 0; i < spCount; i++) {
                    int col = x - spX[i];
                    if (col < 0 || col > 7) {
                        continue;
                    }
                    int bit = 7 - col;
                    int p = ((spLo[i] >> bit) & 1) | (((spHi[i] >> bit) & 1) << 1);
                    if (p == 0) {
                        continue;
                    }
                    if (i == 0 && spZeroInLine && bg != 0 && x != 255) {
                        status |= 0x40;
                    }
                    sp = p;
                    spPal = spAttr[i] & 3;
                    behind = (spAttr[i] & 0x20) != 0;
                    break;
                }
            }
            if (sp != 0 && (bg == 0 || !behind)) {
                colour = palette[0x10 | spPal << 2 | sp];
            } else if (bg != 0) {
                colour = palette[bgPal << 2 | bg];
            } else {
                colour = palette[0];
            }
        }
        if ((mask & 1) != 0) {
            colour &= 0x30;
        }
        screen[scanline * WIDTH + x] = rgb[(mask >> 5) << 6 | colour];
    }

    // ------------------------------------------------------------------
    // state
    // ------------------------------------------------------------------

    /** True once per frame when the vertical blank starts (and resets). */
    public boolean takeFrameDone() {
        boolean d = frameDone;
        frameDone = false;
        return d;
    }

    public int[] getScreen() {
        return screen;
    }

    public int getScanline() {
        return scanline;
    }

    public int getDot() {
        return dot;
    }

    public long getFrame() {
        return frame;
    }

    public int getCtrl() {
        return ctrl;
    }

    public int getMask() {
        return mask;
    }

    public int peekStatus() {
        return status;
    }

    /** The PPU's memory without side effects (debugger). */
    public int peek(int a) {
        a &= 0x3FFF;
        if (a < 0x2000) {
            return mapper.ppuRead(a);
        }
        if (a < 0x3F00) {
            return vram[ntAddress(a)] & 0xFF;
        }
        return palette[paletteIndex(a)];
    }

    public int getOam(int i) {
        return oam[i & 0xFF];
    }

    public String describe() {
        return String.format("PPU: line %d dot %d, frame %d%s%n"
                + "  CTRL %02X (NMI %s, sprites %s %s, bg %04X, inc %d)  MASK %02X (bg %s, sprites %s%s)  STATUS %02X%n"
                + "  v %04X  t %04X  x %d  w %d  scroll %d,%d  OAMADDR %02X",
                scanline, dot, frame, oddFrame ? " (odd)" : "",
                ctrl, (ctrl & 0x80) != 0 ? "on" : "off", (ctrl & 0x20) != 0 ? "8x16" : "8x8",
                (ctrl & 0x20) != 0 ? "" : String.format("%04X", (ctrl & 8) << 9), (ctrl & 0x10) << 8,
                (ctrl & 4) != 0 ? 32 : 1, mask, (mask & 8) != 0 ? "on" : "off", (mask & 0x10) != 0 ? "on" : "off",
                (mask & 0xE0) != 0 ? String.format(", emphasis %d", mask >> 5) : "", status,
                v, t, fineX, w ? 1 : 0, ((t & 0x1F) << 3 | fineX) + ((t & 0x400) != 0 ? 256 : 0),
                ((t >> 5) & 0x1F) * 8 + ((t >> 12) & 7) + ((t & 0x800) != 0 ? 240 : 0), oamAddr);
    }
}
