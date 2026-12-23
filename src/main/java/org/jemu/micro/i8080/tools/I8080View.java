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
package org.jemu.micro.i8080.tools;

import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.ToIntFunction;

import org.jemu.micro.debug.CpuView;
import org.jemu.micro.i8080.I8080;

/** The 8080 for the debugger window: registers, disassembler, line assembler. */
public final class I8080View implements CpuView {

    private static final String[] NAMES = {"A", "B", "C", "D", "E", "H", "L", "SP", "PC", "F"};
    private static final int[] DIGITS = {2, 2, 2, 2, 2, 2, 2, 4, 4, 2};

    private final I8080 cpu;

    public I8080View(I8080 cpu) {
        this.cpu = cpu;
    }

    @Override
    public String name() {
        return "8080";
    }

    @Override
    public String[] registerNames() {
        return NAMES;
    }

    @Override
    public int[] registerDigits() {
        return DIGITS;
    }

    @Override
    public int register(int i) {
        return switch (i) {
            case 0 -> cpu.getA();
            case 1 -> cpu.getB();
            case 2 -> cpu.getC();
            case 3 -> cpu.getD();
            case 4 -> cpu.getE();
            case 5 -> cpu.getH();
            case 6 -> cpu.getL();
            case 7 -> cpu.getSP();
            case 8 -> cpu.getPC();
            default -> cpu.getF();
        };
    }

    @Override
    public void setRegister(int i, int v) {
        switch (i) {
            case 0 -> cpu.setA(v);
            case 1 -> cpu.setB(v);
            case 2 -> cpu.setC(v);
            case 3 -> cpu.setD(v);
            case 4 -> cpu.setE(v);
            case 5 -> cpu.setH(v);
            case 6 -> cpu.setL(v);
            case 7 -> cpu.setSP(v);
            case 8 -> {
                cpu.setPC(v);
                cpu.setHalted(false);
            }
            default -> cpu.setFlags(v);
        }
    }

    @Override
    public int pc() {
        return cpu.getPC();
    }

    @Override
    public int sp() {
        return cpu.getSP();
    }

    @Override
    public String flags() {
        int f = cpu.getF();
        StringBuilder sb = new StringBuilder("Flags ");
        String letters = "SZ0A0P1C";
        for (int b = 7; b >= 0; b--) {
            char ch = letters.charAt(7 - b);
            if (ch == '0' || ch == '1') {
                continue;
            }
            sb.append((f & (1 << b)) != 0 ? ch : '.');
        }
        sb.append("   (S Z AC P CY)   INTE ").append(cpu.isInte() ? 1 : 0);
        if (cpu.isHalted()) {
            sb.append("   HALT");
        }
        return sb.toString();
    }

    @Override
    public Instruction disassemble(IntUnaryOperator memory, int address, IntFunction<String> names) {
        int op = memory.applyAsInt(address & 0xFFFF) & 0xFF;
        int len = I8080Disasm.length(op);
        int target = -1;
        if (len == 3) {
            target = (memory.applyAsInt((address + 1) & 0xFFFF) & 0xFF)
                    | ((memory.applyAsInt((address + 2) & 0xFFFF) & 0xFF) << 8);
        }
        return new Instruction(I8080Disasm.disassemble(memory, address, names), len,
                I8080Disasm.isUndocumented(op), target);
    }

    @Override
    public int stepOverLength(IntUnaryOperator memory, int address) {
        int op = memory.applyAsInt(address & 0xFFFF) & 0xFF;
        boolean call = op == 0xCD || op == 0xDD || op == 0xED || op == 0xFD
                || (op & 0xC7) == 0xC4 || (op & 0xC7) == 0xC7;
        return call ? I8080Disasm.length(op) : 0;
    }

    /** True if the instruction at address is a return (RET, Rcc). */
    public static boolean isReturn(IntUnaryOperator memory, int address) {
        int op = memory.applyAsInt(address & 0xFFFF) & 0xFF;
        return op == 0xC9 || op == 0xD9 || (op & 0xC7) == 0xC0;
    }

    @Override
    public byte[] assemble(String line, int address, ToIntFunction<String> names) {
        return I8080Asm.assembleInstruction(line, address, names);
    }

    @Override
    public String stack(IntUnaryOperator memory, IntFunction<String> names) {
        StringBuilder sb = new StringBuilder();
        int sp = cpu.getSP();
        for (int i = 0; i < 8; i++) {
            int a = (sp + 2 * i) & 0xFFFF;
            sb.append(String.format("%04X ", (memory.applyAsInt(a) & 0xFF) | ((memory.applyAsInt((a + 1) & 0xFFFF) & 0xFF) << 8)));
        }
        int ret = (memory.applyAsInt(sp) & 0xFF) | ((memory.applyAsInt((sp + 1) & 0xFFFF) & 0xFF) << 8);
        String n = names.apply(ret);
        sb.append(String.format("%n(top as return address: %04X%s)", ret, n == null ? "" : " " + n));
        return sb.toString();
    }
}
