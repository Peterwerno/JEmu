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
package org.jemu.micro.zx81;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;

import org.jemu.micro.debug.CpuDebugger;
import org.jemu.micro.z80.Z80;
import org.jemu.micro.z80.Z80Bus;
import org.jemu.micro.z80.tools.Z80View;

/**
 * The Sinclair ZX81 (1981): Z80 at 3.25 MHz, 8 KB ROM, 1 KB or 16 KB RAM
 * and the ULA that makes the picture.
 * <p>
 * The picture is produced the way the real machine does it: the CPU
 * "executes" the display file at its address + 0x8000; for every byte with
 * bit 6 clear the ULA puts a NOP on the data bus, uses the byte as a
 * character code and reads the pattern from (I * 256 + code * 8 + line
 * counter) during the refresh cycle. Bit 6 of R drives /INT (end of a
 * text line), the NMI generator gives one NMI per scan line in SLOW mode,
 * IN from port FE starts and OUT ends the vertical sync. So FAST and SLOW
 * mode and programs that change the display tricks work as on the real
 * machine.
 * <p>
 * Hi-res: the ULA changes only the ROM's address lines (they hang on
 * resistors); RAM sees the CPU's own refresh address I * 256 + R. So with I
 * in the ROM, every pattern comes from the ROM ("pseudo hi-res" picks other
 * ROM bytes as patterns), and with I in RAM the pattern is the RAM byte at
 * I * 256 + R - if the RAM answers during refresh cycles. That is "WRX"
 * true hi-res: the program executes a row of NOPs, R counts through the
 * bytes of a bitmap line. The internal 1 KB RAM answers; many 16 KB RAM
 * packs only after a modification ({@link #setWrx}). Some hi-res programs
 * also want static RAM at 8-16K ({@link #setRam8k}).
 * <p>
 * The ROM is not part of JEmu; it is given to the constructor.
 */
public class ZX81 implements Z80Bus {

    /** CPU clock in Hz. */
    public static final int CLOCK = 3_250_000;
    /** T-states per scan line (64 us). */
    public static final int LINE_TSTATES = 207;
    /** T-states of one 50 Hz TV frame (for the speed of the emulation). */
    public static final int FRAME_TSTATES = CLOCK / 50;
    /** Position of the horizontal sync within a line (after INT acknowledge). */
    static final int HSYNC_POSITION = 16;

    /** Width and height of the raster that is recorded (pixels). */
    public static final int RASTER_WIDTH = LINE_TSTATES * 2;
    public static final int RASTER_HEIGHT = 320;

    /** The visible part of the raster. */
    public static final int SCREEN_WIDTH = 320;
    public static final int SCREEN_HEIGHT = 240;
    /** Left and top edge of the visible part in the raster. */
    static final int SCREEN_LEFT = 32;
    static final int SCREEN_TOP = 32;
    /**
     * Horizontal position of the picture: T-states after the INT acknowledge
     * that are shown at the left edge of the raster (centres the text).
     */
    static final int RASTER_X_START = 39;

    public static final int WHITE = 0xFFF4F4EE;
    public static final int BLACK = 0xFF202020;
    /** Shown when there is no picture (FAST mode while computing). */
    public static final int NO_SIGNAL = 0xFF8A8A8A;

    /** The keys of the ZX81 with their position in the matrix. */
    public enum Key {
        SHIFT(0, 0), Z(0, 1), X(0, 2), C(0, 3), V(0, 4),
        A(1, 0), S(1, 1), D(1, 2), F(1, 3), G(1, 4),
        Q(2, 0), W(2, 1), E(2, 2), R(2, 3), T(2, 4),
        N1(3, 0), N2(3, 1), N3(3, 2), N4(3, 3), N5(3, 4),
        N0(4, 0), N9(4, 1), N8(4, 2), N7(4, 3), N6(4, 4),
        P(5, 0), O(5, 1), I(5, 2), U(5, 3), Y(5, 4),
        ENTER(6, 0), L(6, 1), K(6, 2), J(6, 3), H(6, 4),
        SPACE(7, 0), DOT(7, 1), M(7, 2), N(7, 3), B(7, 4);

        public final int row;
        public final int bit;

        Key(int row, int bit) {
            this.row = row;
            this.bit = bit;
        }
    }

    private final byte[] rom;
    private final byte[] ram;
    private final byte[] ram8k = new byte[0x2000];
    private boolean ram8kEnabled;
    private boolean wrx = true;
    private final int ramMask;
    private final Z80 cpu;
    private final CpuDebugger debugger;

