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
package org.jemu.micro.vectrex;

import org.jemu.micro.ay.AY38912;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

import org.jemu.micro.debug.CpuDebugger;
import org.jemu.micro.m6809.M6809;
import org.jemu.micro.m6809.M6809Bus;
import org.jemu.micro.m6809.tools.M6809View;
import org.jemu.micro.via.VIA6522;

/**
 * The GCE / Milton Bradley Vectrex (1982): a 6809 at 1.5 MHz, 1 KB of RAM,
 * 8 KB of system ROM (with the game Mine Storm), a 6522 VIA, an AY-3-8912
 * sound chip and the analog vector display.
 * <p>
 * Memory: cartridge $0000-$7FFF, RAM $C800-$CFFF (1 KB, mirrored), VIA
 * $D000-$D7FF (16 registers, mirrored), system ROM $E000-$FFFF.
 * <p>
 * The display is built the way the hardware does it: port A of the VIA feeds
 * a DAC. Its output goes straight to the X integrator, and through an analog
 * multiplexer (PB1, PB2, enabled by PB0 low) into sample-and-hold circuits
 * for the Y integrator, the zero reference ("offset"), the brightness (Z) and
 * the sound. While /RAMP (PB7, usually timer 1) is low the integrators move
 * the beam, /ZERO (CA2) pulls it back to the centre, /BLANK (CB2, often the
 * shift register) switches it on. All of this runs cycle by cycle; the beam's
 * path is recorded as {@link Segment}s for the screen.
 * <p>
 * The PSG hangs on port A too (BDIR = PB4, BC1 = PB3); its I/O port reads the
 * buttons. The four potentiometers of the joysticks are compared with the DAC
 * by a comparator on PB5, selected by the same multiplexer lines.
 */
public class Vectrex implements M6809Bus {

    public static final int CLOCK = 1_500_000;
    /** Beam coordinates of the edges of the screen: x -16500..16500, y -20500..20500. */
    public static final int HALF_WIDTH = 16500;
    public static final int HALF_HEIGHT = 20500;

    /** A piece of the beam's path: from, to, brightness (0..1 per cycle), cycles it took, when it ended. */
    public record Segment(float x0, float y0, float x1, float y1, float brightness, int cycles, long time) {
    }

    private final int[] rom = new int[0x2000];
    private final int[] ram = new int[0x400];
    private int[] cart = new int[0];
    private final M6809 cpu;
    private final VIA6522 via = new VIA6522();
    private final AY38912 psg = new AY38912(CLOCK);
    private final CpuDebugger debugger;
    private long cycles;

    // analog part
    private double beamX;
    private double beamY;
    private int yHold;
    private int offset;
    private int zHold;
    private int soundHold;
    private final int[] pots = new int[4];
    private int buttons = 0xFF;
    private int psgLatch;
    private int psgMode;

    // the beam's path
    private static final int SEGMENTS = 1 << 15;
    private final Segment[] segments = new Segment[SEGMENTS];
    private int segWrite;
    private boolean drawing;
    private double segX0;
    private double segY0;
    private double segDx;
    private double segDy;
    private int segZ;
    private int segCycles;

    public Vectrex(InputStream systemRom) throws IOException {
        byte[] data = systemRom.readAllBytes();
        if (data.length != 0x2000) {
            throw new IOException("the Vectrex system ROM has 8192 bytes, this one " + data.length);
        }
        for (int i = 0; i < data.length; i++) {
            rom[i] = data[i] & 0xFF;
        }
        cpu = new M6809(this);
        debugger = new CpuDebugger(cpu::getPC, cpu::getS);
        debugger.setReturnTest(a -> M6809View.isReturn(this::peek, a));
        reset();
    }

    /** Power on / RESET button: RAM keeps its contents (the BIOS knows a warm start). */
    public synchronized void reset() {
        via.reset();
        psg.reset();
        beamX = beamY = 0;
        drawing = false;
        cpu.reset();
    }

    /** Switches off and on: RAM cleared. */
    public synchronized void powerOn() {
        Arrays.fill(ram, 0);
        reset();
    }

