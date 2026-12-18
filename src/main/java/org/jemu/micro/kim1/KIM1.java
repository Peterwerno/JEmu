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
package org.jemu.micro.kim1;

import java.util.Arrays;

import org.jemu.micro.mos6502.M6502Bus;
import org.jemu.micro.mos6502.M6502Debugger;
import org.jemu.micro.mos6502.MOS6502;

/**
 * The MOS KIM-1 (1976): a 6502 at 1 MHz, 1 KB RAM, two 6530 RRIOTs with
 * the monitor program, six 7-segment displays and a hexadecimal keypad.
 * <p>
 * Memory (only A0-A12 are decoded, so the 8 KB repeat over the 64 KB and
 * the 6502 finds its vectors in the ROM): 0000-03FF RAM (0000-13FF with the
 * expansion option), 1700-173F I/O of the 6530-003, 1740-177F I/O of the
 * 6530-002, 1780-17FF the RAM of both, 1800-1BFF ROM 003, 1C00-1FFF ROM
 * 002.
 * <p>
 * The monitor multiplexes the display through the 6530-002: port A drives
 * the segments, PB1-PB4 go to a 74145 decoder whose outputs 4-9 select the
 * digits and 0-2 the rows of the keypad, which are read back through port
 * A. ST triggers an NMI, RS a reset, and the SST switch gives an NMI after
 * every instruction outside the monitor ROM.
 */
public class KIM1 implements M6502Bus {

    public static final int CLOCK = 1_000_000;

    /** The keys of the keypad; row and column in the matrix, -1 for ST and RS. */
    public enum Key {
        K0, K1, K2, K3, K4, K5, K6,
        K7, K8, K9, KA, KB, KC, KD,
        KE, KF, AD, DA, PLUS, GO, PC,
        ST, RS;

        /** Row of the keypad matrix (decoder output 0-2), or -1. */
        public int row() {
            return ordinal() < 21 ? ordinal() / 7 : -1;
        }

        /** Port A bit of the key (the monitor counts the keys of a row from PA6 down), or -1. */
        public int column() {
            return ordinal() < 21 ? 6 - ordinal() % 7 : -1;
        }

        /** The key for a hex digit 0-15. */
        public static Key hex(int digit) {
            return values()[digit];
        }
    }

    /** How long a digit stays lit after the program last showed it (cycles). */
    static final int PERSISTENCE = 30_000;

    private final MOS6502 cpu = new MOS6502(this);
    private final M6502Debugger debugger = new M6502Debugger(cpu);
    private final MOS6530 riot002;
    private final MOS6530 riot003;
    private final byte[] ram = new byte[0x1400];
    private boolean expandedRam;
    private boolean singleStep;
    private boolean vectorsPreset = true;

    private final boolean[] pressed = new boolean[Key.values().length];
    private final int[] segments = new int[6];
    private final long[] lit = new long[6];

    /**
     * @param rom002 the 1 KB ROM of the 6530-002 (1C00-1FFF)
     * @param rom003 the 1 KB ROM of the 6530-003 (1800-1BFF)
     */
    public KIM1(byte[] rom002, byte[] rom003) {
        riot002 = new MOS6530(rom002, cpu::getCycles);
        riot003 = new MOS6530(rom003, cpu::getCycles);
        riot002.setPins(new MOS6530.Pins() {
            @Override
            public int inputs(MOS6530 chip, int port) {
                return port == 0 ? keypadInputs() : 0xFF;
            }

            @Override
            public void outputChanged(MOS6530 chip) {
                displayChanged();
            }
        });
        powerOn();
    }

    /** Power on: RAM cleared, reset. */
    public final void powerOn() {
        Arrays.fill(ram, (byte) 0);
        for (int i = 0; i < 64; i++) {
            riot002.writeRam(i, 0);
            riot003.writeRam(i, 0);
        }
        if (vectorsPreset) {
            // what every KIM-1 owner typed first: NMI and IRQ to the monitor
            write(0x17FA, 0x00);
            write(0x17FB, 0x1C);
            write(0x17FE, 0x00);
            write(0x17FF, 0x1C);
        }
        reset();
    }

    /** The RS key: reset of the CPU and the ports (the RAM stays). */
    public void reset() {
        riot002.reset();
        riot003.reset();
        cpu.reset();
    }

    public MOS6502 getCpu() {
        return cpu;
    }

    public MOS6530 getRiot002() {
        return riot002;
    }

    public MOS6530 getRiot003() {
        return riot003;
    }

    /** Expansion RAM 0400-13FF (4 KB more, as most KIM-1s had). */
    public void setExpandedRam(boolean expanded) {
        this.expandedRam = expanded;
    }

    public boolean isExpandedRam() {
        return expandedRam;
    }

    /**
     * Whether power-on puts 1C00 into the NMI and IRQ vectors at 17FA and
     * 17FE, so ST and BRK return to the monitor (default true).
     */
    public void setVectorsPreset(boolean preset) {
        this.vectorsPreset = preset;
    }

    /** The SST switch: single step through programs outside the monitor. */
    public void setSingleStep(boolean on) {
        this.singleStep = on;
    }

