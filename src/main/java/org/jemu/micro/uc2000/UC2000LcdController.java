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
package org.jemu.micro.uc2000;

import java.util.Arrays;

/**
 * Emulation of the UC-2000 LCD controller: 4 rows of 10 characters (5x7 dots),
 * i.e. a 50x28 dot matrix.
 *
 * Address space (written through LA):
 * <ul>
 * <li>0x00-0x27 DDRAM - character codes</li>
 * <li>0x40-0x67 DARAM - blink attribute per character</li>
 * <li>0x70-0x7F control registers (mirroring, blink mode, contrast,
 *     direct draw mode, redraw, ...)</li>
 * </ul>
 *
 * The controller scans the character RAM continuously; the picture is
 * built up scan line by scan line, so a program can also draw directly
 * ("direct draw mode"). The lower half of the glass is mounted upside down,
 * which is why rows 2 and 3 are mirrored.
 *
 * Ported from Emulator2000 by azya52 (CC0),
 * https://github.com/azya52/Emulator2000
 *
 * @author Peter Werno
 */
public class UC2000LcdController implements UC2000Lcd {

    public static final int CHAR_COUNT_X = 10;
    public static final int CHAR_COUNT_Y = 4;
    public static final int CHAR_COUNT = CHAR_COUNT_X * CHAR_COUNT_Y;

    public static final int DOT_COUNT_X = UC2000Charset.WIDTH;
    public static final int DOT_COUNT_Y = UC2000Charset.HEIGHT;

    public static final int WIDTH = CHAR_COUNT_X * DOT_COUNT_X;
    public static final int HEIGHT = CHAR_COUNT_Y * DOT_COUNT_Y;

    public static final int DDRAM_OFFSET = 0x00;
    public static final int DARAM_OFFSET = 0x40;
    public static final int DCTRL_OFFSET = 0x70;
    public static final int DCTRL_COUNT = 16;

    // control registers (index relative to DCTRL_OFFSET)
    public static final int CR_TOP_HALF = 0x0;
    public static final int CR_BOTTOM_HALF = 0x1;
    public static final int CR_SCAN_STOP = 0x4;
    public static final int CR_BLINK_MODE = 0x5;
    public static final int CR_TEST_FILL = 0x6;
    public static final int CR_DIRECT_DRAW = 0x7;
    public static final int CR_AUTO_REDRAW = 0x8;
    public static final int CR_CONTRAST_UP = 0x9;
    public static final int CR_CONTRAST_DOWN = 0xA;
    public static final int CR_CLEAR_CTRL_REGS = 0xB;
    public static final int CR_FORCE_REDRAW = 0xC;
    public static final int CR_CLEAR_CHAR_REGS = 0xD;
    public static final int CR_CLEAR_BLINK_REGS = 0xE;
    public static final int CR_RESET_SCANLINE = 0xF;

    private static final int SCAN_END = 32 * 16;

    private final int[] ddram = new int[CHAR_COUNT];
    private final int[] daram = new int[CHAR_COUNT];
    private final int[] dctrl = new int[DCTRL_COUNT];
    private final int[] pixels = new int[WIDTH * HEIGHT];

    /** Mirroring {x, y} of the top half (index 0) and bottom half (index 1). */
    private final int[][] reflects = {{0, 0}, {0, 0}};

    private int blinkChar = 0;
    private int regLA = 0;
    private int contrast = 16;
    private final double[] pixelOpacity = new double[2];
    private long counter = 0;
    private int scancharCounter = 0;

    public UC2000LcdController() {
        setPixelOpacity();
    }

    // ------------------------------------------------------------------
    // CPU interface
    // ------------------------------------------------------------------

    @Override
    public void setLA(int value) {
        this.regLA = value;
    }

    @Override
    public void writeDDRAM(int value) {
        writeDDRAMaddr(this.regLA, value);
        this.regLA = (this.regLA + 1) & 0xFF;
    }

