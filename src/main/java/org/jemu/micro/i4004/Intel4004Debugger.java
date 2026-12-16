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
package org.jemu.micro.i4004;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import javax.swing.SwingUtilities;

import org.jemu.micro.Debugger;
import org.jemu.micro.IllegalRegisterException;
import org.jemu.micro.IllegalRegisterValueException;
import org.jemu.micro.MemoryException;
import org.jemu.micro.OpCodeException;
import org.jemu.micro.SyntaxErrorException;
import org.jemu.micro.debug.DebuggerGUI;

/**
 * Debugger for the Intel 4004: disassembler, one-line assembler and
 * register access. Addresses are byte addresses in the 4096-byte ROM.
 * <p>
 * Assembler syntax (Intel mnemonics): registers {@code R0}..{@code R15},
 * pairs {@code P0}..{@code P7} (also Intel's {@code 0P}..{@code 7P}),
 * numbers decimal, {@code $hex}, {@code 0xhex} or {@code bbinary}.
 * {@code JCN} takes a condition: TZ, C1, AZ, TN, C0, AN, letters ({@code Z, NZ,
 * C, NC, T, NT, ZC} ...: Z = A is 0, C = carry set, T = TEST pin is 0, N =
 * invert) or a number 0..15. Jump targets of JCN and ISZ are addresses in the current page
 * (0..255, or a full address whose low byte is used).
 *
 * @author peter
 */
public class Intel4004Debugger extends Intel4004 implements Debugger {

    /**
     * JCN condition names by number (bit 3 invert, 2 A = 0, 1 C = 1, 0 TEST = 0):
     * the six common ones as in the Busicom analysis (TZ, C1, AZ, TN, C0, AN),
     * the others as letters (N invert, Z, C, T).
     */
    public static final String[] CONDITION_NAMES = {
        "0", "TZ", "C1", "CT", "AZ", "ZT", "ZC", "ZCT",
        "N", "TN", "C0", "NCT", "AN", "NZT", "NZC", "NZCT" };

    private static final String[] ACC_OPS = {
        "CLB", "CLC", "IAC", "CMC", "CMA", "RAL", "RAR", "TCC",
        "DAC", "TCS", "STC", "DAA", "KBP", "DCL" };
    private static final String[] IO_OPS = {
        "WRM", "WMP", "WRR", "WPM", "WR0", "WR1", "WR2", "WR3",
        "SBM", "RDM", "RDR", "ADM", "RD0", "RD1", "RD2", "RD3" };
    private static final String[] REG_OPS = { // high nibble 6, 8..B: one register operand
        null, null, null, null, null, null, "INC", null, "ADD", "SUB", "LD", "XCH" };

    private final List<String> registerNames = new ArrayList<>();

    public Intel4004Debugger() {
        this(new MCS4());
    }

    public Intel4004Debugger(MCS4 system) {
        super(system);
        Collections.addAll(this.registerNames, "A", "C", "PC");
        for (int i = 0; i < 16; i++) {
            this.registerNames.add("R" + i);
        }
        for (int i = 0; i < 8; i++) {
            this.registerNames.add("P" + i);
        }
        Collections.addAll(this.registerNames, "Stack0", "Stack1", "Stack2", "SRC", "DCL", "TEST");
    }

    /** Opens the generic debugger window with a 4004 and an empty ROM. */
    public static void main(String[] args) {
        Intel4004Debugger cpu = new Intel4004Debugger();
        SwingUtilities.invokeLater(() -> new DebuggerGUI(cpu));
    }

    // ------------------------------------------------------------------
    // Disassembler
    // ------------------------------------------------------------------

    /** Length in bytes of the instruction with this first byte. */
    public static int instructionLength(int op) {
        switch (op >> 4) {
            case 0x1: case 0x4: case 0x5: case 0x7: return 2;
            case 0x2: return (op & 1) == 0 ? 2 : 1;     // FIM / SRC
            default: return 1;
        }
    }

    /** Disassembles the instruction op (and its second byte b2, if any) at address. */
    public static String disassemble(int address, int op, int b2) {
        int lo = op & 0xF;
        int pageTarget = ((address + 2) & 0xF00) | b2;
        switch (op >> 4) {
            case 0x0: return op == 0 ? "NOP" : String.format("DB $%02X", op);
            case 0x1: return String.format("JCN %s, $%03X", CONDITION_NAMES[lo], pageTarget);
            case 0x2: return (lo & 1) == 0 ? String.format("FIM P%d, $%02X", lo >> 1, b2) : "SRC P" + (lo >> 1);
            case 0x3: return ((lo & 1) == 0 ? "FIN P" : "JIN P") + (lo >> 1);
            case 0x4: return String.format("JUN $%03X", lo << 8 | b2);
            case 0x5: return String.format("JMS $%03X", lo << 8 | b2);
            case 0x7: return String.format("ISZ R%d, $%03X", lo, pageTarget);
            case 0xC: return "BBL " + lo;
            case 0xD: return "LDM " + lo;
            case 0xE: return IO_OPS[lo];
            case 0xF: return lo < ACC_OPS.length ? ACC_OPS[lo] : String.format("DB $%02X", op);
            default:  return REG_OPS[op >> 4] + " R" + lo;
        }
    }

