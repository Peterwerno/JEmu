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
package org.jemu.micro.c64;

import java.util.Arrays;

import org.jemu.micro.c1541.Drive1541;
import org.jemu.micro.c1541.GcrDisk;
import org.jemu.micro.mos6502.M6502Bus;
import org.jemu.micro.mos6502.M6502Debugger;
import org.jemu.micro.mos6502.MOS6510;

/**
 * The Commodore 64 (PAL): a 6510 at 985 248 Hz, 64 KB RAM, BASIC, KERNAL
 * and character ROM, the VIC-II, two CIAs and (later) the SID.
 * <p>
 * Every bus cycle of the CPU is one system cycle: the VIC does its part,
 * the CIAs count, then the CPU reads or writes. When the VIC needs the bus
 * (bad lines) it pulls BA low and the CPU waits at its next read - writes
 * go through, as on the real 6510.
 * <p>
 * Memory map (PLA): the CPU port bits LORAM, HIRAM and CHAREN select what
 * is visible at A000-BFFF (BASIC), E000-FFFF (KERNAL) and D000-DFFF (I/O or
 * character ROM). Writes always go to the RAM below a ROM.
 */
public class C64 {

    public static final int CLOCK = 985_248;
    public static final int CYCLES_PER_FRAME = VIC6569.CYCLES_PER_LINE * VIC6569.LINES;

    // what a 4 KB page shows to the CPU
    private static final int RAM = 0;
    private static final int BASIC = 1;
    private static final int KERNAL = 2;
    private static final int CHAR = 3;
    private static final int IO = 4;
    private static final int ROML = 5;
    private static final int ROMH = 6;
    private static final int OPEN = 7;          // Ultimax: nothing there

    private final byte[] ram = new byte[65536];
    private final byte[] colorRam = new byte[1024];
    private final byte[] basic;
    private final byte[] kernal;
    private final byte[] chargen;

    private final MOS6510 cpu;
    private final M6502Debugger debugger;
    private final VIC6569 vic;
    private final MOS6526 cia1 = new MOS6526();
    private final MOS6526 cia2 = new MOS6526();
    private final SID6581 sid = new SID6581(CLOCK);
    private final Keyboard keyboard = new Keyboard();

    private final int[] readMap = new int[16];
    private int vicBank;
    private long cycles;
    private int todCounter;
    private boolean nmiLine;
    private boolean restore;
    private int joystick1 = 0xFF;
    private int joystick2 = 0xFF;
    private int lastBus;

    /** One system cycle, for things that need to watch the machine. */
    public interface CycleListener {
        void cycle(C64 c64);
    }

    private CycleListener cycleListener;

    public C64(byte[] basic, byte[] kernal, byte[] chargen) {
        if (basic.length != 8192 || kernal.length != 8192 || chargen.length != 4096) {
            throw new IllegalArgumentException("C64 ROMs: BASIC and KERNAL 8192, characters 4096 bytes");
        }
        this.basic = basic.clone();
        this.kernal = kernal.clone();
        this.chargen = chargen.clone();
        vic = new VIC6569(new VIC6569.Memory() {
            @Override
            public int vicRead(int address) {
                return C64.this.vicRead(address);
            }

            @Override
            public int colorRam(int index) {
                return colorRam[index & 0x3FF];
            }
        });
        cpu = new MOS6510(new M6502Bus() {
            @Override
            public int read(int address) {
                return busRead(address);
            }

            @Override
            public void write(int address, int value) {
                busWrite(address, value);
            }
        });
        debugger = new M6502Debugger(cpu);
        cpu.setPortInputs(0xFF);
        cpu.setPortListener((value, direction) -> updateMap());
        cia1.setPins(keyboard);
        cia2.setPins(new MOS6526.Pins() {
            @Override
            public void outputChanged(MOS6526 chip, int port) {
                if (port == 0) {
                    vicBank = (~chip.getPortAOutput()) & 3;
                    serialOutputs();
                }
            }

            @Override
            public int inputs(MOS6526 chip, int port) {
                if (port != 0 || drive == null) {
                    return 0xFF;
                }
                // PA6 CLK in, PA7 DATA in: 1 = line high (released)
                long t = driveTime();
                return 0x3F | (drive.clkLow(t) ? 0 : 0x40) | (drive.dataLow(t) ? 0 : 0x80);
            }
        });
        powerOn();
    }

