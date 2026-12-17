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
package org.jemu.micro.kim1;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads programs for the KIM-1: MOS paper tape (.ptp, lines
 * ";LLAAAADD...CCCC", the format of the KIM-1 TTY), Intel HEX (":LLAAAATT...")
 * and plain binary files with a start address.
 */
public final class KIM1Program {

    /** A block of bytes at an address. */
    public record Block(int address, byte[] data) {
    }

    private KIM1Program() {
    }

    /** Recognizes the format and returns the blocks (binary needs an address). */
    public static List<Block> parse(byte[] file, int binaryAddress) {
        String text = new String(file, java.nio.charset.StandardCharsets.ISO_8859_1).trim();
        if (text.startsWith(";")) {
            return parsePaperTape(text);
        }
        if (text.startsWith(":")) {
            return parseIntelHex(text);
        }
        return List.of(new Block(binaryAddress, file));
    }

    /** True if the file is a text format that contains its own addresses. */
    public static boolean hasAddresses(byte[] file) {
        int i = 0;
        while (i < file.length && Character.isWhitespace(file[i])) {
            i++;
        }
        return i < file.length && (file[i] == ';' || file[i] == ':');
    }

    /** MOS paper tape: ;LL AAAA DD.. CCCC (checksum = sum of all bytes), ;00 at the end. */
    public static List<Block> parsePaperTape(String text) {
        List<Block> blocks = new ArrayList<>();
        for (String raw : text.split("\\R")) {
            String line = raw.trim();
            if (!line.startsWith(";") || line.length() < 3) {
                continue;
            }
            int count = Integer.parseInt(line.substring(1, 3), 16);
            if (count == 0) {
                break;
            }
            int address = Integer.parseInt(line.substring(3, 7), 16);
            byte[] data = new byte[count];
            int sum = count + (address >> 8) + (address & 0xFF);
            for (int i = 0; i < count; i++) {
                int v = Integer.parseInt(line.substring(7 + 2 * i, 9 + 2 * i), 16);
                data[i] = (byte) v;
                sum += v;
            }
            int check = Integer.parseInt(line.substring(7 + 2 * count, 11 + 2 * count), 16);
            if ((sum & 0xFFFF) != check) {
                throw new IllegalArgumentException("checksum error in line " + line);
            }
            blocks.add(new Block(address, data));
        }
        return blocks;
    }

    /** Intel HEX, record types 00 (data) and 01 (end). */
    public static List<Block> parseIntelHex(String text) {
        List<Block> blocks = new ArrayList<>();
        for (String raw : text.split("\\R")) {
            String line = raw.trim();
            if (!line.startsWith(":") || line.length() < 11) {
                continue;
            }
            int count = Integer.parseInt(line.substring(1, 3), 16);
            int address = Integer.parseInt(line.substring(3, 7), 16);
            int type = Integer.parseInt(line.substring(7, 9), 16);
            if (type == 1) {
                break;
            }
            if (type != 0) {
                continue;
            }
            byte[] data = new byte[count];
            int sum = count + (address >> 8) + (address & 0xFF) + type;
            for (int i = 0; i < count; i++) {
                int v = Integer.parseInt(line.substring(9 + 2 * i, 11 + 2 * i), 16);
                data[i] = (byte) v;
                sum += v;
            }
            int check = Integer.parseInt(line.substring(9 + 2 * count, 11 + 2 * count), 16);
            if (((sum + check) & 0xFF) != 0) {
                throw new IllegalArgumentException("checksum error in line " + line);
            }
            blocks.add(new Block(address, data));
        }
        return blocks;
    }

    /** Writes the blocks into the KIM-1; returns the lowest address. */
    public static int load(KIM1 kim, List<Block> blocks) {
        int lowest = 0xFFFF;
        for (Block b : blocks) {
            for (int i = 0; i < b.data().length; i++) {
                kim.poke(b.address() + i, b.data()[i]);
            }
            lowest = Math.min(lowest, b.address());
        }
        return lowest;
    }

    /** Creates MOS paper tape text for a memory range. */
    public static String toPaperTape(KIM1 kim, int start, int end) {
        StringBuilder sb = new StringBuilder();
        int lines = 0;
        for (int a = start; a <= end; a += 24) {
            int count = Math.min(24, end - a + 1);
            int sum = count + (a >> 8) + (a & 0xFF);
            sb.append(String.format(";%02X%04X", count, a));
            for (int i = 0; i < count; i++) {
                int v = kim.peek(a + i);
                sb.append(String.format("%02X", v));
                sum += v;
            }
            sb.append(String.format("%04X%n", sum & 0xFFFF));
            lines++;
        }
        sb.append(String.format(";00%04X%04X%n", lines, lines));
        return sb.toString();
    }
}
