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
package org.jemu.micro.z80.cpm;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.jemu.micro.z80.Z80;
import org.jemu.micro.z80.Z80RamBus;

/**
 * Runs a CP/M .COM program that only uses the console (BDOS functions 1, 2,
 * 6, 9, 11 and 12). Enough for test programs such as ZEXDOC and ZEXALL.
 * <p>
 * Memory: the program is loaded at 0x0100, the BDOS entry at 0x0005 jumps to
 * a trap at {@value #BDOS}; a jump to 0x0000 (warm boot) ends the run.
 * <pre>
 *   java -cp jemu.jar org.jemu.micro.z80.cpm.CpmRunner zexdoc.com
 * </pre>
 */
public class CpmRunner {

    /** Address of the BDOS trap (also the top of the TPA). */
    public static final int BDOS = 0xFE00;

    private final Z80RamBus bus = new Z80RamBus();
    private final Z80 cpu = new Z80(bus);
    private final Appendable out;
    private final StringBuilder input = new StringBuilder();
    private boolean finished;

    /**
     * @param program the .COM file contents
     * @param out where the console output goes
     */
    public CpmRunner(byte[] program, Appendable out) {
        this.out = out;
        bus.load(0x0100, program);
        bus.load(0x0000, 0xC3, 0x00, 0x00);                    // JP 0 (warm boot)
        bus.load(0x0005, 0xC3, BDOS & 0xFF, BDOS >> 8);        // JP BDOS
        bus.load(BDOS, 0xC9);                                  // RET
        cpu.setPC(0x0100);
        cpu.setSP(BDOS - 2);
        bus.load(BDOS - 2, 0x00, 0x00);                        // return to 0
    }

    public Z80 getCpu() {
        return cpu;
    }

    public Z80RamBus getBus() {
        return bus;
    }

    /** Characters for console input (BDOS 1 and 6). */
    public void type(String text) {
        input.append(text);
    }

    public boolean isFinished() {
        return finished;
    }

    /**
     * Runs until the program ends (jump to 0) or the T-state limit is reached.
     *
     * @param maxTStates limit (0 = none)
     * @return true if the program ended
     */
    public boolean run(long maxTStates) throws IOException {
        while (!finished) {
            int pc = cpu.getPC();
            if (pc == BDOS) {
                bdos();
            } else if (pc == 0x0000) {
                finished = true;
                break;
            }
            cpu.runNextOpCode();
            if (maxTStates > 0 && cpu.getTStates() >= maxTStates) {
                break;
            }
        }
        return finished;
    }

    private void bdos() throws IOException {
        int function = cpu.getC();
        switch (function) {
            case 0: // system reset
                finished = true;
                break;
            case 1: // console input
                cpu.setA(nextInput());
                break;
            case 2: // console output
                out.append((char) cpu.getE());
                break;
            case 6: // direct console I/O
                if (cpu.getE() == 0xFF) {
                    cpu.setA(input.length() == 0 ? 0 : nextInput());
                } else {
                    out.append((char) cpu.getE());
                }
                break;
            case 9: { // print string up to '$'
                int addr = cpu.getDE();
                for (int n = 0; n < 0x10000; n++) {
                    int ch = bus.read(addr);
                    if (ch == '$') {
                        break;
                    }
                    out.append((char) ch);
                    addr = (addr + 1) & 0xFFFF;
                }
                break;
            }
            case 11: // console status
                cpu.setA(input.length() == 0 ? 0 : 0xFF);
                break;
            case 12: // version: CP/M 2.2
                cpu.setHL(0x0022);
                cpu.setA(0x22);
                cpu.setB(0x00);
                break;
            default:
                cpu.setA(0xFF);
                break;
        }
        if (function != 12) {
            cpu.setHL(cpu.getA()); // 8-bit results are returned in A and L
        }
    }

    private int nextInput() {
        if (input.length() == 0) {
            return 0x1A; // ^Z
        }
        char ch = input.charAt(0);
        input.deleteCharAt(0);
        return ch;
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 1) {
            System.err.println("Usage: CpmRunner program.com");
            System.exit(1);
        }
        byte[] program = Files.readAllBytes(Path.of(args[0]));
        Appendable console = new Appendable() {
            @Override
            public Appendable append(CharSequence csq) {
                System.out.print(csq);
                System.out.flush();
                return this;
            }

            @Override
            public Appendable append(CharSequence csq, int start, int end) {
                return append(csq.subSequence(start, end));
            }

            @Override
            public Appendable append(char ch) {
                System.out.print(ch);
                System.out.flush();
                return this;
            }
        };
        CpmRunner runner = new CpmRunner(program, console);
        long start = System.nanoTime();
        runner.run(0);
        double seconds = (System.nanoTime() - start) / 1e9;
        long t = runner.getCpu().getTStates();
        System.out.printf("%n%,d T-states in %.1f s (%.0f MHz)%n", t, seconds, t / seconds / 1e6);
    }
}
