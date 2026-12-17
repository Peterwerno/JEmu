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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Runs the big 6502 test suites, which are not part of JEmu:
 * <ul>
 * <li>Klaus Dormann's functional test (GPL), directory given with
 * {@code -Djemu.6502tests=../6502tests} (a clone of
 * github.com/Klaus2m5/6502_65C02_functional_tests);</li>
 * <li>Tom Harte's single step tests (MIT), directory with the 256 JSON
 * files given with {@code -Djemu.harte=../65x02/6502/v1} (from
 * github.com/SingleStepTests/65x02). Every test compares registers, memory
 * and every single bus cycle.</li>
 * </ul>
 * Without the properties the tests are skipped.
 */
public class MOS6502SuiteTest {

    // ------------------------------------------------------------------
    // Klaus Dormann
    // ------------------------------------------------------------------

    @Test
    public void klausDormannFunctionalTest() throws IOException {
        String dir = System.getProperty("jemu.6502tests");
        Assumptions.assumeTrue(dir != null, "-Djemu.6502tests=<directory> not set");
        Path bin = Path.of(dir, "bin_files", "6502_functional_test.bin");
        Assumptions.assumeTrue(Files.exists(bin), bin + " not found");
        int success = successAddress(Path.of(dir, "bin_files", "6502_functional_test.lst"));

        M6502RamBus ram = new M6502RamBus();
        ram.load(0, Files.readAllBytes(bin));
        MOS6502 cpu = new MOS6502(ram);
        cpu.setPC(0x0400);
        int last = -1;
        long instructions = 0;
        while (cpu.getPC() != last && instructions < 200_000_000L) {
            last = cpu.getPC();
            cpu.runNextOpCode();
            instructions++;
        }
        assertEquals(String.format("%04X", success), String.format("%04X", cpu.getPC()),
                "trapped at " + String.format("%04X", cpu.getPC()) + " after " + instructions
                + " instructions (test number in $0200: " + ram.read(0x0200) + ")");
    }

    /** The address of the "success" trap, from the listing (default 0x3469). */
    private static int successAddress(Path listing) throws IOException {
        if (Files.exists(listing)) {
            java.util.regex.Pattern line = java.util.regex.Pattern.compile("^([0-9a-fA-F]{4})\\s*:\\s*4c");
            for (String l : Files.readAllLines(listing, java.nio.charset.StandardCharsets.ISO_8859_1)) {
                java.util.regex.Matcher m = line.matcher(l);
                if (l.contains("test passed, no errors") && m.find()) {
                    return Integer.parseInt(m.group(1), 16);
                }
            }
        }
        return 0x3469;
    }

    // ------------------------------------------------------------------
    // Tom Harte
    // ------------------------------------------------------------------

    @Test
    public void tomHarteSingleStepTests() throws IOException {
        String dir = System.getProperty("jemu.harte");
        Assumptions.assumeTrue(dir != null, "-Djemu.harte=<directory> not set");
        Path path = Path.of(dir);
        Assumptions.assumeTrue(Files.isDirectory(path), dir + " not found");
        List<String> failures = new ArrayList<>();
        int files = 0;
        int tests = 0;
        try (Stream<Path> list = Files.list(path)) {
            for (Path file : list.filter(f -> f.toString().endsWith(".json")).sorted().toList()) {
                int op = Integer.parseInt(file.getFileName().toString().substring(0, 2), 16);
                if (M6502Opcodes.MNEMONIC[op].equals("JAM")) {
                    continue; // the jammed CPU only puts garbage on the bus
                }
                files++;
                int failed = 0;
                for (Object t : (List<?>) new Json(Files.readString(file)).parse()) {
                    tests++;
                    String error = runHarte((Map<?, ?>) t);
                    if (error != null && failed++ < 2) {
                        failures.add(String.format("%02X %s: %s", op, ((Map<?, ?>) t).get("name"), error));
                    }
                }
            }
        }
        assertTrue(files > 0, "no JSON files in " + dir);
        assertTrue(failures.isEmpty(), failures.size() + " failures in " + tests + " tests:\n"
                + String.join("\n", failures.subList(0, Math.min(failures.size(), 60))));
    }

