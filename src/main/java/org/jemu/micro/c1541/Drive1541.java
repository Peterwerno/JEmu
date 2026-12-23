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
package org.jemu.micro.c1541;

import java.util.ArrayDeque;

import org.jemu.micro.mos6502.M6502Bus;
import org.jemu.micro.mos6502.MOS6502;
import org.jemu.micro.via.VIA6522;

/**
 * The Commodore 1541 floppy drive as a computer of its own: a 6502 at 1 MHz,
 * 2 KB of RAM, 16 KB of ROM with Commodore DOS, two 6522 VIAs - one for the
 * serial bus, one for the mechanics - and the disk.
 * <p>
 * VIA1 ($1800) on the serial bus: PB0 DATA in, PB1 DATA out, PB2 CLK in,
 * PB3 CLK out, PB4 ATN acknowledge, PB5-6 device number, PB7 and CA1 ATN in.
 * Inputs read 1 while a line is pulled low; an output bit 1 pulls its line
 * low. The drive answers ATN by itself: it pulls DATA while ATN and ATNA
 * differ.
 * <p>
 * VIA2 ($1C00) on the mechanics: PA = the byte under the head (or to write),
 * PB0-1 stepper phase, PB2 motor, PB3 LED, PB4 write protect (0 = protected),
 * PB5-6 speed zone, PB7 SYNC (0 = sync found), CA1/SO "byte ready" (SO sets
 * the 6502's V flag while CA2 is high), CB2 low = write.
 * <p>
 * The drive runs behind the computer: {@link #runTo} catches it up. What the
 * drive puts on the bus is kept with the time it happened, so the computer
 * sees each change at the right cycle even if the drive ran a few cycles
 * ahead in the middle of an instruction.
 */
public class Drive1541 implements M6502Bus {

    public static final int CLOCK = 1_000_000;

    private final int[] rom = new int[0x4000];
    private final int[] ram = new int[0x800];
    private final MOS6502 cpu;
    private final VIA6522 via1 = new VIA6522();
    private final VIA6522 via2 = new VIA6522();
    private long cycles;

    // serial bus: what the computer pulls low
    private boolean hostAtn;
    private boolean hostClk;
    private boolean hostData;
    // what the drive's VIA1 drives: bit 1 DATA, bit 3 CLK, bit 4 ATNA
    private int driveOut;
    private int seenOut;
    private final ArrayDeque<long[]> outEvents = new ArrayDeque<>();

    // mechanics
    private GcrDisk disk;
    private int halfTrack = 34;
    private int phase;
    private int bytePos;
    private int byteTimer;
    private int lastByte;
    private boolean sync;
    private int deviceNumber = 8;

    public Drive1541(byte[] romImage) {
        if (romImage.length != 0x4000) {
            throw new IllegalArgumentException("the 1541 ROM has 16384 bytes, this one " + romImage.length);
        }
        for (int i = 0; i < rom.length; i++) {
            rom[i] = romImage[i] & 0xFF;
        }
        cpu = new MOS6502(this);
        reset();
    }

    /** The RESET line (shared with the computer). */
    public void reset() {
        via1.reset();
        via2.reset();
        driveOut = 0;
        seenOut = 0;
        outEvents.clear();
        cpu.reset();
    }

    public void insert(GcrDisk d) {
        flush();
        disk = d;
    }

    public GcrDisk getDisk() {
        return disk;
    }

    /** Writes what the drive changed back into the .d64 image. */
    public void flush() {
        if (disk != null) {
            disk.flush();
        }
    }

    public void setDeviceNumber(int n) {
        deviceNumber = n;
    }

    // ------------------------------------------------------------------
    // the serial bus
    // ------------------------------------------------------------------

    /** What the computer pulls low (true = pulled). */
    public void setHostLines(boolean atn, boolean clk, boolean data) {
        hostAtn = atn;
        hostClk = clk;
        hostData = data;
    }

    /** CLK as the computer sees it at drive time t: true = low. */
    public boolean clkLow(long t) {
        int out = outputsAt(t);
        return hostClk || (out & 0x08) != 0;
    }

    /** DATA as the computer sees it at drive time t: true = low. */
    public boolean dataLow(long t) {
        int out = outputsAt(t);
        boolean atna = (out & 0x10) != 0;
        return hostData || (out & 0x02) != 0 || (atna != hostAtn);
    }

    private int outputsAt(long t) {
        while (!outEvents.isEmpty() && outEvents.peekFirst()[0] <= t) {
            seenOut = (int) outEvents.pollFirst()[1];
        }
        return seenOut;
    }

    private void updateOutputs() {
        int out = via1.getOrb() & via1.getDdrb() & 0x1A;
        if (out != driveOut) {
            driveOut = out;
            outEvents.addLast(new long[]{cycles, out});
        }
    }

