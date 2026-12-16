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
package org.jemu.micro.z80;

/**
 * The simplest Z80 system: 64 KB of RAM and no I/O devices (ports read 0xFF).
 */
public class Z80RamBus implements Z80Bus {

    protected final byte[] ram = new byte[0x10000];

    @Override
    public int read(int address) {
        return ram[address & 0xFFFF] & 0xFF;
    }

    @Override
    public void write(int address, int value) {
        ram[address & 0xFFFF] = (byte) value;
    }

    /** Copies data into memory, starting at the given address. */
    public void load(int address, byte[] data) {
        for (int i = 0; i < data.length; i++) {
            ram[(address + i) & 0xFFFF] = data[i];
        }
    }

    /** Copies data into memory, starting at the given address. */
    public void load(int address, int... data) {
        for (int i = 0; i < data.length; i++) {
            ram[(address + i) & 0xFFFF] = (byte) data[i];
        }
    }

    /** Direct access to the 64 KB array. */
    public byte[] getRam() {
        return ram;
    }
}