    /** Runs one test, returns null or what is wrong. */
    static String runHarte(Map<?, ?> test) {
        Map<?, ?> initial = (Map<?, ?>) test.get("initial");
        Map<?, ?> expected = (Map<?, ?>) test.get("final");
        List<String> trace = new ArrayList<>();
        M6502RamBus ram = new M6502RamBus() {
            @Override
            public int read(int address) {
                int v = super.read(address);
                trace.add(address + "," + v + ",read");
                return v;
            }

            @Override
            public void write(int address, int value) {
                super.write(address, value);
                trace.add(address + "," + value + ",write");
            }
        };
        for (Object cell : (List<?>) initial.get("ram")) {
            List<?> c = (List<?>) cell;
            ram.getRam()[num(c.get(0))] = (byte) num(c.get(1));
        }
        MOS6502 cpu = new MOS6502(ram);
        cpu.setPC(num(initial.get("pc")));
        cpu.setS(num(initial.get("s")));
        cpu.setA(num(initial.get("a")));
        cpu.setX(num(initial.get("x")));
        cpu.setY(num(initial.get("y")));
        cpu.setP(num(initial.get("p")));
        cpu.runNextOpCode();

        StringBuilder err = new StringBuilder();
        check(err, "pc", cpu.getPC(), expected);
        check(err, "s", cpu.getS(), expected);
        check(err, "a", cpu.getA(), expected);
        check(err, "x", cpu.getX(), expected);
        check(err, "y", cpu.getY(), expected);
        check(err, "p", cpu.getP(), expected);
        for (Object cell : (List<?>) expected.get("ram")) {
            List<?> c = (List<?>) cell;
            int addr = num(c.get(0));
            int actual = ram.getRam()[addr] & 0xFF;
            if (actual != num(c.get(1))) {
                err.append(String.format(" ram[%04X]=%02X expected %02X", addr, actual, num(c.get(1))));
            }
        }
        List<String> expectedTrace = new ArrayList<>();
        for (Object cycle : (List<?>) test.get("cycles")) {
            List<?> c = (List<?>) cycle;
            expectedTrace.add(num(c.get(0)) + "," + num(c.get(1)) + "," + c.get(2));
        }
        if (!expectedTrace.equals(trace)) {
            err.append(" cycles ").append(trace).append(" expected ").append(expectedTrace);
        }
        return err.length() == 0 ? null : err.toString().trim();
    }

    private static void check(StringBuilder err, String name, int actual, Map<?, ?> expected) {
        int e = num(expected.get(name));
        if (actual != e) {
            err.append(String.format(" %s=%02X expected %02X", name, actual, e));
        }
    }

    private static int num(Object o) {
        return ((Number) o).intValue();
    }

    /** A minimal JSON parser (objects, arrays, strings, integers, true/false/null). */
    static final class Json {
        private final String s;
        private int i;

        Json(String s) {
            this.s = s;
        }

        Object parse() {
            skip();
            char c = s.charAt(i);
            switch (c) {
                case '{': {
                    i++;
                    Map<String, Object> map = new LinkedHashMap<>();
                    skip();
                    if (s.charAt(i) == '}') {
                        i++;
                        return map;
                    }
                    while (true) {
                        skip();
                        String key = (String) parse();
                        skip();
                        i++; // ':'
                        map.put(key, parse());
                        skip();
                        if (s.charAt(i++) == '}') {
                            return map;
                        }
                    }
                }
                case '[': {
                    i++;
                    List<Object> list = new ArrayList<>();
                    skip();
                    if (s.charAt(i) == ']') {
                        i++;
                        return list;
                    }
                    while (true) {
                        list.add(parse());
                        skip();
                        if (s.charAt(i++) == ']') {
                            return list;
                        }
                    }
                }
                case '"': {
                    int end = s.indexOf('"', i + 1);
                    String str = s.substring(i + 1, end);
                    i = end + 1;
                    return str;
                }
                default: {
                    int start = i;
                    while (i < s.length() && "-0123456789.eE+truefalsn".indexOf(s.charAt(i)) >= 0) {
                        i++;
                    }
                    String tok = s.substring(start, i);
                    switch (tok) {
                        case "true": return Boolean.TRUE;
                        case "false": return Boolean.FALSE;
                        case "null": return null;
                        default: return Long.parseLong(tok);
                    }
                }
            }
        }

        private void skip() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
                i++;
            }
        }
    }
}
