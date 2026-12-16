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
package org.jemu.micro.i4004;

import java.util.Arrays;

/**
 * The chips around the 4004 (MCS-4 system):
 * <ul>
 * <li>up to 16 ROMs 4001 (256 bytes each, 4096 bytes program memory), each
 *     with a 4-bit I/O port, selected by the high nibble of the SRC address</li>
 * <li>RAMs 4002 on the four command lines CM-RAM0..3 (chosen with DCL), up to
 *     4 chips per line (SRC bits 7-6), each with 4 registers (SRC bits 5-4) of
 *     16 characters (SRC bits 3-0) plus 4 status characters, and a 4-bit
 *     output port</li>
 * </ul>
 * The ports are connected to the outside world through an {@link IoListener}.
 *
 * @author peter
 */
public class MCS4 {

    public static final int ROM_SIZE = 4096;
    public static final int CM_LINES = 4;
    public static final int RAM_CHIPS = 4;
    public static final int RAM_REGISTERS = 4;
    public static final int RAM_CHARACTERS = 16;
    public static final int RAM_STATUS = 4;

    /** Connects the I/O ports of the 4001 and 4002 chips to the outside. */
    public interface IoListener {
        /** WRR: output port of ROM chip 0..15. */
        default void romPortWritten(int chip, int value) { }

        /** RDR: input port of ROM chip 0..15 (default: the last output, i.e. an output port reads back). */
        default int romPortRead(int chip, int lastOutput) { return lastOutput; }

        /** WMP: output port of RAM chip 0..3 on command line 0..3. */
        default void ramPortWritten(int cmLine, int chip, int value) { }
    }

    private final byte[] rom = new byte[ROM_SIZE];
    private final int[][][][] ram = new int[CM_LINES][RAM_CHIPS][RAM_REGISTERS][RAM_CHARACTERS];
    private final int[][][][] status = new int[CM_LINES][RAM_CHIPS][RAM_REGISTERS][RAM_STATUS];
    private final int[][] ramPorts = new int[CM_LINES][RAM_CHIPS];
    private final int[] romPorts = new int[16];
    private IoListener io = new IoListener() { };

    public void setIoListener(IoListener listener) {
        this.io = listener == null ? new IoListener() { } : listener;
    }

    // ------------------------------------------------------------------
    // Program memory (4001)
    // ------------------------------------------------------------------

    /** Copies a program image (at most 4096 bytes) to address 0; the rest is cleared. */
    public void loadRom(byte[] image) {
        if (image.length > ROM_SIZE) {
            throw new IllegalArgumentException("ROM image too large: " + image.length + " bytes");
        }
        Arrays.fill(this.rom, (byte)0);
        System.arraycopy(image, 0, this.rom, 0, image.length);
    }

    public int readRom(int address) {
        return this.rom[address & 0xFFF] & 0xFF;
    }

    /** For loaders and the debugger (a real 4001 is mask programmed). */
    public void writeRom(int address, int value) {
        this.rom[address & 0xFFF] = (byte)value;
    }

    // ------------------------------------------------------------------
    // Ports
    // ------------------------------------------------------------------

    void writeRomPort(int chip, int value) {
        this.romPorts[chip] = value & 0xF;
        this.io.romPortWritten(chip, value & 0xF);
    }

    int readRomPort(int chip) {
        return this.io.romPortRead(chip, this.romPorts[chip]) & 0xF;
    }

    void writeRamPort(int cmMask, int chip, int value) {
        for (int line = 0; line < CM_LINES; line++) {
            if ((cmMask & (1 << line)) != 0) {
                this.ramPorts[line][chip] = value & 0xF;
                this.io.ramPortWritten(line, chip, value & 0xF);
            }
        }
    }

    public int getRomPort(int chip) { return this.romPorts[chip]; }
    public int getRamPort(int cmLine, int chip) { return this.ramPorts[cmLine][chip]; }

    // ------------------------------------------------------------------
    // Data RAM (4002); cmMask = the active CM-RAM lines (bit n = line n)
    // ------------------------------------------------------------------

    /** Writes go to every selected line; reads see the lowest selected line. */
    void writeRam(int cmMask, int src, int value) {
        for (int line = 0; line < CM_LINES; line++) {
            if ((cmMask & (1 << line)) != 0) {
                this.ram[line][src >> 6][(src >> 4) & 3][src & 0xF] = value & 0xF;
            }
        }
    }

    int readRam(int cmMask, int src) {
        return this.ram[firstLine(cmMask)][src >> 6][(src >> 4) & 3][src & 0xF];
    }

    void writeStatus(int cmMask, int src, int index, int value) {
        for (int line = 0; line < CM_LINES; line++) {
            if ((cmMask & (1 << line)) != 0) {
                this.status[line][src >> 6][(src >> 4) & 3][index] = value & 0xF;
            }
        }
    }

    int readStatus(int cmMask, int src, int index) {
        return this.status[firstLine(cmMask)][src >> 6][(src >> 4) & 3][index];
    }

    private static int firstLine(int cmMask) {
        return Integer.numberOfTrailingZeros(cmMask | 0x10) & 3;
    }

    /** Clears all RAM characters, status characters and ports (power on). */
    public void clearRam() {
        for (int l = 0; l < CM_LINES; l++) {
            for (int c = 0; c < RAM_CHIPS; c++) {
                for (int r = 0; r < RAM_REGISTERS; r++) {
                    Arrays.fill(this.ram[l][c][r], 0);
                    Arrays.fill(this.status[l][c][r], 0);
                }
                this.ramPorts[l][c] = 0;
            }
        }
        Arrays.fill(this.romPorts, 0);
    }

    /** Character of a RAM register (for tests, debugger and peripherals). */
    public int getRam(int cmLine, int chip, int register, int character) {
        return this.ram[cmLine][chip][register][character];
    }

    public void setRam(int cmLine, int chip, int register, int character, int value) {
        this.ram[cmLine][chip][register][character] = value & 0xF;
    }

    public int getStatus(int cmLine, int chip, int register, int index) {
        return this.status[cmLine][chip][register][index];
    }

    public void setStatus(int cmLine, int chip, int register, int index, int value) {
        this.status[cmLine][chip][register][index] = value & 0xF;
    }
}
