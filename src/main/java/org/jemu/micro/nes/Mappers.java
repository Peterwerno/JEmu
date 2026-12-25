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

/**
 * The mappers JEmu knows. Together they cover most NES cartridges:
 * NROM (0), MMC1 (1), UxROM (2), CNROM (3), MMC3 (4), AxROM (7),
 * Color Dreams (11) and GxROM (66).
 */
public final class Mappers {

    private Mappers() {
    }

    /** The mapper for a number, or null if JEmu doesn't know it. */
    public static Mapper create(int number, byte[] prg, byte[] chr, int[] mirroring) {
        return switch (number) {
            case 0 -> new Nrom(prg, chr, mirroring);
            case 1 -> new Mmc1(prg, chr, mirroring);
            case 2 -> new UxRom(prg, chr, mirroring);
            case 3 -> new CnRom(prg, chr, mirroring);
            case 4 -> new Mmc3(prg, chr, mirroring);
            case 7 -> new AxRom(prg, chr);
            case 11 -> new ColorDreams(prg, chr, mirroring);
            case 66 -> new GxRom(prg, chr, mirroring);
            default -> null;
        };
    }

    /** 0: 16 or 32 KB of PRG, 8 KB of CHR, nothing switched. */
    public static final class Nrom extends Mapper {
        Nrom(byte[] prg, byte[] chr, int[] mirroring) {
            super(prg, chr, mirroring);
        }

        @Override
        public int number() {
            return 0;
        }

        @Override
        public String name() {
            return "NROM";
        }

        @Override
        protected int prgOffset(int address) {
            return address & (prg.length > 0x4000 ? 0x7FFF : 0x3FFF);
        }
    }

    /** 1: the MMC1 - five writes through a serial port load one of four registers. */
    public static final class Mmc1 extends Mapper {
        private int shift;
        private int count;
        private int control;
        private int chr0;
        private int chr1;
        private int prgBank;
        private long lastWrite = -2;

        Mmc1(byte[] prg, byte[] chr, int[] mirroring) {
            super(prg, chr, mirroring);
            reset();
        }

        @Override
        public int number() {
            return 1;
        }

        @Override
        public String name() {
            return "MMC1";
        }

        @Override
        public void reset() {
            shift = 0;
            count = 0;
            control = 0x0C;
            prgBank = 0;
            update();
        }

        /** The CPU cycle of a write, so that the second write of a read-modify-write instruction is ignored. */
        private long cycle;

        void setCycle(long cycle) {
            this.cycle = cycle;
        }

        @Override
        public void cpuWrite(int address, int value) {
            if (address < 0x8000) {
                if ((prgBank & 0x10) == 0) {
                    super.cpuWrite(address, value);
                }
                return;
            }
            boolean consecutive = cycle == lastWrite + 1;
            lastWrite = cycle;
            if ((value & 0x80) != 0) {
                shift = 0;
                count = 0;
                control |= 0x0C;
                update();
                return;
            }
            if (consecutive) {
                return;
            }
            shift |= (value & 1) << count;
            if (++count < 5) {
                return;
            }
            switch ((address >> 13) & 3) {
                case 0 -> control = shift;
                case 1 -> chr0 = shift;
                case 2 -> chr1 = shift;
                default -> prgBank = shift;
            }
            shift = 0;
            count = 0;
            update();
        }

        @Override
        public int cpuRead(int address) {
            if (address >= 0x6000 && address < 0x8000 && (prgBank & 0x10) != 0) {
                return -1;
            }
            return super.cpuRead(address);
        }

        private void update() {
            mirroring = switch (control & 3) {
                case 0 -> SINGLE_A;
                case 1 -> SINGLE_B;
                case 2 -> VERTICAL;
                default -> HORIZONTAL;
            };
        }

        @Override
        protected int prgOffset(int address) {
            int banks = prg.length / 0x4000;
            int outer = banks > 16 ? (chr0 & 0x10) : 0;         // SUROM: 512 KB through the CHR register
            int bank = prgBank & 0x0F;
            int slot = (address >> 14) & 1;
            int b = switch ((control >> 2) & 3) {
                case 0, 1 -> (bank & 0x0E) + slot;
                case 2 -> slot == 0 ? 0 : bank;
                default -> slot == 0 ? bank : 0x0F;
            };
            return ((b | outer) % banks) * 0x4000 + (address & 0x3FFF);
        }