    // ULA state
    private boolean nmiEnabled;
    private boolean vsync;
    /**
     * Vertical sync change requested by IN/OUT in the current instruction
     * (0 none, 1 on, 2 off). The I/O happens at the end of the instruction,
     * so a horizontal sync during the instruction comes first.
     */
    private int vsyncRequest;
    private int lineCounter;
    private int hcount;
    private int rasterY;
    private int tapeInput;

    // keyboard: pressed keys per row (bit set = pressed)
    private final int[] keyRows = new int[8];

    // typing automatically: groups of keys pressed together
    private final Deque<Key[]> script = new ArrayDeque<>();
    private Key[] scriptHeld;
    private long scriptNext;
    private Runnable afterScript;

    // cassette
    private ZX81Tape tape;
    private ZX81Tape.Recorder recorder;

    // picture
    private final int[] raster = new int[RASTER_WIDTH * RASTER_HEIGHT];
    private final int[] screen = new int[SCREEN_WIDTH * SCREEN_HEIGHT];
    private long frames;
    private long lastFrameTStates;
    private boolean noSignal;

    /**
     * @param rom the 8 KB ROM
     * @param ramKB 1 (bare ZX81) or 16 (with the RAM pack)
     */
    public ZX81(byte[] rom, int ramKB) {
        if (rom.length != 8192) {
            throw new IllegalArgumentException("The ZX81 ROM has 8192 bytes, not " + rom.length);
        }
        if (ramKB != 1 && ramKB != 16) {
            throw new IllegalArgumentException("RAM must be 1 or 16 KB");
        }
        this.rom = rom.clone();
        this.ram = new byte[ramKB * 1024];
        this.ramMask = ram.length - 1;
        this.cpu = new Z80(this);
        this.debugger = new CpuDebugger(cpu::getPC, cpu::getSP);
        this.debugger.setReturnTest(a -> Z80View.isReturn(this::peek, a));
        reset();
    }

    /** Power on: RAM cleared, CPU reset. */
    public final void reset() {
        Arrays.fill(ram, (byte) 0);
        Arrays.fill(ram8k, (byte) 0);
        cpu.reset();
        nmiEnabled = false;
        vsync = false;
        lineCounter = 0;
        hcount = 0;
        rasterY = 0;
        Arrays.fill(raster, WHITE);
        Arrays.fill(screen, NO_SIGNAL);
        lastFrameTStates = 0;
        noSignal = true;
        Arrays.fill(keyRows, 0);
    }

    public Z80 getCpu() {
        return cpu;
    }

    public int getRamSize() {
        return ram.length;
    }

    /**
     * Whether the RAM answers during refresh cycles (WRX hi-res). True for
     * the internal 1 KB RAM and modified RAM packs; without it a pattern
     * fetch from RAM gives nothing (white).
     */
    public void setWrx(boolean on) {
        wrx = on;
    }

    public boolean isWrx() {
        return wrx;
    }

    /** Static RAM at 2000-3FFF (and its echo at A000-BFFF), a common hi-res modification. */
    public void setRam8k(boolean on) {
        ram8kEnabled = on;
    }

