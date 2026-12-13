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

/**
 * Sound output of the UC-2000 (controlled through SR15).
 * Times are given in seconds of emulated time.
 *
 * @author Peter Werno
 */
public interface UC2000Beeper {

    void beep(double time);

    void startTremolo(double time);

    void stopTremolo(double time);

    /** A beeper that stays silent. */
    UC2000Beeper NONE = new UC2000Beeper() {
        @Override public void beep(double time) { }
        @Override public void startTremolo(double time) { }
        @Override public void stopTremolo(double time) { }
    };
}
