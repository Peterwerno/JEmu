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
package org.jemu.micro.busicom;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import org.jemu.micro.OpCodeException;
import org.jemu.micro.i4004.Intel4004;
import org.jemu.micro.i4004.MCS4;

/**
 * The Busicom 141-PF printing calculator (1971): an Intel 4004 with five
 * ROMs 4001 (the original program, 1280 bytes), two RAMs 4002 and three
 * shift registers 4003, a keyboard and a drum printer.
 * <p>
 * The wiring follows the analysis of the original program (4004.com):
 * <ul>
 * <li>ROM0 port (output): bit 0 clock of the keyboard column shifter,
 *     bit 1 shifter data, bit 2 clock of the printer hammer shifter
 *     (two cascaded 4003 = 20 bits)</li>
 * <li>ROM1 port (input): the four rows of the keyboard column whose shifter
 *     output is 0; columns 8 and 9 are the digit point switch and the
 *     rounding switch</li>
 * <li>ROM2 port (input): bit 0 drum index signal, bit 3 paper feed button</li>
 * <li>TEST pin: drum sector signal (0 = a row of characters is under the
 *     hammers); 13 rows, 28 ms each</li>
 * <li>RAM0 port: bit 0 red ribbon (kept until the paper advances), bit 1 fire
 *     the hammers, bit 3 paper advance</li>
 * <li>RAM1 port: lamps - bit 0 memory, bit 1 overflow, bit 2 minus</li>
 * </ul>
 * Time is counted in instruction cycles of the 4004 (10.8 us at 740 kHz).
 *
 * @author peter
 */
public class Busicom141PF {

    /** Instruction cycles per second (8 clocks of 1.35 us). */
    public static final double CYCLES_PER_SECOND = 1.0 / 10.8e-6;
    /** One row of the drum passes in 28 ms. */
    public static final int SECTOR_CYCLES = 2593;
    /** The sector signal is active during the first part of the row. */
    public static final int SECTOR_ACTIVE_CYCLES = 1000;
    public static final int DRUM_ROWS = 13;

    /** The keys with their place in the keyboard matrix (scan code 0x81 + 4 * column + row). */
    public enum Key {
        CM("CM"), RM("RM"), M_MINUS("M-"), M_PLUS("M+"),
        SQRT("√"), PERCENT("%"), M_EQUALS_MINUS("M=-"), M_EQUALS_PLUS("M=+"),
        DIAMOND("◇"), DIVIDE("÷"), MULTIPLY("×"), EQUALS("="),
        MINUS("-"), PLUS("+"), DIAMOND2("◇"), TRIPLE_ZERO("000"),
        D9("9"), D6("6"), D3("3"), POINT("."),
        D8("8"), D5("5"), D2("2"), DOUBLE_ZERO("00"),
        D7("7"), D4("4"), D1("1"), D0("0"),
        SIGN("S"), EX("EX"), CE("CE"), C("C");

        private final String label;

        Key(String label) {
            this.label = label;
        }

        public String label() { return this.label; }
        public int column() { return ordinal() / 4; }
        public int row() { return ordinal() % 4; }
        public int scanCode() { return 0x81 + ordinal(); }

        /** The digit key 0..9. */
        public static Key digit(int d) {
            return new Key[] {D0, D1, D2, D3, D4, D5, D6, D7, D8, D9}[d];
        }
    }

    /** Rounding switch (10th column of the matrix). */
    public enum Rounding {
        FLOATING(0), ROUND(1), TRUNCATE(8);

        final int bits;

        Rounding(int bits) {
            this.bits = bits;
        }
    }

    /** One printed line: 18 columns (1-15 digits, 16 empty, 17 and 18 symbols). */
    public record PrintedLine(String[] cells, boolean[] red) {

