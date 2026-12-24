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
package org.jemu.micro.sms;

import java.util.Arrays;

import org.jemu.micro.debug.CpuDebugger;
import org.jemu.micro.z80.Z80;
import org.jemu.micro.z80.Z80Bus;
import org.jemu.micro.z80.tools.Z80View;

/**
 * The Sega Master System: a Z80 at 3.58 MHz (NTSC) or 3.55 MHz (PAL), 8 KB
 * of RAM, the VDP with its 16 KB of video RAM, the SN76489 for sound, two
 * joypads and the pause button - and the game in the cartridge slot.
 * <p>
 * Memory: the cartridge at 0000-BFFF in three 16 KB slots, chosen through
 * the Sega mapper at FFFC-FFFF (FFFD slot 0 - its first KB is always bank
 * 0 -, FFFE slot 1, FFFF slot 2; FFFC bit 3 puts the cartridge's own RAM
 * into slot 2, bit 2 chooses which 16 KB of it). RAM at C000-DFFF and again
 * at E000-FFFF. Codemasters cartridges switch their banks by writes to 0000,
 * 4000 and 8000 instead; JEmu recognises them by their header.
 * <p>
 * Ports, decoded by A7, A6 and A0: 3E/3F memory and I/O control, 7E/7F
 * the V and H counters (read) and the PSG (write), BE/BF VDP data and
 * control/status, DC/DD the joypads (and the reset button). The pause button
 * is wired to the NMI.
 * <p>
 * No BIOS: the game starts at 0000 at once, as on the Master System II
 * without its built-in game. A line is 228 CPU cycles; NTSC has 262 lines
 * (59.92 frames a second), PAL 313 (49.70).
 */
public final class MasterSystem implements Z80Bus {

    public static final int CLOCK_NTSC = 3_579_545;
    public static final int CLOCK_PAL = 3_546_893;
    public static final int CYCLES_PER_LINE = 228;

    /** A joypad button. */
    public enum Button {
        UP, DOWN, LEFT, RIGHT, BUTTON_1, BUTTON_2
    }

    private final Z80 cpu = new Z80(this);
    private final SmsVdp vdp = new SmsVdp();
    private final Sn76489 psg;
    private final boolean pal;
    private final int lines;
    private final int clock;
    private final CpuDebugger debugger = new CpuDebugger(cpu::getPC, cpu::getSP);

    private final byte[] ram = new byte[0x2000];
    private final byte[] cartRam = new byte[0x8000];
    private byte[] rom = new byte[0x4000];
    private int banks = 1;
    private final int[] mapper = new int[4];        // FFFC-FFFF
    private boolean codemasters;
    private boolean cartRamUsed;

    private int ioControl = 0xFF;
    private int pad1 = 0xFF;                         // active low
    private int pad2 = 0xFF;
    private boolean resetButton;

    private int line;
    private int lineCycles;
    private long frames;
    private boolean frameDone;
    private final int[] picture = new int[SmsVdp.WIDTH * SmsVdp.HEIGHT];

    /** A Master System, NTSC or PAL, with no cartridge (the slot reads FF). */
    public MasterSystem(boolean pal) {
        this.pal = pal;
        this.lines = pal ? 313 : 262;
        this.clock = pal ? CLOCK_PAL : CLOCK_NTSC;
        this.psg = new Sn76489(clock);
        Arrays.fill(rom, (byte) 0xFF);
        cpu.setIntData(0xFF);
        debugger.setReturnTest(a -> Z80View.isReturn(this::peek, a));
        reset();
    }

    /**
     * Puts a cartridge in: the ROM (16 KB banks; a 512-byte copier header in
     * front is dropped). Call {@link #reset} afterwards.
     */
    public void insert(byte[] image) {
        byte[] data = image;
        if (data.length % 0x4000 == 512) {
            data = Arrays.copyOfRange(data, 512, data.length);
        }
        if (data.length == 0) {
            throw new IllegalArgumentException("the cartridge is empty");
        }
        int size = Math.max(0x4000, (data.length + 0x3FFF) & ~0x3FFF);
        rom = Arrays.copyOf(data, size);
        if (data.length < size) {
            Arrays.fill(rom, data.length, size, (byte) 0xFF);
        }
        banks = size / 0x4000;
        codemasters = isCodemasters(rom);
        Arrays.fill(cartRam, (byte) 0);
        cartRamUsed = false;
    }

