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
package org.jemu.micro.uc2000.tools;

/**
 * Disassembler for the Seiko UC-2000 CPU ({@link UC2000Cpu}).
 *
 * The syntax follows azya52's instruction set documentation
 * (https://github.com/azya52/seiko/wiki/Instruction-Set) and the
 * disassembler of Emulator2000 (CC0): registers RA0..RD7, status registers
 * SR0..SR15, numbers in hex. Multi-register instructions (inc, ldsm, psam,
 * ...) name the last register instead of its index, e.g. "inc RC4, RC6";
 * relative jumps (btjr, cpjr, cpfjr) show the target address.
 * {@link UC2000Assembler} reads everything this class writes.
 *
 * @author Peter Werno
 */
public final class UC2000Disassembler {

    private UC2000Disassembler() {
    }

    /** Names of the general registers 0..31. */
    public static String register(int index) {
        return "R" + (char)('A' + ((index >> 3) & 3)) + (index & 7);
    }

    /** Name of the register "last" (0..7) in the group of register "first". */
    private static String lastRegister(int first, int last) {
        return register((first & 0x18) | (last & 7));
    }

    private static String hex(int value) {
        return String.format("0x%X", value);
    }

    private static String address(int value) {
        return String.format("0x%03X", value & 0xFFF);
    }

    /** The 8 bit immediate of plai, stlsa, stli, stlia. */
    static int imm8(int opcode) {
        return ((opcode >> 2) & 0xF8) | (opcode & 0x07);
    }

    /**
     * Disassembles one instruction.
     *
     * @param opcode (int) the 16 bit opcode
     * @param pc (int) the word address of the instruction (for relative jumps)
     * @return the instruction, e.g. "ldi RA2, 0x7"
     */
    public static String disassemble(int opcode, int pc) {
        opcode &= 0xFFFF;
        int d = (opcode >> 5) & 0x1F;
        int s = opcode & 0x1F;
        int imd4 = (opcode >> 1) & 0x0F;
        String rd = register(d);
        String rs = register(s);
        String last = lastRegister(d, opcode & 7);
        String rel = address(pc + (opcode & 0x1F) + 1);

        switch (opcode >> 10) {
            case 0:  return "add " + rd + ", " + rs;
            case 1:  return "adb " + rd + ", " + rs;
            case 2:  return "sub " + rd + ", " + rs;
            case 3:  return "sbb " + rd + ", " + rs;
            case 4:  return "adi " + rd + ", " + hex(imd4);
            case 5:  return "adbi " + rd + ", " + hex(imd4);
            case 6:  return "sbi " + rd + ", " + hex(imd4);
            case 7:  return "sbbi " + rd + ", " + hex(imd4);
            case 8:  return "adm " + rd + ", " + rs;
            case 9:  return "adbm " + rd + ", " + rs;
            case 10: return "sbm " + rd + ", " + rs;
            case 11: return "sbbm " + rd + ", " + rs;
            case 12: return "cmp " + rd + ", " + rs;
            case 13: return "cpm " + rd + ", " + rs;
            case 14: return "cpi " + rd + ", " + hex(imd4);
            case 15: return (((opcode >> 9) & 1) == 0 ? "lcrb B" : "larb B") + ((opcode >> 3) & 3);
            case 16: return "andi " + rd + ", " + hex(imd4);
            case 17: return "ori " + rd + ", " + hex(imd4);
            case 18: return "xori " + rd + ", " + hex(imd4);
            case 19: {
                String[] names = {"inc ", "incb ", "dec ", "decb "};
                return names[(opcode >> 3) & 3] + rd + ", " + last;
            }
            case 20: return (((opcode >> 3) & 1) == 0 ? "rshm " : "lshm ") + rd + ", " + last;
            case 21: return "in " + rd + ", SR" + (opcode & 0x0F);
            case 22: return "out SR" + (opcode & 0x0F) + ", " + rd;
            case 23: return "outi SR" + (opcode & 0x0F) + ", " + hex((opcode >> 6) & 0x0F);
            case 24: return (((opcode >> 4) & 1) == 0 ? "psam " : "plam ") + rd + ", " + last;
            case 25: return (((opcode >> 3) & 1) == 0 ? "stsm " : "ldsm ") + rd + ", " + last;
            case 26: return "stlm " + rd + ", " + last;
            case 27: return "stl " + rd;
            case 28:
            case 29: return "psai " + hex(opcode & 0x7FF);
            case 30: return "plai " + hex(imm8(opcode));
            case 31:
                switch ((opcode >> 3) & 3) {
                    case 0:  return "stls";
                    case 1:  return "stlsa " + hex(imm8(opcode));
                    case 2:  return "stli " + hex(imm8(opcode));
                    default: return "stlia " + hex(imm8(opcode));
                }
            case 32: return "mov " + rd + ", " + rs;
            case 33: return "movm " + rd + ", " + rs;
            case 34: return "ldi " + rd + ", " + hex(imd4);
            case 35: return "clrm " + rd + ", " + last;
            case 36: return "mvac " + rd + ", " + rs;
            case 37: return "mvacm " + rd + ", " + rs;
            case 38: return "mvca " + rd + ", " + rs;
            case 39: return "mvcam " + rd + ", " + rs;
            case 40:
            case 41:
            case 42:
            case 43: return "call " + address(opcode);
            case 44: return "ret";
            case 45: return "cpfjr " + rd + ", " + rel;
            case 46: return "ijmr " + rd;
            case 47: return "wfe";
            case 48:
            case 49:
            case 50:
            case 51: return "jmp " + address(opcode);
            case 52: return "jz " + address((opcode & 0x3FF) | (pc & 0xC00));
            case 53: return "jnz " + address((opcode & 0x3FF) | (pc & 0xC00));
            case 54: return "jc " + address((opcode & 0x3FF) | (pc & 0xC00));
            case 55: return "jnc " + address((opcode & 0x3FF) | (pc & 0xC00));
            case 56:
            case 57:
            case 58:
            case 59: return "btjr " + rd + ", " + ((opcode >> 10) & 3) + ", " + rel;
            default: return "cpjr " + rd + ", " + ((opcode >> 10) & 3) + ", " + rel;
        }
    }

    /**
     * A short comment for an instruction, e.g. the character of stli.
     *
     * @param opcode (int) the opcode
     * @return the comment or an empty string
     */
    public static String comment(int opcode) {
        int op = (opcode >> 10) & 0x3F;
        if (op == 31 && ((opcode >> 3) & 3) == 2) {                 // stli: the character
            int c = imm8(opcode);
            if (c >= 0x20 && c < 0x7F) {
                return "'" + (char)c + "'";
            }
        }
        return "";
    }

    /** True for call (used by "step over"). */
    public static boolean isCall(int opcode) {
        int op = (opcode >> 10) & 0x3F;
        return op >= 40 && op <= 43;
    }
}
