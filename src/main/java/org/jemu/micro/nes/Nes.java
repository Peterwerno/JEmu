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
package org.jemu.micro.nes;

import java.util.Arrays;

import org.jemu.micro.mos6502.M6502Bus;
import org.jemu.micro.mos6502.M6502Debugger;
import org.jemu.micro.mos6502.MOS6502;

/**
 * The Nintendo Entertainment System: the Ricoh 2A03 (a 6502 without the
 * decimal mode, with the APU on the chip), 2 KB of RAM, the 2C02 picture
 * processor and the cartridge. Every bus cycle of the CPU advances the PPU
 * by three dots (3.2 on PAL consoles) and the APU by one cycle; sprite DMA
 * and the DMC's sample fetches stop the CPU as on the console.
 */
public final class Nes implements M6502Bus {

    public static final int CLOCK_NTSC = 1_789_773;
    public static final int CLOCK_PAL = 1_662_607;

    /** The joypad's buttons, in the order the console reads them. */
    public enum Button {
        A, B, SELECT, START, UP, DOWN, LEFT, RIGHT
    }

    private final boolean pal;
    private final MOS6502 cpu = new MOS6502(this);
    private final NesPpu ppu = new NesPpu();
    private final NesApu apu;
    private final M6502Debugger debugger = new M6502Debugger(cpu);
    private final byte[] ram = new byte[0x800];
    private Cartridge cartridge;
    private Mapper mapper;

    private long cycles;
    private int openBus;
    private int ppuFraction;
    private boolean nmiPrevious;
    private boolean nmiSeen;
    private boolean irqPrevious;
    private int stall;
    private final int[] buttons = new int[2];
    private final int[] shift = new int[2];
    private boolean strobe;
    private long frames;
    private final int[] picture = new int[NesPpu.WIDTH * NesPpu.HEIGHT];

    /** An NES (NTSC or PAL) with no cartridge. */
    public Nes(boolean pal) {
        this.pal = pal;
        cpu.setDecimalEnabled(false);
        cpu.setLxaMagic(0xFF);
        apu = new NesApu(pal ? CLOCK_PAL : CLOCK_NTSC, pal);
        apu.setDmcMemory(this::readMemory, () -> stall += 4);
        ppu.setLines(pal ? 312 : 262);
        insert(null);
    }

    /** Puts a cartridge in (null = none) and switches on. */
    public void insert(Cartridge cart) {
        cartridge = cart;
        mapper = cart != null ? cart.getMapper() : new EmptySlot();
        ppu.setMapper(mapper);
        powerOn();
    }

    public void powerOn() {
        Arrays.fill(ram, (byte) 0);
        ppu.reset();
        apu.reset(true);
        mapper.reset();
        cpu.setS(0);
        cpu.setP(0x04);
        reset();
    }

    /** The reset button. */
    public void reset() {
        ppu.reset();
        apu.reset(false);
        mapper.reset();
        stall = 0;
        cpu.reset();
    }

    // ------------------------------------------------------------------
    // the bus
    // ------------------------------------------------------------------

    /** The first part of a CPU cycle: the PPU dots before the bus access. */
    private void begin() {
        cycles++;
        int dots = 3;
        if (pal) {
            ppuFraction++;
            if (ppuFraction == 5) {
                ppuFraction = 0;
                dots = 4;                               // 3.2 dots per cycle on PAL
            }
        }
        for (int i = 1; i < dots; i++) {
            ppu.tick();
        }
    }

    /**
     * The rest of the cycle: the last dot, the APU, and the interrupt lines.
     * The 6502 looks at its interrupt inputs before the last cycle of an
     * instruction; an edge seen at the end of a cycle reaches the CPU one
     * cycle later, so one in the last cycle waits for the next instruction.
     */
    private void end() {
        ppu.tick();
        apu.tick();
        if (nmiSeen) {
            nmiSeen = false;
            cpu.nmi();
        }
        boolean nmi = ppu.nmiLine();
        if (nmi && !nmiPrevious) {
            nmiSeen = true;
        }
        nmiPrevious = nmi;
        cpu.setIrqLine(irqPrevious);
        irqPrevious = apu.irq() || mapper.irq();
    }

    private void cycle() {
        begin();
        end();
    }

    @Override
    public int read(int address) {
        while (stall > 0) {
            stall--;
            cycle();                                    // the DMC takes the bus
        }
        begin();
        int value = readMemory(address);
        openBus = value;
        end();
        return value;
    }

    @Override
    public void write(int address, int value) {
        begin();
        openBus = value;
        if (address < 0x2000) {
            ram[address & 0x7FF] = (byte) value;
        } else if (address < 0x4000) {
            ppu.writeRegister(address, value);
        } else if (address == 0x4016) {
            strobe = (value & 1) != 0;
            if (strobe) {
                shift[0] = buttons[0];
                shift[1] = buttons[1];
            }
        } else if (address < 0x4018 && address != 0x4014) {
            apu.write(address, value);
        } else if (address >= 0x4020) {
            if (mapper instanceof Mappers.Mmc1 m) {
                m.setCycle(cycles);
            }
            mapper.cpuWrite(address, value);
        }
        end();
        if (address == 0x4014) {
            spriteDma(value);
        }
    }

    /** $4014: 256 bytes of a page into the sprite memory; the CPU waits 513 or 514 cycles. */
    private void spriteDma(int page) {
        if ((cycles & 1) != 0) {
            cycle();
        }
        cycle();
        for (int i = 0; i < 256; i++) {
            cycle();
            int value = readMemory(page << 8 | i);
            cycle();
            ppu.writeOam(value);
        }
    }