    public boolean isRam8k() {
        return ram8kEnabled;
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    /** Executes one instruction (or interrupt) and moves the ULA on. */
    public int step() {
        cpu.setIntLine((cpu.getR() & 0x40) == 0);
        int cycles = cpu.runNextOpCode();
        if ((scriptHeld != null || !script.isEmpty()) && cpu.getTStates() >= scriptNext) {
            nextScriptStep();
        }
        int end = hcount + cycles;
        if ((hcount < HSYNC_POSITION && end >= HSYNC_POSITION) || end >= LINE_TSTATES + HSYNC_POSITION) {
            hsync();
        }
        hcount = end % LINE_TSTATES;
        if (vsyncRequest != 0) {
            if (vsyncRequest == 1) {
                startVsync();
            } else {
                vsync = false;
            }
            vsyncRequest = 0;
        }
        if (cpu.getTStates() - lastFrameTStates > 3L * FRAME_TSTATES && !noSignal) {
            // no vertical sync for a while: FAST mode, the TV shows no picture
            synchronized (screen) {
                Arrays.fill(screen, NO_SIGNAL);
            }
            noSignal = true;
            frames++;
        }
        return cycles;
    }

    /** Runs at least the given number of T-states. */
    public long run(long tstates) {
        long done = 0;
        while (done < tstates) {
            if (debugger.check(cpu.getPC())) {
                break;                              // held by the debugger
            }
            done += step();
        }
        return done;
    }

    public CpuDebugger getDebugger() {
        return debugger;
    }

    /** The ULA, for the debugger. */
    public String debugState() {
        return String.format("Frames %,d, line counter %d, raster line %d, %s%nNMI generator %s, %s%n",
                frames, lineCounter, rasterY, vsync ? "VSYNC" : "no VSYNC",
                isNmiEnabled() ? "on (SLOW mode)" : "off (FAST mode or no display)",
                noSignal ? "no picture" : "picture");
    }

    /** Runs one 50 Hz frame worth of T-states (20 ms). */
    public void runFrame() {
        run(FRAME_TSTATES);
    }

    private void hsync() {
        if (vsync) {
            lineCounter = 0;
        } else {
            lineCounter = (lineCounter + 1) & 7;
            if (rasterY < RASTER_HEIGHT - 1) {
                rasterY++;
            }
        }
        if (nmiEnabled) {
            cpu.nmi();
        }
    }

    private void startVsync() {
        if (!vsync) {
            vsync = true;
            if (recorder != null) {
                recorder.pulse(cpu.getTStates());
            }
            if (rasterY > 100) {
                publishFrame();
            }
            rasterY = 0;
        }
        lineCounter = 0;
    }

    private void publishFrame() {
        synchronized (screen) {
            for (int y = 0; y < SCREEN_HEIGHT; y++) {
                System.arraycopy(raster, (y + SCREEN_TOP) * RASTER_WIDTH + SCREEN_LEFT,
                        screen, y * SCREEN_WIDTH, SCREEN_WIDTH);
            }
        }
        Arrays.fill(raster, WHITE);
        frames++;
        lastFrameTStates = cpu.getTStates();
        noSignal = false;
    }

    // ------------------------------------------------------------------
    // bus
    // ------------------------------------------------------------------

    @Override
    public int read(int address) {
        if ((address & 0x4000) == 0) {
            if (ram8kEnabled && (address & 0x2000) != 0) {
                return ram8k[address & 0x1FFF] & 0xFF;   // 2000-3FFF, echo A000-BFFF
            }
            return rom[address & 0x1FFF] & 0xFF; // 0000-3FFF and the echo at 8000-BFFF
        }
        return ram[address & ramMask] & 0xFF;    // 4000-7FFF and the echo at C000-FFFF
    }

    @Override
    public void write(int address, int value) {
        if ((address & 0x4000) != 0) {
            ram[address & ramMask] = (byte) value;
        } else if (ram8kEnabled && (address & 0x2000) != 0) {
            ram8k[address & 0x1FFF] = (byte) value;
        }
    }

    /** Is there RAM at this address (where the ULA can't change the address)? */
    private boolean isRam(int address) {
        return (address & 0x4000) != 0 || (ram8kEnabled && (address & 0x2000) != 0);
    }

    @Override
    public int fetchOpcode(int address) {
        int v = read(address);
        if ((address & 0x8000) != 0 && (v & 0x40) == 0) {
            // display file: the ULA puts a NOP on the bus and shows the character
            int refresh = (cpu.getI() << 8) | (cpu.getR() & 0xFF);
            int pattern;
            if (isRam(refresh)) {
                pattern = wrx ? read(refresh) : 0x00;     // RAM sees the refresh address itself
            } else {
                pattern = rom[((refresh & 0xFE00) | ((v & 0x3F) << 3) | lineCounter) & 0x1FFF] & 0xFF;
            }
            if ((v & 0x80) != 0) {
                pattern ^= 0xFF;
            }
            drawByte(pattern);
            return 0x00;
        }
        return v;
    }

    /** The raster being drawn (for tests): the pixel at x, y. */
    int rasterPixel(int x, int y) {
        return raster[y * RASTER_WIDTH + x];
    }

    private void drawByte(int pattern) {
        int x = ((hcount - RASTER_X_START + LINE_TSTATES) % LINE_TSTATES) * 2;
        if (vsync || x + 8 > RASTER_WIDTH || rasterY >= RASTER_HEIGHT) {
            return;
        }
        int offset = rasterY * RASTER_WIDTH + x;
        for (int b = 0; b < 8; b++) {
            raster[offset + b] = (pattern & (0x80 >> b)) != 0 ? BLACK : WHITE;
        }
    }

    @Override
    public int in(int port) {
        if ((port & 1) != 0) {
            return 0xFF;
        }
        if (!nmiEnabled) {
            vsyncRequest = 1;         // takes effect at the end of the instruction
        }
        int keys = 0;
        int rows = ~port >> 8;
        for (int row = 0; row < 8; row++) {
            if ((rows & (1 << row)) != 0) {
                keys |= keyRows[row];
            }
        }
        int ear = tapeInput;
        if (tape != null) {
            ear = tape.level(cpu.getTStates());
        }
        // bits 0-4 keys (0 = pressed), bit 6 = 50 Hz, bit 7 = tape
        return (~keys & 0x1F) | 0x40 | (ear << 7);
    }

    @Override
    public void out(int port, int value) {
        if ((port & 1) == 0) {
            nmiEnabled = true;        // OUT (FE): NMI generator on
        }
        if ((port & 2) == 0) {
            nmiEnabled = false;       // OUT (FD): NMI generator off
        }
        vsyncRequest = 2;             // every OUT ends the vertical sync
    }

    @Override
    public void interruptAcknowledged() {
        hcount = 0;                   // the ULA's line timing starts again
    }

    // ------------------------------------------------------------------
    // keyboard, picture, memory
    // ------------------------------------------------------------------

    public void press(Key key) {
        synchronized (keyRows) {
            keyRows[key.row] |= 1 << key.bit;
        }
    }

    public void release(Key key) {
        synchronized (keyRows) {
            keyRows[key.row] &= ~(1 << key.bit);
        }
    }

    public void releaseAll() {
        synchronized (keyRows) {
            Arrays.fill(keyRows, 0);
        }
    }

    public boolean isPressed(Key key) {
        return (keyRows[key.row] & (1 << key.bit)) != 0;
    }

    /**
     * Types keys automatically: every group is pressed together for 4 frames,
     * then all keys are released for 4 frames.
     *
     * @param groups the key groups, e.g. {SHIFT, P} for '"'
     * @param whenDone called (on the emulation thread) after the last group, or null
     */
    public void type(java.util.List<Key[]> groups, Runnable whenDone) {
        script.addAll(groups);
        afterScript = whenDone;
        if (scriptHeld == null) {
            scriptNext = cpu.getTStates();
        }
    }

    /** True while keys are being typed automatically. */
    public boolean isTyping() {
        return scriptHeld != null || !script.isEmpty();
    }

    private void nextScriptStep() {
        if (scriptHeld != null) {
            for (Key k : scriptHeld) {
                release(k);
            }
            scriptHeld = null;
            scriptNext = cpu.getTStates() + 4L * FRAME_TSTATES;
            if (script.isEmpty() && afterScript != null) {
                Runnable r = afterScript;
                afterScript = null;
                r.run();
            }
            return;
        }
        scriptHeld = script.poll();
        if (scriptHeld != null) {
            for (Key k : scriptHeld) {
                press(k);
            }
            scriptNext = cpu.getTStates() + 4L * FRAME_TSTATES;
        }
    }

    /**
     * Loads a .P file the way a user would: types LOAD "" and plays the
     * tape (the keyboard must be in K mode, i.e. waiting for a command).
     */
    public void loadProgram(String name, byte[] program) {
        ZX81Tape t = new ZX81Tape(ZX81Tape.toZX81(name), program);
        type(java.util.List.of(new Key[] {Key.J}, new Key[] {Key.SHIFT, Key.P},
                new Key[] {Key.SHIFT, Key.P}, new Key[] {Key.ENTER}),
                () -> insertTape(t));
    }

    /** Puts a tape into the recorder and presses PLAY. */
    public void insertTape(ZX81Tape t) {
        tape = t;
        t.start(cpu.getTStates());
    }

    /** The tape that is playing, or null. */
    public ZX81Tape getTape() {
        if (tape != null && !tape.isRunning()) {
            tape = null;
        }
        return tape;
    }

    /** Starts recording what SAVE writes. */
    public void startRecording() {
        recorder = new ZX81Tape.Recorder();
    }

    /** The recorder (null if not recording). */
    public ZX81Tape.Recorder getRecorder() {
        return recorder;
    }

    /** Stops recording and returns what was recorded (or null). */
    public ZX81Tape.Recorder stopRecording() {
        ZX81Tape.Recorder r = recorder;
        recorder = null;
        return r;
    }

    /** The level of the tape input (EAR), 0 or 1. */
    public void setTapeInput(int level) {
        tapeInput = level & 1;
    }

    /**
     * Copies the current picture (ARGB, {@value #SCREEN_WIDTH} x
     * {@value #SCREEN_HEIGHT}) into the array.
     */
    public void getScreen(int[] target) {
        synchronized (screen) {
            System.arraycopy(screen, 0, target, 0, screen.length);
        }
    }

    /** Number of pictures produced so far (changes when a new one is ready). */
    public long getFrames() {
        return frames;
    }

    /** True if the last frame had no picture (FAST mode). */
    public boolean hasNoSignal() {
        return noSignal;
    }

    public boolean isNmiEnabled() {
        return nmiEnabled;
    }

    /** Reads a byte of memory (as the CPU sees it). */
    public int peek(int address) {
        return read(address & 0xFFFF);
    }

    /** Writes a byte of RAM. */
    public void poke(int address, int value) {
        write(address & 0xFFFF, value & 0xFF);
    }

    /** Reads a 16-bit system variable or word. */
    public int peek16(int address) {
        return peek(address) | (peek(address + 1) << 8);
    }
}
