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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import org.jemu.micro.mos6502.tools.M6502Asm;
import org.junit.jupiter.api.Test;

/**
 * Cartridges (.crt) and tape archives (.t64), with modules made by the
 * assembler - no commercial ROMs needed (only the C64's own).
 */
public class CartridgeTest {

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = CartridgeTest.class.getResourceAsStream(name)) {
            return in == null ? null : in.readAllBytes();
        }
    }

    private static C64 machine() throws IOException {
        byte[] basic = resource("/c64/basic.901226-01.bin");
        byte[] kernal = resource("/c64/kernal.901227-03.bin");
        byte[] chars = resource("/c64/characters.901225-01.bin");
        assumeTrue(basic != null && kernal != null && chars != null, "C64 ROMs not in the class path");
        return new C64(basic, kernal, chars);
    }

    /** Assembles and places the code in a block of the given size from base (rest FF). */
    private static byte[] rom(String source, int base, int size) {
        M6502Asm.Result r = M6502Asm.assemble(source, "test.asm");
        assertTrue(r.isOk(), r.describeProblems());
        byte[] b = new byte[size];
        Arrays.fill(b, (byte) 0xFF);
        byte[] code = r.getBytes();
        System.arraycopy(code, 0, b, r.getStart() - base, code.length);
        return b;
    }

    /** A .crt with the given hardware type, lines and CHIP packets (bank, load address, data). */
    private static byte[] crt(int type, boolean exrom, boolean game, Object... chips) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] h = new byte[0x40];
        System.arraycopy("C64 CARTRIDGE   ".getBytes(StandardCharsets.US_ASCII), 0, h, 0, 16);
        h[0x13] = 0x40;
        h[0x14] = 1;
        h[0x17] = (byte) type;
        h[0x18] = (byte) (exrom ? 0 : 1);
        h[0x19] = (byte) (game ? 0 : 1);
        System.arraycopy("TEST".getBytes(StandardCharsets.US_ASCII), 0, h, 0x20, 4);
        out.writeBytes(h);
        for (int i = 0; i < chips.length; i += 3) {
            int bank = (Integer) chips[i];
            int load = (Integer) chips[i + 1];
            byte[] data = (byte[]) chips[i + 2];
            int length = 16 + data.length;
            out.writeBytes(new byte[]{'C', 'H', 'I', 'P', (byte) (length >> 24), (byte) (length >> 16),
                (byte) (length >> 8), (byte) length, 0, 0, (byte) (bank >> 8), (byte) bank,
                (byte) (load >> 8), (byte) load, (byte) (data.length >> 8), (byte) data.length});
            out.writeBytes(data);
        }
        return out.toByteArray();
    }

    private static void run(C64 m, int frames) {
        for (int i = 0; i < frames; i++) {
            m.runFrame();
        }
    }

    /** The KERNAL finds "CBM80" at 8004 and jumps to the cartridge; it prints with the KERNAL. */
    @Test
    public void autostartCartridge() throws IOException {
        byte[] code = rom("""
                * = $8000
                    .word cold, cold
                    .byte $C3, $C2, $CD, $38, $30
                cold:
                    sei
                    jsr $FF84           ; IOINIT
                    jsr $FF87           ; RAMTAS
                    jsr $FF8A           ; RESTOR
                    jsr $FF81           ; CINT
                    cli
                    ldx #0
                loop:
                    lda text,x
                    beq done
                    jsr $FFD2
                    inx
                    bne loop
                done:
                    jmp done
                text:
                    .text "HELLO FROM THE CARTRIDGE"
                    .byte 0
                """, 0x8000, 0x2000);
        Cartridge c = Cartridge.load(Cartridge.toCrt("HELLO", code));
        assertEquals("HELLO", c.getName());
        C64 m = machine();
        m.setCartridge(c);
        m.reset();
        run(m, 100);                                    // RAMTAS tests 31 KB of RAM: over a second
        assertTrue(m.getScreenText().contains("HELLO FROM THE CARTRIDGE"), m.getScreenText());
        assertFalse(m.getScreenText().contains("BYTES FREE"));
        assertEquals(0x09, m.read(0x8000));             // low byte of "cold" = 8009
        assertTrue(m.getMemoryMap().contains("ROML"), m.getMemoryMap());
        // LORAM off: RAM at 8000 again
        m.getCpu().getBus().write(1, 0x36);
        assertFalse(m.getMemoryMap().contains("ROML"), m.getMemoryMap());
        assertTrue(m.getDebugState().contains("Cartridge: HELLO"));
    }

    /** The example JEMU CARTRIDGE: starts BASIC with less memory and adds its lines. */
    @Test
    public void exampleCartridge() throws IOException {
        String source = new String(resource("/c64-examples/cartridge.asm"), StandardCharsets.UTF_8);
        M6502Asm.Result r = M6502Asm.assemble(source, "cartridge.asm",
                org.jemu.micro.mos6502.M6502Symbols.resource("/mos6502/c64.sym"));
        assertTrue(r.isOk(), r.describeProblems());
        assertEquals(0x8000, r.getStart());
        byte[] rom = new byte[0x2000];
        System.arraycopy(r.getBytes(), 0, rom, 0, r.getBytes().length);
        C64 m = machine();
        m.setCartridge(Cartridge.load(Cartridge.toCrt("JEMU CARTRIDGE", rom)));
        m.reset();
        run(m, 150);
        String screen = m.getScreenText();
        assertTrue(screen.contains("30719 BASIC BYTES FREE"), screen);
        assertTrue(screen.contains("JEMU CARTRIDGE IN THE EXPANSION PORT"), screen);
        assertTrue(screen.contains("READY."), screen);
        m.type("PRINT 6*7\n");
        run(m, 20);
        assertTrue(m.getScreenText().contains(" 42"), m.getScreenText());
    }

    /** Code copied to C000 that reads bank markers and stores them on the screen. */
    private static String copier(String routine) {
        return """
                * = $8000
                    .word cold, cold
                    .byte $C3, $C2, $CD, $38, $30
                cold:
                    sei
                    ldx #0
                copy:
                    lda routine,x
                    sta $C000,x
                    inx
                    bne copy
                    jmp $C000
                routine:
                """ + routine;
    }

    /** A bank: the same code everywhere, a different marker in its last byte. */
    private static byte[] bank(String source, int marker) {
        byte[] b = rom(source, 0x8000, 0x2000);
        b[0x1FFF] = (byte) marker;
        return b;
    }

    @Test
    public void oceanBankSwitching() throws IOException {
        String src = copier("""
                    ; runs at C000 (relocatable: no absolute jumps into itself)
                    ldx #1
                next:
                    stx $DE00
                    lda $9FFF
                    sta $0400,x
                    inx
                    cpx #4
                    bne next
                    lda #0
                    sta $DE00
                    lda $9FFF
                    sta $0400
                halt:
                    bcs halt
                    bcc halt
                """);
        byte[] crt = crt(Cartridge.OCEAN, true, false, 0, 0x8000, bank(src, 0x10), 1, 0x8000, bank(src, 0x11),
                2, 0x8000, bank(src, 0x12), 3, 0x8000, bank(src, 0x13));
        C64 m = machine();
        Cartridge c = Cartridge.load(crt);
        assertEquals(4, c.getBanks());
        m.setCartridge(c);
        m.reset();
        run(m, 5);
        for (int i = 0; i < 4; i++) {
            assertEquals(0x10 + i, m.peekRam(0x0400 + i), "bank " + i);
        }
        assertEquals(0, c.getBank());
    }

    @Test
    public void magicDeskSwitchesItselfOff() throws IOException {
        String src = copier("""
                    lda #1
                    sta $DE00           ; bank 1
                    lda $9FFF
                    sta $0400
                    lda #$80
                    sta $DE00           ; cartridge off: RAM at 8000
                    lda $9FFF
                    sta $0401
                halt:
                    bcs halt
                    bcc halt
                """);
        byte[] crt = crt(Cartridge.MAGIC_DESK, true, false, 0, 0x8000, bank(src, 0x20), 1, 0x8000,
                bank(src, 0x21));
        C64 m = machine();
        m.pokeRam(0x9FFF, 0x77);
        Cartridge c = Cartridge.load(crt);
        m.setCartridge(c);
        m.reset();
        run(m, 5);
        assertEquals(0x21, m.peekRam(0x0400));
        assertEquals(0x77, m.peekRam(0x0401));
        assertFalse(c.isExrom());
    }

    /** EasyFlash boots in Ultimax mode: the reset vector comes from the cartridge. */
    @Test
    public void easyFlashUltimaxBoot() throws IOException {
        // bank 0 ROMH at E000: copies a routine to 0800 (RAM there in Ultimax mode too)
        byte[] romh0 = rom("""
                * = $E000
                reset:
                    sei
                    ldx #$FF
                    txs
                    ldx #0
                copy:
                    lda routine,x
                    sta $0800,x
                    inx
                    bne copy
                    jmp $0800
                routine:
                    lda #1
                    sta $DE00           ; bank 1
                    lda $8000           ; ROML bank 1
                    sta $0400
                    lda #$07            ; DE02: mode bit, EXROM and GAME active = 16 KB
                    sta $DE02
                    lda $A000           ; ROMH bank 1 at A000
                    sta $0401
                    lda #$04            ; both lines inactive: cartridge off
                    sta $DE02
                    lda $8000           ; RAM
                    sta $0402
                    lda #$5A
                    sta $DF00           ; the 256 bytes of RAM in IO2
                    lda $DF00
                    sta $0403
                halt:
                    bcs halt
                    bcc halt
                * = $FFFA
                    .word reset, reset, reset
                """, 0xE000, 0x2000);
        byte[] roml1 = new byte[0x2000];
        roml1[0] = 0x31;
        byte[] romh1 = new byte[0x2000];
        romh1[0] = 0x32;
        byte[] crt = crt(Cartridge.EASYFLASH, true, false, 0, 0xA000, romh0, 1, 0x8000, roml1, 1, 0xA000, romh1);
        C64 m = machine();
        m.pokeRam(0x8000, 0x99);
        Cartridge c = Cartridge.load(crt);
        m.setCartridge(c);
        assertTrue(c.isUltimax());
        m.reset();
        run(m, 3);
        assertEquals(0x31, m.peekRam(0x0400));
        assertEquals(0x32, m.peekRam(0x0401));
        assertEquals(0x99, m.peekRam(0x0402));
        assertEquals(0x5A, m.peekRam(0x0403));
    }

    @Test
    public void ultimaxMemoryMap() throws IOException {
        byte[] romh = rom("""
                * = $E000
                reset:
                    jmp reset
                * = $FFFA
                    .word reset, reset, reset
                """, 0xE000, 0x2000);
        byte[] roml = new byte[0x2000];
        roml[5] = 0x42;
        C64 m = machine();
        m.setCartridge(Cartridge.load(crt(Cartridge.NORMAL, false, true, 0, 0x8000, roml, 0, 0xE000, romh)));
        m.reset();
        run(m, 1);
        assertEquals(0x42, m.read(0x8005));
        assertEquals(0x4C, m.read(0xE000));             // JMP from the cartridge, not the KERNAL
        String map = m.getMemoryMap();
        assertTrue(map.contains("open") && map.contains("ROMH"), map);
        m.write(0x2000, 0x12);
        assertEquals(0x00, m.peekRam(0x2000));          // the write went nowhere
    }

    @Test
    public void simonsBasicSwitchesBetween8And16K() {
        byte[] r = new byte[0x4000];
        Cartridge c = Cartridge.load(crt(Cartridge.SIMONS_BASIC, true, true, 0, 0x8000, r));
        assertTrue(c.isGame());
        c.readIo(0xDE00, 0);
        assertFalse(c.isGame());
        c.writeIo(0xDE00, 0);
        assertTrue(c.isGame());
    }

    @Test
    public void unsupportedTypesAndBrokenFiles() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> Cartridge.load(crt(1, true, true, 0, 0x8000, new byte[0x2000])));
        assertTrue(e.getMessage().contains("Action Replay"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> Cartridge.load(new byte[100]));
    }

    // ------------------------------------------------------------------
    // .t64
    // ------------------------------------------------------------------

    /** 10 PRINT "<text>" as a BASIC program at 0801 (without load address). */
    private static byte[] basicPrint(String text) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int lineLength = 2 + 2 + 1 + 2 + text.length() + 1;
        int next = 0x0801 + lineLength;
        b.writeBytes(new byte[]{(byte) next, (byte) (next >> 8), 10, 0, (byte) 0x99, '"'});
        b.writeBytes(text.getBytes(StandardCharsets.US_ASCII));
        b.writeBytes(new byte[]{'"', 0, 0, 0});
        return b.toByteArray();
    }

    private static byte[] t64(byte[]... programs) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] h = new byte[0x40 + 32 * programs.length];
        System.arraycopy("C64S tape image file".getBytes(StandardCharsets.US_ASCII), 0, h, 0, 20);
        h[0x20] = 0x01;
        h[0x22] = (byte) programs.length;
        h[0x24] = (byte) programs.length;
        Arrays.fill(h, 0x28, 0x40, (byte) 0x20);
        System.arraycopy("JEMU TAPE".getBytes(StandardCharsets.US_ASCII), 0, h, 0x28, 9);
        int offset = h.length;
        for (int i = 0; i < programs.length; i++) {
            int e = 0x40 + 32 * i;
            h[e] = 1;
            h[e + 1] = (byte) 0x82;
            h[e + 2] = 0x01;
            h[e + 3] = 0x08;
            h[e + 4] = (byte) 0xC6;                     // the famous wrong end address C3C6
            h[e + 5] = (byte) 0xC3;
            h[e + 8] = (byte) offset;
            h[e + 9] = (byte) (offset >> 8);
            Arrays.fill(h, e + 16, e + 32, (byte) 0x20);
            byte[] n = ("PROG" + (i + 1)).getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(n, 0, h, e + 16, n.length);
            offset += programs[i].length;
        }
        out.writeBytes(h);
        for (byte[] p : programs) {
            out.writeBytes(p);
        }
        return out.toByteArray();
    }

    @Test
    public void tapeArchive() throws IOException {
        byte[] p1 = basicPrint("T64 WORKS");
        byte[] p2 = basicPrint("SECOND");
        T64 tape = T64.load(t64(p1, p2));
        assertEquals("JEMU TAPE", tape.getName());
        List<T64.Entry> entries = tape.getEntries();
        assertEquals(2, entries.size());
        assertEquals("PROG1", entries.get(0).name());
        assertEquals(0x0801, entries.get(0).start());
        assertEquals(p1.length, entries.get(0).data().length);   // length from the next offset
        assertEquals(p2.length, entries.get(1).data().length);   // and from the end of the file

        D64 disk = tape.toDisk();
        assertEquals(2, disk.directory().size());
        assertEquals("PROG2", disk.directory().get(1).name());

        C64 m = machine();
        run(m, 150);
        m.loadPrg(entries.get(0).toPrg());
        m.type("RUN\n");
        run(m, 30);
        assertTrue(m.getScreenText().contains("T64 WORKS"), m.getScreenText());
    }
}
