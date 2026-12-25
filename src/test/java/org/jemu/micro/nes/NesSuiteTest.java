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
package org.jemu.micro.nes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * The public NES test ROMs (blargg and others, collected in
 * github.com/christopherpow/nes-test-roms), not part of JEmu. Run with
 * {@code -Djemu.nestests=../nes-test-roms}; skipped otherwise.
 * <p>
 * These tests write their result to $6000 (0x80 while running, then 0 =
 * passed) and a text from $6004. Known gaps, not listed here: NMI and IRQ
 * hijacking BRK, the branch's interrupt delay (cpu_interrupts_v2 2-5), the
 * MMC3A variant (mmc3_test_2/6) and the power-up palette.
 */
public class NesSuiteTest {

    static final String[] ROMS = {
        "instr_test-v5/all_instrs.nes",
        "instr_misc/instr_misc.nes",
        "instr_timing/instr_timing.nes",
        "cpu_dummy_writes/cpu_dummy_writes_ppumem.nes",
        "cpu_dummy_writes/cpu_dummy_writes_oam.nes",
        "cpu_exec_space/test_cpu_exec_space_ppuio.nes",
        "cpu_exec_space/test_cpu_exec_space_apu.nes",
        "cpu_interrupts_v2/rom_singles/1-cli_latency.nes",
        "ppu_vbl_nmi/ppu_vbl_nmi.nes",
        "ppu_open_bus/ppu_open_bus.nes",
        "ppu_read_buffer/test_ppu_read_buffer.nes",
        "oam_read/oam_read.nes",
        "oam_stress/oam_stress.nes",
        "apu_test/apu_test.nes",
        "mmc3_test_2/rom_singles/1-clocking.nes",
        "mmc3_test_2/rom_singles/2-details.nes",
        "mmc3_test_2/rom_singles/3-A12_clocking.nes",
        "mmc3_test_2/rom_singles/4-scanline_timing.nes",
        "mmc3_test_2/rom_singles/5-MMC3.nes",
    };

    /** Runs a test ROM until it reports; returns "code: text". */
    static String runTest(Path rom) throws IOException {
        Nes nes = new Nes(false);
        nes.insert(Cartridge.read(Files.readAllBytes(rom)));
        boolean started = false;
        for (int frame = 0; frame < 60 * 60; frame++) {
            nes.runFrame();
            if (nes.peek(0x6001) != 0xDE || nes.peek(0x6002) != 0xB0 || nes.peek(0x6003) != 0x61) {
                continue;
            }
            int status = nes.peek(0x6000);
            if (status == 0x80) {
                started = true;
            } else if (status == 0x81) {
                nes.reset();                            // the test asks for the reset button
            } else if (started && status < 0x80) {
                StringBuilder text = new StringBuilder();
                for (int a = 0x6004; a < 0x7000 && nes.peek(a) != 0; a++) {
                    text.append((char) nes.peek(a));
                }
                return status + ": " + text.toString().replaceAll("\u001b\\[[0-9;]*m", "").trim();
            }
        }
        return "timeout";
    }

    @Test
    public void blarggTests() throws IOException {
        String dir = System.getProperty("jemu.nestests");
        assumeTrue(dir != null && Files.isDirectory(Path.of(dir)), "-Djemu.nestests not set");
        StringBuilder failed = new StringBuilder();
        for (String rom : ROMS) {
            String result = runTest(Path.of(dir, rom));
            if (!result.startsWith("0:")) {
                failed.append(rom).append(" -> ").append(result).append('\n');
            }
        }
        assertEquals("", failed.toString());
    }
}
