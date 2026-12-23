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
package org.jemu.micro.via;

/**
 * The MOS/Rockwell 6522 VIA (Versatile Interface Adapter): two 8-bit ports,
 * two timers, a shift register and the interrupt logic. {@link #tick()} is
 * called once per clock cycle.
 * <p>
 * Timer 1 one-shot and free-running with output on PB7, timer 2 one-shot,
 * the shift register in the modes that shift out (on CB2), CA2/CB2 as manual
 * outputs (PCR), the inputs CA1 and CB1 with an interrupt on the edge the PCR
 * selects. The handshake modes and pulse counting are not needed by the
 * Vectrex and the 1541 and not built.
 */
public class VIA6522 {

    public static final int IFR_CA2 = 0x01;
    public static final int IFR_CA1 = 0x02;
    public static final int IFR_SR = 0x04;
    public static final int IFR_CB2 = 0x08;
    public static final int IFR_CB1 = 0x10;
    public static final int IFR_T2 = 0x20;
    public static final int IFR_T1 = 0x40;

    private int orb;
    private int ora;
    private int ddrb;
    private int ddra;
    private int inputA = 0xFF;
    private int inputB = 0xFF;
    private int t1Latch = 0xFFFF;
    private int t1Counter = 0xFFFF;
    private boolean t1Armed;
    private boolean pb7 = true;
    private int t2LatchLow = 0xFF;
    private int t2Counter = 0xFFFF;
    private boolean t2Armed;
    private int sr;
    private int srBits;
    private boolean srShifting;
    private int srPhase;
    private boolean srOut = true;
    private int acr;
    private int pcr;
    private int ifr;
    private int ier;
    private boolean ca1 = true;
    private boolean cb1 = true;

    public void reset() {
        orb = ora = ddrb = ddra = 0;
        acr = pcr = ifr = ier = 0;
        sr = 0;
        srShifting = false;
        srOut = true;
        t1Armed = t2Armed = false;
        pb7 = true;
    }

    /** One clock cycle. */
    public void tick() {
        // timer 1
        if (t1Counter == 0) {
            if ((acr & 0x40) != 0) {            // free running: reload, PB7 toggles
                ifr |= IFR_T1;
                pb7 = !pb7;
                t1Counter = t1Latch;
            } else {
                if (t1Armed) {
                    ifr |= IFR_T1;
                    pb7 = true;
                    t1Armed = false;
                }
                t1Counter = 0xFFFF;
            }
        } else {
            t1Counter--;
        }
        // timer 2 (one-shot)
        if (t2Counter == 0) {
            if (t2Armed) {
                ifr |= IFR_T2;
                t2Armed = false;
            }
            t2Counter = 0xFFFF;
        } else {
            t2Counter--;
        }
        // shift register: shifting out on CB2, one bit every two cycles
        if (srShifting) {
            if (++srPhase == 2) {
                srPhase = 0;
                srOut = (sr & 0x80) != 0;
                sr = ((sr << 1) | (sr >> 7)) & 0xFF;
                srBits++;
                int mode = (acr >> 2) & 7;
                if (srBits == 8 && mode != 4) {
                    srShifting = false;
                    ifr |= IFR_SR;
                }
                if (mode == 4) {
                    srBits &= 7;
                }
            }
        }
    }

    public int read(int reg) {
        switch (reg & 0x0F) {
            case 0x0: {
                int v = (orb & ddrb) | (inputB & ~ddrb);
                if ((acr & 0x80) != 0) {
                    v = (v & 0x7F) | (pb7 ? 0x80 : 0);
                }
                ifr &= ~(IFR_CB1 | IFR_CB2);
                return v & 0xFF;
            }
            case 0x1:
                ifr &= ~(IFR_CA1 | IFR_CA2);
                return ((ora & ddra) | (inputA & ~ddra)) & 0xFF;
            case 0xF:
                return ((ora & ddra) | (inputA & ~ddra)) & 0xFF;
            case 0x2: return ddrb;
            case 0x3: return ddra;
            case 0x4:
                ifr &= ~IFR_T1;
                return t1Counter & 0xFF;
            case 0x5: return (t1Counter >> 8) & 0xFF;
            case 0x6: return t1Latch & 0xFF;
            case 0x7: return (t1Latch >> 8) & 0xFF;
            case 0x8:
                ifr &= ~IFR_T2;
                return t2Counter & 0xFF;
            case 0x9: return (t2Counter >> 8) & 0xFF;
            case 0xA:
                ifr &= ~IFR_SR;
                startShift();
                return sr;
            case 0xB: return acr;
            case 0xC: return pcr;
            case 0xD: return getIfr();
            default: return ier | 0x80;
        }
    }

