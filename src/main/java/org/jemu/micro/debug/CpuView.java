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
package org.jemu.micro.debug;

import java.util.function.IntUnaryOperator;
import java.util.function.ToIntFunction;

/**
 * What a debugger window needs to know about a processor: its registers,
 * how to disassemble and assemble one instruction, which instructions are
 * calls (for "step over"), and how its stack looks.
 */
public interface CpuView {

    /** One disassembled instruction: text (with names), length, undocumented, address it refers to (or -1). */
    record Instruction(String text, int length, boolean undocumented, int target) {
    }

    /** E.g. "Z80". */
    String name();

    /** Hex digits of an address (4 for 64 KB, 6 for 16 MB). */
    default int addressDigits() {
        return 4;
    }

    String[] registerNames();

    /** Hex digits of each register. */
    int[] registerDigits();

    int register(int index);

    void setRegister(int index, int value);

    int pc();

    int sp();

    /** One line about the flags (and interrupt state). */
    String flags();

    /**
     * The instruction at address. names gives the name of an address or
     * null.
     */
    Instruction disassemble(IntUnaryOperator memory, int address, java.util.function.IntFunction<String> names);

    /** If the instruction at address is a call (or repeats), its length for "step over"; else 0. */
    int stepOverLength(IntUnaryOperator memory, int address);

    /**
     * Assembles one instruction for the given address; names gives the
     * value of a name or -1.
     *
     * @throws IllegalArgumentException with the reason, if the line is wrong
     */
    byte[] assemble(String line, int address, ToIntFunction<String> names);

    /** A few lines about the stack: the words on top, the first as a return address. */
    String stack(IntUnaryOperator memory, java.util.function.IntFunction<String> names);
}