    /** Codemasters header at 7FE0: its checksum and the inverted checksum add up to 0x10000. */
    private static boolean isCodemasters(byte[] r) {
        if (r.length < 0x8000) {
            return false;
        }
        int sum = (r[0x7FE6] & 0xFF) | (r[0x7FE7] & 0xFF) << 8;
        int inverse = (r[0x7FE8] & 0xFF) | (r[0x7FE9] & 0xFF) << 8;
        return sum != 0 && ((sum + inverse) & 0xFFFF) == 0;
    }

    /** The name in the cartridge header ("TMR SEGA" at 7FF0), or null. */
    public String getHeaderRegion() {
        if (rom.length < 0x8000 || !new String(rom, 0x7FF0, 8, java.nio.charset.StandardCharsets.US_ASCII)
                .equals("TMR SEGA")) {
            return null;
        }
        int region = (rom[0x7FFF] >> 4) & 0x0F;
        switch (region) {
            case 3:
                return "SMS Japan";
            case 4:
                return "SMS Export";
            case 5:
                return "Game Gear Japan";
            case 6:
                return "Game Gear Export";
            case 7:
                return "Game Gear International";
            default:
                return "region " + region;
        }
    }

    /**
     * Fills in the checksum of the "TMR SEGA" header at 7FF0 (what the BIOS
     * of a real console checks): the sum of the bytes up to the header, for
     * the size given in the low nibble of 7FFF (8, 16 or 32 KB; larger ROMs
     * add the banks above 32 KB). Returns false if there is no header.
     */
    public static boolean fixChecksum(byte[] image) {
        if (image.length < 0x8000 || !new String(image, 0x7FF0, 8, java.nio.charset.StandardCharsets.US_ASCII)
                .equals("TMR SEGA")) {
            return false;
        }
        int size = image[0x7FFF] & 0x0F;
        int end;
        switch (size) {
            case 0xA:
                end = 0x1FF0;
                break;
            case 0xB:
                end = 0x3FF0;
                break;
            case 0xC:
                end = 0x7FF0;
                break;
            default:
                end = image.length;
                break;
        }
        int sum = 0;
        for (int i = 0; i < end; i++) {
            if (i >= 0x7FF0 && i < 0x8000) {
                continue;                       // not the header itself
            }
            sum += image[i] & 0xFF;
        }
        image[0x7FFA] = (byte) sum;
        image[0x7FFB] = (byte) (sum >> 8);
        return true;
    }

    /** The reset button (and power on): CPU, VDP, PSG and mapper; RAM keeps its content. */
    public final void reset() {
        cpu.reset();
        vdp.reset();
        psg.reset();
        mapper[0] = 0;
        mapper[1] = 0;
        mapper[2] = 1;
        mapper[3] = 2;
        ioControl = 0xFF;
        line = 0;
        lineCycles = 0;
        frameDone = false;
        vdp.line(0);
    }

    /** Power off and on: RAM cleared too. */
    public void powerOn() {
        Arrays.fill(ram, (byte) 0);
        reset();
    }

    public Z80 getCpu() {
        return cpu;
    }

    public SmsVdp getVdp() {
        return vdp;
    }

    public Sn76489 getPsg() {
        return psg;
    }

    public boolean isPal() {
        return pal;
    }

    public int getClock() {
        return clock;
    }

    public int getLinesPerFrame() {
        return lines;
    }

    public long getFrames() {
        return frames;
    }

    public CpuDebugger getDebugger() {
        return debugger;
    }

    /** Has the game used battery RAM in the cartridge? */
    public boolean isCartRamUsed() {
        return cartRamUsed;
    }

    public byte[] getCartRam() {
        return cartRam;
    }

