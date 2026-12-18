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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Tests of the CIA 6526 without a machine around it. */
public class MOS6526Test {

    private static void ticks(MOS6526 cia, int n) {
        for (int i = 0; i < n; i++) {
            cia.tick();
        }
    }

    /** Continuous timer A: an underflow every latch + 1 cycles, IRQ when enabled. */
    @Test
    public void timerAContinuous() {
        MOS6526 cia = new MOS6526();
        cia.write(0x4, 99);
        cia.write(0x5, 0);
        cia.write(0xD, 0x81);                 // enable timer A interrupt
        cia.write(0xE, 0x11);                 // start, force load
        ticks(cia, 2);                        // start delay
        ticks(cia, 99);
        assertFalse(cia.isIrq());
        cia.tick();
        assertTrue(cia.isIrq());
        assertEquals(0x81, cia.read(0xD));    // reading acknowledges
        assertFalse(cia.isIrq());
        assertEquals(0x00, cia.read(0xD));
        ticks(cia, 99);
        assertFalse(cia.isIrq());
        cia.tick();
        assertTrue(cia.isIrq(), "period of 100 cycles");
    }

    /** One-shot: stops after the underflow; the flag is set even without IRQ mask. */
    @Test
    public void oneShot() {
        MOS6526 cia = new MOS6526();
        cia.write(0x4, 10);
        cia.write(0x5, 0);
        cia.write(0xE, 0x19);                 // start, one-shot, force load
        ticks(cia, 2 + 11);
        assertEquals(0, cia.read(0xE) & 0x01, "stopped");
        assertEquals(10, cia.getTimerA(), "reloaded");
        assertFalse(cia.isIrq());
        assertEquals(0x01, cia.read(0xD));
    }

    /** Timer B counting underflows of timer A (a 32-bit timer). */
    @Test
    public void cascade() {
        MOS6526 cia = new MOS6526();
        cia.write(0x4, 9);
        cia.write(0x5, 0);
        cia.write(0x6, 4);
        cia.write(0x7, 0);
        cia.write(0xD, 0x82);
        cia.write(0xF, 0x51);                 // B: count A underflows, start, load
        cia.write(0xE, 0x11);
        ticks(cia, 2 + 10 * 5 - 1);
        assertFalse(cia.isIrq());
        cia.tick();
        assertTrue(cia.isIrq(), "B underflows after 5 underflows of A");
    }

    /** PB6 toggles with every underflow of timer A when enabled. */
    @Test
    public void pb6Toggle() {
        MOS6526 cia = new MOS6526();
        cia.write(0x4, 3);
        cia.write(0x5, 0);
        cia.write(0xE, 0x17);                 // start, PB6 on, toggle, load
        assertEquals(0x40, cia.getPortBOutput() & 0x40, "high after start");
        ticks(cia, 2 + 4);
        assertEquals(0, cia.getPortBOutput() & 0x40);
        ticks(cia, 4);
        assertEquals(0x40, cia.getPortBOutput() & 0x40);
    }

    /** Port reads: outputs from the CIA, inputs from the pins, combined. */
    @Test
    public void ports() {
        MOS6526 cia = new MOS6526();
        cia.setPins(new MOS6526.Pins() {
            @Override
            public int inputs(MOS6526 chip, int port) {
                // a "key" connecting PA0 and PB3
                if (port == 1) {
                    return (chip.getPortAOutput() & 0x01) == 0 ? 0xF7 : 0xFF;
                }
                return 0xFF;
            }
        });
        cia.write(0x2, 0xFF);
        cia.write(0x3, 0x00);
        cia.write(0x0, 0xFE);
        assertEquals(0xF7, cia.read(0x1));
        cia.write(0x0, 0xFF);
        assertEquals(0xFF, cia.read(0x1));
    }

    /** Time of day: BCD, 12 hours with AM/PM, latched while reading. */
    @Test
    public void timeOfDay() {
        MOS6526 cia = new MOS6526();
        cia.write(0xE, 0x80);                 // 50 Hz
        cia.write(0xB, 0x11);                 // 11 AM, clock stops
        cia.write(0xA, 0x59);
        cia.write(0x9, 0x59);
        cia.write(0x8, 0x09);                 // clock runs again
        for (int i = 0; i < 5; i++) {
            cia.todTick();
        }
        assertEquals(0x92, cia.read(0xB), "12 PM");
        assertEquals(0x00, cia.read(0xA));
        assertEquals(0x00, cia.read(0x9));
        assertEquals(0x00, cia.read(0x8));
        // latched: hours read, the clock moves on, the old time is read out
        assertEquals(0x92, cia.read(0xB));
        for (int i = 0; i < 5; i++) {
            cia.todTick();
        }
        assertEquals(0x00, cia.read(0x8), "latched value");
        assertEquals(0x01, cia.read(0x8), "running again");
    }

    @Test
    public void alarm() {
        MOS6526 cia = new MOS6526();
        cia.write(0xE, 0x80);
        cia.write(0xF, 0x80);                 // write the alarm
        cia.write(0xB, 0x01);
        cia.write(0xA, 0x00);
        cia.write(0x9, 0x00);
        cia.write(0x8, 0x03);
        cia.write(0xF, 0x00);
        cia.write(0xD, 0x84);
        cia.write(0xB, 0x01);
        cia.write(0x8, 0x00);
        for (int i = 0; i < 14; i++) {
            cia.todTick();
        }
        assertFalse(cia.isIrq());
        cia.todTick();
        assertTrue(cia.isIrq());
        assertEquals(0x84, cia.read(0xD));
    }
}
