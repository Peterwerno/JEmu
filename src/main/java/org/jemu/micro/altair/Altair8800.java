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
package org.jemu.micro.altair;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.IntConsumer;

import org.jemu.micro.debug.CpuDebugger;
import org.jemu.micro.i8080.I8080;
import org.jemu.micro.i8080.I8080Bus;
import org.jemu.micro.i8080.tools.I8080View;

/**
 * The MITS Altair 8800 (1975): an Intel 8080 at 2 MHz, 64 KB of RAM, the
 * front panel with its lamps and switches, and a serial board for a
 * terminal.
 * <p>
 * Front panel: the 16 switches give an address (EXAMINE) or, with the low 8,
 * a byte (DEPOSIT); the high 8 are also the "sense switches" a program
 * reads with {@code IN 0FFH}. While the machine runs, the lamps show how
 * often each address, data and status line was active - that is how
 * programs like "Kill the Bit" draw on the address lamps.
 * <p>
 * Serial: 88-2SIO at ports 10H (status: bit 0 = character received, bit 1 =
 * ready to send) and 11H (data), and the older 88-SIO at ports 0 (status,
 * active low: bit 0 = no character, bit 7 = busy) and 1.
 */
public class Altair8800 {

    public static final int CLOCK = 2_000_000;

    /** Status lamps, in the order on the panel. */
    public enum Status { INTE, PROT, MEMR, INP, M1, OUT, HLTA, STACK, WO, INT }

    private static final int ST_MEMR = 1 << Status.MEMR.ordinal();
    private static final int ST_INP = 1 << Status.INP.ordinal();
    private static final int ST_M1 = 1 << Status.M1.ordinal();
    private static final int ST_OUT = 1 << Status.OUT.ordinal();
    private static final int ST_STACK = 1 << Status.STACK.ordinal();
    private static final int ST_WO = 1 << Status.WO.ordinal();

    private final int[] mem = new int[0x10000];
    /** Protected 1 KB blocks (as on the 1K memory boards). */
    private final boolean[] protect = new boolean[64];
    private final I8080 cpu;
    private final CpuDebugger debugger;
    private int switches;
    private boolean running;

    private final Deque<Integer> input = new ArrayDeque<>();
    private IntConsumer output = ch -> { };

    // lamp accounting while running: how many bus cycles had each line high
    private final long[] addrCount = new long[16];
    private final long[] dataCount = new long[8];
    private final long[] statusCount = new long[Status.values().length];
    private long cycles;
    private int lastAddress;
    private int lastData;
    private int lastStatus;

    public Altair8800() {
        cpu = new I8080(new I8080Bus() {
            @Override
            public int read(int address) {
                int v = mem[address];
                cycle(address, v, ST_MEMR | ST_WO);
                return v;
            }

            @Override
            public int fetchOpcode(int address) {
                int v = mem[address];
                cycle(address, v, ST_MEMR | ST_M1 | ST_WO);
                return v;
            }

            @Override
            public int readStack(int address) {
                int v = mem[address];
                cycle(address, v, ST_MEMR | ST_STACK | ST_WO);
                return v;
            }

            @Override
            public void write(int address, int value) {
                store(address, value);
                cycle(address, value, 0);
            }

            @Override
            public void writeStack(int address, int value) {
                store(address, value);
                cycle(address, value, ST_STACK);
            }

            @Override
            public int in(int port) {
                int v = input(port);
                cycle((port << 8) | port, v, ST_INP | ST_WO);
                return v;
            }

            @Override
            public void out(int port, int value) {
                output(port, value);
                cycle((port << 8) | port, value, ST_OUT);
            }
        });
        debugger = new CpuDebugger(cpu::getPC, cpu::getSP);
        debugger.setReturnTest(a -> I8080View.isReturn(x -> mem[x], a));
    }

    private void store(int address, int value) {
        if (!protect[address >> 10]) {
            mem[address] = value;
        }
    }