        /** Digits right-aligned, then the two symbol columns. */
        public String text() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 15; i++) {
                sb.append(this.cells[i] == null ? " " : this.cells[i]);
            }
            sb.append(' ');
            sb.append(pad(this.cells[16])).append(' ').append(pad(this.cells[17]));
            return sb.toString();
        }

        /** The number (digits, point, minus) without spaces. */
        public String number() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 15; i++) {
                if (this.cells[i] != null) {
                    sb.append(this.cells[i]);
                }
            }
            return sb.toString();
        }

        /** The two symbols (columns 17, 18), empty ones left out. */
        public String symbols() {
            return ((this.cells[16] == null ? "" : this.cells[16]) + " "
                    + (this.cells[17] == null ? "" : this.cells[17])).trim();
        }

        public boolean isRed() {
            for (boolean r : this.red) {
                if (r) {
                    return true;
                }
            }
            return false;
        }

        private static String pad(String s) {
            return s == null ? "   " : String.format("%-3s", s);
        }

        @Override
        public String toString() {
            return text();
        }
    }

    /** The characters on the drum: columns 1-15, column 17, column 18 (by row 0..12). */
    static final String[] DIGIT_ROWS = {"0", "1", "2", "3", "4", "5", "6", "7", "8", "9", ".", ".", "-"};
    static final String[] COLUMN17 = {"◇", "+", "-", "×", "÷", "M+", "M-", "^", "=", "√", "%", "C", "R"};
    static final String[] COLUMN18 = {"#", "*", "I", "II", "III", "M+", "M-", "T", "K", "E", "Ex", "C", "M"};

    private final MCS4 mcs4 = new MCS4();
    private final Intel4004 cpu = new Intel4004(this.mcs4);

    private final Set<Key> pressed = EnumSet.noneOf(Key.class);
    private int digitPoint = 2;
    private Rounding rounding = Rounding.FLOATING;
    private boolean feedButton;

    private int rom0;                   // last output of ROM0
    private int keyShifter = 0x3FF;     // 10 bits, a column is selected by 0
    private int hammerShifter;          // 20 bits
    private int ram0;                   // printer control
    private boolean ribbonRed;          // the ribbon stays up until the paper advances
    private int lamps;                  // RAM1 port

    private String[] lineCells = new String[18];
    private boolean[] lineRed = new boolean[18];
    private final List<PrintedLine> paper = new ArrayList<>();
    private Consumer<PrintedLine> printListener = line -> { };
    private PrinterSound sound;

    // debugging
    private final SortedSet<Integer> breakpoints = new TreeSet<>();
    private int tempBreakpoint = -1;
    private boolean paused;
    private boolean skipBreakpoint;
    private IntConsumer breakListener = pc -> { };

    public Busicom141PF() throws IOException {
        this(loadRom());
    }

    public Busicom141PF(byte[] rom) {
        this.mcs4.loadRom(rom);
        this.mcs4.setIoListener(new Wiring());
        updateDrum();
    }

    /**
     * Puts another program into the ROMs (at most 4096 bytes) and switches the
     * calculator off and on: CPU, RAM, shifters and lamps are cleared, the
     * paper stays. With {@link #loadRom()} it is the Busicom again.
     */
    public void loadProgram(byte[] rom) {
        this.mcs4.loadRom(rom);
        this.mcs4.clearRam();
        this.cpu.reset();
        this.rom0 = 0;
        this.keyShifter = 0x3FF;
        this.hammerShifter = 0;
        this.ram0 = 0;
        this.lamps = 0;
        this.ribbonRed = false;
        this.lineCells = new String[18];
        this.lineRed = new boolean[18];
        this.paused = false;
        this.tempBreakpoint = -1;
        updateDrum();
    }

    /** The original program (resource busicom-141pf.bin). */
    public static byte[] loadRom() throws IOException {
        try (InputStream in = Busicom141PF.class.getResourceAsStream("/busicom-141pf.bin")) {
            if (in == null) {
                throw new IOException("busicom-141pf.bin not found");
            }
            return in.readAllBytes();
        }
    }

    // ------------------------------------------------------------------
    // Running
    // ------------------------------------------------------------------

    /** Runs for the given instruction cycles, or until a breakpoint pauses the calculator. */
    public void runCycles(long cycles) {
        long end = this.cpu.getCycles() + cycles;
        boolean check = !this.breakpoints.isEmpty() || this.tempBreakpoint >= 0;
        while (!this.paused && this.cpu.getCycles() < end) {
            if (check && !this.skipBreakpoint) {
                int pc = this.cpu.getPC();
                if (pc == this.tempBreakpoint || this.breakpoints.contains(pc)) {
                    this.tempBreakpoint = -1;
                    this.paused = true;
                    this.breakListener.accept(pc);
                    return;
                }
            }
            this.skipBreakpoint = false;
            step();
        }
    }

    /** One instruction (also while paused). */
    public void step() {
        updateDrum();
        try {
            this.cpu.runNextOpCode();
        }
        catch (OpCodeException ex) {
            this.paused = true;
            throw new IllegalStateException(ex);
        }
    }

    public void runSeconds(double seconds) {
        runCycles(Math.round(seconds * CYCLES_PER_SECOND));
    }

    public long getCycles() {
        return this.cpu.getCycles();
    }

    public Intel4004 getCpu() { return this.cpu; }
    public MCS4 getMcs4() { return this.mcs4; }

    /** Position of the drum: sector (row) and the TEST pin. */
    private void updateDrum() {
        long phase = this.cpu.getCycles() % (DRUM_ROWS * SECTOR_CYCLES);
        this.cpu.setTestPin(phase % SECTOR_CYCLES >= SECTOR_ACTIVE_CYCLES);   // low = active
    }

    /** The row under the hammers. */
    private int drumRow() {
        return (int)(this.cpu.getCycles() % (DRUM_ROWS * SECTOR_CYCLES) / SECTOR_CYCLES);
    }

    /** The index signal: in the gap before row 0 comes round. */
    private boolean drumIndex() {
        long phase = this.cpu.getCycles() % (DRUM_ROWS * SECTOR_CYCLES);
        return phase >= (DRUM_ROWS - 1) * SECTOR_CYCLES + SECTOR_ACTIVE_CYCLES;
    }

    // ------------------------------------------------------------------
    // Debugging
    // ------------------------------------------------------------------

    public void toggleBreakpoint(int address) {
        Integer a = address & 0xFFF;
        if (!this.breakpoints.remove(a)) {
            this.breakpoints.add(a);
        }
    }

    public boolean isBreakpoint(int address) { return this.breakpoints.contains(address & 0xFFF); }
    public SortedSet<Integer> getBreakpoints() { return this.breakpoints; }
    public void clearBreakpoints() { this.breakpoints.clear(); }

    /** Called (with the PC) when a breakpoint pauses the calculator. */
    public void setBreakListener(IntConsumer listener) {
        this.breakListener = listener == null ? pc -> { } : listener;
    }

    public boolean isPaused() { return this.paused; }

    public void pause() {
        this.paused = true;
        this.tempBreakpoint = -1;
    }

    /** Continues; a breakpoint at the current PC does not stop at once. */
    public void resume() {
        this.paused = false;
        this.skipBreakpoint = true;
    }

    /** Runs until the PC reaches the address (then pauses). */
    public void runTo(int address) {
        this.tempBreakpoint = address & 0xFFF;
        resume();
    }

    /** A JMS runs until it returns (true), other instructions are single-stepped (false). */
    public boolean stepOver() {
        int pc = this.cpu.getPC();
        if ((this.mcs4.readRom(pc) & 0xF0) == 0x50) {
            runTo(pc + 2);
            return true;
        }
        step();
        return false;
    }

    /** Runs until the most recent return address on the stack is reached. */
    public void stepOut() {
        runTo(this.cpu.getStack(0));
    }

    /** State of the peripherals (for the debugger). */
    public int getKeyShifter() { return this.keyShifter; }
    public int getHammerShifter() { return this.hammerShifter; }
    public int getPrinterControl() { return this.ram0; }
    public int getLamps() { return this.lamps; }
    public int getDrumRow() { return drumRow(); }
    public boolean isDrumIndex() { return drumIndex(); }

    // ------------------------------------------------------------------
    // Keyboard and switches
    // ------------------------------------------------------------------

    public void pressKey(Key key) { this.pressed.add(key); }
    public void releaseKey(Key key) { this.pressed.remove(key); }
    public void releaseAll() { this.pressed.clear(); }
    public boolean isPressed(Key key) { return this.pressed.contains(key); }

    /** Digit point switch: 0, 1, 2, 3, 4, 5, 6 or 8 places. */
    public void setDigitPoint(int places) {
        if (places < 0 || places > 8 || places == 7) {
            throw new IllegalArgumentException("digit point switch: 0..6 or 8");
        }
        this.digitPoint = places;
    }

    public int getDigitPoint() { return this.digitPoint; }
    public void setRounding(Rounding r) { this.rounding = r; }
    public Rounding getRounding() { return this.rounding; }

    /** The paper feed button (advances the paper while held). */
    public void setFeedButton(boolean down) { this.feedButton = down; }

    /** Presses a key for 0.15 s and waits 0.15 s after it (enough for the keyboard scan). */
    public void type(Key key) {
        pressKey(key);
        runSeconds(0.15);
        releaseKey(key);
        runSeconds(0.15);
    }

    /**
     * Types a sequence: digits, '.', '+', '-', '*' (or 'x'), '/', '=', 'S'
     * (sign), '#' (diamond), 'C' (clear), 'E' (CE), 'M' (M+), 'm' (M-),
     * 'R' (RM), 'Q' (square root), '%'; spaces are ignored.
     */
    public void type(String keys) {
        for (char ch : keys.toCharArray()) {
            Key key = switch (ch) {
                case '.' -> Key.POINT;
                case '+' -> Key.PLUS;
                case '-' -> Key.MINUS;
                case '*', 'x' -> Key.MULTIPLY;
                case '/' -> Key.DIVIDE;
                case '=' -> Key.EQUALS;
                case 'S' -> Key.SIGN;
                case '#' -> Key.DIAMOND;
                case 'C' -> Key.C;
                case 'E' -> Key.CE;
                case 'M' -> Key.M_PLUS;
                case 'm' -> Key.M_MINUS;
                case 'R' -> Key.RM;
                case 'Q' -> Key.SQRT;
                case '%' -> Key.PERCENT;
                case ' ' -> null;
                default -> {
                    if (ch >= '0' && ch <= '9') {
                        yield Key.digit(ch - '0');
                    }
                    throw new IllegalArgumentException("no key for '" + ch + "'");
                }
            };
            if (key != null) {
                type(key);
            }
        }
    }

    // ------------------------------------------------------------------
    // Printer and lamps
    // ------------------------------------------------------------------

    /** All lines printed so far. */
    public List<PrintedLine> getPaper() {
        return this.paper;
    }

    public void setPrintListener(Consumer<PrintedLine> listener) {
        this.printListener = listener == null ? line -> { } : listener;
    }

    /** The printer's sound gets the hammer strikes and paper feeds (null: none). */
    public void setPrinterSound(PrinterSound s) {
        this.sound = s;
    }

    public boolean isMemoryLamp() { return (this.lamps & 1) != 0; }
    public boolean isOverflowLamp() { return (this.lamps & 2) != 0; }
    public boolean isMinusLamp() { return (this.lamps & 4) != 0; }

    private void fireHammers() {
        int row = drumRow();
        boolean red = this.ribbonRed;
        int strikes = 0;
        for (int bit = 0; bit < 18; bit++) {
            if ((this.hammerShifter & (1 << bit)) == 0 || bit == 2) {
                continue;
            }
            strikes++;
            int column = bit == 0 ? 16 : bit == 1 ? 17 : bit - 3;     // index 0..17 = column 1..18
            String ch = bit == 0 ? COLUMN17[row] : bit == 1 ? COLUMN18[row] : DIGIT_ROWS[row];
            this.lineCells[column] = ch;
            this.lineRed[column] = red;
        }
        if (this.sound != null) {
            this.sound.hammers(this.cpu.getCycles(), strikes);
        }
    }

    private void advancePaper() {
        PrintedLine line = new PrintedLine(this.lineCells, this.lineRed);
        this.paper.add(line);
        this.lineCells = new String[18];
        this.lineRed = new boolean[18];
        this.ribbonRed = false;
        if (this.sound != null) {
            this.sound.feed(this.cpu.getCycles());
        }
        this.printListener.accept(line);
    }

    /** The ports of the ROMs and RAMs. */
    private final class Wiring implements MCS4.IoListener {

        @Override
        public void romPortWritten(int chip, int value) {
            if (chip != 0) {
                return;
            }
            int data = (value >> 1) & 1;
            if ((value & 1) != 0 && (Busicom141PF.this.rom0 & 1) == 0) {        // keyboard shifter clock
                Busicom141PF.this.keyShifter = ((Busicom141PF.this.keyShifter << 1) | data) & 0x3FF;
            }
            if ((value & 4) != 0 && (Busicom141PF.this.rom0 & 4) == 0) {        // printer shifter clock
                Busicom141PF.this.hammerShifter = ((Busicom141PF.this.hammerShifter << 1) | data) & 0xFFFFF;
            }
            Busicom141PF.this.rom0 = value;
        }

        @Override
        public int romPortRead(int chip, int lastOutput) {
            switch (chip) {
                case 1:
                    return keyboardRows();
                case 2:
                    return (drumIndex() ? 1 : 0) | (Busicom141PF.this.feedButton ? 8 : 0);
                default:
                    return lastOutput;
            }
        }

        @Override
        public void ramPortWritten(int cmLine, int chip, int value) {
            if (chip == 0) {
                int old = Busicom141PF.this.ram0;
                Busicom141PF.this.ram0 = value;
                // the program sets the color once per line (before the first row) and then writes
                // 0 between the rows: the ribbon mechanism keeps its position until the paper moves
                if ((value & 1) != 0) {
                    Busicom141PF.this.ribbonRed = true;
                }
                if ((value & 2) != 0 && (old & 2) == 0) {
                    fireHammers();
                }
                if ((value & 8) != 0 && (old & 8) == 0) {
                    advancePaper();
                }
            }
            else if (chip == 1) {
                Busicom141PF.this.lamps = value;
            }
        }
    }

    /** ROM1 input: the rows of every selected column (shifter output 0). */
    private int keyboardRows() {
        int rows = 0;
        for (int column = 0; column < 10; column++) {
            if ((this.keyShifter & (1 << column)) != 0) {
                continue;
            }
            if (column < 8) {
                for (Key key : this.pressed) {
                    if (key.column() == column) {
                        rows |= 1 << key.row();
                    }
                }
            }
            else if (column == 8) {
                rows |= this.digitPoint;
            }
            else {
                rows |= this.rounding.bits;
            }
        }
        return rows;
    }

    /** For tests: the last line that was printed (null if none). */
    public PrintedLine lastLine() {
        return this.paper.isEmpty() ? null : this.paper.get(this.paper.size() - 1);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        for (PrintedLine l : this.paper) {
            sb.append(l.text()).append(l.isRed() ? "  (red)" : "").append('\n');
        }
        return sb.toString();
    }
}
