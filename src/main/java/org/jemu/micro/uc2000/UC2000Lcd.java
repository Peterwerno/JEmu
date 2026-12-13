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

/**
 * Interface of the UC-2000 LCD controller as seen by the CPU.
 *
 * The controller has a write-only address space addressed through the
 * LA register: 0x00-0x27 character RAM (DDRAM, 40 characters),
 * 0x40-0x67 blink attribute RAM (DARAM) and 0x70-0x7F control registers.
 *
 * @author Peter Werno
 */
public interface UC2000Lcd {

    /** Sets the LCD address register LA. */
    void setLA(int value);

    /** Writes a value at LA and increments LA. */
    void writeDDRAM(int value);

    /** Writes a value at the given LCD address (LA unchanged). */
    void writeDDRAMaddr(int address, int value);

    /** Advances the controller by the given number of machine cycles. */
    void clock(int mcycles);

    /** An LCD that ignores everything. */
    UC2000Lcd NONE = new UC2000Lcd() {
        @Override public void setLA(int value) { }
        @Override public void writeDDRAM(int value) { }
        @Override public void writeDDRAMaddr(int address, int value) { }
        @Override public void clock(int mcycles) { }
    };
}
