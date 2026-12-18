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
package org.jemu.micro.c64;

/**
 * The MOS 6526 CIA (Complex Interface Adapter): two 8-bit ports, two 16-bit
 * interval timers, a time-of-day clock with alarm, a serial shift register
 * and an interrupt controller. The C64 has two: CIA 1 at $DC00 (keyboard,
 * joysticks, IRQ) and CIA 2 at $DD00 (serial bus, VIC bank, user port, NMI).
 * <p>
 * The chip is clocked with {@link #tick()} once per system cycle (PHI2) and
 * {@link #todTick()} with the mains frequency (50 or 60 Hz).
 * <p>
 * Registers: 0/1 port A/B, 2/3 direction (1 = output), 4/5 timer A low/high,
 * 6/7 timer B, 8-B time of day (tenths, seconds, minutes, hours - BCD),
 * C serial data, D interrupt control, E/F control A/B.
 */
public class MOS6526 {

    /** What is connected to the ports. */
    public interface Pins {
        /**
         * Levels of the pins of port A (port 0) or B (port 1); the chip
         * combines them with its own outputs (AND, as with open collectors
         * and pull-ups).
         */
        default int inputs(MOS6526 chip, int port) {
            return 0xFF;
        }

        /** A port data or direction register was written. */
        default void outputChanged(MOS6526 chip, int port) {
        }
    }

    // interrupt sources (ICR bits)
    public static final int INT_TA = 0x01;
    public static final int INT_TB = 0x02;
    public static final int INT_ALARM = 0x04;
    public static final int INT_SP = 0x08;
    public static final int INT_FLAG = 0x10;

    private Pins pins = new Pins() {
    };

    private int pra;
    private int prb;
    private int ddra;
    private int ddrb;

    // timers
    private int taCounter = 0xFFFF;
    private int taLatch = 0xFFFF;
    private int tbCounter = 0xFFFF;
    private int tbLatch = 0xFFFF;
    private int cra;
    private int crb;
    /** Cycles until a timer started by a write counts (the CIA's pipeline). */
    private int taDelay;
    private int tbDelay;
    private boolean pb6Toggle;
    private boolean pb7Toggle;
    private boolean pb6Pulse;
    private boolean pb7Pulse;
    private boolean taUnderflowed;

    // interrupts
    private int icrFlags;
    private int icrMask;
    private boolean irq;

    // time of day: BCD; hours bit 7 = PM
    private int todTenths;
    private int todSeconds;
    private int todMinutes;
    private int todHours = 0x01;
    private int alarmTenths;
    private int alarmSeconds;
    private int alarmMinutes;
    private int alarmHours;
    private boolean todStopped = true;
    private boolean todLatched;
    private int[] todLatch = new int[4];
    private int todDivider;

    // serial port
    private int sdr;
    private int sdrShift;
    private int sdrBits;

    public void setPins(Pins pins) {
        this.pins = pins;
    }

    /** Reset: ports inputs, timers stopped at $FFFF, interrupts off. */
    public void reset() {
        pra = prb = ddra = ddrb = 0;
        taCounter = taLatch = tbCounter = tbLatch = 0xFFFF;
        cra = crb = 0;
        taDelay = tbDelay = 0;
        pb6Toggle = pb7Toggle = pb6Pulse = pb7Pulse = false;
        icrFlags = icrMask = 0;
        irq = false;
        todTenths = todSeconds = todMinutes = 0;
        todHours = 0x01;
        alarmTenths = alarmSeconds = alarmMinutes = alarmHours = 0;
        todStopped = true;
        todLatched = false;
        todDivider = 0;
        sdr = sdrShift = sdrBits = 0;
    }

    // ------------------------------------------------------------------
    // ports
    // ------------------------------------------------------------------

    /** Port A as driven by the CIA: outputs from PRA, inputs pulled up. */
    public int getPortAOutput() {
        return (pra | ~ddra) & 0xFF;
    }

    /** Port B as driven by the CIA, including PB6/PB7 timer outputs. */
    public int getPortBOutput() {
        int v = (prb | ~ddrb) & 0xFF;
        if ((cra & 0x02) != 0) {
            boolean on = (cra & 0x04) != 0 ? pb6Toggle : pb6Pulse;
            v = on ? v | 0x40 : v & ~0x40;
        }
        if ((crb & 0x02) != 0) {
            boolean on = (crb & 0x04) != 0 ? pb7Toggle : pb7Pulse;
            v = on ? v | 0x80 : v & ~0x80;
        }
        return v;
    }

