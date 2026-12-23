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

import org.jemu.micro.debug.CpuDebugger;
import org.jemu.micro.z80.Z80;
import org.jemu.micro.z80.Z80RamBus;
import org.jemu.micro.z80.tools.Z80View;

/**
 * Runs a CP/M .COM program that only uses the console (BDOS functions 1, 2,
 * 6, 9, 10, 11 and 12). Enough for test programs such as ZEXDOC and ZEXALL.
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
    private final CpuDebugger debugger = new CpuDebugger(cpu::getPC, cpu::getSP);

    {
        debugger.setReturnTest(a -> Z80View.isReturn(bus::read, a));
    }
    private final Appendable out;
    private final StringBuilder input = new StringBuilder();
    private final StringBuilder line = new StringBuilder();
    private boolean finished;
    private boolean waiting;
    private boolean blockingInput;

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

    /**
     * Characters for console input (BDOS 1, 6 and 10). Use '\r' for Return.
     * May be called from another thread.
     */
    public void type(String text) {
        synchronized (input) {
            input.append(text);
        }
    }

    /**
     * Blocking input (for an interactive console): BDOS 1 and 10 wait for
     * typed characters instead of returning ^Z. Default false.
     */
    public void setBlockingInput(boolean blocking) {
        this.blockingInput = blocking;
    }

    public boolean isFinished() {
        return finished;
    }

    /** True while the program waits for console input (blocking mode). */
    public boolean isWaitingForInput() {
        return waiting;
    }

    /**
     * Runs until the program ends (jump to 0), the T-state limit is reached
     * or (blocking mode) the program waits for input.
     *
     * @param maxTStates absolute limit for the CPU's T-state counter (0 = none)
     * @return true if the program ended
     */
    public boolean run(long maxTStates) throws IOException {
        waiting = false;
        while (!finished) {
            int pc = cpu.getPC();
            if (debugger.check(pc)) {
                break;                              // held by the debugger
            }
            if (pc == BDOS) {
                if (!bdos()) {
                    waiting = true;
                    break;
                }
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

    public CpuDebugger getDebugger() {
        return debugger;
    }

    /** One instruction for the debugger; at the BDOS address the BDOS function. */
    public void debugStep() throws IOException {
        if (finished) {
            return;
        }
        int pc = cpu.getPC();
        if (pc == BDOS) {
            if (bdos()) {
                cpu.runNextOpCode();                // the RET
            }
        } else if (pc == 0) {
            finished = true;
        } else {
            cpu.runNextOpCode();
        }
    }

    /**
     * Executes the BDOS function in C (the RET at the trap follows).
     *
     * @return false if it has to wait for input (PC stays at the trap)
     */
    private boolean bdos() throws IOException {
        int function = cpu.getC();
        switch (function) {
            case 0: // system reset
                finished = true;
                break;
            case 1: { // console input with echo
                int ch = nextInput();
                if (ch < 0) {
                    return false;
                }
                if (ch >= ' ' || ch == '\r' || ch == '\n' || ch == 8) {
                    out.append((char) ch);
                }
                cpu.setA(ch);
                break;
            }
            case 2: // console output
                out.append((char) cpu.getE());
                break;
            case 6: // direct console I/O
                if (cpu.getE() == 0xFF) {
                    int ch = nextInput();
                    cpu.setA(ch < 0 ? 0 : ch);
                } else if (cpu.getE() < 0xFD) {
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
            case 10: // read console buffer
                if (!readLine()) {
                    return false;
                }
                break;
            case 11: // console status
                synchronized (input) {
                    cpu.setA(input.length() == 0 ? 0 : 0xFF);
                }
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
        return true;
    }

    /**
     * BDOS 10: line input with echo and backspace into the buffer at DE
     * (byte 0 = size, byte 1 = length, then the characters).
     *
     * @return false if the line is not complete yet (blocking mode)
     */
    private boolean readLine() throws IOException {
        int buffer = cpu.getDE();
        int max = bus.read(buffer);
        while (true) {
            int ch = nextInput();
            if (ch < 0) {
                return false;
            }
            if (ch == '\r' || ch == '\n') {
                out.append('\r').append('\n');
                break;
            }
            if (ch == 8 || ch == 0x7F) {
                if (line.length() > 0) {
                    line.deleteCharAt(line.length() - 1);
                    out.append((char) 8).append(' ').append((char) 8);
                }
            } else if (ch >= ' ' && line.length() < max) {
                line.append((char) ch);
                out.append((char) ch);
            }
        }
        bus.write(buffer + 1, line.length());
        for (int k = 0; k < line.length(); k++) {
            bus.write(buffer + 2 + k, line.charAt(k));
        }
        line.setLength(0);
        return true;
    }

    /** The next typed character, -1 if none (blocking mode) or ^Z. */
    private int nextInput() {
        synchronized (input) {
            if (input.length() == 0) {
                return blockingInput ? -1 : 0x1A;
            }
            char ch = input.charAt(0);
            input.deleteCharAt(0);
            return ch & 0xFF;
        }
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