    /** Power on: RAM in the typical pattern of the real machine, reset. */
    public final void powerOn() {
        for (int i = 0; i < ram.length; i++) {
            ram[i] = (byte) ((i & 0x40) != 0 ? 0xFF : 0x00);
        }
        Arrays.fill(colorRam, (byte) 0);
        reset();
    }

    /** The reset line: CPU, VIC, CIAs, the drive; the RAM stays. */
    public void reset() {
        diskPhase = 0;
        if (drive != null) {
            drive.reset();
        }
        vic.reset();
        cia1.reset();
        cia2.reset();
        sid.reset();
        vicBank = 0;
        if (cartridge != null) {
            cartridge.reset();
        }
        // the 6510 port: inputs after reset, so the pull-ups select all ROMs
        cpu.getExternalBus();
        cpu.setPortInputs(0xFF);
        resetPort();
        updateMap();
        cpu.reset();
    }

    private void resetPort() {
        // write direction 0 through the CPU's own bus: port reads as inputs
        cpu.getBus().write(0, 0);
    }

    private void updateMap() {
        int pins = cpu.getPortPins() & 7;
        boolean loram = (pins & 1) != 0;
        boolean hiram = (pins & 2) != 0;
        boolean charen = (pins & 4) != 0;
        Arrays.fill(readMap, RAM);
        Cartridge cart = cartridge;
        if (cart != null && cart.isUltimax()) {
            Arrays.fill(readMap, 1, 16, OPEN);
            readMap[0x8] = ROML;
            readMap[0x9] = ROML;
            readMap[0xD] = IO;
            readMap[0xE] = ROMH;
            readMap[0xF] = ROMH;
            return;
        }
        if (cart != null && cart.isExrom() && cart.isGame()) {
            // 16 KB: ROMH replaces BASIC, both need HIRAM
            if (hiram) {
                readMap[0xA] = ROMH;
                readMap[0xB] = ROMH;
                readMap[0xE] = KERNAL;
                readMap[0xF] = KERNAL;
                readMap[0xD] = charen ? IO : CHAR;
                if (loram) {
                    readMap[0x8] = ROML;
                    readMap[0x9] = ROML;
                }
            } else if (loram && charen) {
                readMap[0xD] = IO;
            }
            return;
        }
        if (cart != null && cart.isExrom() && loram && hiram) {
            readMap[0x8] = ROML;                // 8 KB
            readMap[0x9] = ROML;
        }
        if (loram && hiram) {
            readMap[0xA] = BASIC;
            readMap[0xB] = BASIC;
        }
        if (hiram) {
            readMap[0xE] = KERNAL;
            readMap[0xF] = KERNAL;
        }
        if (loram || hiram) {
            readMap[0xD] = charen ? IO : CHAR;
        }
    }

    // ------------------------------------------------------------------
    // the bus
    // ------------------------------------------------------------------

    /** One system cycle: VIC, CIAs, interrupts. */
    private void clock() {
        vic.cycle();
        cia1.tick();
        cia2.tick();
        sid.tick();
        cycles++;
        if (++todCounter >= CLOCK / 50) {
            todCounter = 0;
            cia1.todTick();
            cia2.todTick();
        }
        cpu.setIrqLine(cia1.isIrq() || vic.isIrq());
        boolean nmi = cia2.isIrq() || restore;
        if (nmi && !nmiLine) {
            cpu.nmi();
        }
        nmiLine = nmi;
        if (drive != null) {
            drive.runTo(driveTime());
        }
        if (cycleListener != null) {
            cycleListener.cycle(this);
        }
    }

    private int busRead(int address) {
        clock();
        while (!vic.isBa()) {
            clock();                // the VIC has the bus: the CPU waits
        }
        int v = read(address);
        lastBus = v;
        return v;
    }

    private void busWrite(int address, int value) {
        clock();
        write(address, value);
        lastBus = value & 0xFF;
    }

    /** A CPU read of the address, with the current banking (no cycle). */
    public int read(int address) {
        address &= 0xFFFF;
        switch (readMap[address >> 12]) {
            case BASIC:
                return basic[address & 0x1FFF] & 0xFF;
            case KERNAL:
                return kernal[address & 0x1FFF] & 0xFF;
            case CHAR:
                return chargen[address & 0x0FFF] & 0xFF;
            case IO:
                return ioRead(address);
            case ROML:
                return cartridge.readRoml(address);
            case ROMH:
                return cartridge.readRomh(address);
            case OPEN:
                return lastBus;
            default:
                return ram[address] & 0xFF;
        }
    }

