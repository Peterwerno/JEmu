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

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * A cartridge in the expansion port of the C64, read from a .crt file.
 * <p>
 * The cartridge drives the lines /GAME and /EXROM, which change the memory
 * map of the PLA: 8 KB (ROML at 8000), 16 KB (ROML at 8000, ROMH at A000) or
 * Ultimax (ROML at 8000, ROMH at E000, most of the RAM gone). Bank-switching
 * cartridges select their banks through the I/O areas IO1 (DE00-DEFF) and
 * IO2 (DF00-DFFF).
 * <p>
 * Supported hardware types: 0 normal, 4 Simons' BASIC, 5 Ocean, 7 Fun Play,
 * 8 Super Games, 15 C64 Games System / System 3, 17 Dinamic, 18 Zaxxon,
 * 19 Magic Desk / Domark / HES Australia, 32 EasyFlash (flash read-only).
 */
public class Cartridge {

    public static final int NORMAL = 0;
    public static final int SIMONS_BASIC = 4;
    public static final int OCEAN = 5;
    public static final int FUN_PLAY = 7;
    public static final int SUPER_GAMES = 8;
    public static final int C64GS = 15;
    public static final int DINAMIC = 17;
    public static final int ZAXXON = 18;
    public static final int MAGIC_DESK = 19;
    public static final int EASYFLASH = 32;

    private static final int[] SUPPORTED = {NORMAL, SIMONS_BASIC, OCEAN, FUN_PLAY, SUPER_GAMES, C64GS, DINAMIC,
        ZAXXON, MAGIC_DESK, EASYFLASH};

    /** Names of the hardware types of the .crt format (as far as known). */
    private static final String[] TYPE_NAMES = {
        "Normal cartridge", "Action Replay", "KCS Power Cartridge", "Final Cartridge III", "Simons' BASIC",
        "Ocean type 1", "Expert Cartridge", "Fun Play / Power Play", "Super Games", "Atomic Power",
        "Epyx FastLoad", "Westermann Learning", "Rex Utility", "Final Cartridge I", "Magic Formel",
        "C64 Game System / System 3", "Warp Speed", "Dinamic", "Zaxxon / Super Zaxxon",
        "Magic Desk / Domark / HES Australia", "Super Snapshot V5", "Comal-80", "Structured BASIC",
        "Ross", "Dela EP64", "Dela EP7x8", "Dela EP256", "Rex EP256", "Mikro Assembler",
        "Final Cartridge Plus", "Action Replay 4", "Stardos", "EasyFlash",
    };

    private final String name;
    private final int type;
    private final boolean exromHeader;
    private final boolean gameHeader;
    /** 8 KB banks for ROML (8000) and ROMH (A000 or E000); null = no chip. */
    private final byte[][] roml = new byte[64][];
    private final byte[][] romh = new byte[64][];
    private final int banks;
    private final byte[] ram = new byte[256];         // EasyFlash: RAM at DF00

    // the lines as the C64 sees them: true = active (low)
    private boolean exrom;
    private boolean game;
    private int bank;
    private int romhBank;
    private int control;            // EasyFlash DE02, Super Games DF00

    private Runnable linesChanged = () -> { };

    private Cartridge(String name, int type, boolean exrom, boolean game) {
        this.name = name;
        this.type = type;
        this.exromHeader = exrom;
        this.gameHeader = game;
        this.banks = 0;
    }

    private Cartridge(Cartridge c, int banks) {
        this.name = c.name;
        this.type = c.type;
        this.exromHeader = c.exromHeader;
        this.gameHeader = c.gameHeader;
        System.arraycopy(c.roml, 0, roml, 0, 64);
        System.arraycopy(c.romh, 0, romh, 0, 64);
        this.banks = banks;
        reset();
    }

    // ------------------------------------------------------------------
    // reading the .crt file
    // ------------------------------------------------------------------

    private static final byte[] SIGNATURE = "C64 CARTRIDGE   ".getBytes(StandardCharsets.US_ASCII);

