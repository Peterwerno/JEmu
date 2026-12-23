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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Runs the classic 8080 test programs: TST8080 (Microcosm), 8080PRE and
 * 8080EXM (Ian Bartholomew's exerciser, after ZEXALL) and CPUTEST
 * (Supersoft Diagnostics II).
 * <p>
 * The programs are not part of JEmu; they are looked for in the directory
 * given by the system property {@code jemu.8080tests} (e.g.
 * {@code mvn test -Djemu.8080tests=../8080tests}). 8080EXM runs about 24
 * billion states (half a minute or more).
 */
public class I8080SuiteTest {

    private static String run(String name, long states) throws Exception {
        String dir = System.getProperty("jemu.8080tests");
        Assumptions.assumeTrue(dir != null, "-Djemu.8080tests=<directory> not set");
        Path file = Path.of(dir, name);
        Assumptions.assumeTrue(Files.exists(file), file + " not found");
        StringBuilder out = new StringBuilder();
        I8080Cpm cpm = new I8080Cpm(Files.readAllBytes(file), out);
        assertTrue(cpm.run(states), "did not finish:\n" + out);
        return out.toString();
    }

    @Test
    public void tst8080() throws Exception {
        assertTrue(run("TST8080.COM", 1_000_000).contains("CPU IS OPERATIONAL"));
    }

    @Test
    public void pre8080() throws Exception {
        String text = run("8080PRE.COM", 1_000_000);
        assertTrue(text.contains("8080 Preliminary tests complete"), text);
    }

    @Test
    public void cputest() throws Exception {
        String text = run("CPUTEST.COM", 1_000_000_000L);
        assertTrue(text.contains("CPU TESTS OK"), text);
    }

    @Test
    public void exm8080() throws Exception {
        String text = run("8080EXM.COM", 30_000_000_000L);
        assertTrue(text.contains("Tests complete"), text);
        assertFalse(text.contains("ERROR"), text);
    }
}
