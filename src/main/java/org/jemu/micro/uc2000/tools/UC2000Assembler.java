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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.jemu.micro.SyntaxErrorException;

/**
 * Single-line assembler for the Seiko UC-2000 CPU, the counterpart of
 * {@link UC2000Disassembler} (used for "inline assembly" in the debugger).
 *
 * Syntax (case does not matter):
 * <ul>
 * <li>registers RA0..RD7, status registers SR0..SR15, banks B0..B3 (or 0..3)</li>
 * <li>numbers: 0x1F, $1F, 1Fh, 0b101, 31, 'A'; simple sums like 0x40+3</li>
 * <li>$ alone stands for the address of the instruction (word address), e.g. jmp $+2</li>
 * <li>multi-register instructions take the last register (inc RC4, RC6), its
 *     index (inc RC4, 6) or the axasm form (inc RC4, RC6 % 8)</li>
 * <li>btjr/cpjr/cpfjr take the target address, or the raw offset with a
 *     leading sign as in axasm sources (btjr RA0, 1, +3)</li>
 * <li>everything after ';' is a comment</li>
 * </ul>
 *
 * @author Peter Werno
 */
public final class UC2000Assembler {

    private UC2000Assembler() {
    }

    /**
     * Assembles one instruction.
     *
     * @param line (String) the instruction, e.g. "ldi RA2, 7"
     * @param pc (int) word address of the instruction (for $ and relative jumps)
     * @return the 16 bit opcode
     * @throws SyntaxErrorException if the line is not a valid instruction
     */
    public static int assemble(String line, int pc) throws SyntaxErrorException {
        String text = line;
        int semi = text.indexOf(';');
        if (semi >= 0 && !insideQuotes(text, semi)) {
            text = text.substring(0, semi);
        }
        text = text.trim();
        if (text.isEmpty()) {
            throw new SyntaxErrorException("empty line");
        }
        int space = indexOfWhitespace(text);
        String mnemonic = (space < 0 ? text : text.substring(0, space)).toLowerCase(Locale.ROOT);
        List<String> ops = splitOperands(space < 0 ? "" : text.substring(space + 1));
        return encode(mnemonic, ops, pc & 0xFFF);
    }

    private static int encode(String m, List<String> ops, int pc) throws SyntaxErrorException {
        switch (m) {
            // register, register
            case "add":   return rr(0, ops);
            case "adb":   return rr(1, ops);
            case "sub":   return rr(2, ops);
            case "sbb":   return rr(3, ops);
            case "adm":   return rr(8, ops);
            case "adbm":  return rr(9, ops);
            case "sbm":   return rr(10, ops);
            case "sbbm":  return rr(11, ops);
            case "cmp":   return rr(12, ops);
            case "cpm":   return rr(13, ops);
            case "mov":   return rr(32, ops);
            case "movm":  return rr(33, ops);
            case "mvac":  return rr(36, ops);
            case "mvacm": return rr(37, ops);
            case "mvca":  return rr(38, ops);
            case "mvcam": return rr(39, ops);
            // register, 4 bit immediate
            case "adi":   return ri(4, ops, pc);
            case "adbi":  return ri(5, ops, pc);
            case "sbi":   return ri(6, ops, pc);
            case "sbbi":  return ri(7, ops, pc);
            case "cpi":   return ri(14, ops, pc);
            case "andi":  return ri(16, ops, pc);
            case "ori":   return ri(17, ops, pc);
            case "xori":  return ri(18, ops, pc);
            case "ldi":   return ri(34, ops, pc);
            // register range
            case "inc":   return range(19 << 10, ops, pc);
            case "incb":  return range((19 << 10) | (1 << 3), ops, pc);
            case "dec":   return range((19 << 10) | (2 << 3), ops, pc);
            case "decb":  return range((19 << 10) | (3 << 3), ops, pc);
            case "rshm":  return range(20 << 10, ops, pc);
            case "lshm":  return range((20 << 10) | (1 << 3), ops, pc);
            case "psam":  return range(24 << 10, ops, pc);
            case "plam":  return range((24 << 10) | (1 << 4), ops, pc);
            case "stsm":  return range(25 << 10, ops, pc);
            case "ldsm":  return range((25 << 10) | (1 << 3), ops, pc);
            case "stlm":  return range(26 << 10, ops, pc);
            case "clrm":  return range(35 << 10, ops, pc);
            // banks
            case "lcrb":
                count(ops, 1);
                return (15 << 10) | (bank(ops.get(0), pc) << 3);
            case "larb":
                count(ops, 1);
                return (15 << 10) | (1 << 9) | (bank(ops.get(0), pc) << 3);
            // status registers
            case "in":
                count(ops, 2);
                return (21 << 10) | (reg(ops.get(0)) << 5) | sreg(ops.get(1));
            case "out":
                count(ops, 2);
                return (22 << 10) | (reg(ops.get(1)) << 5) | sreg(ops.get(0));
            case "outi":
                count(ops, 2);
                return (23 << 10) | (number(ops.get(1), pc, 0, 15) << 6) | sreg(ops.get(0));
            // LCD and data memory
            case "stl":
                count(ops, 1);
                return (27 << 10) | (reg(ops.get(0)) << 5);
            case "psai":
                count(ops, 1);
                return (28 << 10) | number(ops.get(0), pc, 0, 0x7FF);
            case "plai":  return (30 << 10) | imm8(ops, pc);
            case "stls":
                count(ops, 0);
                return 31 << 10;
            case "stlsa": return (31 << 10) | (1 << 3) | imm8(ops, pc);
            case "stli":  return (31 << 10) | (2 << 3) | imm8(ops, pc);
            case "stlia": return (31 << 10) | (3 << 3) | imm8(ops, pc);
            // program flow
            case "call":
                count(ops, 1);
                return (40 << 10) | number(ops.get(0), pc, 0, 0xFFF);
            case "jmp":
                count(ops, 1);
                return (48 << 10) | number(ops.get(0), pc, 0, 0xFFF);
            case "ret":
                count(ops, 0);
                return 44 << 10;
            case "wfe":
                count(ops, 0);
                return 47 << 10;
            case "ijmr":
                count(ops, 1);
                return (46 << 10) | (reg(ops.get(0)) << 5);
            case "cpfjr":
                count(ops, 2);
                return (45 << 10) | (reg(ops.get(0)) << 5) | relative(ops.get(1), pc);
            case "jz":    return page(52, ops, pc);
            case "jnz":   return page(53, ops, pc);
            case "jc":    return page(54, ops, pc);
            case "jnc":   return page(55, ops, pc);
            case "btjr":
                count(ops, 3);
                return ((56 + number(ops.get(1), pc, 0, 3)) << 10) | (reg(ops.get(0)) << 5)
                        | relative(ops.get(2), pc);
            case "cpjr":
                count(ops, 3);
                return ((60 + number(ops.get(1), pc, 0, 3)) << 10) | (reg(ops.get(0)) << 5)
                        | relative(ops.get(2), pc);
            default:
                throw new SyntaxErrorException("unknown instruction: " + m);
        }
    }

