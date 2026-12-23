/*
 * Copyright (C) 2021, 2026 peter.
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
package org.jemu.micro.i8080;

/**
 * Everything the Intel 8080 sees of the outside world: memory and the 256
 * I/O ports.
 * <p>
 * Addresses are 0..0xFFFF, ports and data 0..0xFF. Besides plain reads and
 * writes the bus learns what kind of machine cycle it is (instruction fetch,
 * stack access), as the 8080 announces it on its status lines - the Altair's
 * front panel shows these as lamps.
 */
public interface I8080Bus {

    /** Reads a byte from memory. */
    int read(int address);

    /** Writes a byte to memory (ROM simply ignores it). */
    void write(int address, int value);

    /** First byte of an instruction (status M1). */
    default int fetchOpcode(int address) {
        return read(address);
    }

    /** Reads a byte from the stack (status STACK). */
    default int readStack(int address) {
        return read(address);
    }

    /** Writes a byte to the stack (status STACK). */
    default void writeStack(int address, int value) {
        write(address, value);
    }

    /** IN: reads from a port (status INP). */
    default int in(int port) {
        return 0xFF;
    }

    /** OUT: writes to a port (status OUT). */
    default void out(int port, int value) {
    }
}