    /** Inserts a cartridge (its ROM from $0000); null or empty = none. */
    public synchronized void setCartridge(byte[] image) {
        if (image == null) {
            cart = new int[0];
            return;
        }
        int n = Math.min(image.length, 0x8000);
        cart = new int[n];
        for (int i = 0; i < n; i++) {
            cart[i] = image[i] & 0xFF;
        }
    }

    public boolean hasCartridge() {
        return cart.length > 0;
    }

    // ------------------------------------------------------------------
    // bus
    // ------------------------------------------------------------------

    @Override
    public int read(int address) {
        tick();
        if (address >= 0xD000 && address < 0xE000) {
            if ((address & 0x0F) == 0x1 || (address & 0x0F) == 0xF) {
                via.setInputA(psgMode == 1 ? psg.read(psgLatch) : 0xFF);
            }
            int v = via.read(address);
            if (address >= 0xD800) {
                v &= ram[address & 0x3FF];
            }
            return v;
        }
        return memory(address);
    }

    /** Memory as the CPU sees it, without the VIA's side effects. */
    private int memory(int address) {
        if (address < 0x8000) {
            return address < cart.length ? cart[address] : 0xFF;
        }
        if (address >= 0xE000) {
            return rom[address - 0xE000];
        }
        if (address >= 0xC800 && address < 0xD000) {
            return ram[address & 0x3FF];
        }
        return 0xFF;
    }

    @Override
    public void write(int address, int value) {
        tick();
        if (address >= 0xC800 && address < 0xD000 || address >= 0xD800 && address < 0xE000) {
            ram[address & 0x3FF] = value;
        }
        if (address >= 0xD000 && address < 0xE000) {
            via.write(address, value);
            psgBus();
        }
    }

    @Override
    public void idle() {
        tick();
    }

    /** What the CPU would read at address, without side effects. */
    public synchronized int peek(int address) {
        address &= 0xFFFF;
        if (address >= 0xD000 && address < 0xD800) {
            return via.peek(address);
        }
        return memory(address);
    }

    /** Writes RAM (or cartridge ROM, for the debugger). */
    public synchronized void poke(int address, int value) {
        address &= 0xFFFF;
        if (address < cart.length) {
            cart[address] = value & 0xFF;
        } else if (address >= 0xC800 && address < 0xD000) {
            ram[address & 0x3FF] = value & 0xFF;
        } else if (address >= 0xD000 && address < 0xD800) {
            via.write(address, value);
        }
    }

    /** The PSG's control lines BDIR (PB4) and BC1 (PB3): latch address, write, read. */
    private void psgBus() {
        int pb = via.portB();
        boolean bdir = (pb & 0x10) != 0;
        boolean bc1 = (pb & 0x08) != 0;
        int mode = bdir ? (bc1 ? 3 : 2) : (bc1 ? 1 : 0);
        if (mode != psgMode) {
            if (mode == 3) {
                psgLatch = via.portA() & 0x0F;
            } else if (mode == 2) {
                psg.write(psgLatch, via.portA());
            }
            psgMode = mode;
        }
    }

    // ------------------------------------------------------------------
    // one clock cycle
    // ------------------------------------------------------------------

    private void tick() {
        cycles++;
        via.tick();
        psg.tick();
        cpu.setIrqLine(via.irq());

        int dac = (byte) via.portA();
        int pb = via.portB();
        int sel = (pb >> 1) & 3;
        if ((pb & 1) == 0) {
            switch (sel) {
                case 0 -> yHold = dac;
                case 1 -> offset = dac;
                case 2 -> zHold = dac;
                default -> {
                    soundHold = dac;
                    psg.setExtra(soundHold / 256.0);
                }
            }
        }
        // joystick comparator on PB5, the cartridge line PB6 high
        int in = 0xFF;
        if (pots[sel] <= dac) {
            in &= ~0x20;
        }
        via.setInputB(in);

        double ox = beamX;
        double oy = beamY;
        if (!via.ca2()) {                       // /ZERO
            beamX = 0;
            beamY = 0;
        } else if ((pb & 0x80) == 0) {          // /RAMP
            beamX += dac - offset;
            beamY += yHold - offset;
        }
        boolean on = via.cb2() && zHold > 0;    // /BLANK high, some brightness
        beam(on, ox, oy);
    }

