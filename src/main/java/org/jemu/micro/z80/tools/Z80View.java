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
package org.jemu.micro.z80.tools;

import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.ToIntFunction;

import org.jemu.micro.debug.CpuView;
import org.jemu.micro.z80.Z80;

/** The Z80 for the debugger window: registers, disassembler, line assembler. */
public final class Z80View implements CpuView {

    private static final String[] NAMES = {"AF", "BC", "DE", "HL", "IX", "IY", "SP", "PC",
        "AF'", "BC'", "DE'", "HL'", "I", "R", "IM"};
    private static final int[] DIGITS = {4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 2, 2, 1};

    private final Z80 cpu;

    public Z80View(Z80 cpu) {
        this.cpu = cpu;
    }

    @Override
    public String name() {
        return "Z80";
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
            case 0 -> cpu.getAF();
            case 1 -> cpu.getBC();
            case 2 -> cpu.getDE();
            case 3 -> cpu.getHL();
            case 4 -> cpu.getIX();
            case 5 -> cpu.getIY();
            case 6 -> cpu.getSP();
            case 7 -> cpu.getPC();
            case 8 -> cpu.getAF_();
            case 9 -> cpu.getBC_();
            case 10 -> cpu.getDE_();
            case 11 -> cpu.getHL_();
            case 12 -> cpu.getI();
            case 13 -> cpu.getR();
            default -> cpu.getIM();
        };
    }

    @Override
    public void setRegister(int i, int v) {
        switch (i) {
            case 0 -> cpu.setAF(v);
            case 1 -> cpu.setBC(v);
            case 2 -> cpu.setDE(v);
            case 3 -> cpu.setHL(v);
            case 4 -> cpu.setIX(v);
            case 5 -> cpu.setIY(v);
            case 6 -> cpu.setSP(v);
            case 7 -> {
                cpu.setPC(v);
                cpu.setHalted(false);
            }
            case 8 -> cpu.setAF_(v);
            case 9 -> cpu.setBC_(v);
            case 10 -> cpu.setDE_(v);
            case 11 -> cpu.setHL_(v);
            case 12 -> cpu.setI(v);
            case 13 -> cpu.setR(v);
            default -> cpu.setIM(Math.min(2, v));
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
        String letters = "SZ5H3PNC";
        for (int b = 7; b >= 0; b--) {
            sb.append((f & (1 << b)) != 0 ? letters.charAt(7 - b) : '.');
        }
        sb.append("   IFF1 ").append(cpu.getIFF1() ? 1 : 0).append(" IFF2 ").append(cpu.getIFF2() ? 1 : 0);
        if (cpu.isHalted()) {
            sb.append("   HALT");
        }
        if (cpu.isIntLine()) {
            sb.append("   INT line active");
        }
        return sb.toString();
    }

    @Override
    public Instruction disassemble(IntUnaryOperator memory, int address, IntFunction<String> names) {
        Z80Disasm.Decoded d = Z80Disasm.decode(memory, address);
        return new Instruction(Z80Disasm.fill(d, memory, address, names), d.length(), d.undocumented(),
                Z80Disasm.target(d, memory, address));
    }

    @Override
    public int stepOverLength(IntUnaryOperator memory, int address) {
        Z80Disasm.Decoded d = Z80Disasm.decode(memory, address);
        String t = d.template();
        if (t.startsWith("CALL") || t.startsWith("RST") || t.startsWith("DJNZ")
                || t.matches("(LD|CP|IN|OT)[ID]R")) {
            return d.length();
        }
        return 0;
    }

    /** True if the instruction at address is a return (RET, RET cc, RETI, RETN). */
    public static boolean isReturn(IntUnaryOperator memory, int address) {
        int op = memory.applyAsInt(address & 0xFFFF) & 0xFF;
        if (op == 0xC9 || (op & 0xC7) == 0xC0) {
            return true;
        }
        return op == 0xED && (memory.applyAsInt((address + 1) & 0xFFFF) & 0xC7) == 0x45;
    }

    @Override
    public byte[] assemble(String line, int address, ToIntFunction<String> names) {
        return Z80Asm.assembleInstruction(line, address, names);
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
