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
package org.jemu.micro.m6809;

/**
 * Everything the Motorola 6809 sees of the outside world: 64 KB of memory.
 * <p>
 * The 6809 uses its bus in every clock cycle. Each cycle is one call here:
 * {@link #read}, {@link #write} or, for the internal cycles in which the
 * CPU does not need the bus ("don't care", address $FFFF on the real chip),
 * {@link #idle}. A machine can therefore count cycles in the bus and keep its
 * chips exactly in step with the CPU.
 */
public interface M6809Bus {

    /** Reads a byte (one cycle). */
    int read(int address);

    /** Writes a byte (one cycle). */
    void write(int address, int value);

    /** An internal cycle in which the bus is not used. */
    default void idle() {
    }

    /** First byte of an instruction (one cycle); a debugger may watch this. */
    default int fetchOpcode(int address) {
        return read(address);
    }
}