    public boolean isSingleStep() {
        return singleStep;
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    /** Executes one instruction. */
    public int step() {
        int cycles = cpu.runNextOpCode();
        int at = cpu.getLastInstruction();
        if (singleStep && at >= 0 && (at & 0x1C00) != 0x1C00) {
            // SST: an instruction outside the monitor ROM (K7) triggers the NMI
            cpu.nmi();
        }
        return cycles;
    }

    /** Runs at least the given number of cycles - or until the debugger stops the machine. */
    public long run(long cycles) {
        long done = 0;
        while (done < cycles) {
            if (debugger.check(cpu.getPC())) {
                break;
            }
            done += step();
        }
        return done;
    }

    public M6502Debugger getDebugger() {
        return debugger;
    }

    /** What the CPU would read - without side effects on the 6530s, for the debugger. */
    public int debugPeek(int address) {
        int a = address & 0x1FFF;
        if (a >= 0x1700 && a < 0x1780) {
            MOS6530 r = a >= 0x1740 ? riot002 : riot003;
            switch (a & 0x07) {
                case 0:
                    return r.getPortA();
                case 1:
                    return r.getPortADirection();
                case 2:
                    return r.getPortB();
                case 3:
                    return r.getPortBDirection();
                default:
                    return (a & 1) == 0 ? r.timer() : (r.isFlagSet() ? 0x80 : 0);
            }
        }
        return read(address);
    }

    // ------------------------------------------------------------------
    // bus
    // ------------------------------------------------------------------

    @Override
    public int read(int address) {
        int a = address & 0x1FFF;
        if (a < 0x0400 || (expandedRam && a < 0x1400)) {
            return ram[a] & 0xFF;
        }
        if (a >= 0x1C00) {
            return riot002.readRom(a);
        }
        if (a >= 0x1800) {
            return riot003.readRom(a);
        }
        if (a >= 0x17C0) {
            return riot002.readRam(a);
        }
        if (a >= 0x1780) {
            return riot003.readRam(a);
        }
        if (a >= 0x1740) {
            return riot002.readIo(a);
        }
        if (a >= 0x1700) {
            return riot003.readIo(a);
        }
        return address >> 8; // nothing there: the last byte on the bus is the address high byte
    }

    @Override
    public void write(int address, int value) {
        int a = address & 0x1FFF;
        if (a < 0x0400 || (expandedRam && a < 0x1400)) {
            ram[a] = (byte) value;
        } else if (a >= 0x17C0 && a < 0x1800) {
            riot002.writeRam(a, value);
        } else if (a >= 0x1780 && a < 0x17C0) {
            riot003.writeRam(a, value);
        } else if (a >= 0x1740 && a < 0x1780) {
            riot002.writeIo(a, value);
        } else if (a >= 0x1700 && a < 0x1740) {
            riot003.writeIo(a, value);
        }
    }

    // ------------------------------------------------------------------
    // keypad and display
    // ------------------------------------------------------------------

    /** The decoder output selected by PB1-PB4 of the 6530-002. */
    private int selected() {
        return (riot002.getPortB() >> 1) & 0x0F;
    }

    /** Port A of the 6530-002 as the keypad pulls it: pressed keys in the selected row are 0. */
    private int keypadInputs() {
        int row = selected();
        int v = 0xFF;
        for (Key k : Key.values()) {
            if (pressed[k.ordinal()] && k.row() == row) {
                v &= ~(1 << k.column());
            }
        }
        return v;
    }

    private void displayChanged() {
        int digit = selected() - 4;
        if (digit < 0 || digit > 5) {
            return;
        }
        int seg = riot002.getPortAOutput() & riot002.getPortADirection() & 0x7F;
        if (seg != 0) {
            segments[digit] = seg;
            lit[digit] = cpu.getCycles();
        }
    }

    /**
     * The segments of a digit (bit 0 = a ... bit 6 = g), 0 if it was not
     * shown recently.
     *
     * @param digit 0 = left
     */
    public int getSegments(int digit) {
        return cpu.getCycles() - lit[digit] < PERSISTENCE ? segments[digit] : 0;
    }

    /** The display as text (hex digits as the monitor shows them, '?' for others). */
    public String getDisplayText() {
        StringBuilder sb = new StringBuilder();
        for (int d = 0; d < 6; d++) {
            sb.append(segmentsToChar(getSegments(d)));
        }
        return sb.toString();
    }

    private static final int[] HEX_SEGMENTS = {
        0x3F, 0x06, 0x5B, 0x4F, 0x66, 0x6D, 0x7D, 0x07, 0x7F, 0x6F, 0x77, 0x7C, 0x39, 0x5E, 0x79, 0x71};

    static char segmentsToChar(int seg) {
        if (seg == 0) {
            return ' ';
        }
        for (int i = 0; i < 16; i++) {
            if (HEX_SEGMENTS[i] == seg) {
                return "0123456789ABCDEF".charAt(i);
            }
        }
        return '?';
    }

    /** Presses a key. ST gives an NMI, RS a reset at once. */
    public void press(Key key) {
        if (!pressed[key.ordinal()]) {
            if (key == Key.ST) {
                cpu.nmi();
            } else if (key == Key.RS) {
                reset();
            }
        }
        pressed[key.ordinal()] = true;
    }

    public void release(Key key) {
        pressed[key.ordinal()] = false;
    }

    public void releaseAll() {
        Arrays.fill(pressed, false);
    }

    public boolean isPressed(Key key) {
        return pressed[key.ordinal()];
    }

    // ------------------------------------------------------------------
    // memory access for loading programs and tests
    // ------------------------------------------------------------------

    public int peek(int address) {
        return read(address & 0xFFFF);
    }

    public void poke(int address, int value) {
        write(address & 0xFFFF, value & 0xFF);
    }
}