    /** A CPU write: RAM, or I/O when it is visible. */
    public void write(int address, int value) {
        address &= 0xFFFF;
        value &= 0xFF;
        switch (readMap[address >> 12]) {
            case IO:
                ioWrite(address, value);
                break;
            case OPEN:
                break;                          // Ultimax: no RAM there
            case ROML:
            case ROMH:
                if (cartridge.isUltimax()) {
                    cartridge.writeRom(address, value);
                } else {
                    ram[address] = (byte) value;
                }
                break;
            default:
                ram[address] = (byte) value;
                break;
        }
    }

    private int ioRead(int address) {
        int page = address & 0x0F00;
        if (page < 0x0400) {
            return vic.read(address);
        }
        if (page < 0x0800) {
            return sid.read(address);
        }
        if (page < 0x0C00) {
            return (colorRam[address & 0x3FF] & 0x0F) | (lastBus & 0xF0);
        }
        if (page == 0x0C00) {
            return cia1.read(address);
        }
        if (page == 0x0D00) {
            return cia2.read(address);
        }
        if (cartridge != null) {
            return cartridge.readIo(address, lastBus);
        }
        return lastBus;                       // I/O 1 and 2: nothing there
    }

    private void ioWrite(int address, int value) {
        int page = address & 0x0F00;
        if (page < 0x0400) {
            vic.write(address, value);
        } else if (page < 0x0800) {
            sid.write(address, value);
        } else if (page < 0x0C00) {
            colorRam[address & 0x3FF] = (byte) (value & 0x0F);
        } else if (page == 0x0C00) {
            cia1.write(address, value);
        } else if (page == 0x0D00) {
            cia2.write(address, value);
        } else if (cartridge != null) {
            cartridge.writeIo(address, value);
        }
    }