    // ------------------------------------------------------------------
    // Instruction formats
    // ------------------------------------------------------------------

    private static int rr(int op, List<String> ops) throws SyntaxErrorException {
        count(ops, 2);
        return (op << 10) | (reg(ops.get(0)) << 5) | reg(ops.get(1));
    }

    private static int ri(int op, List<String> ops, int pc) throws SyntaxErrorException {
        count(ops, 2);
        return (op << 10) | (reg(ops.get(0)) << 5) | (number(ops.get(1), pc, 0, 15) << 1);
    }

    /** First register and last register (0..7 within the group of the first). */
    private static int range(int base, List<String> ops, int pc) throws SyntaxErrorException {
        count(ops, 2);
        int first = reg(ops.get(0));
        String last = ops.get(1).trim();
        int percent = last.indexOf('%');
        if (percent >= 0) {                                   // axasm: "RC6 % 8"
            last = last.substring(0, percent).trim();
        }
        int index;
        if (isRegister(last)) {
            index = reg(last);
            if (percent < 0 && (index & 0x18) != (first & 0x18)) {
                throw new SyntaxErrorException(last + " is not in the group of " + ops.get(0).trim());
            }
            index &= 7;
        }
        else {
            index = number(last, pc, 0, 7);
        }
        return base | (first << 5) | index;
    }

    private static int imm8(List<String> ops, int pc) throws SyntaxErrorException {
        count(ops, 1);
        int v = number(ops.get(0), pc, 0, 0xFF);
        return ((v & 0xF8) << 2) | (v & 0x07);
    }

    /** jz/jnz/jc/jnc: 10 bit target within the 1K page of the instruction. */
    private static int page(int op, List<String> ops, int pc) throws SyntaxErrorException {
        count(ops, 1);
        int target = number(ops.get(0), pc, 0, 0xFFF);
        if ((target & 0xC00) != (pc & 0xC00)) {
            throw new SyntaxErrorException(String.format("0x%03X is not in the 1K page of 0x%03X", target, pc));
        }
        return (op << 10) | (target & 0x3FF);
    }

    /** Offset 0..31 of btjr/cpjr/cpfjr: target = pc + 1 + offset. */
    private static int relative(String text, int pc) throws SyntaxErrorException {
        String t = text.trim();
        int offset;
        if (t.startsWith("+") || t.startsWith("-")) {
            offset = evaluate(t, pc);
        }
        else {
            offset = (evaluate(t, pc) - pc - 1) & 0xFFF;           // wraps around at 0xFFF
        }
        if (offset < 0 || offset > 31) {
            throw new SyntaxErrorException("relative jumps go 0..31 words forward (offset " + offset + ")");
        }
        return offset;
    }

    // ------------------------------------------------------------------
    // Operands
    // ------------------------------------------------------------------

    private static void count(List<String> ops, int n) throws SyntaxErrorException {
        if (ops.size() != n) {
            throw new SyntaxErrorException("expected " + n + " operand(s), found " + ops.size());
        }
    }

