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
package org.jemu.micro.m6809.tools;

import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.ToIntFunction;

import org.jemu.micro.debug.CpuView;
import org.jemu.micro.m6809.M6809;

/** The 6809 for the debugger window: registers, disassembler, line assembler. */
public final class M6809View implements CpuView {

    private static final String[] NAMES = {"A", "B", "DP", "CC", "X", "Y", "U", "S", "PC"};
    private static final int[] DIGITS = {2, 2, 2, 2, 4, 4, 4, 4, 4};

    private final M6809 cpu;

    public M6809View(M6809 cpu) {
        this.cpu = cpu;
    }

    @Override
    public String name() {
        return "6809";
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
            case 2 -> cpu.getDP();
            case 3 -> cpu.getCC();
            case 4 -> cpu.getX();
            case 5 -> cpu.getY();
            case 6 -> cpu.getU();
            case 7 -> cpu.getS();
            default -> cpu.getPC();
        };
    }

    @Override
    public void setRegister(int i, int v) {
        switch (i) {
            case 0 -> cpu.setA(v);
            case 1 -> cpu.setB(v);
            case 2 -> cpu.setDP(v);
            case 3 -> cpu.setCC(v);
            case 4 -> cpu.setX(v);
            case 5 -> cpu.setY(v);
            case 6 -> cpu.setU(v);
            case 7 -> cpu.setS(v);
            default -> {
                cpu.setPC(v);
                cpu.clearWaits();
            }
        }
    }

    @Override
    public int pc() {
        return cpu.getPC();
    }

    @Override
    public int sp() {
        return cpu.getS();
    }

    @Override
    public String flags() {
        int cc = cpu.getCC();
        StringBuilder sb = new StringBuilder("Flags ");
        String letters = "EFHINZVC";
        for (int b = 7; b >= 0; b--) {
            sb.append((cc & (1 << b)) != 0 ? letters.charAt(7 - b) : '.');
        }
        sb.append("   IRQ ").append(cpu.isIrqLine() ? 1 : 0).append("  FIRQ ").append(cpu.isFirqLine() ? 1 : 0);
        if (cpu.isWaitingCwai()) {
            sb.append("   CWAI");
        } else if (cpu.isSyncing()) {
            sb.append("   SYNC");
        } else if (cpu.isHalted()) {
            sb.append("   HALTED (undocumented opcode)");
        }
        return sb.toString();
    }

    @Override
    public Instruction disassemble(IntUnaryOperator memory, int address, IntFunction<String> names) {
        M6809Disasm.Line l = M6809Disasm.disassemble(memory, address, names);
        return new Instruction(l.text(), l.length(), l.undocumented(), l.target());
    }

    @Override
    public int stepOverLength(IntUnaryOperator memory, int address) {
        return M6809Disasm.isCall(memory, address) ? M6809Disasm.disassemble(memory, address, null).length() : 0;
    }

    /** True if the instruction at address returns (for "step out"). */
    public static boolean isReturn(IntUnaryOperator memory, int address) {
        return M6809Disasm.isReturn(memory, address);
    }

    @Override
    public byte[] assemble(String line, int address, ToIntFunction<String> names) {
        return M6809Asm.assembleInstruction(line, address, names);
    }

    @Override
    public String stack(IntUnaryOperator memory, IntFunction<String> names) {
        StringBuilder sb = new StringBuilder();
        int sp = cpu.getS();
        for (int i = 0; i < 8; i++) {
            int a = (sp + 2 * i) & 0xFFFF;
            sb.append(String.format("%04X ", ((memory.applyAsInt(a) & 0xFF) << 8)
                    | (memory.applyAsInt((a + 1) & 0xFFFF) & 0xFF)));
        }
        int ret = ((memory.applyAsInt(sp) & 0xFF) << 8) | (memory.applyAsInt((sp + 1) & 0xFFFF) & 0xFF);
        String n = names.apply(ret);
        sb.append(String.format("%n(top as return address: %04X%s)", ret, n == null ? "" : " " + n));
        return sb.toString();
    }
}
