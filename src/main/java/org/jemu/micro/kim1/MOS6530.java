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

import java.util.function.LongSupplier;

/**
 * The MOS 6530 RRIOT: 1 KB ROM, 64 bytes RAM, two 8-bit I/O ports and an
 * interval timer, all in one chip. The KIM-1 has two of them (6530-002 and
 * 6530-003); the number is the mask of the ROM.
 * <p>
 * I/O registers (offset in the 64-byte I/O block): 0 port A data,
 * 1 port A direction (1 = output), 2 port B data, 3 port B direction;
 * writing to offset 4-7 starts the timer with the prescaler 1, 8, 64 or
 * 1024 (A0/A1), A3 = 1 enables the timer interrupt; reading offset 6 (A0 =
 * 0, A2 = 1) gives the timer, offset 7 (A0 = 1) the interrupt flag in bit 7.
 */
public class MOS6530 {

    /** What is connected to the port pins. */
    public interface Pins {
        /** Levels of the pins of port A or B (pull-ups: 1 = high). */
        default int inputs(MOS6530 chip, int port) {
            return 0xFF;
        }

        /** A port or direction register was written. */
        default void outputChanged(MOS6530 chip) {
        }
    }

    private static final int[] PRESCALE = {1, 8, 64, 1024};

    private final byte[] rom;
    private final byte[] ram = new byte[64];
    private final LongSupplier clock;
    private Pins pins = new Pins() {
    };

    private int pad;
    private int padd;
    private int pbd;
    private int pbdd;

    // timer, computed from the cycle when it was written
    private long timerStart;
    private int timerValue;
    private int prescale = 1;
    private boolean irqEnabled;
    private boolean flagCleared = true;

    /**
     * @param rom the 1024 bytes of the mask ROM
     * @param clock the CPU's cycle counter
     */
    public MOS6530(byte[] rom, LongSupplier clock) {
        if (rom.length != 1024) {
            throw new IllegalArgumentException("a 6530 ROM has 1024 bytes, not " + rom.length);
        }
        this.rom = rom.clone();
        this.clock = clock;
    }

    public void setPins(Pins pins) {
        this.pins = pins;
    }

    /** Reset: all port pins become inputs. RAM and timer keep their state. */
    public void reset() {
        padd = 0;
        pbdd = 0;
        pad = 0;
        pbd = 0;
        pins.outputChanged(this);
    }

    public int readRom(int offset) {
        return rom[offset & 0x3FF] & 0xFF;
    }

    public int readRam(int offset) {
        return ram[offset & 0x3F] & 0xFF;
    }

    public void writeRam(int offset, int value) {
        ram[offset & 0x3F] = (byte) value;
    }

    /** Reads an I/O register (offset 0-63). */
    public int readIo(int offset) {
        if ((offset & 4) == 0) {
            switch (offset & 3) {
                case 0: return (pad & padd) | (pins.inputs(this, 0) & ~padd & 0xFF);
                case 1: return padd;
                case 2: return (pbd & pbdd) | (pins.inputs(this, 1) & ~pbdd & 0xFF);
                default: return pbdd;
            }
        }
        if ((offset & 1) == 0) {
            int v = timer();
            if (isFlagSet()) {
                flagCleared = true;
            }
            irqEnabled = (offset & 8) != 0;
            return v;
        }
        return isFlagSet() ? 0x80 : 0x00;
    }

    /** Writes an I/O register (offset 0-63). */
    public void writeIo(int offset, int value) {
        value &= 0xFF;
        if ((offset & 4) == 0) {
            switch (offset & 3) {
                case 0: pad = value; break;
                case 1: padd = value; break;
                case 2: pbd = value; break;
                default: pbdd = value; break;
            }
            pins.outputChanged(this);
            return;
        }
        prescale = PRESCALE[offset & 3];
        irqEnabled = (offset & 8) != 0;
        timerValue = value;
        timerStart = clock.getAsLong();
        flagCleared = false;
    }

    /** The cycle at which the timer passes zero. */
    private long zeroCycle() {
        return timerStart + (long) (timerValue + 1) * prescale;
    }

    /** The current timer value. After zero it counts down by 1 per cycle. */
    public int timer() {
        long elapsed = clock.getAsLong() - timerStart;
        long ticks = elapsed / prescale;
        if (ticks <= timerValue) {
            return (int) (timerValue - ticks);
        }
        long after = clock.getAsLong() - zeroCycle();
        return (int) (0xFF - after) & 0xFF;
    }

    /** True when the timer has passed zero (and the flag was not read yet). */
    public boolean isFlagSet() {
        return !flagCleared && clock.getAsLong() >= zeroCycle();
    }

    /** The level of the interrupt output (true = active). */
    public boolean isIrq() {
        return irqEnabled && isFlagSet();
    }

    /** What the port A pins show: outputs from the register, the rest from outside. */
    public int getPortA() {
        return (pad & padd) | (pins.inputs(this, 0) & ~padd & 0xFF);
    }

    public int getPortB() {
        return (pbd & pbdd) | (pins.inputs(this, 1) & ~pbdd & 0xFF);
    }

    public int getPortAOutput() {
        return pad;
    }

    public int getPortADirection() {
        return padd;
    }

    public int getPortBOutput() {
        return pbd;
    }

    public int getPortBDirection() {
        return pbdd;
    }
}