    @Override
    public void writeDDRAMaddr(int address, int value) {
        boolean directDrawAddress = address == DCTRL_OFFSET + CR_DIRECT_DRAW;
        if (this.dctrl[CR_DIRECT_DRAW] != 0 || (directDrawAddress && (value & 0x1) != 0)) {
            if (directDrawAddress) {
                if ((value & 0x1) != 0) {
                    this.scancharCounter -= 1;
                }
                else {
                    this.scancharCounter += 1;
                }
            }
            if ((this.dctrl[CR_SCAN_STOP] == 0 || address == DCTRL_OFFSET + CR_SCAN_STOP)
                    && this.dctrl[CR_TEST_FILL] == 0
                    && this.scancharCounter < SCAN_END) {
                directDraw(this.scancharCounter, value);
            }
            this.scancharCounter += 1;
        }

        if (address >= DDRAM_OFFSET && address < DDRAM_OFFSET + CHAR_COUNT) {
            this.ddram[address - DDRAM_OFFSET] = value;
        }
        else if (address >= DARAM_OFFSET && address < DARAM_OFFSET + CHAR_COUNT) {
            this.daram[address - DARAM_OFFSET] = value & 0x1;
        }
        else if (address >= DCTRL_OFFSET && address < DCTRL_OFFSET + DCTRL_COUNT) {
            storeControlRegister(address - DCTRL_OFFSET, value);
        }
    }

    @Override
    public void clock(int mcycles) {
        for (int i = 0; i < mcycles; i++) {
            if ((this.counter & 0x3FF) == 0) {
                if (this.dctrl[CR_AUTO_REDRAW] != 0) {
                    this.scancharCounter = 0;
                }
                updateBlinkChar();
            }

            if (this.dctrl[CR_DIRECT_DRAW] == 0) {
                if (this.dctrl[CR_SCAN_STOP] == 0 && this.dctrl[CR_TEST_FILL] == 0
                        && this.scancharCounter < SCAN_END) {
                    drawScanline(this.scancharCounter);
                }
                this.scancharCounter += 4;
            }

            if (this.dctrl[CR_FORCE_REDRAW] != 0 && (this.scancharCounter & 0x1FF) == 0) {
                this.scancharCounter = 0;
                this.dctrl[CR_FORCE_REDRAW] = 0;
            }

            this.counter++;
        }
    }

    // ------------------------------------------------------------------
    // Control registers
    // ------------------------------------------------------------------

    private void storeControlRegister(int index, int value) {
        switch (index) {
            case CR_TOP_HALF:
                this.dctrl[CR_TOP_HALF] = value & 0x03;
                switch (value & 0x03) {
                    case 0:  setReflect(0, 0, 0); break;
                    case 1:  setReflect(0, 4, 0); break;
                    default: setReflect(0, 4, 6); break;
                }
                break;
            case CR_BOTTOM_HALF:
                this.dctrl[CR_BOTTOM_HALF] = value & 0x03;
                switch (value & 0x03) {
                    case 0:  setReflect(1, 4, 6); break;
                    case 1:  setReflect(1, 0, 6); break;
                    default: setReflect(1, 0, 0); break;
                }
                break;
            case 0x2:
            case 0x3:
                this.dctrl[index] = value;      // function unknown
                break;
            case CR_SCAN_STOP:
            case CR_BLINK_MODE:
            case CR_DIRECT_DRAW:
            case CR_AUTO_REDRAW:
                this.dctrl[index] = value & 0x01;
                break;
            case CR_TEST_FILL:
                this.dctrl[CR_TEST_FILL] = value & 0x01;
                if ((value & 0x01) != 0) {
                    Arrays.fill(this.pixels, 1);
                    this.pixelOpacity[1] = 1;
                }
                else {
                    setPixelOpacity();
                }
                break;
            case CR_CONTRAST_UP:
                if (this.contrast < 32) {
                    this.contrast++;
                    setPixelOpacity();
                }
                break;
            case CR_CONTRAST_DOWN:
                if (this.contrast > 0) {
                    this.contrast--;
                    setPixelOpacity();
                }
                break;
            case CR_CLEAR_CTRL_REGS:
                Arrays.fill(this.dctrl, 0);
                break;
            case CR_FORCE_REDRAW:
                this.dctrl[CR_FORCE_REDRAW] = 1;
                this.scancharCounter &= 0x1FF;
                break;
            case CR_CLEAR_CHAR_REGS:
                Arrays.fill(this.ddram, 0);
                break;
            case CR_CLEAR_BLINK_REGS:
                Arrays.fill(this.daram, 0);
                break;
            case CR_RESET_SCANLINE:
                this.scancharCounter = 0;
                break;
            default:
                break;
        }
    }

