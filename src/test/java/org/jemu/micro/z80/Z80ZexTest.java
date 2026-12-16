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
package org.jemu.micro.z80;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.jemu.micro.z80.cpm.CpmRunner;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Runs Frank D. Cringle's Z80 instruction exercisers ZEXDOC and ZEXALL.
 * <p>
 * The programs are GPL and therefore not part of JEmu; they are looked for in
 * the directory given by the system property {@code jemu.zex} (e.g.
 * {@code mvn test -Djemu.zex=../z80tests}). Each run takes about a minute,
 * so without the property the tests are skipped.
 */
public class Z80ZexTest {

    private static void exercise(String name) throws Exception {
        String dir = System.getProperty("jemu.zex");
        Assumptions.assumeTrue(dir != null, "-Djemu.zex=<directory> not set");
        Path file = Path.of(dir, name);
        Assumptions.assumeTrue(Files.exists(file), file + " not found");

        StringBuilder out = new StringBuilder();
        CpmRunner runner = new CpmRunner(Files.readAllBytes(file), out);
        assertTrue(runner.run(60_000_000_000L), "did not finish:\n" + out);
        String text = out.toString();
        assertTrue(text.contains("Tests complete"), text);
        assertFalse(text.contains("ERROR"), text);
    }

    @Test
    public void zexdoc() throws Exception {
        exercise("zexdoc.com");
    }

    @Test
    public void zexall() throws Exception {
        exercise("zexall.com");
    }
}