    /** True when the data starts like a .crt file. */
    public static boolean isCrt(byte[] data) {
        return data.length >= 0x40 && Arrays.equals(Arrays.copyOf(data, 16), SIGNATURE);
    }

    /**
     * Reads a .crt file: header ("C64 CARTRIDGE", hardware type, EXROM and
     * GAME lines, name), then CHIP packets with bank, load address and data.
     *
     * @throws IllegalArgumentException if the file is not a .crt or its
     *         hardware type is not supported (yet)
     */
    public static Cartridge load(byte[] crt) {
        if (!isCrt(crt)) {
            throw new IllegalArgumentException("not a .crt cartridge image (no \"C64 CARTRIDGE\" header)");
        }
        int headerLength = be32(crt, 0x10);
        int type = be16(crt, 0x16);
        if (Arrays.stream(SUPPORTED).noneMatch(t -> t == type)) {
            throw new IllegalArgumentException("cartridge type " + type + " (" + typeName(type)
                    + ") is not supported yet");
        }
        // in the file 0 means the line is pulled low, i.e. active
        boolean exrom = crt[0x18] == 0;
        boolean game = crt[0x19] == 0;
        String name = new String(crt, 0x20, 32, StandardCharsets.ISO_8859_1).replace("\0", "").trim();
        Cartridge c = new Cartridge(name, type, exrom, game);
        int pos = Math.max(0x40, headerLength);
        int maxBank = -1;
        while (pos + 16 <= crt.length) {
            if (crt[pos] != 'C' || crt[pos + 1] != 'H' || crt[pos + 2] != 'I' || crt[pos + 3] != 'P') {
                throw new IllegalArgumentException("broken .crt: no CHIP packet at offset " + pos);
            }
            int length = be32(crt, pos + 4);
            int bank = be16(crt, pos + 10);
            int load = be16(crt, pos + 12);
            int size = be16(crt, pos + 14);
            if (length < 16 || pos + 16 + size > crt.length || bank > 63) {
                throw new IllegalArgumentException("broken .crt: CHIP packet at offset " + pos);
            }
            c.addChip(bank, load, crt, pos + 16, size);
            maxBank = Math.max(maxBank, bank);
            pos += length;
        }
        if (maxBank < 0) {
            throw new IllegalArgumentException("the cartridge contains no ROM");
        }
        return new Cartridge(c, maxBank + 1);
    }

    /** One CHIP packet: 4, 8 or 16 KB at 8000, A000 or E000 (smaller chips are mirrored). */
    private void addChip(int bank, int load, byte[] data, int offset, int size) {
        if (load == 0x8000 && size > 0x2000) {
            addChip(bank, 0x8000, data, offset, 0x2000);
            addChip(bank, 0xA000, data, offset + 0x2000, size - 0x2000);
            return;
        }
        byte[][] target;
        int base;
        if (load >= 0x8000 && load < 0xA000) {
            target = roml;
            base = 0x8000;
        } else if (load >= 0xA000 && load < 0xC000) {
            target = romh;
            base = 0xA000;
        } else if (load >= 0xE000) {
            target = romh;
            base = 0xE000;
        } else {
            throw new IllegalArgumentException(String.format("broken .crt: chip at %04X", load));
        }
        if (target[bank] == null) {
            target[bank] = new byte[0x2000];
        }
        byte[] b = target[bank];
        int at = load - base;
        for (int i = 0; i < size && at + i < 0x2000; i++) {
            b[at + i] = data[offset + i];
        }
        if (size <= 0x1000 && at == 0) {
            System.arraycopy(b, 0, b, 0x1000, 0x1000);       // 4 KB chip: mirrored
        } else if (size <= 0x1000 && at == 0x1000) {
            System.arraycopy(b, 0x1000, b, 0, 0x1000);
        }
    }