    public void write(int reg, int v) {
        v &= 0xFF;
        switch (reg & 0x0F) {
            case 0x0: orb = v; ifr &= ~(IFR_CB1 | IFR_CB2); break;
            case 0x1: ora = v; ifr &= ~(IFR_CA1 | IFR_CA2); break;
            case 0xF: ora = v; break;
            case 0x2: ddrb = v; break;
            case 0x3: ddra = v; break;
            case 0x4: case 0x6:
                t1Latch = (t1Latch & 0xFF00) | v;
                break;
            case 0x5:
                t1Latch = (t1Latch & 0x00FF) | (v << 8);
                t1Counter = t1Latch;
                ifr &= ~IFR_T1;
                t1Armed = true;
                if ((acr & 0x80) != 0) {
                    pb7 = false;
                }
                break;
            case 0x7:
                t1Latch = (t1Latch & 0x00FF) | (v << 8);
                ifr &= ~IFR_T1;
                break;
            case 0x8: t2LatchLow = v; break;
            case 0x9:
                t2Counter = (v << 8) | t2LatchLow;
                ifr &= ~IFR_T2;
                t2Armed = true;
                break;
            case 0xA:
                sr = v;
                ifr &= ~IFR_SR;
                startShift();
                break;
            case 0xB:
                acr = v;
                if ((acr & 0x80) == 0) {
                    pb7 = true;
                }
                break;
            case 0xC: pcr = v; break;
            case 0xD: ifr &= ~(v & 0x7F); break;
            default:
                if ((v & 0x80) != 0) {
                    ier |= v & 0x7F;
                } else {
                    ier &= ~v & 0x7F;
                }
                break;
        }
    }

    /** Reading or writing SR starts shifting in the shift-out modes. */
    private void startShift() {
        int mode = (acr >> 2) & 7;
        if (mode >= 4) {
            srShifting = true;
            srBits = 0;
            srPhase = 0;
        }
    }

    private int getIfr() {
        int f = ifr & 0x7F;
        return (f & ier) != 0 ? f | 0x80 : f;
    }

    /** What {@link #read} would return, without its side effects (for debuggers). */
    public int peek(int reg) {
        switch (reg & 0x0F) {
            case 0x0: {
                int v = (orb & ddrb) | (inputB & ~ddrb);
                if ((acr & 0x80) != 0) {
                    v = (v & 0x7F) | (pb7 ? 0x80 : 0);
                }
                return v & 0xFF;
            }
            case 0x1: case 0xF: return ((ora & ddra) | (inputA & ~ddra)) & 0xFF;
            case 0x4: return t1Counter & 0xFF;
            case 0x8: return t2Counter & 0xFF;
            case 0xA: return sr;
            default: return read(reg);
        }
    }

    /** True while the IRQ output is active. */
    public boolean irq() {
        return (ifr & ier & 0x7F) != 0;
    }

    /** Level of the CA1 input; the edge chosen by PCR bit 0 (0 = falling, 1 = rising) sets IFR bit 1. */
    public void setCA1(boolean level) {
        if (level != ca1) {
            boolean rising = level;
            if (rising == ((pcr & 0x01) != 0)) {
                ifr |= IFR_CA1;
            }
            ca1 = level;
        }
    }

    /** Level of the CB1 input; the edge chosen by PCR bit 4 sets IFR bit 4. */
    public void setCB1(boolean level) {
        if (level != cb1) {
            boolean rising = level;
            if (rising == ((pcr & 0x10) != 0)) {
                ifr |= IFR_CB1;
            }
            cb1 = level;
        }
    }

    /** The register values as the CPU wrote them (port B output latch). */
    public int getOrb() {
        return orb;
    }

    public int getDdrb() {
        return ddrb;
    }

    public int getOra() {
        return ora;
    }

    public int getDdra() {
        return ddra;
    }

    /** What port A puts on its pins (inputs read as the device drives them). */
    public int portA() {
        return ((ora & ddra) | (inputA & ~ddra)) & 0xFF;
    }

    /** What port B puts on its pins, PB7 from timer 1 if enabled. */
    public int portB() {
        int v = (orb & ddrb) | (inputB & ~ddrb);
        if ((acr & 0x80) != 0) {
            v = (v & 0x7F) | (pb7 ? 0x80 : 0);
        }
        return v & 0xFF;
    }

    public void setInputA(int v) {
        inputA = v & 0xFF;
    }

    public void setInputB(int v) {
        inputB = v & 0xFF;
    }

    /** CA2 as set by the PCR (manual output modes; otherwise high). */
    public boolean ca2() {
        return ((pcr >> 1) & 7) != 6;
    }

    /** CB2: the shift register's output in its shift-out modes, else as set by the PCR. */
    public boolean cb2() {
        int mode = (acr >> 2) & 7;
        if (mode >= 4) {
            return srOut;
        }
        return ((pcr >> 5) & 7) != 6;
    }

    /** A few lines for the debugger. */
    public String describe() {
        return String.format("VIA  ORB %02X ORA %02X DDRB %02X DDRA %02X  ACR %02X PCR %02X  IFR %02X IER %02X%n"
                + "     T1 %04X (latch %04X)%s PB7 %d   T2 %04X%s   SR %02X%s",
                orb, ora, ddrb, ddra, acr, pcr, getIfr(), ier, t1Counter, t1Latch, t1Armed ? " running" : "",
                pb7 ? 1 : 0, t2Counter, t2Armed ? " running" : "", sr, srShifting ? " shifting" : "");
    }
}