    /** VIA1 port B as the drive reads it, from the lines as they are now. */
    private void serialInputs() {
        boolean atna = (driveOut & 0x10) != 0;
        boolean data = hostData || (driveOut & 0x02) != 0 || (atna != hostAtn);
        boolean clk = hostClk || (driveOut & 0x08) != 0;
        int dev = (deviceNumber - 8) & 3;
        int in = (data ? 0x01 : 0) | (clk ? 0x04 : 0) | (dev << 5) | (hostAtn ? 0x80 : 0) | 0x1A;
        via1.setInputB(in);
        via1.setCA1(hostAtn);
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    /** Runs the drive until its clock reaches t (cycles at 1 MHz). */
    public void runTo(long t) {
        outputsAt(t);
        while (cycles < t) {
            cpu.runNextOpCode();
        }
    }

    public long getCycles() {
        return cycles;
    }

    /** One clock cycle: VIAs, the disk under the head. */
    private void tick() {
        cycles++;
        via1.tick();
        via2.tick();
        serialInputs();
        int pb = via2.getOrb() | ~via2.getDdrb();
        // stepper motor: phase +1 = inwards, -1 = outwards (half tracks)
        int ph = pb & 3;
        if (ph == ((phase + 1) & 3) && halfTrack < 83) {
            moveHead(1);
        } else if (ph == ((phase - 1) & 3) && halfTrack > 0) {
            moveHead(-1);
        }
        phase = ph;
        if ((pb & 0x04) != 0) {
            rotate(pb);
        }
        int in = (sync ? 0 : 0x80) | (disk != null && disk.isWriteProtected() ? 0 : 0x10) | 0x6F;
        via2.setInputB(in);
        cpu.setIrqLine(via1.irq() || via2.irq());
    }

    private void moveHead(int dir) {
        int oldTrack = track();
        halfTrack += dir;
        int newTrack = track();
        if (disk != null && oldTrack > 0 && newTrack > 0 && oldTrack != newTrack) {
            bytePos = (int) ((long) bytePos * disk.length(newTrack) / disk.length(oldTrack));
        }
    }

    /** The track under the head, 0 between two tracks or beyond 35. */
    public int track() {
        if ((halfTrack & 1) != 0) {
            return 0;
        }
        int t = halfTrack / 2 + 1;
        return t <= GcrDisk.TRACKS ? t : 0;
    }

    public int getHalfTrack() {
        return halfTrack;
    }

    private void rotate(int pb) {
        if (++byteTimer < GcrDisk.cyclesPerByte((pb >> 5) & 3)) {
            return;
        }
        byteTimer = 0;
        int t = track();
        if (disk == null || t == 0) {
            sync = false;
            return;                                 // no flux changes, no bytes
        }
        bytePos = (bytePos + 1) % disk.length(t);
        if (!via2.cb2()) {                          // write
            disk.put(t, bytePos, via2.getOra());
            sync = false;
            byteReady();
            return;
        }
        int b = disk.get(t, bytePos);
        sync = b == 0xFF && lastByte == 0xFF;
        lastByte = b;
        if (!sync) {
            via2.setInputA(b);
            byteReady();
        }
    }

    private void byteReady() {
        via2.setCA1(false);
        via2.setCA1(true);
        if (via2.ca2()) {
            cpu.setOverflow();
        }
    }

    // ------------------------------------------------------------------
    // the drive's bus
    // ------------------------------------------------------------------

    @Override
    public int read(int address) {
        tick();
        return peek(address, true);
    }

    @Override
    public void write(int address, int value) {
        tick();
        address &= 0xFFFF;
        if (address < 0x1800) {
            ram[address & 0x7FF] = value & 0xFF;
        } else if (address < 0x1C00) {
            via1.write(address & 0xF, value);
            updateOutputs();
        } else if (address < 0x2000) {
            via2.write(address & 0xF, value);
        }
    }

    private int peek(int address, boolean live) {
        address &= 0xFFFF;
        if (address >= 0x8000) {
            return rom[address & 0x3FFF];
        }
        if (address < 0x1800) {
            return ram[address & 0x7FF];
        }
        if (address < 0x1C00) {
            return live ? via1.read(address & 0xF) : via1.peek(address & 0xF);
        }
        if (address < 0x2000) {
            return live ? via2.read(address & 0xF) : via2.peek(address & 0xF);
        }
        return address >> 8;                        // open bus
    }

    /** Writes the drive's RAM (for the debugger and for tests). */
    public void poke(int address, int value) {
        if ((address & 0xFFFF) < 0x1800) {
            ram[address & 0x7FF] = value & 0xFF;
        }
    }

    /** What the drive's CPU would read, without side effects. */
    public int peek(int address) {
        return peek(address, false);
    }

    public MOS6502 getCpu() {
        return cpu;
    }

    public boolean isMotorOn() {
        return ((via2.getOrb() | ~via2.getDdrb()) & 0x04) != 0;
    }

    public boolean isLedOn() {
        return (via2.getOrb() & via2.getDdrb() & 0x08) != 0;
    }

    /** A few lines for the debugger. */
    public String describe() {
        return String.format("1541: PC %04X  track %s  motor %s  LED %s  %s%n"
                + "  bus: ATN %s CLK %s DATA %s (drive pulls %s%s%s)",
                cpu.getPC(), track() == 0 ? String.format("%.1f", halfTrack / 2.0 + 1) : Integer.toString(track()),
                isMotorOn() ? "on" : "off", isLedOn() ? "on" : "off", disk == null ? "no disk" : "disk in",
                hostAtn ? "low" : "high", clkLow(cycles) ? "low" : "high", dataLow(cycles) ? "low" : "high",
                (driveOut & 0x08) != 0 ? "CLK " : "", (driveOut & 0x02) != 0 ? "DATA " : "",
                (driveOut & 0x10) != 0 ? "ATNA" : "");
    }
}