    private static int be16(byte[] d, int i) {
        return ((d[i] & 0xFF) << 8) | (d[i + 1] & 0xFF);
    }

    private static int be32(byte[] d, int i) {
        return (be16(d, i) << 16) | be16(d, i + 2);
    }

    // ------------------------------------------------------------------
    // writing a .crt file (for programs made with the assembler)
    // ------------------------------------------------------------------

    /**
     * A normal 8 KB (ROML) or 16 KB (ROML + ROMH at A000) cartridge as a .crt
     * file. The code usually starts with the cold and warm start vectors and
     * "CBM80" at 8004, so the KERNAL starts it at power on.
     */
    public static byte[] toCrt(String name, byte[] rom) {
        if (rom.length != 0x2000 && rom.length != 0x4000) {
            throw new IllegalArgumentException("a normal cartridge has 8 or 16 KB, not " + rom.length + " bytes");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] header = new byte[0x40];
        System.arraycopy(SIGNATURE, 0, header, 0, 16);
        header[0x13] = 0x40;
        header[0x14] = 1;                            // version 1.0
        header[0x18] = 0;                            // EXROM active
        header[0x19] = (byte) (rom.length == 0x4000 ? 0 : 1);
        byte[] n = name.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(n, 0, header, 0x20, Math.min(32, n.length));
        out.writeBytes(header);
        byte[] chip = new byte[16];
        chip[0] = 'C';
        chip[1] = 'H';
        chip[2] = 'I';
        chip[3] = 'P';
        int length = 16 + rom.length;
        chip[4] = (byte) (length >> 24);
        chip[5] = (byte) (length >> 16);
        chip[6] = (byte) (length >> 8);
        chip[7] = (byte) length;
        chip[12] = (byte) 0x80;                      // load address 8000
        chip[14] = (byte) (rom.length >> 8);
        out.writeBytes(chip);
        out.writeBytes(rom);
        return out.toByteArray();
    }

    // ------------------------------------------------------------------
    // what the C64 sees
    // ------------------------------------------------------------------

    public String getName() {
        return name;
    }

    public int getType() {
        return type;
    }

    public static String typeName(int type) {
        return type >= 0 && type < TYPE_NAMES.length ? TYPE_NAMES[type] : "unknown";
    }

    public int getBanks() {
        return banks;
    }

    public int getBank() {
        return bank;
    }

    /** /EXROM pulled low. */
    public boolean isExrom() {
        return exrom;
    }

    /** /GAME pulled low. */
    public boolean isGame() {
        return game;
    }

    /** Ultimax: /GAME low, /EXROM high. */
    public boolean isUltimax() {
        return game && !exrom;
    }

    /** The C64 sets this: it is called when /GAME or /EXROM change. */
    void setLinesChanged(Runnable r) {
        linesChanged = r == null ? () -> { } : r;
    }

    /** The reset line (the cartridge powers up in the state of its header). */
    public final void reset() {
        bank = 0;
        romhBank = 0;
        control = 0;
        if (type == EASYFLASH) {
            // the boot jumper: Ultimax, bank 0 - its E000 bank holds the reset vector
            exrom = false;
            game = true;
        } else {
            exrom = exromHeader;
            game = gameHeader;
        }
        linesChanged.run();
    }

    private void setLines(boolean newExrom, boolean newGame) {
        if (newExrom != exrom || newGame != game) {
            exrom = newExrom;
            game = newGame;
            linesChanged.run();
        }
    }

    /** ROML, 8000-9FFF. */
    public int readRoml(int address) {
        byte[] b = roml[bank];
        if (type == ZAXXON) {
            // reading the lower or upper 4 KB selects the ROMH bank
            romhBank = (address & 0x1000) != 0 ? 1 : 0;
        }
        return b == null ? 0xFF : b[address & 0x1FFF] & 0xFF;
    }

    /** ROML without the side effects of reading (debugger). */
    public int peekRoml(int address) {
        byte[] b = roml[bank];
        return b == null ? 0xFF : b[address & 0x1FFF] & 0xFF;
    }