    private void cycle(int address, int data, int status) {
        cycles++;
        for (int a = address; a != 0; a &= a - 1) {
            addrCount[Integer.numberOfTrailingZeros(a)]++;
        }
        for (int d = data; d != 0; d &= d - 1) {
            dataCount[Integer.numberOfTrailingZeros(d)]++;
        }
        for (int s = status; s != 0; s &= s - 1) {
            statusCount[Integer.numberOfTrailingZeros(s)]++;
        }
        lastAddress = address;
        lastData = data;
        lastStatus = status;
    }

    // ------------------------------------------------------------------
    // I/O
    // ------------------------------------------------------------------

    private int input(int port) {
        switch (port) {
            case 0x00 -> {                                  // 88-SIO status, active low
                return (input.isEmpty() ? 0x01 : 0x00);
            }
            case 0x01, 0x11 -> {
                Integer ch = input.poll();
                return ch == null ? 0 : ch;
            }
            case 0x10 -> {                                  // 88-2SIO status
                return 0x02 | (input.isEmpty() ? 0 : 0x01);
            }
            case 0xFF -> {
                return switches >> 8;                       // sense switches
            }
            default -> {
                return 0xFF;
            }
        }
    }

    private void output(int port, int value) {
        if (port == 0x01 || port == 0x11) {
            output.accept(value & 0x7F);
        }
        // 10H: 2SIO control (reset, word format) - nothing to do
    }

    /** Where characters sent to the terminal go (called from the emulation thread). */
    public void setOutput(IntConsumer output) {
        this.output = output;
    }

    /** A key typed on the terminal. */
    public synchronized void type(int ch) {
        if (input.size() < 256) {
            input.add(ch & 0x7F);
        }
    }