    private void setReflect(int half, int x, int y) {
        this.reflects[half][0] = x;
        this.reflects[half][1] = y;
    }

    private void setPixelOpacity() {
        this.pixelOpacity[0] = Math.max((this.contrast - 15) * 6, 0) / 255.0;
        this.pixelOpacity[1] = Math.min(15 * this.contrast, 255) / 255.0;
    }

    private void updateBlinkChar() {
        if (this.blinkChar != 0) {
            this.blinkChar = 0;
        }
        else {
            this.blinkChar = this.dctrl[CR_BLINK_MODE] != 0 ? 255 : 32;
        }
    }

    // ------------------------------------------------------------------
    // Drawing
    // ------------------------------------------------------------------

    /** Direct draw mode: the value is a row of 5 dots at the scan position. */
    private void directDraw(int position, int value) {
        int dotY = (position >> 4) & 0x07;
        int charX = position & 0x0F;
        if (charX < CHAR_COUNT_X && dotY < DOT_COUNT_Y) {
            int charY = (position >> 7) & 0x03;
            int reflect = 0;
            if (charY > 1) {
                charY ^= 1;
                dotY = DOT_COUNT_Y - 1 - dotY;
                charX = CHAR_COUNT_X - 1 - charX;
                reflect = DOT_COUNT_X - 1;
            }
            int offsetY = (charY * DOT_COUNT_Y + dotY) * WIDTH;
            for (int dotX = 0; dotX < DOT_COUNT_X; dotX++) {
                this.pixels[offsetY + charX * DOT_COUNT_X + Math.abs(reflect - dotX)] = value & 0x01;
                value >>= 1;
            }
        }
    }

    /** Character mode: draws one dot row of up to 4 characters around the scan position. */
    private void drawScanline(int position) {
        int dotY = (position >> 4) & 0x07;
        int startCharX = Math.max((position & 0x0F) - 1, 0);
        if (startCharX < CHAR_COUNT_X && dotY < DOT_COUNT_Y) {
            int stopCharX = Math.min((position & 0x0F) + 3, CHAR_COUNT_X);
            int charY = (position >> 7) & 0x03;
            if (charY > 1) {
                charY ^= 1;
                dotY = 6 - dotY;
                int start = CHAR_COUNT_X - stopCharX;
                stopCharX = CHAR_COUNT_X - startCharX;
                startCharX = start;
            }
            int[] reflect = this.reflects[charY >> 1];
            int offsetY = (charY * DOT_COUNT_Y + dotY) * WIDTH;
            int row = Math.abs(reflect[1] - dotY);
            for (int charX = startCharX; charX < stopCharX; charX++) {
                int charPos = charY * CHAR_COUNT_X + charX;
                int code = (this.daram[charPos] != 0 && this.blinkChar != 0) ? this.blinkChar : this.ddram[charPos];
                for (int dotX = 0; dotX < DOT_COUNT_X; dotX++) {
                    this.pixels[offsetY + charX * DOT_COUNT_X + dotX] =
                            UC2000Charset.dot(code, row, Math.abs(reflect[0] - dotX));
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Output and state access
    // ------------------------------------------------------------------

    /** Raw dot state (0/1), row by row, WIDTH x HEIGHT. */
    public int getPixel(int x, int y) {
        return this.pixels[y * WIDTH + x];
    }

    /**
     * Darkness of a dot between 0.0 (invisible) and 1.0 (black), depending
     * on the dot state and the contrast setting.
     */
    public double getPixelOpacity(int x, int y) {
        return this.pixelOpacity[getPixel(x, y)];
    }

    /** Text currently in the character RAM, 4 lines of 10 characters. */
    public String getText() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < CHAR_COUNT; i++) {
            if (i > 0 && i % CHAR_COUNT_X == 0) sb.append('\n');
            int c = this.ddram[i];
            sb.append(c >= 32 && c < 127 ? (char)c : ' ');
        }
        return sb.toString();
    }

    public int getDDRAM(int index) { return this.ddram[index]; }
    public int getDARAM(int index) { return this.daram[index]; }
    public int getDCTRL(int index) { return this.dctrl[index]; }
    public int getLA() { return this.regLA; }
    public int getContrast() { return this.contrast; }
    public int getScanCounter() { return this.scancharCounter; }
}
