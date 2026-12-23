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
package org.jemu.micro.debug;

import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;

/**
 * Breakpoints and stepping for any CPU whose stack grows downwards (8080,
 * Z80, 6809, 68000). The machine asks {@link #check(int)} before every
 * instruction; when it answers true the machine does not run the
 * instruction and pauses (single instructions then run only through its
 * step method).
 * <p>
 * "Step over" runs a call until it returns (a one-time breakpoint behind
 * it), "step out" until a return instruction has taken the stack pointer
 * above where it was, i.e. the current subroutine has returned (without a
 * way to recognise returns: until the stack pointer is above).
 */
public class CpuDebugger {

    private final IntSupplier pc;
    private final IntSupplier sp;
    private final int addressMask;
    private final int stackMask;
    private final SortedSet<Integer> breakpoints = new TreeSet<>();
    private volatile boolean paused;
    private int tempBreakpoint = -1;
    private int stepOutStack = -1;
    private IntPredicate isReturnAt;
    /** Stack pointer before a return instruction during step out, or -1. */
    private int returnSp = -1;
    private int skipAt = -1;
    private volatile boolean active;
    private IntConsumer breakListener = a -> { };

    /** 16-bit addresses and stack pointer. */
    public CpuDebugger(IntSupplier pc, IntSupplier sp) {
        this(pc, sp, 0xFFFF, 0xFFFF);
    }

    public CpuDebugger(IntSupplier pc, IntSupplier sp, int addressMask, int stackMask) {
        this.pc = pc;
        this.sp = sp;
        this.addressMask = addressMask;
        this.stackMask = stackMask;
    }

    /**
     * Called by the machine before each instruction at address.
     *
     * @return true: do not execute, the machine is paused
     */
    public boolean check(int address) {
        if (paused) {
            return true;
        }
        if (!active) {
            return false;
        }
        if (address == skipAt) {
            skipAt = -1;
            return false;
        }
        skipAt = -1;
        boolean stop = address == tempBreakpoint || breakpoints.contains(address) || returned(address);
        if (stop) {
            pause();
            breakListener.accept(address);
        }
        return stop;
    }

    /** Step out is done: a return took the stack pointer above where step out began. */
    private boolean returned(int address) {
        if (stepOutStack < 0) {
            return false;
        }
        int now = sp.getAsInt() & stackMask;
        if (isReturnAt == null) {
            return above(now, stepOutStack);
        }
        if (returnSp >= 0 && above(now, returnSp) && above(now, stepOutStack)) {
            return true;
        }
        returnSp = isReturnAt.test(address) ? now : -1;
        return false;
    }

    /** a is above b (by less than half the stack range). */
    private boolean above(int a, int b) {
        int up = (a - b) & stackMask;
        return up != 0 && up < (stackMask >> 1);
    }

    /** How to tell a return instruction at an address (for step out). */
    public void setReturnTest(IntPredicate isReturnAt) {
        this.isReturnAt = isReturnAt;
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
        skipAt = pc.getAsInt();
        paused = false;
        updateActive();
    }

    /** Runs until the PC reaches the address. */
    public void runTo(int address) {
        tempBreakpoint = address & addressMask;
        resume();
    }

    /** Step over a call of the given length at the PC: runs until the instruction behind it. */
    public void stepOver(int callLength) {
        runTo(pc.getAsInt() + callLength);
    }

    /** Runs until the current subroutine has returned. */
    public void stepOut() {
        stepOutStack = sp.getAsInt() & stackMask;
        returnSp = -1;
        resume();
    }

    public void toggleBreakpoint(int address) {
        Integer a = address & addressMask;
        if (!breakpoints.remove(a)) {
            breakpoints.add(a);
        }
        updateActive();
    }

    public boolean isBreakpoint(int address) {
        return breakpoints.contains(address & addressMask);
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
        breakListener = listener == null ? a -> { } : listener;
    }
}
