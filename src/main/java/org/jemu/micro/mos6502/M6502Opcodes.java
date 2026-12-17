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
 * The opcode table of the NMOS 6502, including the undocumented opcodes
 * (names as in the "NMOS 6510 Unintended Opcodes" document: SLO, RLA, SRE,
 * RRA, SAX, LAX, DCP, ISC, ANC, ALR, ARR, ANE, LXA, SBX, LAS, SHA, SHX,
 * SHY, TAS, JAM).
 */
public final class M6502Opcodes {

    /** Addressing modes. */
    public enum Mode {
        IMP(1, ""), ACC(1, "A"), IMM(2, "#$%02X"), ZP(2, "$%02X"), ZPX(2, "$%02X,X"),
        ZPY(2, "$%02X,Y"), ABS(3, "$%04X"), ABX(3, "$%04X,X"), ABY(3, "$%04X,Y"),
        IZX(2, "($%02X,X)"), IZY(2, "($%02X),Y"), REL(2, "$%04X"), IND(3, "($%04X)");

        /** Length of the instruction in bytes. */
        public final int length;
        /** Operand format for the disassembler. */
        public final String format;

        Mode(int length, String format) {
            this.length = length;
            this.format = format;
        }
    }

    private static final String TABLE =
            // x0       x1       x2       x3       x4       x5       x6       x7
            // x8       x9       xA       xB       xC       xD       xE       xF
            "BRK.IMP ORA.IZX JAM.IMP SLO.IZX NOP.ZP  ORA.ZP  ASL.ZP  SLO.ZP  "
          + "PHP.IMP ORA.IMM ASL.ACC ANC.IMM NOP.ABS ORA.ABS ASL.ABS SLO.ABS "
          + "BPL.REL ORA.IZY JAM.IMP SLO.IZY NOP.ZPX ORA.ZPX ASL.ZPX SLO.ZPX "
          + "CLC.IMP ORA.ABY NOP.IMP SLO.ABY NOP.ABX ORA.ABX ASL.ABX SLO.ABX "
          + "JSR.ABS AND.IZX JAM.IMP RLA.IZX BIT.ZP  AND.ZP  ROL.ZP  RLA.ZP  "
          + "PLP.IMP AND.IMM ROL.ACC ANC.IMM BIT.ABS AND.ABS ROL.ABS RLA.ABS "
          + "BMI.REL AND.IZY JAM.IMP RLA.IZY NOP.ZPX AND.ZPX ROL.ZPX RLA.ZPX "
          + "SEC.IMP AND.ABY NOP.IMP RLA.ABY NOP.ABX AND.ABX ROL.ABX RLA.ABX "
          + "RTI.IMP EOR.IZX JAM.IMP SRE.IZX NOP.ZP  EOR.ZP  LSR.ZP  SRE.ZP  "
          + "PHA.IMP EOR.IMM LSR.ACC ALR.IMM JMP.ABS EOR.ABS LSR.ABS SRE.ABS "
          + "BVC.REL EOR.IZY JAM.IMP SRE.IZY NOP.ZPX EOR.ZPX LSR.ZPX SRE.ZPX "
          + "CLI.IMP EOR.ABY NOP.IMP SRE.ABY NOP.ABX EOR.ABX LSR.ABX SRE.ABX "
          + "RTS.IMP ADC.IZX JAM.IMP RRA.IZX NOP.ZP  ADC.ZP  ROR.ZP  RRA.ZP  "
          + "PLA.IMP ADC.IMM ROR.ACC ARR.IMM JMP.IND ADC.ABS ROR.ABS RRA.ABS "
          + "BVS.REL ADC.IZY JAM.IMP RRA.IZY NOP.ZPX ADC.ZPX ROR.ZPX RRA.ZPX "
          + "SEI.IMP ADC.ABY NOP.IMP RRA.ABY NOP.ABX ADC.ABX ROR.ABX RRA.ABX "
          + "NOP.IMM STA.IZX NOP.IMM SAX.IZX STY.ZP  STA.ZP  STX.ZP  SAX.ZP  "
          + "DEY.IMP NOP.IMM TXA.IMP ANE.IMM STY.ABS STA.ABS STX.ABS SAX.ABS "
          + "BCC.REL STA.IZY JAM.IMP SHA.IZY STY.ZPX STA.ZPX STX.ZPY SAX.ZPY "
          + "TYA.IMP STA.ABY TXS.IMP TAS.ABY SHY.ABX STA.ABX SHX.ABY SHA.ABY "
          + "LDY.IMM LDA.IZX LDX.IMM LAX.IZX LDY.ZP  LDA.ZP  LDX.ZP  LAX.ZP  "
          + "TAY.IMP LDA.IMM TAX.IMP LXA.IMM LDY.ABS LDA.ABS LDX.ABS LAX.ABS "
          + "BCS.REL LDA.IZY JAM.IMP LAX.IZY LDY.ZPX LDA.ZPX LDX.ZPY LAX.ZPY "
          + "CLV.IMP LDA.ABY TSX.IMP LAS.ABY LDY.ABX LDA.ABX LDX.ABY LAX.ABY "
          + "CPY.IMM CMP.IZX NOP.IMM DCP.IZX CPY.ZP  CMP.ZP  DEC.ZP  DCP.ZP  "
          + "INY.IMP CMP.IMM DEX.IMP SBX.IMM CPY.ABS CMP.ABS DEC.ABS DCP.ABS "
          + "BNE.REL CMP.IZY JAM.IMP DCP.IZY NOP.ZPX CMP.ZPX DEC.ZPX DCP.ZPX "
          + "CLD.IMP CMP.ABY NOP.IMP DCP.ABY NOP.ABX CMP.ABX DEC.ABX DCP.ABX "
          + "CPX.IMM SBC.IZX NOP.IMM ISC.IZX CPX.ZP  SBC.ZP  INC.ZP  ISC.ZP  "
          + "INX.IMP SBC.IMM NOP.IMP SBC.IMM CPX.ABS SBC.ABS INC.ABS ISC.ABS "
          + "BEQ.REL SBC.IZY JAM.IMP ISC.IZY NOP.ZPX SBC.ZPX INC.ZPX ISC.ZPX "
          + "SED.IMP SBC.ABY NOP.IMP ISC.ABY NOP.ABX SBC.ABX INC.ABX ISC.ABX ";

