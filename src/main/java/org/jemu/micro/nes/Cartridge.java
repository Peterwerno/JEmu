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

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.IntUnaryOperator;

/**
 * A .nes file (iNES, NES 2.0): the 16-byte header, an optional 512-byte
 * trainer, the PRG ROM and the CHR ROM (none means 8 KB of CHR RAM).
 */
public final class Cartridge {

    private final Mapper mapper;
    private final boolean battery;
    private final boolean pal;
    private final byte[] trainer;

    private Cartridge(Mapper mapper, boolean battery, boolean pal, byte[] trainer) {
        this.mapper = mapper;
        this.battery = battery;
        this.pal = pal;
        this.trainer = trainer;
    }

    /** Reads a .nes image; throws IllegalArgumentException with a readable message. */
    public static Cartridge read(byte[] data) {
        if (data.length < 16 || !new String(data, 0, 4, StandardCharsets.ISO_8859_1).equals("NES\u001A")) {
            throw new IllegalArgumentException("not a .nes file (the header \"NES\" is missing)");
        }
        int flags6 = data[6] & 0xFF;
        int flags7 = data[7] & 0xFF;
        boolean nes2 = (flags7 & 0x0C) == 0x08;
        int prgUnits = data[4] & 0xFF;
        int chrUnits = data[5] & 0xFF;
        int number = (flags6 >> 4) | (flags7 & 0xF0);
        boolean pal = false;
        if (nes2) {
            prgUnits |= (data[9] & 0x0F) << 8;
            chrUnits |= (data[9] & 0xF0) << 4;
            number |= (data[8] & 0x0F) << 8;
            pal = (data[12] & 3) == 1;
        } else if ((flags7 & 0x0C) == 0 && data[12] == 0 && data[13] == 0 && data[14] == 0 && data[15] == 0) {
            pal = (data[9] & 1) != 0;
        } else {
            number &= 0x0F;                             // old dumps with garbage in bytes 7-15
        }
        int offset = 16;
        byte[] trainer = null;
        if ((flags6 & 4) != 0) {
            trainer = Arrays.copyOfRange(data, 16, 16 + 512);
            offset += 512;
        }
        int prgSize = prgUnits * 0x4000;
        int chrSize = chrUnits * 0x2000;
        if (prgSize == 0 || offset + prgSize > data.length) {
            throw new IllegalArgumentException("the file is shorter than its header says");
        }
        byte[] prg = Arrays.copyOfRange(data, offset, offset + prgSize);
        byte[] chr = Arrays.copyOfRange(data, offset + prgSize, Math.min(data.length, offset + prgSize + chrSize));
        if (chr.length < chrSize) {
            chr = Arrays.copyOf(chr, chrSize);
        }
        int[] mirroring = (flags6 & 8) != 0 ? Mapper.FOUR_SCREEN
                : (flags6 & 1) != 0 ? Mapper.VERTICAL : Mapper.HORIZONTAL;
        Mapper mapper = Mappers.create(number, prg, chr, mirroring);
        if (mapper == null) {
            throw new IllegalArgumentException("mapper " + number + " is not supported (JEmu knows 0, 1, 2, 3, 4, 7, 11 and 66)");
        }
        Cartridge c = new Cartridge(mapper, (flags6 & 2) != 0, pal, trainer);
        if (trainer != null) {
            System.arraycopy(trainer, 0, mapper.getPrgRam(), 0x1000, 512);
        }
        return c;
    }

    /**
     * A .nes image for a program of 16 or 32 KB (NROM) with 8 KB of CHR RAM
     * or the given CHR ROM - what JEmu's assembler produces.
     */
    public static byte[] nrom(byte[] prg, byte[] chr, boolean vertical) {
        int prgSize = prg.length <= 0x4000 ? 0x4000 : 0x8000;
        byte[] out = new byte[16 + prgSize + chr.length];
        out[0] = 'N';
        out[1] = 'E';
        out[2] = 'S';
        out[3] = 0x1A;
        out[4] = (byte) (prgSize / 0x4000);
        out[5] = (byte) (chr.length / 0x2000);
        out[6] = (byte) (vertical ? 1 : 0);
        System.arraycopy(prg, Math.max(0, prg.length - prgSize), out, 16 + Math.max(0, prgSize - prg.length),
                Math.min(prg.length, prgSize));
        System.arraycopy(chr, 0, out, 16 + prgSize, chr.length);
        return out;
    }

    /**
     * A .nes image from an assembled program: 16 KB from C000 (or 32 KB
     * from 8000 if the program starts lower), unused bytes FF, CHR RAM,
     * vertical mirroring (two nametables side by side, for horizontal
     * scrolling).
     *
     * @param memory the assembled bytes by address, -1 where nothing was assembled
     * @param start the lowest address of the program
     */
    public static byte[] fromProgram(IntUnaryOperator memory, int start) {
        int base = start < 0xC000 ? 0x8000 : 0xC000;
        byte[] prg = new byte[0x10000 - base];
        for (int i = 0; i < prg.length; i++) {
            int v = memory.applyAsInt(base + i);
            prg[i] = (byte) (v < 0 ? 0xFF : v);
        }
        return nrom(prg, new byte[0], true);
    }

    public Mapper getMapper() {
        return mapper;
    }

    public boolean hasBattery() {
        return battery;
    }

    public boolean isPal() {
        return pal;
    }

    public boolean hasTrainer() {
        return trainer != null;
    }
}