    /** ROMH, A000-BFFF (16 KB mode) or E000-FFFF (Ultimax). */
    public int readRomh(int address) {
        int n = type == ZAXXON ? romhBank : bank;
        byte[] b = romh[n];
        if (b == null && n < 48) {
            b = romh[n | 16];                     // Ocean 256 KB: A000 chips numbered 16-31
        }
        if (b == null && n >= 16) {
            b = romh[n & 15];
        }
        return b == null ? 0xFF : b[address & 0x1FFF] & 0xFF;
    }

    /** What the VIC sees at its 3000-3FFF in Ultimax mode: the upper half of ROMH. */
    public int vicReadRomh(int address) {
        return readRomh(0x1000 | (address & 0x0FFF));
    }

    /** IO1 (DE00-DEFF) or IO2 (DF00-DFFF) read; open = the value on the bus. */
    public int readIo(int address, int open) {
        boolean io1 = (address & 0x0100) == 0;
        switch (type) {
            case SIMONS_BASIC:
                if (io1) {
                    setLines(true, false);        // read DE00: 8 KB, BASIC visible again
                }
                return open;
            case C64GS:
                if (io1) {
                    bank = 0;
                }
                return open;
            case DINAMIC:
                if (io1) {
                    bank = (address & 0xFF) % Math.max(1, banks);
                }
                return open;
            case EASYFLASH:
                return io1 ? open : ram[address & 0xFF] & 0xFF;
            default:
                return open;
        }
    }

    /** Like {@link #readIo} but without switching anything (debugger). */
    public int peekIo(int address, int open) {
        if (type == EASYFLASH && (address & 0x0100) != 0) {
            return ram[address & 0xFF] & 0xFF;
        }
        return open;
    }

    /** IO1 or IO2 written: the bank registers. */
    public void writeIo(int address, int value) {
        boolean io1 = (address & 0x0100) == 0;
        switch (type) {
            case SIMONS_BASIC:
                if (io1) {
                    setLines(true, true);         // write DE00: 16 KB
                }
                break;
            case OCEAN:
                if (io1) {
                    bank = value & 0x3F;
                }
                break;
            case MAGIC_DESK:
                if (io1) {
                    bank = value & 0x7F;
                    setLines((value & 0x80) == 0, false);   // bit 7: cartridge off
                }
                break;
            case C64GS:
                if (io1) {
                    bank = address & 0x3F;
                }
                break;
            case FUN_PLAY:
                if (io1) {
                    bank = ((value >> 3) & 7) | ((value & 1) << 3);
                    if (value == 0x86) {
                        setLines(false, false);
                    }
                }
                break;
            case SUPER_GAMES:
                if (!io1 && (control & 8) == 0) {
                    control = value;
                    bank = value & 3;
                    boolean off = (value & 4) != 0;
                    setLines(!off, !off);
                }
                break;
            case EASYFLASH:
                if (io1) {
                    if ((address & 2) == 0) {
                        bank = value & 0x3F;          // DE00
                    } else {
                        control = value;              // DE02: L . . . . M X G
                        boolean g = (value & 4) != 0 ? (value & 1) != 0 : true;
                        setLines((value & 2) != 0, g);
                    }
                } else {
                    ram[address & 0xFF] = (byte) value;
                }
                break;
            default:
                break;
        }
    }

    /** A write to ROML or ROMH in Ultimax mode: goes to the cartridge (flash is not programmed). */
    public void writeRom(int address, int value) {
        // nothing: no flash programming yet
    }

    /** A line for the debugger: type, lines, bank. */
    public String describe() {
        String lines = isUltimax() ? "Ultimax" : exrom ? (game ? "16 KB" : "8 KB") : "off";
        return String.format("%s (%s, type %d): %s, bank %d of %d", name.isEmpty() ? "cartridge" : name,
                typeName(type), type, lines, bank, banks);
    }
}