        @Override
        protected int chrOffset(int address) {
            if ((control & 0x10) == 0) {
                return (chr0 & 0x1E) * 0x1000 + (address & 0x1FFF);
            }
            int bank = address < 0x1000 ? chr0 : chr1;
            return bank * 0x1000 + (address & 0x0FFF);
        }

        @Override
        public String describe() {
            return super.describe() + String.format("%n  control %02X, CHR %02X %02X, PRG %02X", control, chr0, chr1,
                    prgBank);
        }
    }

    /** 2: UxROM - switchable 16 KB at 8000, the last bank fixed at C000. */
    public static final class UxRom extends Mapper {
        private int bank;

        UxRom(byte[] prg, byte[] chr, int[] mirroring) {
            super(prg, chr, mirroring);
        }

        @Override
        public int number() {
            return 2;
        }

        @Override
        public String name() {
            return "UxROM";
        }

        @Override
        public void cpuWrite(int address, int value) {
            if (address >= 0x8000) {
                bank = value;
            } else {
                super.cpuWrite(address, value);
            }
        }

        @Override
        protected int prgOffset(int address) {
            int banks = prg.length / 0x4000;
            int b = address < 0xC000 ? bank % banks : banks - 1;
            return b * 0x4000 + (address & 0x3FFF);
        }
    }

    /** 3: CNROM - switchable 8 KB of CHR. */
    public static final class CnRom extends Mapper {
        private int bank;

        CnRom(byte[] prg, byte[] chr, int[] mirroring) {
            super(prg, chr, mirroring);
        }

        @Override
        public int number() {
            return 3;
        }

        @Override
        public String name() {
            return "CNROM";
        }

        @Override
        public void cpuWrite(int address, int value) {
            if (address >= 0x8000) {
                bank = value;
            } else {
                super.cpuWrite(address, value);
            }
        }

        @Override
        protected int prgOffset(int address) {
            return address & (prg.length > 0x4000 ? 0x7FFF : 0x3FFF);
        }

        @Override
        protected int chrOffset(int address) {
            return bank * 0x2000 + (address & 0x1FFF);
        }
    }

    /** 4: the MMC3 - eight bank registers and a scan line counter clocked by A12 of the PPU. */
    public static final class Mmc3 extends Mapper {
        private final int[] regs = new int[8];
        private int select;
        private int irqLatch;
        private int irqCounter;
        private boolean irqReload;
        private boolean irqEnabled;
        private boolean irqLine;
        private boolean ramEnabled = true;
        private boolean ramWritable = true;
        private long a12LowSince;
        private boolean a12;
        private final boolean fourScreen;

        Mmc3(byte[] prg, byte[] chr, int[] mirroring) {
            super(prg, chr, mirroring);
            fourScreen = mirroring == FOUR_SCREEN;
            regs[6] = 0;
            regs[7] = 1;
        }

        @Override
        public int number() {
            return 4;
        }

        @Override
        public String name() {
            return "MMC3";
        }

        @Override
        public int cpuRead(int address) {
            if (address >= 0x6000 && address < 0x8000 && !ramEnabled) {
                return -1;
            }
            return super.cpuRead(address);
        }

        @Override
        public void cpuWrite(int address, int value) {
            if (address < 0x8000) {
                if (ramEnabled && ramWritable) {
                    super.cpuWrite(address, value);
                }
                return;
            }
            boolean even = (address & 1) == 0;
            switch ((address >> 13) & 3) {
                case 0 -> {
                    if (even) {
                        select = value;
                    } else {
                        regs[select & 7] = value;
                    }
                }
                case 1 -> {
                    if (even) {
                        if (!fourScreen) {
                            mirroring = (value & 1) == 0 ? VERTICAL : HORIZONTAL;
                        }
                    } else {
                        ramEnabled = (value & 0x80) != 0;
                        ramWritable = (value & 0x40) == 0;
                    }
                }
                case 2 -> {
                    if (even) {
                        irqLatch = value;
                    } else {
                        irqCounter = 0;
                        irqReload = true;
                    }
                }
                default -> {
                    if (even) {
                        irqEnabled = false;
                        irqLine = false;
                    } else {
                        irqEnabled = true;
                    }
                }
            }
        }