    // ------------------------------------------------------------------
    // memory
    // ------------------------------------------------------------------

    private int bankOffset(int bank) {
        return (bank % banks) * 0x4000;
    }

    @Override
    public int read(int address) {
        address &= 0xFFFF;
        if (address >= 0xC000) {
            return ram[address & 0x1FFF] & 0xFF;
        }
        if (codemasters) {
            return rom[bankOffset(mapper[1 + (address >> 14)]) + (address & 0x3FFF)] & 0xFF;
        }
        if (address < 0x0400) {
            return rom[address] & 0xFF;
        }
        if (address >= 0x8000 && (mapper[0] & 8) != 0) {
            return cartRam[((mapper[0] >> 2) & 1) * 0x4000 + (address & 0x3FFF)] & 0xFF;
        }
        return rom[bankOffset(mapper[1 + (address >> 14)]) + (address & 0x3FFF)] & 0xFF;
    }

    @Override
    public void write(int address, int value) {
        address &= 0xFFFF;
        if (address >= 0xC000) {
            ram[address & 0x1FFF] = (byte) value;
            if (address >= 0xFFFC && !codemasters) {
                mapper[address - 0xFFFC] = value;
            }
            return;
        }
        if (codemasters) {
            if ((address & 0x3FFF) == 0) {
                mapper[1 + (address >> 14)] = value;        // 0000, 4000, 8000 choose the banks
            }
            return;
        }
        if (address >= 0x8000 && (mapper[0] & 8) != 0) {
            cartRam[((mapper[0] >> 2) & 1) * 0x4000 + (address & 0x3FFF)] = (byte) value;
            cartRamUsed = true;
        }
    }

    /** Memory as the CPU sees it, without side effects. */
    public int peek(int address) {
        return read(address);
    }

    /** Writes RAM (C000-FFFF); the cartridge stays as it is. */
    public void poke(int address, int value) {
        address &= 0xFFFF;
        if (address >= 0xC000) {
            ram[address & 0x1FFF] = (byte) value;
        }
    }

    // ------------------------------------------------------------------
    // ports
    // ------------------------------------------------------------------

    @Override
    public int in(int port) {
        port &= 0xFF;
        switch (port & 0xC1) {
            case 0x40:
                return vCounter();
            case 0x41:
                return hCounter();
            case 0x80:
                return vdp.readData();
            case 0x81: {
                int v = vdp.readStatus();
                cpu.setIntLine(vdp.irq());
                return v;
            }
            case 0xC0:
                return pad1;
            case 0xC1:
                return portB();
            default:
                return 0xFF;
        }
    }

    @Override
    public void out(int port, int value) {
        port &= 0xFF;
        switch (port & 0xC1) {
            case 0x01:
                ioControl = value;
                break;
            case 0x40:
            case 0x41:
                psg.write(value);
                break;
            case 0x80:
                vdp.writeData(value);
                break;
            case 0x81:
                vdp.writeControl(value);
                cpu.setIntLine(vdp.irq());             // the interrupt may just have been switched on or off
                break;
            default:
                break;                                  // 3E memory control: no BIOS, nothing to switch
        }
    }

    /**
     * Port DD: pad 2 left, right, buttons, the reset button, and TH of both
     * ports - as outputs (I/O control) they read back what was written, as
     * on an export console (which is how games tell Japan from the rest).
     */
    private int portB() {
        int v = ((pad2 >> 4) & 0x0F) | 0x20 | (resetButton ? 0 : 0x10);   // pad 2 left, right, 1, 2
        boolean thAOut = (ioControl & 0x02) == 0;
        boolean thBOut = (ioControl & 0x08) == 0;
        v |= thAOut ? (ioControl & 0x20) << 1 : 0x40;
        v |= thBOut ? ioControl & 0x80 : 0x80;
        return v;
    }

    /** The V counter: the line, with the jump back in the bottom border. */
    private int vCounter() {
        if (pal) {
            return line <= 0xF2 ? line : line - 0x39;
        }
        return line <= 0xDA ? line : line - 6;
    }

