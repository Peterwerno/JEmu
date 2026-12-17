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
package org.jemu.micro.mos6502;

/**
 * The MOS 6510 of the Commodore 64: a 6502 with a 6-bit I/O port built in.
 * Address 0x0000 is the data direction register (1 = output), 0x0001 the
 * port. Writes to both addresses also go to the bus, as on the C64, where
 * the RAM below gets the value.
 */
public class MOS6510 extends MOS6502 {

    /** Notified when the port output changes (e.g. the C64's memory banking). */
    public interface PortListener {
        /**
         * @param value the port register
         * @param direction the data direction register (1 = output)
         */
        void portChanged(int value, int direction);
    }

    private final M6502Bus external;
    private int direction;
    private int port;
    private int inputs = 0xFF;
    private PortListener listener;

    public MOS6510(M6502Bus external) {
        super(null);
        this.external = external;
        setBus(new M6502Bus() {
            @Override
            public int read(int address) {
                if (address == 0) {
                    external.read(address);
                    return direction;
                }
                if (address == 1) {
                    external.read(address);
                    return (port & direction) | (inputs & ~direction & 0xFF);
                }
                return external.read(address);
            }

            @Override
            public void write(int address, int value) {
                if (address == 0) {
                    direction = value & 0xFF;
                    portChanged();
                } else if (address == 1) {
                    port = value & 0xFF;
                    portChanged();
                }
                external.write(address, value);
            }
        });
    }

    private void portChanged() {
        if (listener != null) {
            listener.portChanged(port, direction);
        }
    }

    public void setPortListener(PortListener listener) {
        this.listener = listener;
    }

    /** The levels of the port pins that are inputs (bits with direction 0). */
    public void setPortInputs(int levels) {
        inputs = levels & 0xFF;
    }

    public int getPortDirection() {
        return direction;
    }

    public int getPort() {
        return port;
    }

    /** What the port pins show: outputs from the register, inputs from outside. */
    public int getPortPins() {
        return (port & direction) | (inputs & ~direction & 0xFF);
    }

    public M6502Bus getExternalBus() {
        return external;
    }
}