        @Override
        protected int prgOffset(int address) {
            int banks = prg.length / 0x2000;
            int slot = (address >> 13) & 3;
            int bank;
            boolean swap = (select & 0x40) != 0;
            switch (slot) {
                case 0 -> bank = swap ? banks - 2 : regs[6];
                case 1 -> bank = regs[7];
                case 2 -> bank = swap ? regs[6] : banks - 2;
                default -> bank = banks - 1;
            }
            return (bank % banks) * 0x2000 + (address & 0x1FFF);
        }

        @Override
        protected int chrOffset(int address) {
            int a = (select & 0x80) != 0 ? address ^ 0x1000 : address;
            int bank;
            if (a < 0x1000) {
                bank = (regs[a < 0x0800 ? 0 : 1] & 0xFE) + ((a >> 10) & 1);
            } else {
                bank = regs[2 + ((a >> 10) & 3)];
            }
            return bank * 0x400 + (a & 0x3FF);
        }

        @Override
        public void ppuAddress(int address, long dot) {
            boolean high = (address & 0x1000) != 0;
            if (high && !a12) {
                if (dot - a12LowSince >= 10) {          // the M2 filter: A12 must have been low for a while
                    clockCounter();
                }
            } else if (!high && a12) {
                a12LowSince = dot;
            }
            a12 = high;
        }

        private void clockCounter() {
            if (irqCounter == 0 || irqReload) {
                irqCounter = irqLatch;
                irqReload = false;
            } else {
                irqCounter--;
            }
            if (irqCounter == 0 && irqEnabled) {
                irqLine = true;
            }
        }

        @Override
        public boolean irq() {
            return irqLine;
        }

        @Override
        public String describe() {
            return super.describe() + String.format("%n  select %02X, banks %02X %02X %02X %02X %02X %02X | %02X %02X,"
                    + " IRQ latch %d counter %d %s%s", select, regs[0], regs[1], regs[2], regs[3], regs[4], regs[5],
                    regs[6], regs[7], irqLatch, irqCounter, irqEnabled ? "on" : "off", irqLine ? " (line low)" : "");
        }
    }

    /** 7: AxROM - 32 KB banks, one-screen mirroring chosen by bit 4. */
    public static final class AxRom extends Mapper {
        private int bank;

        AxRom(byte[] prg, byte[] chr) {
            super(prg, chr, SINGLE_A);
        }

        @Override
        public int number() {
            return 7;
        }

        @Override
        public String name() {
            return "AxROM";
        }

        @Override
        public void cpuWrite(int address, int value) {
            if (address >= 0x8000) {
                bank = value & 7;
                mirroring = (value & 0x10) != 0 ? SINGLE_B : SINGLE_A;
            }
        }

        @Override
        protected int prgOffset(int address) {
            return (bank % Math.max(1, prg.length / 0x8000)) * 0x8000 + (address & 0x7FFF);
        }
    }

    /** 11: Color Dreams - PRG in the low bits, CHR in the high bits of one register. */
    public static final class ColorDreams extends Mapper {
        private int value;

        ColorDreams(byte[] prg, byte[] chr, int[] mirroring) {
            super(prg, chr, mirroring);
        }

        @Override
        public int number() {
            return 11;
        }

        @Override
        public String name() {
            return "Color Dreams";
        }

        @Override
        public void cpuWrite(int address, int v) {
            if (address >= 0x8000) {
                value = v;
            }
        }

        @Override
        protected int prgOffset(int address) {
            return ((value & 3) % Math.max(1, prg.length / 0x8000)) * 0x8000 + (address & 0x7FFF);
        }

        @Override
        protected int chrOffset(int address) {
            return (value >> 4) * 0x2000 + (address & 0x1FFF);
        }
    }

    /** 66: GxROM - CHR in the low bits, PRG in bits 4-5. */
    public static final class GxRom extends Mapper {
        private int value;

        GxRom(byte[] prg, byte[] chr, int[] mirroring) {
            super(prg, chr, mirroring);
        }

        @Override
        public int number() {
            return 66;
        }

        @Override
        public String name() {
            return "GxROM";
        }

        @Override
        public void cpuWrite(int address, int v) {
            if (address >= 0x8000) {
                value = v;
            }
        }

        @Override
        protected int prgOffset(int address) {
            return (((value >> 4) & 3) % Math.max(1, prg.length / 0x8000)) * 0x8000 + (address & 0x7FFF);
        }

        @Override
        protected int chrOffset(int address) {
            return (value & 3) * 0x2000 + (address & 0x1FFF);
        }
    }
}