    /** The H counter: where in the line the beam is (pixel / 2). */
    private int hCounter() {
        return Math.min(0xFF, (lineCycles * 342 / CYCLES_PER_LINE) >> 1);
    }

    // ------------------------------------------------------------------
    // the pads
    // ------------------------------------------------------------------

    /** Pad 1 or 2: a button pressed or released. */
    public void setButton(int pad, Button b, boolean pressed) {
        int bit;
        switch (b) {
            case UP:
                bit = 0;
                break;
            case DOWN:
                bit = 1;
                break;
            case LEFT:
                bit = 2;
                break;
            case RIGHT:
                bit = 3;
                break;
            case BUTTON_1:
                bit = 4;
                break;
            default:
                bit = 5;
                break;
        }
        if (pad == 1) {
            pad1 = pressed ? pad1 & ~(1 << bit) : pad1 | (1 << bit);
        } else {
            // port DC bits 6-7 hold pad 2 up/down, port DD the rest
            int p2 = pressed ? padTwo() & ~(1 << bit) : padTwo() | (1 << bit);
            pad1 = (pad1 & 0x3F) | ((p2 & 3) << 6);
            pad2 = (p2 << 2) | 3;
        }
    }

    private int padTwo() {
        return ((pad1 >> 6) & 3) | ((pad2 >> 2) & 0x3C);
    }

    /** All buttons up. */
    public void releaseAll() {
        pad1 = 0xFF;
        pad2 = 0xFF;
        resetButton = false;
    }

    /** The reset button on the console (read by the game; the Master System II has none). */
    public void setResetButton(boolean pressed) {
        resetButton = pressed;
    }

    /** The pause button: an NMI. */
    public void pause() {
        cpu.nmi();
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    /** Runs to the end of the frame (or until the debugger holds the machine). */
    public void runFrame() {
        while (true) {
            if (debugger.check(cpu.getPC())) {
                return;
            }
            step();
            if (frameDone) {
                frameDone = false;
                return;
            }
        }
    }

    /** One instruction (for the debugger too). */
    public void debugStep() {
        step();
        frameDone = false;
    }

    private void step() {
        int t = cpu.runNextOpCode();
        psg.advance(t);
        lineCycles += t;
        while (lineCycles >= CYCLES_PER_LINE) {
            lineCycles -= CYCLES_PER_LINE;
            if (++line >= lines) {
                line = 0;
                frames++;
                System.arraycopy(vdp.getScreen(), 0, picture, 0, picture.length);
                frameDone = true;
            }
            vdp.line(line);
            cpu.setIntLine(vdp.irq());
        }
    }

    /** The last finished picture, 256 x 192 RGB. */
    public int[] getPicture() {
        return picture;
    }

    /** The picture as far as it is drawn now (debugger). */
    public int[] getCurrentScreen() {
        return vdp.getScreen();
    }

    public int getLine() {
        return line;
    }

    /** Takes up to {@code max} sound samples (44.1 kHz). */
    public int readSamples(short[] out, int max) {
        return psg.readSamples(out, max);
    }

    /** VDP, PSG, mapper and pads, for the debugger. */
    public String debugState() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%s, frame %,d, line %d (V counter %02X), cycle %d of %d%n", pal ? "PAL" : "NTSC",
                frames, line, vCounter(), lineCycles, CYCLES_PER_LINE));
        sb.append(vdp.describe()).append('\n');
        sb.append(psg.describe()).append('\n');
        if (codemasters) {
            sb.append(String.format("Codemasters mapper: banks %02X %02X %02X of %d%n", mapper[1], mapper[2],
                    mapper[3], banks));
        } else {
            sb.append(String.format("Sega mapper: FFFC %02X, banks %02X %02X %02X of %d%s%n", mapper[0], mapper[1],
                    mapper[2], mapper[3], banks, (mapper[0] & 8) != 0 ? ", cartridge RAM in slot 2" : ""));
        }
        sb.append(String.format("Pads: DC %02X, DD %02X, I/O control %02X", pad1, portB(), ioControl));
        return sb.toString();
    }
}
