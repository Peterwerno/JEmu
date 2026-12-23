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
package org.jemu.micro.spectrum;

import org.jemu.micro.debug.CpuDebugger;
import org.jemu.micro.z80.Z80;
import org.jemu.micro.z80.tools.Z80View;
import org.jemu.micro.z80.Z80Bus;

/**
 * Sinclair ZX Spectrum 48K: Z80 at 3.5 MHz, 16 KB ROM, 48 KB RAM and the ULA
 * (picture, border, keyboard, beeper, tape input).
 * <p>
 * Timing as on the 48K: 224 T-states per line, 312 lines, 69,888 T-states per
 * frame (50.08 Hz). The ULA holds /INT for 32 T-states at the start of every
 * frame. The top-left pixel of the screen area is drawn at T-state 14,336;
 * the picture is drawn lazily up to the current T-state whenever the border
 * or the screen memory changes, so border stripes and changes in the middle
 * of a frame appear where they belong.
 * <p>
 * Memory contention: while the ULA reads the screen (192 lines, 128 T-states
 * each), accesses to 0x4000-0x7FFF and to ULA ports are delayed by
 * 6,5,4,3,2,1,0,0 T-states. The Z80 core counts T-states per instruction, so
 * the access times within an instruction are estimated (opcode fetches 4,
 * memory and I/O accesses 3 T-states apart); internal cycles are not
 * contended.
 *
 * @author peter
 */
public final class ZXSpectrum implements Z80Bus {

    public static final int CLOCK = 3_500_000;
    public static final int T_PER_LINE = 224;
    public static final int LINES = 312;
    public static final int T_PER_FRAME = T_PER_LINE * LINES;       // 69888
    /** T-state of the top-left pixel of the 256x192 screen area. */
    public static final int FIRST_PIXEL_T = 14336;
    /** Border shown around the screen area, in pixels. */
    public static final int BORDER = 32;
    public static final int SCREEN_WIDTH = 256 + 2 * BORDER;
    public static final int SCREEN_HEIGHT = 192 + 2 * BORDER;
    public static final int SAMPLE_RATE = 44100;

    /** The 16 colours: 0-7 normal, 8-15 bright (black stays black). */
    public static final int[] PALETTE = {
        0x000000, 0x0000D7, 0xD70000, 0xD700D7, 0x00D700, 0x00D7D7, 0xD7D700, 0xD7D7D7,
        0x000000, 0x0000FF, 0xFF0000, 0xFF00FF, 0x00FF00, 0x00FFFF, 0xFFFF00, 0xFFFFFF,
    };

    /** Keys: half-row (0-7, address line A8..A15) and bit (0-4). */
    public enum Key {
        CAPS_SHIFT(0, 0), Z(0, 1), X(0, 2), C(0, 3), V(0, 4),
        A(1, 0), S(1, 1), D(1, 2), F(1, 3), G(1, 4),
        Q(2, 0), W(2, 1), E(2, 2), R(2, 3), T(2, 4),
        K1(3, 0), K2(3, 1), K3(3, 2), K4(3, 3), K5(3, 4),
        K0(4, 0), K9(4, 1), K8(4, 2), K7(4, 3), K6(4, 4),
        P(5, 0), O(5, 1), I(5, 2), U(5, 3), Y(5, 4),
        ENTER(6, 0), L(6, 1), K(6, 2), J(6, 3), H(6, 4),
        SPACE(7, 0), SYMBOL_SHIFT(7, 1), M(7, 2), N(7, 3), B(7, 4);

        public final int row;
        public final int bit;

        Key(int row, int bit) {
            this.row = row;
            this.bit = bit;
        }
    }

    /** Kempston joystick bits (active high on port 0x1F). */
    public static final int JOY_RIGHT = 0x01;
    public static final int JOY_LEFT = 0x02;
    public static final int JOY_DOWN = 0x04;
    public static final int JOY_UP = 0x08;
    public static final int JOY_FIRE = 0x10;