    public int getDdra() {
        return ddra;
    }

    public int getDdrb() {
        return ddrb;
    }

    // ------------------------------------------------------------------
    // registers
    // ------------------------------------------------------------------

    public int read(int reg) {
        switch (reg & 0x0F) {
            case 0x0:
                return getPortAOutput() & pins.inputs(this, 0) & 0xFF;
            case 0x1:
                return getPortBOutput() & pins.inputs(this, 1) & 0xFF;
            case 0x2:
                return ddra;
            case 0x3:
                return ddrb;
            case 0x4:
                return taCounter & 0xFF;
            case 0x5:
                return taCounter >> 8;
            case 0x6:
                return tbCounter & 0xFF;
            case 0x7:
                return tbCounter >> 8;
            case 0x8: {
                int v = todLatched ? todLatch[0] : todTenths;
                todLatched = false;
                return v;
            }
            case 0x9:
                return todLatched ? todLatch[1] : todSeconds;
            case 0xA:
                return todLatched ? todLatch[2] : todMinutes;
            case 0xB:
                if (!todLatched) {
                    todLatch[0] = todTenths;
                    todLatch[1] = todSeconds;
                    todLatch[2] = todMinutes;
                    todLatch[3] = todHours;
                    todLatched = true;
                }
                return todLatch[3];
            case 0xC:
                return sdr;
            case 0xD: {
                int v = icrFlags | (irq ? 0x80 : 0);
                icrFlags = 0;
                irq = false;
                return v;
            }
            case 0xE:
                return cra & ~0x10;
            default:
                return crb & ~0x10;
        }
    }

    /** Reads a register without side effects (for debuggers). */
    public int peek(int reg) {
        switch (reg & 0x0F) {
            case 0x8:
                return todLatched ? todLatch[0] : todTenths;
            case 0xB:
                return todLatched ? todLatch[3] : todHours;
            case 0xD:
                return icrFlags | (irq ? 0x80 : 0);
            default:
                return read(reg);
        }
    }

    public void write(int reg, int v) {
        v &= 0xFF;
        switch (reg & 0x0F) {
            case 0x0:
                pra = v;
                pins.outputChanged(this, 0);
                break;
            case 0x1:
                prb = v;
                pins.outputChanged(this, 1);
                break;
            case 0x2:
                ddra = v;
                pins.outputChanged(this, 0);
                break;
            case 0x3:
                ddrb = v;
                pins.outputChanged(this, 1);
                break;
            case 0x4:
                taLatch = (taLatch & 0xFF00) | v;
                break;
            case 0x5:
                taLatch = (taLatch & 0x00FF) | (v << 8);
                if ((cra & 0x01) == 0) {
                    taCounter = taLatch;
                }
                break;
            case 0x6:
                tbLatch = (tbLatch & 0xFF00) | v;
                break;
            case 0x7:
                tbLatch = (tbLatch & 0x00FF) | (v << 8);
                if ((crb & 0x01) == 0) {
                    tbCounter = tbLatch;
                }
                break;
            case 0x8:
                if ((crb & 0x80) != 0) {
                    alarmTenths = v & 0x0F;
                } else {
                    todTenths = v & 0x0F;
                    todStopped = false;
                    checkAlarm();
                }
                break;
            case 0x9:
                if ((crb & 0x80) != 0) {
                    alarmSeconds = v & 0x7F;
                } else {
                    todSeconds = v & 0x7F;
                    checkAlarm();
                }
                break;
            case 0xA:
                if ((crb & 0x80) != 0) {
                    alarmMinutes = v & 0x7F;
                } else {
                    todMinutes = v & 0x7F;
                    checkAlarm();
                }
                break;
            case 0xB:
                if ((crb & 0x80) != 0) {
                    alarmHours = v & 0x9F;
                } else {
                    // writing 12 AM/PM flips the flag on the real chip
                    if ((v & 0x1F) == 0x12) {
                        v ^= 0x80;
                    }
                    todHours = v & 0x9F;
                    todStopped = true;
                    checkAlarm();
                }
                break;
            case 0xC:
                sdr = v;
                if ((cra & 0x40) != 0) {
                    sdrShift = v;
                    sdrBits = 16;
                }
                break;
            case 0xD:
                if ((v & 0x80) != 0) {
                    icrMask |= v & 0x1F;
                } else {
                    icrMask &= ~v;
                }
                updateIrq();
                break;
            case 0xE: {
                boolean start = (v & 0x01) != 0 && (cra & 0x01) == 0;
                if ((v & 0x10) != 0) {
                    taCounter = taLatch;
                }
                if (start) {
                    pb6Toggle = true;
                    taDelay = 2;
                }
                cra = v & ~0x10;
                break;
            }
            default: {
                boolean start = (v & 0x01) != 0 && (crb & 0x01) == 0;
                if ((v & 0x10) != 0) {
                    tbCounter = tbLatch;
                }
                if (start) {
                    pb7Toggle = true;
                    tbDelay = 2;
                }
                crb = v & ~0x10;
                break;
            }
        }
    }