    /** Mnemonic of every opcode. */
    public static final String[] MNEMONIC = new String[256];
    /** Addressing mode of every opcode. */
    public static final Mode[] MODE = new Mode[256];

    /** Documented opcodes (the others are the "illegal" ones). */
    private static final String DOCUMENTED =
            " ADC AND ASL BCC BCS BEQ BIT BMI BNE BPL BRK BVC BVS CLC CLD CLI CLV CMP CPX CPY DEC DEX DEY"
            + " EOR INC INX INY JMP JSR LDA LDX LDY LSR NOP ORA PHA PHP PLA PLP ROL ROR RTI RTS SBC SEC SED"
            + " SEI STA STX STY TAX TAY TSX TXA TXS TYA ";

    static {
        String[] entries = TABLE.trim().split("\\s+");
        if (entries.length != 256) {
            throw new IllegalStateException("opcode table has " + entries.length + " entries");
        }
        for (int op = 0; op < 256; op++) {
            String[] parts = entries[op].split("\\.");
            MNEMONIC[op] = parts[0];
            MODE[op] = Mode.valueOf(parts[1]);
        }
    }

    private M6502Opcodes() {
    }

    /** True for the opcodes MOS documented (0xEB SBC and the extra NOPs are not). */
    public static boolean isDocumented(int op) {
        if (op == 0xEB) {
            return false;
        }
        if (MNEMONIC[op].equals("NOP")) {
            return op == 0xEA;
        }
        return DOCUMENTED.contains(" " + MNEMONIC[op] + " ");
    }

    /**
     * Disassembles one instruction.
     *
     * @param address where the instruction is
     * @param b0 opcode, b1/b2 the following bytes
     * @return e.g. "LDA ($12),Y"
     */
    public static String disassemble(int address, int b0, int b1, int b2) {
        Mode mode = MODE[b0];
        String operand;
        switch (mode) {
            case IMP:
            case ACC:
                operand = mode.format;
                break;
            case REL:
                operand = String.format(mode.format, (address + 2 + (byte) b1) & 0xFFFF);
                break;
            case ABS:
            case ABX:
            case ABY:
            case IND:
                operand = String.format(mode.format, b1 | (b2 << 8));
                break;
            default:
                operand = String.format(mode.format, b1);
                break;
        }
        return operand.isEmpty() ? MNEMONIC[b0] : MNEMONIC[b0] + " " + operand;
    }

    /** Disassembles the instruction at the address. */
    public static String disassemble(M6502Bus bus, int address) {
        return disassemble(address, bus.read(address), bus.read((address + 1) & 0xFFFF),
                bus.read((address + 2) & 0xFFFF));
    }
}
