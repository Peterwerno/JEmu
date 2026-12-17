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
package org.jemu.micro.mos6502;

/**
 * What the 6502 sees of the outside world. The 6502 has no I/O ports: all
 * devices are in the memory map. Every call is one bus cycle, so devices
 * see the CPU's dummy reads and writes as on the real machine.
 */
public interface M6502Bus {

    /** Reads a byte (one bus cycle). */
    int read(int address);

    /** Writes a byte (one bus cycle). */
    void write(int address, int value);
}
