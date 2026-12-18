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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import org.jemu.micro.mos6502.M6502Symbols;
import org.jemu.micro.mos6502.tools.M6502Asm;
import org.junit.jupiter.api.Test;

/** Assembled programs on the C64: the RASTER BARS example. */
public class C64AsmTest {

    @Test
    public void rasterBarsExample() throws IOException {
        String source;
        try (InputStream in = C64AsmTest.class.getResourceAsStream("/c64-examples/rasterbars.asm")) {
            source = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        M6502Asm.Result r = M6502Asm.assemble(source, "rasterbars.asm", M6502Symbols.resource("/mos6502/c64.sym"));
        assertTrue(r.isOk(), r.describeProblems());
        assertTrue(r.hasBasicStart());
        assertEquals(0x0801, r.getStart());

        C64 c = C64Test.boot();
        c.loadPrg(r.toPrg());
        c.type("RUN\n");
        C64Test.frames(c, 100);
        String screen = c.getScreenText();
        assertTrue(screen.contains("JEMU 6502 ASSEMBLER DEMO"), screen);
        assertTrue(screen.contains("READY."), screen);
        int irq = r.getLabels().get("irq");
        assertEquals(irq, c.peek(0x0314) | c.peek(0x0315) << 8, "the interrupt vector");

        // many colours in the left border below the text, the normal one above
        int[] px = c.getVic().getScreen();
        int w = VIC6569.SCREEN_WIDTH;
        Set<Integer> colours = new HashSet<>();
        for (int line = 130; line < 200; line++) {
            colours.add(px[(line - VIC6569.SCREEN_Y0) * w + 4]);
        }
        assertTrue(colours.size() >= 10, "colours in the bars: " + colours.size());
        int above = px[(80 - VIC6569.SCREEN_Y0) * w + 4];
        assertEquals(px[(90 - VIC6569.SCREEN_Y0) * w + 4], above);

        // BASIC still works while the bars run
        c.type("PRINT 6*7\n");
        C64Test.frames(c, 20);
        assertTrue(c.getScreenText().contains(" 42"), c.getScreenText());
    }
}
