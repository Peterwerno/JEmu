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
package org.jemu.micro.uc2000;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/**
 * Memory of the Seiko UC-2000 (Cal. UW01/UW02).
 *
 * The 8 KB address space consists of 6 KB internal mask ROM (the firmware,
 * byte addresses 0x0000-0x17FF) followed by 2 KB external RAM (0x1800-0x1FFF)
 * that holds the user application. Instructions are 16 bit wide and stored
 * big endian; the program counter is a 12 bit word address.
 *
 * The external RAM is additionally accessed byte-wise through the SA
 * (storage address) register, which auto-increments.
 *
 * Behaviour ported from Emulator2000 by azya52 (CC0),
 * https://github.com/azya52/Emulator2000
 *
 * @author Peter Werno
 */
public class UC2000Memory {

    public static final int INTERNAL_SIZE = 6 * 1024;
    public static final int EXTERNAL_OFFSET = 6 * 1024;
    public static final int EXTERNAL_SIZE = 2 * 1024;
    public static final int MEM_SIZE = 8 * 1024;

    private final byte[] memory = new byte[MEM_SIZE];
    private int regSA = 0;

    /**
     * Returns the 16 bit opcode at the given word address.
     *
     * @param pc (int) program counter (word address, 12 bit)
     * @return the opcode (int, 0..0xFFFF)
     */
    public int getOpcode(int pc) {
        int addr = (pc & 0xFFF) << 1;
        return (Byte.toUnsignedInt(this.memory[addr]) << 8) | Byte.toUnsignedInt(this.memory[addr + 1]);
    }

    /**
     * Reads the external RAM byte at SA and increments SA.
     *
     * @return the byte (int, 0..255)
     */
    public int readExternal() {
        int value = Byte.toUnsignedInt(this.memory[EXTERNAL_OFFSET + this.regSA]);
        this.regSA = (this.regSA + 1) & 0x7FF;
        return value;
    }

    /**
     * Reads the low nibble of the external RAM byte at SA (SA unchanged).
     *
     * @return the nibble (int, 0..15)
     */
    public int readNibbleExternal() {
        return this.memory[EXTERNAL_OFFSET + this.regSA] & 0x0F;
    }

    /**
     * Writes a byte to external RAM at SA and increments SA.
     *
     * @param value (int) the byte value
     */
    public void writeExternal(int value) {
        this.memory[EXTERNAL_OFFSET + this.regSA] = (byte)value;
        this.regSA = (this.regSA + 1) & 0x7FF;
    }

    public int getSA() {
        return this.regSA;
    }

    public void setSA(int value) {
        this.regSA = value & 0x7FF;
    }

    /**
     * Raw byte access to the whole 8 KB address space (for debuggers / tests).
     *
     * @param address (int) byte address 0..0x1FFF
     * @return the byte (int, 0..255)
     */
    public int readByte(int address) {
        return Byte.toUnsignedInt(this.memory[address & 0x1FFF]);
    }

    /**
     * Raw byte write to the whole 8 KB address space (for debuggers / tests).
     *
     * @param address (int) byte address 0..0x1FFF
     * @param value (int) the byte value
     */
    public void writeByte(int address, int value) {
        this.memory[address & 0x1FFF] = (byte)value;
    }

    /**
     * Loads the firmware into the internal ROM area. Shorter images are
     * padded with zeroes, longer images are truncated.
     *
     * @param image (byte[]) the ROM image
     */
    public void setInternal(byte[] image) {
        Arrays.fill(this.memory, 0, INTERNAL_SIZE, (byte)0);
        System.arraycopy(image, 0, this.memory, 0, Math.min(image.length, INTERNAL_SIZE));
    }

    /**
     * Loads an application image into the external RAM. Shorter images are
     * padded with zeroes, longer images are truncated.
     *
     * @param image (byte[]) the RAM image
     */
    public void setExternal(byte[] image) {
        Arrays.fill(this.memory, EXTERNAL_OFFSET, MEM_SIZE, (byte)0);
        System.arraycopy(image, 0, this.memory, EXTERNAL_OFFSET, Math.min(image.length, EXTERNAL_SIZE));
    }

    public void setInternal(InputStream in) throws IOException {
        setInternal(in.readAllBytes());
    }

    public void setExternal(InputStream in) throws IOException {
        setExternal(in.readAllBytes());
    }
}
