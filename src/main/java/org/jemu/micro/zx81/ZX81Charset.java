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
package org.jemu.micro.zx81;

/**
 * The character set of the ZX81 (not ASCII): codes 0-63, +128 inverse.
 */
public final class ZX81Charset {

    /** Codes 0-63 as text; graphics characters are shown as '#'. */
    private static final String CHARS =
            " ##########\"£$:?()><=+-*/;,.0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    private ZX81Charset() {
    }

    /** ASCII to ZX81 code ('?' for characters the ZX81 does not have). */
    public static int fromAscii(char ch) {
        char c = Character.toUpperCase(ch);
        int i = CHARS.indexOf(c, c == ' ' ? 0 : 11);
        return i < 0 ? 15 : i;
    }

    /** ZX81 code (0-63, inverse 128-191) to text. */
    public static char toAscii(int code) {
        int c = code & 0x3F;
        return code > 0xBF || (code > 0x3F && code < 0x80) ? '~' : CHARS.charAt(c);
    }

    /**
     * The text of the display file: 24 lines of up to 32 characters
     * (inverse characters as their normal ones).
     */
    public static String screenText(ZX81 zx) {
        int addr = zx.peek16(0x400C); // D_FILE
        StringBuilder sb = new StringBuilder();
        int lines = 0;
        int guard = 0;
        addr++; // the display file starts with HALT
        while (lines < 24 && guard++ < 1000) {
            int v = zx.peek(addr++);
            if (v == 0x76) {
                sb.append('\n');
                lines++;
            } else {
                sb.append(toAscii(v));
            }
        }
        return sb.toString();
    }
}
