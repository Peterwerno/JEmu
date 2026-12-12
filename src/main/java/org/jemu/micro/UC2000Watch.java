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
package org.jemu.micro;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * A complete Seiko UC-2000: CPU, memory and LCD controller, plus a
 * transmitter that uploads applications the way the UC-2200 keyboard or
 * a PC interface does.
 *
 * Upload protocol (as used by azya52's uc2000dt tool): the watch is put into
 * "TRANSMIT STAND-BY" with the TRANSMIT button; then for each 256 byte page
 * the bytes 0x04, page number, 0x00 are sent, followed by the 256 data
 * bytes. The command 0x11 0x18 marks the data as an application (otherwise
 * it is treated as memo text). Pressing TRANSMIT again leaves stand-by; the
 * application then appears in the MODE cycle and is started with SELECT.
 *
 * All timing is in emulated machine cycles, so uploads work at any
 * emulation speed.
 *
 * @author Peter Werno
 */
public class UC2000Watch {

    /** Machine cycles per second (32768 Hz main clock, 8 clocks per machine cycle). */
    public static final int MCYCLES_PER_SECOND = SeikoUC2000Hardware.MAIN_FREQ / 8;

    /** Key codes of the UC-2200 keyboard's CNT key (contrast). */
    public static final int CODE_CONTRAST_UP = 0x12;
    public static final int CODE_CONTRAST_DOWN = 0x1F;

    public static final int PAGE_SIZE = 256;
    public static final int MAX_PAGES = UC2000Memory.EXTERNAL_SIZE / PAGE_SIZE;

    private final UC2000Memory memory = new UC2000Memory();
    private final UC2000LcdController lcd = new UC2000LcdController();
    private final SeikoUC2000Hardware cpu;

    private final Deque<Event> events = new ArrayDeque<>();
    private Consumer<String> statusListener = s -> { };

    // debugging: breakpoints (word addresses) and pause
    private final SortedSet<Integer> breakpoints = new TreeSet<>();
    private int tempBreakpoint = -1;
    private boolean paused;
    private boolean skipBreakpoint;
    private IntConsumer breakListener = pc -> { };

    private static final class Event {
        final long time;
        final Runnable action;

        Event(long time, Runnable action) {
            this.time = time;
            this.action = action;
        }
    }

    public UC2000Watch(byte[] rom, UC2000Beeper beeper) {
        this.memory.setInternal(rom);
        this.cpu = new SeikoUC2000Hardware(this.memory, this.lcd, beeper, null);
    }

    /**
     * Creates a watch with the firmware from the classpath resource
     * /UC2000.rom, or returns null if it is not available.
     */
    public static UC2000Watch fromClasspath(UC2000Beeper beeper) throws IOException {
        try (InputStream in = UC2000Watch.class.getResourceAsStream("/UC2000.rom")) {
            return in == null ? null : new UC2000Watch(in.readAllBytes(), beeper);
        }
    }

    // ------------------------------------------------------------------
    // Running
    // ------------------------------------------------------------------

    /** Executes one instruction (and any scheduled events that are due). */
    public int step() {
        while (!this.events.isEmpty() && this.events.peekFirst().time <= this.cpu.getMachineCycles()) {
            this.events.pollFirst().action.run();
        }
        return this.cpu.runNextOpCode();
    }

    /**
     * Runs until the given number of machine cycles has been reached, or
     * until a breakpoint is hit (then the watch is paused). Does nothing
     * while the watch is paused.
     */
    public void runUntil(long mcycles) {
        boolean check = !this.breakpoints.isEmpty() || this.tempBreakpoint >= 0;
        while (!this.paused && this.cpu.getMachineCycles() < mcycles) {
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

    // ------------------------------------------------------------------
    // Debugging
    // ------------------------------------------------------------------

    /** Switches the breakpoint at the given word address on or off. */
    public void toggleBreakpoint(int address) {
        Integer a = address & 0xFFF;
        if (!this.breakpoints.remove(a)) {
            this.breakpoints.add(a);
        }
    }

    public boolean isBreakpoint(int address) {
        return this.breakpoints.contains(address & 0xFFF);
    }

    public SortedSet<Integer> getBreakpoints() {
        return this.breakpoints;
    }

    public void clearBreakpoints() {
        this.breakpoints.clear();
    }

    /** Called (with the PC) when a breakpoint stops the watch. */
    public void setBreakListener(IntConsumer listener) {
        this.breakListener = listener == null ? pc -> { } : listener;
    }

    public boolean isPaused() {
        return this.paused;
    }

    public void pause() {
        this.paused = true;
        this.tempBreakpoint = -1;
    }

    /** Continues; a breakpoint at the current PC does not stop at once. */
    public void resume() {
        this.paused = false;
        this.skipBreakpoint = true;
    }

    /** Continues until the given address is reached ("run to cursor"). */
    public void runTo(int address) {
        this.tempBreakpoint = address & 0xFFF;
        resume();
    }

    /**
     * Executes one instruction while paused. An instruction that waits (wfe)
     * is executed until it is done, at most for 2 seconds of emulated time.
     */
    public void stepInstruction() {
        int pc = this.cpu.getPC();
        int depth = this.cpu.getStackDepth();
        long limit = this.cpu.getMachineCycles() + 2L * MCYCLES_PER_SECOND;
        do {
            step();
        } while (this.cpu.getPC() == pc && this.cpu.getStackDepth() == depth
                && this.cpu.getMachineCycles() < limit);
    }

    /**
     * Steps over a call: continues until the instruction after it is reached.
     * Other instructions are executed like {@link #stepInstruction()}.
     *
     * @return true if the watch continues running (a call is being stepped over)
     */
    public boolean stepOver() {
        int pc = this.cpu.getPC();
        if (UC2000Disassembler.isCall(this.memory.getOpcode(pc))) {
            runTo(pc + 1);
            return true;
        }
        stepInstruction();
        return false;
    }

    /**
     * Continues until the current subroutine has returned.
     *
     * @return false if there is no return address on the stack
     */
    public boolean stepOut() {
        int depth = this.cpu.getStackDepth();
        if (depth == 0) {
            return false;
        }
        runTo(this.cpu.getStack(depth - 1) + 1);
        return true;
    }

    /** Runs for the given emulated time. */
    public void runSeconds(double seconds) {
        runUntil(this.cpu.getMachineCycles() + (long)(seconds * MCYCLES_PER_SECOND));
    }

    public long getMachineCycles() {
        return this.cpu.getMachineCycles();
    }

    // ------------------------------------------------------------------
    // Buttons
    // ------------------------------------------------------------------

    public void pressKey(int key) {
        this.cpu.pressKey(key);
    }

    public void releaseKey(int key) {
        this.cpu.releaseKey(key);
    }

    // ------------------------------------------------------------------
    // Application upload
    // ------------------------------------------------------------------

    /** True while an upload is in progress. */
    public boolean isBusy() {
        return !this.events.isEmpty();
    }

    public void setStatusListener(Consumer<String> listener) {
        this.statusListener = listener != null ? listener : s -> { };
    }

    /**
     * Schedules the upload of an application image (max. 2048 bytes). This
     * works from every watch mode, but not while an application is running;
     * the upload is aborted if the watch does not enter TRANSMIT STAND-BY. Progress and result are reported to the
     * status listener.
     *
     * @param image (byte[]) the application image
     * @param name (String) name shown in status messages
     */
    public void upload(byte[] image, String name) {
        if (isBusy()) {
            throw new IllegalStateException("upload already in progress");
        }
        int pages = Math.min(MAX_PAGES, (image.length + PAGE_SIZE - 1) / PAGE_SIZE);
        long t = enterStandBy("Upload of " + name);
        for (int page = 0; page < pages; page++) {
            final int p = page;
            at(t, () -> this.statusListener.accept(String.format("Uploading %s: page %d of %d", name, p + 1, pages)));
            t = send(t, 0x04, 100);
            t = send(t, page, 100);
            t = send(t, 0x00, 100);
            for (int i = 0; i < PAGE_SIZE; i++) {
                int pos = page * PAGE_SIZE + i;
                t = send(t, pos < image.length ? image[pos] : 0, 11);
            }
            t += ms(100);
        }
        // mark the data as an application (without this it is treated as memo text)
        t = send(t, 0x11, 100);
        t = send(t, 0x18, 100);
        t = scheduleKey(t, SeikoUC2000Hardware.KEY_TRANSMIT);
        at(t + ms(500), () -> this.statusListener.accept(
                name + " uploaded - press MODE to find it, SELECT to start"));
    }

    /**
     * Schedules a contrast change the way the UC-2200 keyboard does it:
     * TRANSMIT, then the CNT key code (0x12 = more, 0x1F = less) once per
     * step, then TRANSMIT again. Like an upload this does not work while an
     * application is running.
     *
     * @param steps (int) number of steps, positive = more contrast
     */
    public void adjustContrast(int steps) {
        if (isBusy()) {
            throw new IllegalStateException("watch is busy");
        }
        long t = enterStandBy("Contrast change");
        for (int i = 0; i < Math.abs(steps); i++) {
            t = send(t, steps > 0 ? CODE_CONTRAST_UP : CODE_CONTRAST_DOWN, 200);
        }
        t = scheduleKey(t, SeikoUC2000Hardware.KEY_TRANSMIT);
        at(t + ms(300), () -> this.statusListener.accept("Contrast " + this.lcd.getContrast()));
    }

    /**
     * Schedules pressing TRANSMIT and checking that the watch shows
     * TRANSMIT STAND-BY (otherwise everything scheduled is cancelled).
     *
     * @return the time when data can be sent
     */
    private long enterStandBy(String what) {
        long t = scheduleKey(this.cpu.getMachineCycles(), SeikoUC2000Hardware.KEY_TRANSMIT);
        at(t += ms(500), () -> {
            if (!this.lcd.getText().contains("STAND-BY")) {
                this.events.clear();
                this.statusListener.accept(what
                        + " failed: watch did not enter TRANSMIT STAND-BY (is an application running?)");
            }
        });
        return t;
    }

    private static long ms(double millis) {
        return (long)(millis * MCYCLES_PER_SECOND / 1000.0);
    }

    private void at(long time, Runnable action) {
        this.events.addLast(new Event(time, action));
    }

    private long send(long time, int value, double pauseMs) {
        at(time, () -> this.cpu.ispReceive(value & 0xFF));
        return time + ms(pauseMs);
    }

    private long scheduleKey(long time, int key) {
        at(time, () -> this.cpu.pressKey(key));
        at(time + ms(100), () -> this.cpu.releaseKey(key));
        return time + ms(100);
    }

    // ------------------------------------------------------------------
    // Access
    // ------------------------------------------------------------------

    public SeikoUC2000Hardware getCpu() {
        return this.cpu;
    }

    public UC2000LcdController getLcd() {
        return this.lcd;
    }

    public UC2000Memory getMemory() {
        return this.memory;
    }
}