    // ------------------------------------------------------------------
    // clock
    // ------------------------------------------------------------------

    /** One system cycle (PHI2). */
    public void tick() {
        pb6Pulse = false;
        pb7Pulse = false;
        taUnderflowed = false;
        if ((cra & 0x01) != 0) {
            if (taDelay > 0) {
                taDelay--;
            } else if ((cra & 0x20) == 0) {
                // counts PHI2 (counting CNT edges is not wired in the C64)
                if (taCounter == 0) {
                    timerAUnderflow();
                } else {
                    taCounter--;
                }
            }
        }
        if ((crb & 0x01) != 0) {
            if (tbDelay > 0) {
                tbDelay--;
            } else {
                int mode = (crb >> 5) & 0x03;
                boolean count = mode == 0 || (mode >= 2 && taUnderflowed);
                if (count) {
                    if (tbCounter == 0) {
                        timerBUnderflow();
                    } else {
                        tbCounter--;
                    }
                }
            }
        }
    }

    private void timerAUnderflow() {
        taUnderflowed = true;
        taCounter = taLatch;
        pb6Toggle = !pb6Toggle;
        pb6Pulse = true;
        if ((cra & 0x08) != 0) {
            cra &= ~0x01;                       // one-shot
        }
        icrFlags |= INT_TA;
        if (sdrBits > 0 && (cra & 0x40) != 0) {
            // the shift register sends one bit every two underflows
            if (--sdrBits == 0) {
                icrFlags |= INT_SP;
            }
        }
        updateIrq();
    }

    private void timerBUnderflow() {
        tbCounter = tbLatch;
        pb7Toggle = !pb7Toggle;
        pb7Pulse = true;
        if ((crb & 0x08) != 0) {
            crb &= ~0x01;
        }
        icrFlags |= INT_TB;
        updateIrq();
    }

    /** The mains frequency input of the time-of-day clock (50 or 60 Hz). */
    public void todTick() {
        if (todStopped) {
            return;
        }
        int divide = (cra & 0x80) != 0 ? 5 : 6;
        if (++todDivider < divide) {
            return;
        }
        todDivider = 0;
        todTenths = (todTenths + 1) & 0x0F;
        if (todTenths == 10) {
            todTenths = 0;
            todSeconds = bcdInc(todSeconds);
            if (todSeconds == 0x60) {
                todSeconds = 0;
                todMinutes = bcdInc(todMinutes);
                if (todMinutes == 0x60) {
                    todMinutes = 0;
                    int pm = todHours & 0x80;
                    int h = todHours & 0x1F;
                    if (h == 0x11) {
                        todHours = 0x12 | (pm ^ 0x80);
                    } else if (h == 0x12) {
                        todHours = 0x01 | pm;
                    } else {
                        todHours = bcdInc(h) | pm;
                    }
                }
            }
        }
        checkAlarm();
    }

    private static int bcdInc(int v) {
        v++;
        if ((v & 0x0F) == 0x0A) {
            v += 6;
        }
        return v;
    }

    private void checkAlarm() {
        if (todTenths == alarmTenths && todSeconds == alarmSeconds
                && todMinutes == alarmMinutes && todHours == alarmHours) {
            icrFlags |= INT_ALARM;
            updateIrq();
        }
    }

    /** The /FLAG input (falling edge): cassette read or serial SRQ. */
    public void flag() {
        icrFlags |= INT_FLAG;
        updateIrq();
    }

    private void updateIrq() {
        if ((icrFlags & icrMask) != 0) {
            irq = true;
        }
    }

    /** The /IRQ output (true = active). */
    public boolean isIrq() {
        return irq;
    }

    public int getIcrMask() {
        return icrMask;
    }

    public int getLatchA() {
        return taLatch;
    }

    public int getLatchB() {
        return tbLatch;
    }

    public int getTimerA() {
        return taCounter;
    }

    public int getTimerB() {
        return tbCounter;
    }
}
