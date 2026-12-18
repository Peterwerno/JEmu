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
package org.jemu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Modifier;

import org.junit.jupiter.api.Test;

public class JEmuTest {

    @Test
    void everyAvailableEmulatorHasAMainMethod() throws Exception {
        for (JEmu.Emulator e : JEmu.EMULATORS) {
            if (e.isAvailable()) {
                int mod = Class.forName(e.mainClass()).getMethod("main", String[].class).getModifiers();
                assertTrue(Modifier.isStatic(mod) && Modifier.isPublic(mod), e.id());
            }
        }
        assertTrue(JEmu.find("uc2000").isAvailable());
        assertTrue(JEmu.find("cpm").isAvailable());
        assertTrue(JEmu.find("zx81").isAvailable());
        assertTrue(JEmu.find("kim1").isAvailable());
        assertTrue(JEmu.find("c64").isAvailable());
        assertTrue(JEmu.find("busicom").isAvailable());
    }

    @Test
    void emulatorsAreFoundByIdOrTitle() {
        assertEquals("uc2000", JEmu.find("UC2000").id());
        assertEquals("busicom", JEmu.find("Busicom 141-PF").id());
        assertEquals("c64", JEmu.find("Commodore 64").id());
        assertEquals(null, JEmu.find("amiga"));
        assertEquals(JEmu.EMULATORS.size(), JEmu.EMULATORS.stream().map(JEmu.Emulator::id).distinct().count());
    }
}