    /** A read without the clock (DMA, DMC). */
    private int readMemory(int address) {
        if (address < 0x2000) {
            return ram[address & 0x7FF] & 0xFF;
        }
        if (address < 0x4000) {
            return ppu.readRegister(address);
        }
        if (address == 0x4015) {
            return apu.readStatus() | (openBus & 0x20);
        }
        if (address == 0x4016 || address == 0x4017) {
            int pad = address & 1;
            int bit;
            if (strobe) {
                bit = buttons[pad] & 1;
            } else {
                bit = shift[pad] & 1;
                shift[pad] = (shift[pad] >> 1) | 0x80;  // after eight reads: 1
            }
            return (openBus & 0xE0) | bit;
        }
        if (address < 0x4020) {
            return openBus;
        }
        int value = mapper.cpuRead(address);
        return value < 0 ? openBus : value;
    }

    // ------------------------------------------------------------------
    // joypads
    // ------------------------------------------------------------------

    /** Presses or releases a button on joypad 1 or 2. */
    public void setButton(int pad, Button button, boolean pressed) {
        int bit = 1 << button.ordinal();
        if (pressed) {
            buttons[pad - 1] |= bit;
        } else {
            buttons[pad - 1] &= ~bit;
        }
    }

    public void releaseAll() {
        buttons[0] = 0;
        buttons[1] = 0;
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    /** Runs to the start of the next vertical blank (or until the debugger holds the machine). */
    public void runFrame() {
        while (true) {
            if (debugger.check(cpu.getPC())) {
                return;
            }
            cpu.runNextOpCode();
            if (ppu.takeFrameDone()) {
                frames++;
                System.arraycopy(ppu.getScreen(), 0, picture, 0, picture.length);
                return;
            }
        }
    }

    /** One instruction (debugger). */
    public void debugStep() {
        cpu.runNextOpCode();
        if (ppu.takeFrameDone()) {
            frames++;
            System.arraycopy(ppu.getScreen(), 0, picture, 0, picture.length);
        }
    }

    /** Runs at least the given number of CPU cycles (tests). */
    public void runCycles(long n) {
        long end = cycles + n;
        while (cycles < end) {
            cpu.runNextOpCode();
            if (ppu.takeFrameDone()) {
                frames++;
                System.arraycopy(ppu.getScreen(), 0, picture, 0, picture.length);
            }
        }
    }

    // ------------------------------------------------------------------
    // for the window, the debugger and the tests
    // ------------------------------------------------------------------

    public MOS6502 getCpu() {
        return cpu;
    }

    public NesPpu getPpu() {
        return ppu;
    }

    public NesApu getApu() {
        return apu;
    }

    public Mapper getMapper() {
        return mapper;
    }

    public Cartridge getCartridge() {
        return cartridge;
    }

    public M6502Debugger getDebugger() {
        return debugger;
    }

    public boolean isPal() {
        return pal;
    }

    public int getClock() {
        return pal ? CLOCK_PAL : CLOCK_NTSC;
    }

    /** Frames per second (60.1 or 50.0). */
    public double getFrameRate() {
        return pal ? CLOCK_PAL / (312 * 341 / 3.2) : CLOCK_NTSC / (262 * 341 / 3.0 - 0.5 / 3);
    }

    public long getCycles() {
        return cycles;
    }

    public long getFrames() {
        return frames;
    }

    /** The last finished picture, 256 x 240 RGB. */
    public int[] getPicture() {
        return picture;
    }

    /** The picture as far as it is drawn now (debugger). */
    public int[] getCurrentScreen() {
        return ppu.getScreen();
    }

    public int readSamples(short[] out, int max) {
        return apu.readSamples(out, max);
    }

    /** Memory without side effects (debugger). */
    public int peek(int address) {
        address &= 0xFFFF;
        if (address < 0x2000) {
            return ram[address & 0x7FF] & 0xFF;
        }
        if (address < 0x4000) {
            return (address & 7) == 2 ? ppu.peekStatus() : openBus;
        }
        if (address == 0x4015) {
            return apu.peekStatus();
        }
        if (address < 0x4020) {
            return openBus;
        }
        int value = mapper.cpuRead(address);
        return value < 0 ? openBus : value;
    }

    /** RAM and the cartridge's RAM at 6000-7FFF (debugger). */
    public void poke(int address, int value) {
        address &= 0xFFFF;
        if (address < 0x2000) {
            ram[address & 0x7FF] = (byte) value;
        } else if (address >= 0x6000 && address < 0x8000) {
            mapper.getPrgRam()[address & 0x1FFF] = (byte) value;
        }
    }

    /** The chips as text (debugger). */
    public String debugState() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%s, frame %,d, cycle %,d%n", pal ? "PAL" : "NTSC", frames, cycles));
        sb.append(ppu.describe()).append('\n');
        sb.append(apu.describe()).append('\n');
        sb.append(cartridge == null ? "no cartridge" : mapper.describe()).append('\n');
        sb.append(String.format("Joypads: %02X %02X%s", buttons[0], buttons[1], strobe ? " (strobe)" : ""));
        return sb.toString();
    }

    /** The empty slot: open bus everywhere, the pattern tables read 0. */
    private static final class EmptySlot extends Mapper {
        EmptySlot() {
            super(new byte[0x4000], new byte[0], Mapper.HORIZONTAL);
        }

        @Override
        public int number() {
            return -1;
        }

        @Override
        public String name() {
            return "none";
        }

        @Override
        public int cpuRead(int address) {
            return -1;
        }

        @Override
        protected int prgOffset(int address) {
            return 0;
        }
    }
}