    /** ROM routines the tape traps use. */
    public static final int LD_BYTES = 0x0556;
    public static final int SA_BYTES = 0x04C2;

    private static final byte[] CONTENTION = new byte[T_PER_FRAME + 256];

    static {
        int[] pattern = {6, 5, 4, 3, 2, 1, 0, 0};
        for (int line = 0; line < 192; line++) {
            int start = FIRST_PIXEL_T - 1 + line * T_PER_LINE;
            for (int p = 0; p < 128; p++) {
                CONTENTION[start + p] = (byte) pattern[p & 7];
            }
        }
    }

    private final Z80 cpu = new Z80(this);
    private final CpuDebugger debugger = new CpuDebugger(cpu::getPC, cpu::getSP);

    {
        debugger.setReturnTest(a -> Z80View.isReturn(this::peek, a));
    }
    private final byte[] memory = new byte[0x10000];
    private final int[] keyRows = new int[8];
    private final int[] screen = new int[SCREEN_WIDTH * SCREEN_HEIGHT];
    private final int[] picture = new int[SCREEN_WIDTH * SCREEN_HEIGHT];
    private final short[] sound = new short[65536];

    private int frameT;
    private long frames;
    private int border;
    private int earOut;
    private int micOut;
    private int kempston;
    private boolean kempstonEnabled = true;

    // T-state bookkeeping inside one instruction
    private int accessT;
    private int contention;

    // lazy picture
    private int renderT;
    private boolean flashInverted;

    // sound: box filter from the level per T-state down to SAMPLE_RATE
    private int soundT;
    private double soundAcc;
    private double soundPhase;
    private static final double T_PER_SAMPLE = (double) CLOCK / SAMPLE_RATE;
    private double hpIn;
    private double hpOut;
    private int soundWrite;
    private int soundRead;

    private final SpectrumTape tape = new SpectrumTape();
    private boolean fastLoad = true;
    /** Blocks written by SAVE (the ROM's SA-BYTES), in .tap form. */
    private final java.util.List<byte[]> saved = new java.util.ArrayList<>();
    private Runnable saveListener;

    public ZXSpectrum(byte[] rom) {
        if (rom.length != 0x4000) {
            throw new IllegalArgumentException("the 48K ROM has 16384 bytes, not " + rom.length);
        }
        System.arraycopy(rom, 0, memory, 0, 0x4000);
        reset();
    }

    /** The 48K ROM from the class path (Amstrad allows its distribution with emulators). */
    public static byte[] standardRom() {
        try (java.io.InputStream in = ZXSpectrum.class.getResourceAsStream("/zxspectrum/spectrum48.bin")) {
            return in == null ? null : in.readAllBytes();
        } catch (java.io.IOException ex) {
            return null;
        }
    }