    @Override
    public CodeAndLength getCodeAndLength(long address) {
        int a = (int)address & 0xFFF;
        int op = this.system.readRom(a);
        int len = instructionLength(op);
        int b2 = len == 2 ? this.system.readRom(a + 1) : 0;
        return new CodeAndLength(len, disassemble(a, op, b2));
    }

    @Override
    public long getCodeLength(long address) {
        return getCodeAndLength(address).getCodeLength();
    }

    @Override
    public String getCode(long address) {
        return getCodeAndLength(address).getCode();
    }

    // ------------------------------------------------------------------
    // Assembler (one instruction)
    // ------------------------------------------------------------------

    @Override
    public byte[] translate(String line) throws SyntaxErrorException {
        String text = line.trim().toUpperCase(Locale.ROOT);
        int space = text.indexOf(' ');
        String mnemonic = space < 0 ? text : text.substring(0, space);
        String[] args = space < 0 ? new String[0] : text.substring(space + 1).trim().split("\\s*,\\s*|\\s+");
        if (mnemonic.equals("XCHG")) {
            mnemonic = "XCH";       // the name of the old debugger
        }

        int i = indexOf(ACC_OPS, mnemonic);
        if (i >= 0) {
            noArgs(mnemonic, args);
            return bytes(0xF0 | i);
        }
        i = indexOf(IO_OPS, mnemonic);
        if (i >= 0) {
            noArgs(mnemonic, args);
            return bytes(0xE0 | i);
        }
        i = indexOf(REG_OPS, mnemonic);
        if (i >= 0) {
            args(mnemonic, args, 1);
            return bytes(i << 4 | register(args[0]));
        }
        switch (mnemonic) {
            case "NOP":
                noArgs(mnemonic, args);
                return bytes(0x00);
            case "JCN":
                args(mnemonic, args, 2);
                return bytes(0x10 | condition(args[0]), number(args[1], 0xFFF) & 0xFF);
            case "FIM":
                args(mnemonic, args, 2);
                return bytes(0x20 | pair(args[0]) << 1, number(args[1], 0xFF));
            case "SRC":
                args(mnemonic, args, 1);
                return bytes(0x21 | pair(args[0]) << 1);
            case "FIN":
                args(mnemonic, args, 1);
                return bytes(0x30 | pair(args[0]) << 1);
            case "JIN":
                args(mnemonic, args, 1);
                return bytes(0x31 | pair(args[0]) << 1);
            case "JUN":
            case "JMS": {
                args(mnemonic, args, 1);
                int a = number(args[0], 0xFFF);
                return bytes((mnemonic.equals("JUN") ? 0x40 : 0x50) | a >> 8, a & 0xFF);
            }
            case "ISZ":
                args(mnemonic, args, 2);
                return bytes(0x70 | register(args[0]), number(args[1], 0xFFF) & 0xFF);
            case "BBL":
                args(mnemonic, args, 1);
                return bytes(0xC0 | number(args[0], 0xF));
            case "LDM":
                args(mnemonic, args, 1);
                return bytes(0xD0 | number(args[0], 0xF));
            default:
                throw new SyntaxErrorException("Unknown instruction <" + line.trim() + ">");
        }
    }

    private static int indexOf(String[] names, String name) {
        for (int i = 0; i < names.length; i++) {
            if (name.equals(names[i])) {
                return i;
            }
        }
        return -1;
    }

