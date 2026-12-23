/*
 * Copyright (C) 2021, 2026 peter.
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
package org.jemu.micro.i8080;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Runs a CP/M .COM program on the 8080 with just enough of CP/M around it
 * for test programs: the program at 0x100, BDOS functions 2 (print the
 * character in E) and 9 (print the string at DE up to '$') at address 5,
 * a jump to 0 ends the program.
 */
public class I8080Cpm {

    private final int[] mem = new int[0x10000];
    private final I8080 cpu;
    private final Appendable out;

    public I8080Cpm(byte[] program, Appendable out) {
        this.out = out;
        for (int i = 0; i < program.length; i++) {
            mem[0x100 + i] = program[i] & 0xFF;
        }
        mem[5] = 0xC9;              // RET; the call is handled before it runs
        mem[6] = 0x00;              // "top of memory" for programs that read it
        mem[7] = 0xF0;
        cpu = new I8080(new I8080Bus() {
            @Override
            public int read(int address) {
                return mem[address];
            }

            @Override
            public void write(int address, int value) {
                mem[address] = value;
            }
        });
        cpu.setPC(0x100);
        cpu.setSP(0xF000);
    }

    public I8080 getCpu() {
        return cpu;
    }

    /**
     * Runs until the program jumps to 0 or the given number of states is used.
     *
     * @return true if the program ended
     */
    public boolean run(long maxStates) throws IOException {
        long start = cpu.getStates();
        while (cpu.getStates() - start < maxStates) {
            int pc = cpu.getPC();
            if (pc == 0) {
                return true;
            }
            if (pc == 5) {
                bdos();
            }
            cpu.runNextOpCode();
        }
        return false;
    }

    private void bdos() throws IOException {
        switch (cpu.getC()) {
            case 2 -> out.append((char) cpu.getE());
            case 9 -> {
                for (int a = cpu.getDE(); mem[a] != '$'; a = (a + 1) & 0xFFFF) {
                    out.append((char) mem[a]);
                }
            }
            default -> {
            }
        }
    }

    /** Runs a .COM file and prints what it prints: {@code I8080Cpm prog.com}. */
    public static void main(String[] args) throws IOException {
        I8080Cpm cpm = new I8080Cpm(Files.readAllBytes(Path.of(args[0])), System.out);
        long t = System.nanoTime();
        cpm.run(Long.MAX_VALUE);
        System.out.printf("%n[%,d states in %.1f s]%n", cpm.getCpu().getStates(), (System.nanoTime() - t) / 1e9);
    }
}