    /** Power on: RAM cleared, CPU reset. */
    public void reset() {
        java.util.Arrays.fill(memory, 0x4000, 0x10000, (byte) 0);
        cpu.reset();
        frameT = 0;
        renderT = 0;
        border = 7;
        earOut = 0;
        micOut = 0;
        java.util.Arrays.fill(keyRows, 0);
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    /** Runs one frame (69,888 T-states). */
    public void runFrame() {
        while (frameT < T_PER_FRAME) {
            if (debugger.check(cpu.getPC())) {
                return;                             // held by the debugger
            }
            step();
        }
        endFrame();
    }

    public CpuDebugger getDebugger() {
        return debugger;
    }

    /**
     * One instruction for the debugger (also while it holds the machine);
     * the picture shows what is drawn so far.
     */
    public void debugStep() {
        step();
        if (frameT >= T_PER_FRAME) {
            endFrame();
        } else {
            renderTo(frameT);
            System.arraycopy(screen, 0, picture, 0, screen.length);
        }
    }

    /** The ULA and the tape, for the debugger. */
    public String debugState() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("Frame %,d, T-state %d of %d (line %d)%n", frames, frameT, T_PER_FRAME,
                frameT / T_PER_LINE));
        sb.append(String.format("Border %d, INT line %s%n", border, frameT < 32 ? "active" : "inactive"));
        sb.append("Tape: ").append(tape.getBlocks().isEmpty() ? "none"
                : (tape.getPosition() + "/" + tape.getBlocks().size() + (tape.isPlaying() ? " playing" : "")))
                .append(fastLoad ? " (fast load)" : "").append('\n');
        sb.append("Keyboard rows:");
        for (int r = 0; r < 8; r++) {
            sb.append(String.format(" %02X", keyRows[r]));
        }
        sb.append('\n');
        return sb.toString();
    }

    /** One instruction (or an accepted interrupt), with the tape traps. */
    public void step() {
        cpu.setIntLine(frameT < 32);
        int pc = cpu.getPC();
        if (pc == LD_BYTES && fastLoad && tape.atBlockStart() && tape.hasNext()) {
            trapLoad();
            return;
        }
        if (pc == LD_BYTES && !fastLoad && tape.hasNext() && !tape.isPlaying()) {
            tape.play();
        }
        if (pc == SA_BYTES) {
            trapSave();
            return;
        }
        accessT = frameT;
        contention = 0;
        int t = cpu.runNextOpCode() + contention;
        frameT += t;
        advanceTape(t);
    }

    private void advanceTape(int t) {
        if (tape.isPlaying()) {
            int before = tape.level();
            tape.advance(t);
            if (tape.level() != before) {
                soundTo(frameT);
            }
        }
    }

    private void endFrame() {
        renderTo(T_PER_FRAME);
        soundTo(T_PER_FRAME);
        System.arraycopy(screen, 0, picture, 0, screen.length);
        frameT -= T_PER_FRAME;
        soundT -= T_PER_FRAME;
        renderT = 0;
        frames++;
        if ((frames & 15) == 0) {
            flashInverted = !flashInverted;
        }
    }

    // ------------------------------------------------------------------
    // the bus
    // ------------------------------------------------------------------

    private int now() {
        return accessT + contention;
    }

    private void contend(int address) {
        if ((address & 0xC000) == 0x4000) {
            int t = now();
            if (t >= 0 && t < CONTENTION.length) {
                contention += CONTENTION[t];
            }
        }
    }

    private void contendAt() {
        int t = now();
        if (t >= 0 && t < CONTENTION.length) {
            contention += CONTENTION[t];
        }
    }

    @Override
    public int fetchOpcode(int address) {
        contend(address);
        accessT += 4;
        return memory[address] & 0xFF;
    }

    @Override
    public int read(int address) {
        contend(address);
        accessT += 3;
        return memory[address] & 0xFF;
    }

    @Override
    public void write(int address, int value) {
        contend(address);
        if (address >= 0x4000) {
            if (address < 0x5B00) {
                renderTo(now());
            }
            memory[address] = (byte) value;
        }
        accessT += 3;
    }

    /** I/O contention: high byte in 0x40-0x7F and/or an even (ULA) port. */
    private void contendIo(int port) {
        boolean high = (port & 0xC000) == 0x4000;
        boolean ula = (port & 1) == 0;
        if (high) {
            if (ula) {
                contendAt();
                accessT += 1;
                contendAt();
                accessT += 3;
            } else {
                for (int i = 0; i < 4; i++) {
                    contendAt();
                    accessT += 1;
                }
            }
        } else if (ula) {
            accessT += 1;
            contendAt();
            accessT += 3;
        } else {
            accessT += 4;
        }
    }

    @Override
    public int in(int port) {
        contendIo(port);
        if ((port & 1) == 0) {
            int v = 0xBF;
            int high = port >> 8;
            for (int r = 0; r < 8; r++) {
                if ((high & (1 << r)) == 0) {
                    v &= ~keyRows[r];
                }
            }
            int ear = tape.isPlaying() ? tape.level() : earOut;
            return v | (ear << 6);
        }
        if (kempstonEnabled && (port & 0xE0) == 0) {
            return kempston;
        }
        return floatingBus(now());
    }

    @Override
    public void out(int port, int value) {
        contendIo(port);
        if ((port & 1) == 0) {
            int t = now();
            if ((value & 7) != border) {
                renderTo(t);
                border = value & 7;
            }
            int ear = (value >> 4) & 1;
            int mic = (value >> 3) & 1;
            if (ear != earOut || mic != micOut) {
                soundTo(t);
                earOut = ear;
                micOut = mic;
            }
        }
    }

    /** What the ULA is reading at this moment (0xFF in the border). */
    private int floatingBus(int t) {
        int rel = t - FIRST_PIXEL_T;
        if (rel < 0) {
            return 0xFF;
        }
        int line = rel / T_PER_LINE;
        int p = rel % T_PER_LINE;
        if (line >= 192 || p >= 128) {
            return 0xFF;
        }
        int col = (p >> 3) * 2 + ((p >> 1) & 1);
        switch (p & 7) {
            case 0: case 2:
                return memory[pixelAddress(line, col)] & 0xFF;
            case 1: case 3:
                return memory[0x5800 + (line >> 3) * 32 + col] & 0xFF;
            default:
                return 0xFF;
        }
    }

    private static int pixelAddress(int y, int col) {
        return 0x4000 | ((y & 0xC0) << 5) | ((y & 7) << 8) | ((y & 0x38) << 2) | col;
    }

    // ------------------------------------------------------------------
    // picture
    // ------------------------------------------------------------------

    /** T-state of the top-left visible pixel (border included). */
    private static final int VISIBLE_T0 = FIRST_PIXEL_T - BORDER * T_PER_LINE - BORDER / 2;
    private static final int VISIBLE_T_PER_LINE = SCREEN_WIDTH / 2;

    /** Draws the picture up to (not including) T-state t, two pixels per T-state. */
    private void renderTo(int t) {
        if (t > T_PER_FRAME) {
            t = T_PER_FRAME;
        }
        while (renderT < t) {
            int rel = renderT - VISIBLE_T0;
            if (rel < 0) {
                renderT = Math.min(t, VISIBLE_T0);
                continue;
            }
            int y = rel / T_PER_LINE;
            int p = rel % T_PER_LINE;
            if (y >= SCREEN_HEIGHT) {
                renderT = t;
                break;
            }
            if (p >= VISIBLE_T_PER_LINE) {
                renderT += Math.min(T_PER_LINE - p, t - renderT);
                continue;
            }
            int end = Math.min(VISIBLE_T_PER_LINE, p + (t - renderT));
            drawLine(y, p, end);
            renderT += end - p;
        }
    }

    private void drawLine(int y, int from, int to) {
        int base = y * SCREEN_WIDTH;
        int sy = y - BORDER;
        int borderColour = PALETTE[border];
        for (int q = from; q < to; q++) {
            int x = q * 2;
            int sx = x - BORDER;
            if (sy < 0 || sy >= 192 || sx < 0 || sx >= 256) {
                screen[base + x] = borderColour;
                screen[base + x + 1] = borderColour;
            } else {
                int col = sx >> 3;
                int bits = memory[pixelAddress(sy, col)] & 0xFF;
                int attr = memory[0x5800 + (sy >> 3) * 32 + col] & 0xFF;
                int bright = (attr & 0x40) >> 3;
                int ink = PALETTE[(attr & 7) | bright];
                int paper = PALETTE[((attr >> 3) & 7) | bright];
                if ((attr & 0x80) != 0 && flashInverted) {
                    int tmp = ink;
                    ink = paper;
                    paper = tmp;
                }
                int bit = 7 - (sx & 7);
                screen[base + x] = ((bits >> bit) & 1) != 0 ? ink : paper;
                screen[base + x + 1] = ((bits >> (bit - 1)) & 1) != 0 ? ink : paper;
            }
        }
    }

    /** The last complete picture, SCREEN_WIDTH x SCREEN_HEIGHT RGB values. */
    public int[] getPicture() {
        return picture;
    }

    // ------------------------------------------------------------------
    // sound
    // ------------------------------------------------------------------

    private double level() {
        double v = earOut * 0.8 + micOut * 0.1;
        if (tape.isPlaying()) {
            v += tape.level() * 0.25;
        }
        return v;
    }

    /** Integrates the current level up to T-state t into samples. */
    private void soundTo(int t) {
        if (t <= soundT) {
            return;
        }
        double lv = level();
        double dt = t - soundT;
        while (soundPhase + dt >= T_PER_SAMPLE) {
            double part = T_PER_SAMPLE - soundPhase;
            soundAcc += lv * part;
            dt -= part;
            double x = soundAcc / T_PER_SAMPLE;
            // remove the DC part: the beeper's idle level is not silence
            hpOut = x - hpIn + 0.995 * hpOut;
            hpIn = x;
            sound[soundWrite & 0xFFFF] = (short) Math.max(-32767, Math.min(32767, hpOut * 12000));
            soundWrite++;
            soundAcc = 0;
            soundPhase = 0;
        }
        soundAcc += lv * dt;
        soundPhase += dt;
        soundT = t;
    }

    /** Takes up to max samples produced since the last call. */
    public int readSamples(short[] out, int max) {
        int n = Math.min(max, soundWrite - soundRead);
        if (soundWrite - soundRead > 65536) {
            soundRead = soundWrite - 65536;
            n = Math.min(max, 65536);
        }
        for (int i = 0; i < n; i++) {
            out[i] = sound[(soundRead + i) & 0xFFFF];
        }
        soundRead += n;
        return n;
    }

    // ------------------------------------------------------------------
    // tape traps
    // ------------------------------------------------------------------

    /**
     * LD-BYTES: A = flag, IX = address, DE = length, carry = LOAD (else
     * VERIFY). Takes the next tape block at once and returns to the caller
     * with carry set when it fits, as the ROM would after loading it.
     */
    private void trapLoad() {
        byte[] block = tape.takeBlock();
        int flagWanted = cpu.getA();
        boolean load = (cpu.getF() & Z80.FLAG_C) != 0;
        int ix = cpu.getIX();
        int de = cpu.getDE();
        boolean ok = false;
        if (block.length > 0 && (block[0] & 0xFF) == flagWanted) {
            int parity = 0;
            for (byte b : block) {
                parity ^= b & 0xFF;
            }
            int data = block.length - 2;
            int n = Math.max(0, Math.min(de, data));
            boolean same = true;
            for (int i = 0; i < n; i++) {
                int a = (ix + i) & 0xFFFF;
                int v = block[1 + i] & 0xFF;
                if (load) {
                    if (a >= 0x4000) {
                        memory[a] = (byte) v;
                    }
                } else if ((memory[a] & 0xFF) != v) {
                    same = false;
                }
            }
            ix += n;
            de -= n;
            ok = data == n && de == 0 && parity == 0 && same;
        }
        cpu.setIX(ix & 0xFFFF);
        cpu.setDE(de & 0xFFFF);
        int f = cpu.getF() & ~Z80.FLAG_C;
        cpu.setF(ok ? f | Z80.FLAG_C : f);
        returnFromRom();
    }

    /** SA-BYTES: A = flag, IX = address, DE = length - writes a .tap block. */
    private void trapSave() {
        int flag = cpu.getA();
        int ix = cpu.getIX();
        int de = cpu.getDE();
        byte[] block = new byte[de + 2];
        block[0] = (byte) flag;
        int parity = flag;
        for (int i = 0; i < de; i++) {
            int v = memory[(ix + i) & 0xFFFF] & 0xFF;
            block[1 + i] = (byte) v;
            parity ^= v;
        }
        block[de + 1] = (byte) parity;
        saved.add(block);
        cpu.setIX((ix + de) & 0xFFFF);
        cpu.setDE(0);
        cpu.setF(cpu.getF() | Z80.FLAG_C);
        returnFromRom();
        if (saveListener != null) {
            saveListener.run();
        }
    }

    /** RET, and EI as the ROM's SA/LD-RET does; the routine took about a frame. */
    private void returnFromRom() {
        int sp = cpu.getSP();
        int pc = (memory[sp] & 0xFF) | (memory[(sp + 1) & 0xFFFF] & 0xFF) << 8;
        cpu.setSP((sp + 2) & 0xFFFF);
        cpu.setPC(pc);
        cpu.setIFF1(true);
        cpu.setIFF2(true);
        frameT += 100;
    }

    // ------------------------------------------------------------------
    // access for the viewer, the snapshots and the tests
    // ------------------------------------------------------------------

    public Z80 getCpu() {
        return cpu;
    }

    public SpectrumTape getTape() {
        return tape;
    }

    /** Fast loading: the ROM loader takes whole tape blocks at once (default). */
    public void setFastLoad(boolean fast) {
        this.fastLoad = fast;
    }

    public boolean isFastLoad() {
        return fastLoad;
    }

    /** Blocks saved with SAVE since the last {@link #clearSaved()}, in .tap form. */
    public java.util.List<byte[]> getSaved() {
        return saved;
    }

    public void clearSaved() {
        saved.clear();
    }

    public void setSaveListener(Runnable r) {
        this.saveListener = r;
    }

    public int peek(int address) {
        return memory[address & 0xFFFF] & 0xFF;
    }

    /** Writes memory directly (ROM included only if rom is true). */
    public void poke(int address, int value) {
        if ((address & 0xFFFF) >= 0x4000) {
            memory[address & 0xFFFF] = (byte) value;
        }
    }

    public int getBorder() {
        return border;
    }

    public void setBorder(int colour) {
        border = colour & 7;
    }

    public long getFrames() {
        return frames;
    }

    public int getFrameT() {
        return frameT;
    }

    /** Moves to a T-state of the current frame (tests, snapshots). */
    public void setFrameT(int t) {
        frameT = t;
        renderT = Math.min(renderT, t);
        soundT = Math.min(soundT, t);
    }

    public void press(Key k) {
        keyRows[k.row] |= 1 << k.bit;
    }

    public void release(Key k) {
        keyRows[k.row] &= ~(1 << k.bit);
    }

    public boolean isPressed(Key k) {
        return (keyRows[k.row] & (1 << k.bit)) != 0;
    }

    public void releaseAll() {
        java.util.Arrays.fill(keyRows, 0);
    }

    /** Kempston joystick: JOY_* bits, 1 = pressed. */
    public void setKempston(int bits) {
        this.kempston = bits & 0x1F;
    }

    public void setKempstonEnabled(boolean on) {
        this.kempstonEnabled = on;
    }

    /** The text on the screen, read with the ROM's character set (unknown characters as '?'). */
    public String getScreenText() {
        StringBuilder sb = new StringBuilder();
        for (int row = 0; row < 24; row++) {
            for (int col = 0; col < 32; col++) {
                sb.append(charAt(row, col));
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private char charAt(int row, int col) {
        int[] cell = new int[8];
        for (int i = 0; i < 8; i++) {
            cell[i] = memory[pixelAddress(row * 8 + i, col)] & 0xFF;
        }
        for (int inv = 0; inv < 2; inv++) {
            for (int ch = 32; ch < 128; ch++) {
                boolean match = true;
                for (int i = 0; i < 8 && match; i++) {
                    int g = memory[0x3D00 + (ch - 32) * 8 + i] & 0xFF;
                    match = (inv == 0 ? g : g ^ 0xFF) == cell[i];
                }
                if (match) {
                    return ch == 0x60 ? '£' : ch == 0x7F ? '©' : (char) ch;
                }
            }
        }
        return '?';
    }
}