    private static boolean isRegister(String text) {
        String t = text.trim().toUpperCase(Locale.ROOT);
        return t.length() == 3 && t.charAt(0) == 'R' && t.charAt(1) >= 'A' && t.charAt(1) <= 'D'
                && t.charAt(2) >= '0' && t.charAt(2) <= '7';
    }

    private static int reg(String text) throws SyntaxErrorException {
        if (!isRegister(text)) {
            throw new SyntaxErrorException("register expected (RA0..RD7): " + text.trim());
        }
        String t = text.trim().toUpperCase(Locale.ROOT);
        return ((t.charAt(1) - 'A') << 3) | (t.charAt(2) - '0');
    }

    private static int sreg(String text) throws SyntaxErrorException {
        String t = text.trim().toUpperCase(Locale.ROOT);
        if (t.startsWith("SR") || t.startsWith("RS")) {
            try {
                int n = Integer.parseInt(t.substring(2));
                if (n >= 0 && n <= 15) {
                    return n;
                }
            }
            catch (NumberFormatException ex) {
                // below
            }
        }
        throw new SyntaxErrorException("status register expected (SR0..SR15): " + text.trim());
    }

    private static int bank(String text, int pc) throws SyntaxErrorException {
        String t = text.trim().toUpperCase(Locale.ROOT);
        if (t.length() == 2 && t.charAt(0) == 'B') {
            t = t.substring(1);
        }
        return number(t, pc, 0, 3);
    }

    private static int number(String text, int pc, int min, int max) throws SyntaxErrorException {
        int v = evaluate(text, pc);
        if (v < min || v > max) {
            throw new SyntaxErrorException(String.format("value %s out of range (%d..%d)", text.trim(), min, max));
        }
        return v;
    }

    /**
     * Evaluates a sum of terms: numbers, characters and $ (the instruction address).
     *
     * @param text (String) the expression, e.g. "0xC00+3"
     * @param pc (int) the word address for $
     * @return the value
     * @throws SyntaxErrorException if the expression is not valid
     */
    public static int evaluate(String text, int pc) throws SyntaxErrorException {
        String t = text.trim();
        if (t.isEmpty()) {
            throw new SyntaxErrorException("value expected");
        }
        int sum = 0;
        int sign = 1;
        int pos = 0;
        boolean expectTerm = true;
        while (pos < t.length()) {
            char ch = t.charAt(pos);
            if (Character.isWhitespace(ch)) {
                pos++;
                continue;
            }
            if (expectTerm && (ch == '+' || ch == '-')) {
                sign = ch == '-' ? -sign : sign;
                pos++;
                continue;
            }
            if (!expectTerm) {
                if (ch != '+' && ch != '-') {
                    throw new SyntaxErrorException("cannot read value: " + t);
                }
                sign = ch == '-' ? -1 : 1;
                expectTerm = true;
                pos++;
                continue;
            }
            int end = pos;
            if (ch == '\'') {
                if (pos + 2 >= t.length() || t.charAt(pos + 2) != '\'') {
                    throw new SyntaxErrorException("character constant expected: " + t);
                }
                sum += sign * t.charAt(pos + 1);
                end = pos + 3;
            }
            else {
                while (end < t.length() && t.charAt(end) != '+' && t.charAt(end) != '-'
                        && !Character.isWhitespace(t.charAt(end))) {
                    end++;
                }
                sum += sign * term(t.substring(pos, end), pc);
            }
            pos = end;
            sign = 1;
            expectTerm = false;
        }
        if (expectTerm) {
            throw new SyntaxErrorException("value expected: " + t);
        }
        return sum;
    }

    private static int term(String s, int pc) throws SyntaxErrorException {
        String t = s.toLowerCase(Locale.ROOT);
        try {
            if (t.equals("$")) {
                return pc;
            }
            if (t.startsWith("0x")) {
                return Integer.parseInt(t.substring(2), 16);
            }
            if (t.startsWith("$")) {
                return Integer.parseInt(t.substring(1), 16);
            }
            if (t.startsWith("0b")) {
                return Integer.parseInt(t.substring(2), 2);
            }
            if (t.endsWith("h")) {
                return Integer.parseInt(t.substring(0, t.length() - 1), 16);
            }
            return Integer.parseInt(t);
        }
        catch (NumberFormatException ex) {
            throw new SyntaxErrorException("not a number: " + s);
        }
    }

    // ------------------------------------------------------------------
    // Splitting
    // ------------------------------------------------------------------

    private static int indexOfWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    private static boolean insideQuotes(String s, int index) {
        boolean inside = false;
        for (int i = 0; i < index; i++) {
            if (s.charAt(i) == '\'') {
                inside = !inside;
            }
        }
        return inside;
    }

    private static List<String> splitOperands(String s) {
        List<String> result = new ArrayList<>();
        if (s.trim().isEmpty()) {
            return result;
        }
        StringBuilder current = new StringBuilder();
        boolean quote = false;
        for (char ch : s.toCharArray()) {
            if (ch == '\'') {
                quote = !quote;
            }
            if (ch == ',' && !quote) {
                result.add(current.toString().trim());
                current.setLength(0);
            }
            else {
                current.append(ch);
            }
        }
        result.add(current.toString().trim());
        return result;
    }
}
