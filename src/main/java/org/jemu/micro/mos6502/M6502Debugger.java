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

import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.IntConsumer;

/**
 * Breakpoints and stepping for a 6502 machine. The machine asks
 * {@link #check(int)} before every instruction; when it answers true the
 * machine stops running (and runs single instructions only through its
 * step method).
 * <p>
 * Breakpoints are addresses of instructions. "Step over" runs a JSR until
 * it returns, "step out" until the current subroutine has returned (the
 * stack pointer is above where it was), "run to" sets a one-time
 * breakpoint.
 */
public class M6502Debugger {

    private final MOS6502 cpu;
    private final SortedSet<Integer> breakpoints = new TreeSet<>();
    private volatile boolean paused;
    private int tempBreakpoint = -1;
    private int stepOutStack = -1;
    private int skipAt = -1;
    private volatile boolean active;
    private IntConsumer breakListener = pc -> { };

    public M6502Debugger(MOS6502 cpu) {
        this.cpu = cpu;
    }

    /**
     * Called by the machine before each instruction at pc.
     *
     * @return true: do not execute, the machine is paused
     */
    public boolean check(int pc) {
        if (paused) {
            return true;
        }
        if (!active) {
            return false;
        }
        if (pc == skipAt) {
            skipAt = -1;
            return false;
        }
        skipAt = -1;
        boolean stop = pc == tempBreakpoint || breakpoints.contains(pc)
                || (stepOutStack >= 0 && cpu.getS() > stepOutStack);
        if (stop) {
            pause();
            breakListener.accept(pc);
        }
        return stop;
    }

    private void updateActive() {
        active = !breakpoints.isEmpty() || tempBreakpoint >= 0 || stepOutStack >= 0;
    }

    public boolean isPaused() {
        return paused;
    }

    /** Stops before the next instruction. */
    public void pause() {
        paused = true;
        tempBreakpoint = -1;
        stepOutStack = -1;
        updateActive();
    }

    /** Runs on; a breakpoint at the current PC does not stop at once. */
    public void resume() {
        skipAt = cpu.getPC();
        paused = false;
        updateActive();
    }

    /** Runs until the PC reaches the address. */
    public void runTo(int address) {
        tempBreakpoint = address & 0xFFFF;
        resume();
    }

    /**
     * Step over: a JSR runs until it returns.
     *
     * @return true if the machine runs (JSR), false if the caller should do a single step
     */
    public boolean stepOver(int opcode) {
        if (opcode == 0x20) {
            runTo(cpu.getPC() + 3);
            return true;
        }
        return false;
    }

    /** Runs until the current subroutine has returned (RTS or RTI above the current stack). */
    public void stepOut() {
        stepOutStack = (cpu.getS() + 1) & 0xFF;
        resume();
    }

    public void toggleBreakpoint(int address) {
        Integer a = address & 0xFFFF;
        if (!breakpoints.remove(a)) {
            breakpoints.add(a);
        }
        updateActive();
    }

    public boolean isBreakpoint(int address) {
        return breakpoints.contains(address & 0xFFFF);
    }

    public SortedSet<Integer> getBreakpoints() {
        return breakpoints;
    }

    public void clearBreakpoints() {
        breakpoints.clear();
        updateActive();
    }

    /** Called with the PC when a breakpoint (or run to, step out) stops the machine. */
    public void setBreakListener(IntConsumer listener) {
        breakListener = listener == null ? pc -> { } : listener;
    }
}
