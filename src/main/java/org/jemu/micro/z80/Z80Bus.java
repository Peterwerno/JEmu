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
 * Everything the Z80 sees of the outside world: memory and I/O ports.
 * <p>
 * All values are unsigned ints: addresses and ports 0..0xFFFF, data 0..0xFF.
 * Implementations must be fast; the CPU calls them for every byte.
 */
public interface Z80Bus {

    /** Reads a byte from memory. */
    int read(int address);

    /** Writes a byte to memory (ROM simply ignores it). */
    void write(int address, int value);

    /**
     * Opcode fetch (M1 cycle). Normally the same as {@link #read(int)}, but
     * machines such as the ZX81 put something else on the data bus here.
     */
    default int fetchOpcode(int address) {
        return read(address);
    }

    /** Reads from an I/O port. The full 16-bit port address is given. */
    default int in(int port) {
        return 0xFF;
    }

    /** Writes to an I/O port. The full 16-bit port address is given. */
    default void out(int port, int value) {
    }

    /**
     * Called when the CPU accepts a maskable interrupt (the interrupt
     * acknowledge cycle). The ZX81 synchronises its line timing here.
     */
    default void interruptAcknowledged() {
    }
}