    public synchronized void type(String text) {
        for (char ch : text.toCharArray()) {
            type(ch);
        }
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    /** Runs the given number of states if the machine is in RUN; returns the states run. */
    public synchronized long run(long states) {
        if (!running) {
            return 0;
        }
        long done = 0;
        while (done < states && running) {
            if (debugger.check(cpu.getPC())) {
                break;                              // held by the debugger
            }
            done += cpu.runNextOpCode();
        }
        return done;
    }

    public CpuDebugger getDebugger() {
        return debugger;
    }

    /** One instruction for the debugger (also while it holds the machine). */
    public synchronized void debugStep() {
        cpu.runNextOpCode();
    }

    /** The machine for the debugger window. */
    public synchronized String debugState() {
        StringBuilder sb = new StringBuilder();
        sb.append(running ? "Front panel: RUN" : "Front panel: STOP (WAIT)").append('\n');
        sb.append(String.format("Switches %04XH (sense switches %02XH)%n", switches, switches >> 8));
        sb.append("Serial: ").append(input.size()).append(" character(s) waiting\n");
        sb.append("Protected 1 KB blocks:");
        boolean any = false;
        for (int i = 0; i < protect.length; i++) {
            if (protect[i]) {
                sb.append(String.format(" %04XH", i << 10));
                any = true;
            }
        }
        sb.append(any ? "" : " none").append('\n');
        return sb.toString();
    }

    public I8080 getCpu() {
        return cpu;
    }

    public boolean isRunning() {
        return running;
    }

    // ------------------------------------------------------------------
    // front panel
    // ------------------------------------------------------------------

    public synchronized void setSwitches(int value) {
        switches = value & 0xFFFF;
    }

    public synchronized int getSwitches() {
        return switches;
    }

    /** STOP. */
    public synchronized void stop() {
        running = false;
        clearCounts();
    }

    /** RUN: continues at the address shown. */
    public synchronized void run() {
        running = true;
    }

    /** SINGLE STEP: one instruction (the real Altair steps one machine cycle). */
    public synchronized void singleStep() {
        if (!running) {
            cpu.runNextOpCode();
            clearCounts();
        }
    }

    /** EXAMINE: shows the address set on the switches. */
    public synchronized void examine() {
        if (!running) {
            cpu.setPC(switches);
            cpu.setHalted(false);
        }
    }

    /** EXAMINE NEXT. */
    public synchronized void examineNext() {
        if (!running) {
            cpu.setPC(cpu.getPC() + 1);
            cpu.setHalted(false);
        }
    }

    /** DEPOSIT: stores the low 8 switches at the address shown. */
    public synchronized void deposit() {
        if (!running) {
            store(cpu.getPC(), switches & 0xFF);
        }
    }

    /** DEPOSIT NEXT: next address, then deposit. */
    public synchronized void depositNext() {
        if (!running) {
            cpu.setPC(cpu.getPC() + 1);
            store(cpu.getPC(), switches & 0xFF);
        }
    }

    /** RESET: address 0, interrupts off, serial input cleared; a running machine keeps running. */
    public synchronized void reset() {
        cpu.reset();
        input.clear();
        clearCounts();
    }

    /** PROTECT / UNPROTECT the 1 KB block of the address shown. */
    public synchronized void protect(boolean on) {
        if (!running) {
            protect[cpu.getPC() >> 10] = on;
        }
    }

    public synchronized boolean isProtected(int address) {
        return protect[(address & 0xFFFF) >> 10];
    }

    /** Power on: everything cleared, the RAM filled with zeros. */
    public synchronized void powerOn() {
        java.util.Arrays.fill(mem, 0);
        java.util.Arrays.fill(protect, false);
        running = false;
        cpu.reset();
        cpu.setSP(0);
        input.clear();
        clearCounts();
    }

    public synchronized int peek(int address) {
        return mem[address & 0xFFFF];
    }

    public synchronized void poke(int address, int value) {
        mem[address & 0xFFFF] = value & 0xFF;
    }

    /** Loads bytes into memory (ignoring protection). */
    public synchronized void load(int address, byte[] data) {
        for (int i = 0; i < data.length; i++) {
            mem[(address + i) & 0xFFFF] = data[i] & 0xFF;
        }
    }

    /** Sets the address shown (as EXAMINE does). */
    public synchronized void setAddress(int address) {
        cpu.setPC(address & 0xFFFF);
        cpu.setHalted(false);
    }

    private void clearCounts() {
        java.util.Arrays.fill(addrCount, 0);
        java.util.Arrays.fill(dataCount, 0);
        java.util.Arrays.fill(statusCount, 0);
        cycles = 0;
    }

    /**
     * Brightness of the lamps (0..1) since the last call: 16 address lamps,
     * 8 data lamps, the status lamps in {@link Status} order, then WAIT and
     * HLDA. When stopped the lamps show the address of the next instruction
     * and the byte there, as on the real panel.
     */
    public synchronized float[] lamps() {
        float[] l = new float[16 + 8 + Status.values().length + 2];
        int s0 = 24;
        boolean halted = cpu.isHalted();
        boolean live = running && !debugger.isPaused();
        if (!live || cycles == 0) {
            int address = live ? lastAddress : cpu.getPC();
            int data = live ? lastData : mem[cpu.getPC()];
            int status = live ? lastStatus : (ST_MEMR | ST_M1 | ST_WO);
            if (halted) {
                status = ST_MEMR | ST_WO | (1 << Status.HLTA.ordinal());
            }
            for (int i = 0; i < 16; i++) {
                l[i] = (address >> i) & 1;
            }
            for (int i = 0; i < 8; i++) {
                l[16 + i] = (data >> i) & 1;
            }
            for (int i = 0; i < Status.values().length; i++) {
                l[s0 + i] = (status >> i) & 1;
            }
        } else {
            for (int i = 0; i < 16; i++) {
                l[i] = (float) addrCount[i] / cycles;
            }
            for (int i = 0; i < 8; i++) {
                l[16 + i] = (float) dataCount[i] / cycles;
            }
            for (int i = 0; i < Status.values().length; i++) {
                l[s0 + i] = (float) statusCount[i] / cycles;
            }
        }
        l[s0 + Status.INTE.ordinal()] = cpu.isInte() ? 1 : 0;
        l[s0 + Status.PROT.ordinal()] = protect[(running ? lastAddress : cpu.getPC()) >> 10] ? 1 : 0;
        l[s0 + Status.INT.ordinal()] = 0;
        l[s0 + Status.values().length] = live ? 0 : 1;              // WAIT
        l[s0 + Status.values().length + 1] = 0;                      // HLDA
        clearCounts();
        return l;
    }
}
