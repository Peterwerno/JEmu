Emulators for retro hardware, ready to run - no Java installation needed:

| Download | For |
|---|---|
| **JEmu-macOS.dmg** | Macs with Apple silicon (M1 and later) |
| **JEmu-Windows.zip** | Windows 10/11 (64 bit): unpack, start `JEmu\JEmu.exe` |
| **JEmu-Linux.tar.gz** | Linux (x86-64): unpack, start `JEmu/bin/JEmu` |
| **jemu.jar** | any system with Java 26 (also Intel Macs): `java -jar jemu.jar` |

**Included:** Seiko UC-2000 with 19 games, Busicom 141-PF (with its program), MITS Altair 8800, Sinclair ZX81,
Sinclair ZX Spectrum 48K and 128K, MOS KIM-1, Commodore 64, Vectrex, Sega Master System, Nintendo Entertainment System,
a CP/M machine - with debuggers and assemblers for
the Z80, the 8080, the 6809, the 6502, the Intel 4004 and the UC-2000. More at https://jemu.org

**ROMs:** the ZX Spectrum ROMs are included (Amstrad have kindly given their permission for the
redistribution of their copyrighted material but retain that copyright). Apart from that and
the Busicom's program, the firmware of these machines is not ours to
give away. JEmu asks for the file (or folder) the first time and remembers it:
the UC-2000 firmware is in the `assets` folder of
[Emulator2000](https://github.com/azya52/Emulator2000), the C64 ROMs in the
[Commodore firmware archive](https://bio.nic.funet.fi/pub/cbm/firmware/computers/c64/index.html)
(the 1541 drive ROM in its `drives` folder),
the KIM-1 ROMs at [funet](https://bio.nic.funet.fi/pub/cbm/src/kim-1/); the ZX81 ROM ships
with other ZX81 emulators, the Vectrex ROM (free for non-commercial use) e.g. with vecx (`rom.dat`).

**macOS:** the app is not signed by Apple. The first time, macOS refuses to open it: go to
*System Settings → Privacy & Security* and click *Open Anyway* next to the message about JEmu
(once is enough).

**Windows:** SmartScreen may warn about an unknown publisher: *More info → Run anyway*.