    private void beam(boolean on, double ox, double oy) {
        if (!on) {
            closeSegment();
            return;
        }
        double dx = beamX - ox;
        double dy = beamY - oy;
        if (drawing && (dx != segDx || dy != segDy || zHold != segZ)) {
            closeSegment();
        }
        if (!drawing) {
            drawing = true;
            segX0 = ox;
            segY0 = oy;
            segDx = dx;
            segDy = dy;
            segZ = zHold;
            segCycles = 0;
        }
        segCycles++;
    }

    private void closeSegment() {
        if (!drawing) {
            return;
        }
        drawing = false;
        Segment s = new Segment((float) segX0, (float) segY0, (float) (segX0 + segDx * segCycles),
                (float) (segY0 + segDy * segCycles), segZ / 127f, segCycles, cycles);
        synchronized (segments) {
            segments[segWrite] = s;
            segWrite = (segWrite + 1) & (SEGMENTS - 1);
        }
    }

    /** The segments that ended in the last maxAge cycles, oldest first. */
    public java.util.List<Segment> recentSegments(long maxAge) {
        java.util.List<Segment> out = new java.util.ArrayList<>();
        long now = cycles;
        synchronized (segments) {
            int i = (segWrite - 1) & (SEGMENTS - 1);
            for (int n = 0; n < SEGMENTS; n++) {
                Segment s = segments[i];
                if (s == null || now - s.time() > maxAge) {
                    break;
                }
                out.add(s);
                i = (i - 1) & (SEGMENTS - 1);
            }
        }
        java.util.Collections.reverse(out);
        return out;
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    /** Runs at least the given number of cycles, unless the debugger holds the machine; returns cycles run. */
    public synchronized long run(long n) {
        long done = 0;
        while (done < n) {
            if (debugger.check(cpu.getPC())) {
                break;
            }
            done += cpu.runNextOpCode();
        }
        return done;
    }

    /** One instruction for the debugger. */
    public synchronized void debugStep() {
        cpu.runNextOpCode();
    }

    public CpuDebugger getDebugger() {
        return debugger;
    }

    public M6809 getCpu() {
        return cpu;
    }

    public VIA6522 getVia() {
        return via;
    }

    public AY38912 getPsg() {
        return psg;
    }

    public long getCycles() {
        return cycles;
    }

    // ------------------------------------------------------------------
    // controllers
    // ------------------------------------------------------------------

    /**
     * Sets a joystick axis: pot 0 = player 1 X, 1 = player 1 Y, 2 = player 2
     * X, 3 = player 2 Y; value -128 (left/down) .. 127 (right/up).
     */
    public void setPot(int pot, int value) {
        pots[pot & 3] = Math.max(-128, Math.min(127, value));
    }

    /** The buttons of player 1 (bits 0-3 = buttons 1-4) and player 2 (bits 4-7); set = pressed. */
    public void setButtons(int pressed) {
        buttons = ~pressed & 0xFF;
        psg.setPortInput(buttons);
    }

    // ------------------------------------------------------------------
    // for the debugger
    // ------------------------------------------------------------------

    public synchronized String debugState() {
        int pb = via.portB();
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("Beam  x %6.0f  y %6.0f  %s%s%s%n", beamX, beamY,
                (pb & 0x80) == 0 ? "RAMP " : "", via.ca2() ? "" : "ZERO ", via.cb2() ? "on" : "blank"));
        sb.append(String.format("DAC %4d   Y hold %4d   offset %4d   Z (brightness) %4d   sound %4d%n",
                (byte) via.portA(), yHold, offset, zHold, soundHold));
        sb.append(String.format("Mux %s channel %d (%s)   joystick pots %d %d / %d %d   buttons %02X%n",
                (pb & 1) == 0 ? "on " : "off", (pb >> 1) & 3,
                new String[]{"Y", "offset", "Z", "sound"}[(pb >> 1) & 3], pots[0], pots[1], pots[2], pots[3],
                ~buttons & 0xFF));
        sb.append(via.describe()).append('\n');
        sb.append(psg.describe()).append('\n');
        sb.append(cart.length > 0 ? String.format("Cartridge: %d bytes", cart.length) : "No cartridge (Mine Storm)");
        return sb.toString();
    }
}