    private static byte[] bytes(int... values) {
        byte[] b = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            b[i] = (byte)values[i];
        }
        return b;
    }

    private static void noArgs(String mnemonic, String[] args) throws SyntaxErrorException {
        args(mnemonic, args, 0);
    }

    private static void args(String mnemonic, String[] args, int count) throws SyntaxErrorException {
        if (args.length != count) {
            throw new SyntaxErrorException(mnemonic + " needs " + count + " operand" + (count == 1 ? "" : "s"));
        }
    }

    public static int number(String text, int max) throws SyntaxErrorException {
        int value;
        try {
            if (text.startsWith("$")) {
                value = Integer.parseInt(text.substring(1), 16);
            }
            else if (text.startsWith("0X")) {
                value = Integer.parseInt(text.substring(2), 16);
            }
            else if (text.startsWith("B") && text.length() > 1) {
                value = Integer.parseInt(text.substring(1), 2);
            }
            else if (text.endsWith("H") && text.length() > 1) {
                value = Integer.parseInt(text.substring(0, text.length() - 1), 16);
            }
            else {
                value = Integer.parseInt(text);
            }
        }
        catch (NumberFormatException ex) {
            throw new SyntaxErrorException(text + " is not a number");
        }
        if (value < 0 || value > max) {
            throw new SyntaxErrorException(text + " is out of range 0.." + max);
        }
        return value;
    }

    private static int register(String text) throws SyntaxErrorException {
        if (text.startsWith("R")) {
            return number(text.substring(1), 15);
        }
        return number(text, 15);
    }

    private static int pair(String text) throws SyntaxErrorException {
        if (text.startsWith("P")) {
            return number(text.substring(1), 7);
        }
        if (text.endsWith("P")) {
            return number(text.substring(0, text.length() - 1), 7);
        }
        return number(text, 7);
    }

    /**
     * A JCN condition: a name of {@link #CONDITION_NAMES}, letters in any order
     * (N invert, Z accumulator 0, C carry 1, T test 0; e.g. NZ, NC, ZC) or a number 0..15.
     */
    public static int condition(String text) throws SyntaxErrorException {
        String t = text.toUpperCase(Locale.ROOT);
        int i = indexOf(CONDITION_NAMES, t);
        if (i >= 0) {
            return i;
        }
        int value = 0;
        for (char ch : t.toCharArray()) {
            int bit = ch == 'N' ? 8 : ch == 'Z' ? 4 : ch == 'C' ? 2 : ch == 'T' ? 1 : -1;
            if (bit < 0 || (value & bit) != 0) {
                return number(t, 15);
            }
            value |= bit;
        }
        if (t.isEmpty()) {
            throw new SyntaxErrorException("condition expected");
        }
        return value;
    }

    // ------------------------------------------------------------------
    // Registers
    // ------------------------------------------------------------------

    @Override
    public List<String> getRegisterNames() {
        return this.registerNames;
    }

    @Override
    public long getRegisterValue(String name) throws IllegalRegisterException {
        switch (name) {
            case "A": return this.acc;
            case "C": return this.carry;
            case "PC": return this.pc;
            case "SRC": return this.src;
            case "DCL": return this.dcl;
            case "TEST": return this.testPin ? 1 : 0;
            default:
                int n = indexed(name);
                if (name.startsWith("Stack")) {
                    return getStack(n);
                }
                return name.charAt(0) == 'R' ? this.reg[n] : getPair(n);
        }
    }

    @Override
    public void setRegisterValue(String name, long value) throws IllegalRegisterException, IllegalRegisterValueException {
        int size = getRegisterSize(name);
        if (value < 0 || value >= 1L << size) {
            throw new IllegalRegisterValueException("Register " + name + " value must be within [0.." + ((1 << size) - 1) + "]");
        }
        int v = (int)value;
        switch (name) {
            case "A": this.acc = v; break;
            case "C": this.carry = v; break;
            case "PC": this.pc = v; break;
            case "SRC": this.src = v; break;
            case "DCL": this.dcl = v; break;
            case "TEST": this.testPin = v == 1; break;
            default:
                int n = indexed(name);
                if (name.startsWith("Stack")) {
                    setStack(n, v);
                }
                else if (name.charAt(0) == 'R') {
                    this.reg[n] = v;
                }
                else {
                    setPair(n, v);
                }
                break;
        }
    }

    @Override
    public int getRegisterSize(String name) throws IllegalRegisterException {
        switch (name) {
            case "A": return 4;
            case "C": case "TEST": return 1;
            case "PC": return 12;
            case "SRC": return 8;
            case "DCL": return 3;
            default:
                indexed(name);
                return name.startsWith("Stack") ? 12 : name.charAt(0) == 'R' ? 4 : 8;
        }
    }

    /** Number of R0..R15, P0..P7 or Stack0..2. */
    private int indexed(String name) throws IllegalRegisterException {
        if (this.registerNames.contains(name)) {
            return Integer.parseInt(name.replaceAll("\\D", ""));
        }
        throw new IllegalRegisterException("Register " + name + " does not exist");
    }

    @Override
    public long getProgramCounter() {
        return this.pc;
    }

    @Override
    public void setProgramCounter(long programCounter) throws IllegalRegisterValueException {
        if (programCounter < 0 || programCounter >= MCS4.ROM_SIZE) {
            throw new IllegalRegisterValueException("Register PC value must be within [0..4095]");
        }
        this.pc = (int)programCounter;
    }

    @Override
    public byte readMemoryByte(long address) throws MemoryException {
        checkAddress(address);
        return (byte)this.system.readRom((int)address);
    }

    @Override
    public void writeMemoryByte(long address, byte value) throws MemoryException {
        checkAddress(address);
        this.system.writeRom((int)address, value & 0xFF);
    }

    private static void checkAddress(long address) throws MemoryException {
        if (address < 0 || address >= MCS4.ROM_SIZE) {
            throw new MemoryException("No ROM at address " + Long.toHexString(address));
        }
    }

    @Override
    public int runNextOpCode() throws OpCodeException {
        return super.runNextOpCode();
    }
}