    /** What the VIC reads at an address of its 16 KB window. */
    private int vicRead(int address) {
        address &= 0x3FFF;
        Cartridge cart = cartridge;
        if (cart != null && cart.isUltimax() && (address & 0x3000) == 0x3000) {
            return cart.vicReadRomh(address);   // Ultimax: ROMH instead of RAM
        }
        // the character ROM appears at 1000-1FFF in banks 0 and 2
        if ((vicBank & 1) == 0 && (address & 0x3000) == 0x1000) {
            return chargen[address & 0x0FFF] & 0xFF;
        }
        return ram[(vicBank << 14) | address] & 0xFF;
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    /** Runs whole instructions for at least the given number of cycles. */
    public void run(long minCycles) {
        long end = cycles + minCycles;
        while (cycles < end && !debugger.isPaused()) {
            step();
        }
    }

    /** Runs until the VIC has finished another picture. */
    public void runFrame() {
        long frame = vic.getFrames();
        while (vic.getFrames() == frame) {
            if (debugger.isPaused()) {
                return;                     // stopped in the debugger
            }
            step();
        }
        feedKeyboardBuffer();
    }

    /** One instruction, unless the debugger stops before it. */
    private void step() {
        if (debugger.check(cpu.getPC())) {
            return;
        }
        execute();
    }

    /** One instruction, also while the debugger holds the machine (single step). */
    public void stepInstruction() {
        execute();
        feedKeyboardBuffer();
    }

    public M6502Debugger getDebugger() {
        return debugger;
    }

    /** One instruction - or a LOAD or SAVE on the disk, done at once. */
    private void execute() {
        int pc = cpu.getPC();
        if (disk != null && drive == null && (pc == KERNAL_LOAD || pc == KERNAL_SAVE) && readMap[0xF] == KERNAL
                && (ram[0xBA] & 0xFF) == 8) {
            if (pc == KERNAL_LOAD) {
                diskLoad();
            } else {
                diskSave();
            }
            return;
        }
        cpu.runNextOpCode();
    }

    // ------------------------------------------------------------------
    // the expansion port
    // ------------------------------------------------------------------

    private Cartridge cartridge;

    /**
     * Plugs a cartridge into the expansion port (null pulls it out). As on
     * the real machine, do it with the power off: call {@link #powerOn()}
     * or {@link #reset()} afterwards.
     */
    public void setCartridge(Cartridge cart) {
        if (cartridge != null) {
            cartridge.setLinesChanged(null);
        }
        cartridge = cart;
        if (cart != null) {
            cart.setLinesChanged(this::updateMap);
            cart.reset();
        }
        updateMap();
    }

    public Cartridge getCartridge() {
        return cartridge;
    }

    // ------------------------------------------------------------------
    // a real 1541 on the serial bus
    // ------------------------------------------------------------------

    private Drive1541 drive;

    /**
     * Connects a real 1541 (its own 6502 running Commodore DOS) as drive 8,
     * or with null goes back to serving LOAD and SAVE at once. The real drive
     * is slow, as it was - but fast loaders work.
     */
    public void setDrive(byte[] rom1541) {
        if (drive != null) {
            drive.flush();
        }
        if (rom1541 == null) {
            drive = null;
            return;
        }
        drive = new Drive1541(rom1541);
        // the drive's clock starts where the computer is
        cyclesBase = cycles;
        driveBase = drive.getCycles();
        drive.insert(disk == null ? null : new GcrDisk(disk));
        serialOutputs();
    }

    public Drive1541 getDrive() {
        return drive;
    }

    /** Writes what the real drive changed on the disk into the .d64 image. */
    public void flushDisk() {
        if (drive != null) {
            drive.flush();
        }
    }

    /** The drive's clock (1 MHz) for the computer's cycle count. */
    private long driveTime() {
        return driveBase + (cycles - cyclesBase) * Drive1541.CLOCK / CLOCK;
    }

    private long driveBase;
    private long cyclesBase;

    /** PA3 ATN, PA4 CLK, PA5 DATA out: a 1 pulls the line low (through a 7406). */
    private void serialOutputs() {
        if (drive != null) {
            int pa = cia2.getPortAOutput();
            drive.setHostLines((pa & 0x08) != 0, (pa & 0x10) != 0, (pa & 0x20) != 0);
        }
    }

    // ------------------------------------------------------------------
    // disk drive 8: LOAD and SAVE of the KERNAL, served from a .d64 image
    // ------------------------------------------------------------------

    /** Where the vectors ILOAD (0330) and ISAVE (0332) point: the KERNAL's own LOAD and SAVE. */
    private static final int KERNAL_LOAD = 0xF4A5;
    private static final int KERNAL_SAVE = 0xF5ED;

    private D64 disk;

    /**
     * Where a LOAD/SAVE stands while the KERNAL prints its messages: the
     * hook calls the KERNAL's own routines (SEARCHING FOR, LOADING, SAVING)
     * with the hook address as return address and goes on when they return.
     * Loaders rely on these lines: they move the cursor, and many programs
     * print "RUN" exactly where the cursor lands after a LOAD.
     */
    private int diskPhase;
    private static final int MSG_SEARCHING = 0xF5AF;
    private static final int MSG_LOADING = 0xF5D2;
    private static final int MSG_SAVING = 0xF68F;

    /** Calls a KERNAL routine that returns (RTS) to the given address. */
    private void callKernal(int routine, int returnTo) {
        int sp = cpu.getS();
        int r = returnTo - 1;
        write(0x100 | sp, r >> 8);
        write(0x100 | ((sp - 1) & 0xFF), r & 0xFF);
        cpu.setS((sp - 2) & 0xFF);
        cpu.setPC(routine);
        clock();
    }

    /** Puts a disk into drive 8 (null: drive empty, LOAD goes to the KERNAL - and fails). */
    public void setDisk(D64 disk) {
        this.disk = disk;
        if (drive != null) {
            drive.insert(disk == null ? null : new GcrDisk(disk));
        }
    }

    public D64 getDisk() {
        return disk;
    }

    private byte[] fileName() {
        int len = ram[0xB7] & 0xFF;
        int ptr = (ram[0xBB] & 0xFF) | ((ram[0xBC] & 0xFF) << 8);
        byte[] name = new byte[len];
        for (int i = 0; i < len; i++) {
            name[i] = (byte) read(ptr + i);
        }
        return name;
    }

    /**
     * LOAD from drive 8: A = 0 load (1 verify), secondary address in B9
     * (0: to the address in C3/C4, 1: to the file's own address). "$" gives
     * the directory as a BASIC program. Returns like the KERNAL: end
     * address in X/Y and AE/AF, carry set and A = error on failure.
     */
    private void diskLoad() {
        byte[] name = fileName();
        if (diskPhase == 0) {
            ram[0x93] = (byte) cpu.getA();  // verify flag, as the KERNAL keeps it
            ram[0x90] = 0;
            if (name.length == 0) {
                kernalReturn(8);            // MISSING FILE NAME
                return;
            }
            diskPhase = 1;
            callKernal(MSG_SEARCHING, KERNAL_LOAD);
            return;
        }
        boolean verify = ram[0x93] != 0;
        byte[] data;
        if (name.length == 1 && name[0] == '$') {
            data = disk.directoryListing(0x0401);
        } else {
            D64.Entry e = disk.find(name);
            data = e == null ? null : disk.read(e);
            if (data == null || data.length < 2) {
                diskPhase = 0;
                kernalReturn(4);            // FILE NOT FOUND
                return;
            }
        }
        if (diskPhase == 1) {
            diskPhase = 2;
            callKernal(MSG_LOADING, KERNAL_LOAD);
            return;
        }
        diskPhase = 0;
        int start = (ram[0xB9] & 0xFF) == 0
                ? (ram[0xC3] & 0xFF) | ((ram[0xC4] & 0xFF) << 8)
                : (data[0] & 0xFF) | ((data[1] & 0xFF) << 8);
        int end = start;
        if (!verify) {
            for (int i = 2; i < data.length && end < 0x10000; i++) {
                ram[end++] = data[i];       // LOAD writes to the RAM below the ROMs
            }
        } else {
            end = Math.min(0x10000, start + data.length - 2);
        }
        ram[0xAE] = (byte) end;
        ram[0xAF] = (byte) (end >> 8);
        ram[0x90] = 0x40;                   // status: end of file
        cpu.setX(end & 0xFF);
        cpu.setY((end >> 8) & 0xFF);
        kernalReturn(0);
    }

    /** SAVE to drive 8: from (C1/C2) up to AE/AF, written into the image. */
    private void diskSave() {
        byte[] name = fileName();
        ram[0x90] = 0;
        if (name.length == 0) {
            kernalReturn(8);
            return;
        }
        if (diskPhase == 0) {
            diskPhase = 3;
            callKernal(MSG_SAVING, KERNAL_SAVE);
            return;
        }
        diskPhase = 0;
        int start = (ram[0xC1] & 0xFF) | ((ram[0xC2] & 0xFF) << 8);
        int end = (ram[0xAE] & 0xFF) | ((ram[0xAF] & 0xFF) << 8);
        // "@0:NAME" replaces; a drive number in front is allowed
        int from = 0;
        for (int i = 0; i < name.length; i++) {
            if (name[i] == ':') {
                from = i + 1;
            }
        }
        name = Arrays.copyOfRange(name, from, name.length);
        int len = Math.max(0, end - start);
        byte[] data = new byte[len + 2];
        data[0] = (byte) start;
        data[1] = (byte) (start >> 8);
        for (int i = 0; i < len; i++) {
            data[i + 2] = ram[(start + i) & 0xFFFF];
        }
        if (!disk.write(name, 2, data)) {
            ram[0x90] = (byte) 0x80;        // device error (disk full)
        }
        kernalReturn(0);
    }

    /** Back to the caller of LOAD/SAVE: carry and A as the KERNAL returns them. */
    private void kernalReturn(int error) {
        int sp = cpu.getS();
        int lo = read(0x100 | ((sp + 1) & 0xFF));
        int hi = read(0x100 | ((sp + 2) & 0xFF));
        cpu.setS((sp + 2) & 0xFF);
        cpu.setPC((((hi << 8) | lo) + 1) & 0xFFFF);
        int p = cpu.getP() & ~0x01;
        if (error != 0) {
            p |= 0x01;
            cpu.setA(error);
        } else {
            cpu.setA(0);
        }
        cpu.setP(p);
        clock();                            // the hook takes a cycle, so time moves on
    }

    // ------------------------------------------------------------------
    // typing and loading
    // ------------------------------------------------------------------

    private final StringBuilder typeQueue = new StringBuilder();

    /**
     * Types text through the KERNAL's keyboard buffer (0277, count in C6),
     * ten characters at a time whenever the buffer is empty. Newline is
     * RETURN; letters come out as upper case.
     */
    public void type(String text) {
        synchronized (typeQueue) {
            typeQueue.append(text);
        }
    }

    public boolean isTyping() {
        synchronized (typeQueue) {
            return typeQueue.length() > 0 || ram[0xC6] != 0;
        }
    }

    private void feedKeyboardBuffer() {
        synchronized (typeQueue) {
            if (typeQueue.length() == 0 || ram[0xC6] != 0) {
                return;
            }
            int n = Math.min(Math.min(10, ram[0x0289] & 0xFF), typeQueue.length());
            for (int i = 0; i < n; i++) {
                ram[0x0277 + i] = (byte) toPetscii(typeQueue.charAt(i));
            }
            typeQueue.delete(0, n);
            ram[0xC6] = (byte) n;
        }
    }

    /** ASCII to PETSCII (upper case / graphics set). */
    public static int toPetscii(char c) {
        if (c == '\n' || c == '\r') {
            return 13;
        }
        if (c >= 'a' && c <= 'z') {
            return c - 'a' + 'A';
        }
        if (c == '£') {
            return 0x5C;
        }
        if (c == '^') {
            return 0x5E;
        }
        return c & 0x7F;
    }

    /**
     * Puts a .prg file (load address in the first two bytes) into memory as
     * LOAD"...",8,1 would. For BASIC programs at 0801 the BASIC pointers are
     * set as after LOAD, so RUN starts them.
     *
     * @return the load address
     */
    public int loadPrg(byte[] prg) {
        if (prg.length < 3) {
            throw new IllegalArgumentException("not a .prg file: too short");
        }
        int start = (prg[0] & 0xFF) | ((prg[1] & 0xFF) << 8);
        int end = Math.min(0x10000, start + prg.length - 2);
        for (int a = start; a < end; a++) {
            ram[a] = prg[a - start + 2];
        }
        int basicStart = (ram[0x2B] & 0xFF) | ((ram[0x2C] & 0xFF) << 8);
        if (start == basicStart) {
            // VARTAB, ARYTAB, STREND: the end of the program
            for (int zp : new int[]{0x2D, 0x2F, 0x31}) {
                ram[zp] = (byte) end;
                ram[zp + 1] = (byte) (end >> 8);
            }
        }
        // the KERNAL's end address of the last LOAD (AE/AF)
        ram[0xAE] = (byte) end;
        ram[0xAF] = (byte) (end >> 8);
        return start;
    }

    // ------------------------------------------------------------------
    // keyboard and joysticks
    // ------------------------------------------------------------------

    /** The keys of the C64 matrix: column (CIA 1 port A) and row (port B). */
    public enum Key {
        DEL(0, 0), RETURN(0, 1), CRSR_RIGHT(0, 2), F7(0, 3), F1(0, 4), F3(0, 5), F5(0, 6), CRSR_DOWN(0, 7),
        K3(1, 0), W(1, 1), A(1, 2), K4(1, 3), Z(1, 4), S(1, 5), E(1, 6), LSHIFT(1, 7),
        K5(2, 0), R(2, 1), D(2, 2), K6(2, 3), C(2, 4), F(2, 5), T(2, 6), X(2, 7),
        K7(3, 0), Y(3, 1), G(3, 2), K8(3, 3), B(3, 4), H(3, 5), U(3, 6), V(3, 7),
        K9(4, 0), I(4, 1), J(4, 2), K0(4, 3), M(4, 4), K(4, 5), O(4, 6), N(4, 7),
        PLUS(5, 0), P(5, 1), L(5, 2), MINUS(5, 3), PERIOD(5, 4), COLON(5, 5), AT(5, 6), COMMA(5, 7),
        POUND(6, 0), ASTERISK(6, 1), SEMICOLON(6, 2), HOME(6, 3), RSHIFT(6, 4), EQUALS(6, 5),
        ARROW_UP(6, 6), SLASH(6, 7),
        K1(7, 0), ARROW_LEFT(7, 1), CTRL(7, 2), K2(7, 3), SPACE(7, 4), COMMODORE(7, 5), Q(7, 6),
        RUN_STOP(7, 7);

        final int column;
        final int row;

        Key(int column, int row) {
            this.column = column;
            this.row = row;
        }
    }

    /** The key matrix between the two ports of CIA 1, plus the joysticks. */
    private class Keyboard implements MOS6526.Pins {
        /** pressed[column] = bit mask of the rows. */
        final int[] pressed = new int[8];

        @Override
        public int inputs(MOS6526 chip, int port) {
            if (port == 1) {
                // rows: pulled low by a pressed key in a column that is driven low
                int columns = chip.getPortAOutput() & joystick2;
                int rows = 0xFF;
                for (int c = 0; c < 8; c++) {
                    if ((columns & (1 << c)) == 0) {
                        rows &= ~pressed[c];
                    }
                }
                return rows & joystick1;
            }
            // columns, read back (some programs scan the other way)
            int rowsOut = chip.getPortBOutput() & joystick1;
            int columns = 0xFF;
            for (int c = 0; c < 8; c++) {
                if ((pressed[c] & ~rowsOut & 0xFF) != 0) {
                    columns &= ~(1 << c);
                }
            }
            return columns & joystick2;
        }
    }

    public void press(Key key) {
        synchronized (keyboard) {
            keyboard.pressed[key.column] |= 1 << key.row;
        }
    }

    public void release(Key key) {
        synchronized (keyboard) {
            keyboard.pressed[key.column] &= ~(1 << key.row);
        }
    }

    public void releaseAll() {
        Arrays.fill(keyboard.pressed, 0);
        restore = false;
    }

    /** The RESTORE key: not in the matrix, it pulls /NMI. */
    public void setRestore(boolean down) {
        restore = down;
    }

    /**
     * Joystick in port 1 or 2: bits 0 up, 1 down, 2 left, 3 right, 4 fire,
     * 0 = pressed.
     */
    public void setJoystick(int port, int bits) {
        if (port == 1) {
            joystick1 = bits | 0xE0;
        } else {
            joystick2 = bits | 0xE0;
        }
    }

    // ------------------------------------------------------------------
    // access
    // ------------------------------------------------------------------

    public MOS6510 getCpu() {
        return cpu;
    }

    public VIC6569 getVic() {
        return vic;
    }

    public MOS6526 getCia1() {
        return cia1;
    }

    public MOS6526 getCia2() {
        return cia2;
    }

    public SID6581 getSid() {
        return sid;
    }

    public long getCycles() {
        return cycles;
    }

    /**
     * What the CPU would read at the address - without side effects (no
     * register is cleared by reading), for the debugger.
     */
    public int peek(int address) {
        address &= 0xFFFF;
        switch (readMap[address >> 12]) {
            case IO:
                break;
            case ROML:
                return cartridge.peekRoml(address);
            default:
                return read(address);
        }
        int page = address & 0x0F00;
        if (page < 0x0400) {
            return vic.peekRegister(address);
        }
        if (page < 0x0800) {
            return sid.peekRegister(address);
        }
        if (page < 0x0C00) {
            return colorRam[address & 0x3FF] & 0x0F;
        }
        if (page == 0x0C00) {
            return cia1.peek(address);
        }
        if (page == 0x0D00) {
            return cia2.peek(address);
        }
        return cartridge != null ? cartridge.peekIo(address, 0xFF) : 0xFF;
    }

    /** A write as the CPU would do it (I/O included), for the debugger. */
    public void poke(int address, int value) {
        write(address, value);
    }

    /** Which memory the CPU sees in each 4 KB page, e.g. "RAM", "BASIC", "I/O". */
    public String getMemoryMap() {
        StringBuilder sb = new StringBuilder();
        String[] names = {"RAM", "BASIC", "KERNAL", "CHAR", "I/O", "ROML", "ROMH", "open"};
        int last = -1;
        for (int page = 0; page < 16; page++) {
            if (readMap[page] != last) {
                if (sb.length() > 0) {
                    sb.append("  ");
                }
                sb.append(String.format("%X000 %s", page, names[readMap[page]]));
                last = readMap[page];
            }
        }
        return sb.toString();
    }

    /** The state of the chips as text, for the debugger. */
    public String getDebugState() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("Raster line %d, cycle %d, frame %d%n", vic.getRaster(), vic.getCycle(),
                vic.getFrames()));
        sb.append(String.format("Memory: %s%n", getMemoryMap()));
        sb.append(String.format("6510 port $01 = %02X (direction $00 = %02X)%n", cpu.getPort(), cpu.getPortDirection()));
        int d011 = vic.peekRegister(0x11);
        int d016 = vic.peekRegister(0x16);
        int d018 = vic.peekRegister(0x18);
        int base = vicBank << 14;
        int mode = ((d011 & 0x60) | (d016 & 0x10)) >> 4;
        String[] modes = {"text", "multicolour text", "bitmap", "multicolour bitmap", "ECM text",
            "invalid", "invalid", "invalid"};
        sb.append(String.format("VIC: bank %d (%04X)  screen %04X  %s %04X  %s%n", vicBank, base,
                base + ((d018 & 0xF0) << 6), (d011 & 0x20) != 0 ? "bitmap" : "chars",
                base + ((d011 & 0x20) != 0 ? (d018 & 0x08) << 10 : (d018 & 0x0E) << 10), modes[mode]));
        sb.append(String.format("     D011=%02X: Y scroll %d, %s rows, screen %s   D016=%02X: X scroll %d, %s columns%n",
                d011, d011 & 7, (d011 & 8) != 0 ? "25" : "24", (d011 & 0x10) != 0 ? "on" : "off",
                d016, d016 & 7, (d016 & 8) != 0 ? "40" : "38"));
        sb.append(String.format("     border %d  background %d %d %d %d  raster IRQ at line %d"
                + "  IRQ flags %X mask %X%n", vic.peekRegister(0x20) & 15, vic.peekRegister(0x21) & 15,
                vic.peekRegister(0x22) & 15, vic.peekRegister(0x23) & 15, vic.peekRegister(0x24) & 15,
                vic.getRasterCompare(), vic.peekRegister(0x19) & 15, vic.peekRegister(0x1A) & 15));
        int on = vic.peekRegister(0x15);
        sb.append(String.format("     sprites on %02X  multicolour %02X  behind %02X  X2 %02X  Y2 %02X"
                + "  collisions S-S %02X S-D %02X%n", on, vic.peekRegister(0x1C), vic.peekRegister(0x1B),
                vic.peekRegister(0x1D), vic.peekRegister(0x17), vic.peekRegister(0x1E), vic.peekRegister(0x1F)));
        int vm = base + ((d018 & 0xF0) << 6);
        for (int n = 0; n < 8; n++) {
            if ((on & (1 << n)) != 0) {
                int x = vic.peekRegister(2 * n) | ((vic.peekRegister(0x10) >> n & 1) << 8);
                int ptr = vicRead((vm + 0x3F8 + n) & 0x3FFF);
                sb.append(String.format("     sprite %d: X %3d Y %3d colour %2d data %04X%n", n, x,
                        vic.peekRegister(2 * n + 1), vic.peekRegister(0x27 + n) & 15, base + ptr * 64));
            }
        }
        MOS6526[] cias = {cia1, cia2};
        for (int i = 0; i < 2; i++) {
            MOS6526 c = cias[i];
            sb.append(String.format("CIA %d: timer A %04X/%04X %s  timer B %04X/%04X %s  ICR flags %02X mask %02X%n",
                    i + 1, c.getTimerA(), c.getLatchA(), (c.peek(0xE) & 1) != 0 ? "run " : "stop",
                    c.getTimerB(), c.getLatchB(), (c.peek(0xF) & 1) != 0 ? "run " : "stop",
                    c.peek(0xD) & 0x1F, c.getIcrMask()));
            sb.append(String.format("       port A %02X (dir %02X)  port B %02X (dir %02X)  TOD %02X:%02X:%02X.%X%n",
                    c.getPortAOutput(), c.getDdra(), c.getPortBOutput(), c.getDdrb(), c.peek(0xB) & 0x1F,
                    c.peek(0xA), c.peek(0x9), c.peek(0x8)));
        }
        sb.append("SID:\n").append(sid.describe());
        if (disk != null) {
            sb.append(String.format("%nDrive 8: \"%s\"", new String(disk.getDiskName(),
                    java.nio.charset.StandardCharsets.ISO_8859_1)));
        }
        if (drive != null) {
            sb.append('\n').append(drive.describe());
        }
        if (cartridge != null) {
            sb.append("\nCartridge: ").append(cartridge.describe());
        }
        return sb.toString();
    }

    public int getVicBank() {
        return vicBank;
    }

    public int peekRam(int address) {
        return ram[address & 0xFFFF] & 0xFF;
    }

    public void pokeRam(int address, int value) {
        ram[address & 0xFFFF] = (byte) value;
    }

    public void setCycleListener(CycleListener listener) {
        this.cycleListener = listener;
    }

    /** The text on the screen at 0400 (screen codes to ASCII), for tests. */
    public String getScreenText() {
        int base = (read(0x0288) & 0xFF) << 8;   // HIBASE: where the KERNAL keeps the screen
        StringBuilder sb = new StringBuilder();
        for (int row = 0; row < 25; row++) {
            for (int col = 0; col < 40; col++) {
                int c = ram[base + row * 40 + col] & 0x7F;
                char ch;
                if (c == 0) {
                    ch = '@';
                } else if (c < 27) {
                    ch = (char) ('A' + c - 1);
                } else if (c < 32) {
                    ch = "[£]^<".charAt(c - 27);
                } else if (c < 64) {
                    ch = (char) c;
                } else {
                    ch = '#';
                }
                sb.append(ch);
            }
            sb.append('\n');
        }
        return sb.toString();
    }
}
