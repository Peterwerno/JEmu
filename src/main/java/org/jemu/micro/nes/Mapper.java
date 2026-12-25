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
 * The cartridge side of the NES: what the CPU sees from 4020 to FFFF, the
 * pattern tables (0000-1FFF of the PPU) and how the four nametables are
 * mapped onto the console's 2 KB of video RAM (or onto 4 KB of the
 * cartridge's own). Subclasses are the mappers; {@link Cartridge} makes
 * them from a .nes file.
 */
public abstract class Mapper {

    /** Nametable layouts: which of the four 1 KB pages each of the tables 0-3 uses. */
    public static final int[] HORIZONTAL = {0, 0, 1, 1};
    public static final int[] VERTICAL = {0, 1, 0, 1};
    public static final int[] SINGLE_A = {0, 0, 0, 0};
    public static final int[] SINGLE_B = {1, 1, 1, 1};
    public static final int[] FOUR_SCREEN = {0, 1, 2, 3};

    protected final byte[] prg;
    protected final byte[] chr;
    protected final boolean chrRam;
    protected final byte[] prgRam = new byte[0x2000];
    protected int[] mirroring;
    private boolean prgRamUsed;

    protected Mapper(byte[] prg, byte[] chr, int[] mirroring) {
        this.prg = prg;
        this.chrRam = chr.length == 0;
        this.chr = chrRam ? new byte[0x2000] : chr;
        this.mirroring = mirroring;
    }

    /** The mapper's number in the .nes header. */
    public abstract int number();

    /** A short name ("NROM", "MMC1", ...). */
    public abstract String name();

    /** Power on / reset of the console. */
    public void reset() {
    }

    // ------------------------------------------------------------------ CPU side

    /** Reads 6000-FFFF (4020-5FFF reads open bus unless a mapper answers: return -1). */
    public int cpuRead(int address) {
        if (address >= 0x8000) {
            return prg[prgOffset(address) % prg.length] & 0xFF;
        }
        if (address >= 0x6000) {
            return prgRam[address & 0x1FFF] & 0xFF;
        }
        return -1;
    }

    public void cpuWrite(int address, int value) {
        if (address >= 0x6000 && address < 0x8000) {
            prgRam[address & 0x1FFF] = (byte) value;
            prgRamUsed = true;
        }
    }

    /** Where an address 8000-FFFF lies in the PRG ROM. */
    protected abstract int prgOffset(int address);

    /** The mapper's interrupt line (MMC3). */
    public boolean irq() {
        return false;
    }

    // ------------------------------------------------------------------ PPU side

    public int ppuRead(int address) {
        return chr[chrOffset(address) % chr.length] & 0xFF;
    }

    public void ppuWrite(int address, int value) {
        if (chrRam) {
            chr[chrOffset(address) % chr.length] = (byte) value;
        }
    }

    /** Where a pattern table address 0000-1FFF lies in the CHR ROM/RAM. */
    protected int chrOffset(int address) {
        return address & 0x1FFF;
    }

    /** The physical page (0-3) of nametable 0-3. */
    public final int nametablePage(int table) {
        return mirroring[table & 3];
    }

    public final boolean isFourScreen() {
        return mirroring == FOUR_SCREEN;
    }

    /**
     * Every address the PPU puts on its bus (fetches and $2006/$2007),
     * with the PPU's dot counter - the MMC3 counts scan lines on A12.
     */
    public void ppuAddress(int address, long dot) {
    }

    // ------------------------------------------------------------------ for the window

    public boolean isPrgRamUsed() {
        return prgRamUsed;
    }

    /** The 8 KB at 6000-7FFF (battery-backed on some cartridges). */
    public byte[] getPrgRam() {
        return prgRam;
    }

    public boolean isChrRam() {
        return chrRam;
    }

    /** Mapper registers for the debugger. */
    public String describe() {
        return name() + " (mapper " + number() + "), PRG " + prg.length / 1024 + " KB, "
                + (chrRam ? "CHR RAM 8 KB" : "CHR " + chr.length / 1024 + " KB") + ", " + mirroringName();
    }

    protected String mirroringName() {
        if (mirroring == HORIZONTAL) {
            return "horizontal mirroring";
        }
        if (mirroring == VERTICAL) {
            return "vertical mirroring";
        }
        if (mirroring == FOUR_SCREEN) {
            return "four screens";
        }
        return mirroring == SINGLE_A ? "one screen (A)" : "one screen (B)";
    }
}
