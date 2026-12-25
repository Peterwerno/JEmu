# JEmu

Website: https://jemu.org (a page per machine, downloads) – developer notes: [wiki](https://github.com/Peterwerno/JEmu/wiki)

This project is a Java-based emulator for various retro computer systems from Z80 and 6502 processor-based models such as the Sinclair or Commodore computers to some very special items such as 1980s digital watches, etc.

## Download

Ready-to-run downloads are on the [releases page](https://github.com/Peterwerno/JEmu/releases/latest):
`JEmu-macOS.dmg` (Apple silicon), `JEmu-Windows.zip`, `JEmu-Linux.tar.gz` - each with its own Java
runtime - and `jemu.jar` for any system with Java 26 (`java -jar jemu.jar`). The ROMs of the
machines are not included (apart from the Busicom's program); JEmu asks for them the first time
and remembers where they are. The app is not signed: on macOS the first start needs *System
Settings → Privacy & Security → Open Anyway*.

### Making a release

    git tag v1.0.0 && git push origin v1.0.0

The workflow `.github/workflows/release.yml` builds the downloads on macOS, Windows and Linux with
`packaging/package.sh` (Maven profile `release`, which leaves the ROMs out, and `jpackage`) and
creates the GitHub release with the text from `packaging/release-notes.md`. *Run workflow* on the
Actions page builds them without a release. `packaging/package.sh` also works locally (JDK 26 with
`jpackage`); the results are in `target/dist`. The version comes from the tag; in `pom.xml` it is
the property `revision`.

## Building and running

The project is built with Maven and targets Java 26.

```
mvn package                 # compile and build target/jemu-1.0.0-SNAPSHOT.jar
mvn exec:java               # start the window to choose a machine (org.jemu.JEmu)
```

In NetBeans (or any other IDE with Maven support) simply open the folder
containing `pom.xml` as a project; *Run Project* starts `org.jemu.JEmu`, a window to choose the
emulator (Seiko UC-2000, Busicom 141-PF, MITS Altair 8800, Sinclair ZX81, ZX Spectrum 48K and 128K, KIM-1, Commodore 64, Vectrex, Sega Master System, NES, CP/M machine). It
remembers the last choice. An argument starts an emulator directly, e.g.
`java -cp target/classes org.jemu.JEmu uc2000` (`--list` shows all); in NetBeans put the id into
*Project Properties → Run → Arguments*.

Packages:

| Package | Content |
|---|---|
| `org.jemu.micro` | base interfaces and classes: `CPU`, `Debugger`, `Memory`, `IO`, exceptions |
| `org.jemu.micro.z80` | Zilog Z80 (complete, passes ZEXALL); `tools.Z80Asm` (assembler), `tools.Z80Disasm`, `tools.Z80View` (for the debugger) |
| `org.jemu.micro.asm` | The assembler engine shared by the 8080, Z80 and 6809 assemblers (`Assembler`, `AsmResult`) |
| `org.jemu.micro.debug` | `CpuDebugger` (breakpoints, stepping), `SymbolTable`, `CpuView`, `ui.CpuDebuggerWindow` - the debugger for the 8080, Z80 and 6809 machines |
| `org.jemu.micro.mos6502` | `M6502Debugger`, `M6502Symbols`, `ui.M6502DebuggerWindow`; MOS 6502 and 6510 (complete, cycle exact, passes Klaus Dormann's and Tom Harte's tests), disassembler; `tools.M6502Asm` assembler |
| `org.jemu.micro.kim1` | MOS KIM-1: `KIM1`, `MOS6530` (RRIOT), `KIM1Program` (paper tape, Intel HEX), `ui.KIM1Viewer` |
| `org.jemu.micro.ay` | General Instrument AY-3-8912 sound chip (`AY38912`), used by the Spectrum 128K and the Vectrex |
| `org.jemu.micro.c64` | Commodore 64: `C64` (memory map, bus, keyboard), `VIC6569` (VIC-II, PAL), `MOS6526` (CIA), `SID6581` (sound), `D64` (disk images), `T64` (tape archives), `Cartridge` (.crt modules), `ui.C64Viewer` |
| `org.jemu.micro.c1541` | Commodore 1541 floppy drive: `Drive1541` (6502, VIAs, mechanics, serial bus), `GcrDisk` (GCR tracks from and back to .d64) |
| `org.jemu.micro.via` | MOS 6522 VIA (`VIA6522`), used by the 1541 and the Vectrex |
| `org.jemu.micro.i8080` | Intel 8080: `I8080`, `I8080Bus`, `I8080Cpm` (runs CP/M test programs), `tools.I8080Asm` (assembler), `tools.I8080Disasm` |
| `org.jemu.micro.altair` | MITS Altair 8800: `Altair8800` (front panel, serial boards), `ui.AltairViewer`, `ui.AltairPanel` |
| `org.jemu.micro.m6809` | Motorola 6809: `M6809` (complete, cycle by cycle on the bus), `M6809Bus`; `tools.M6809Asm` (assembler), `tools.M6809Disasm`, `tools.M6809View` (for the debugger) |
| `org.jemu.micro.vectrex` | Vectrex: `Vectrex` (memory, analog vector hardware, controllers), `ui.VectrexViewer`, `ui.VectrexScreen` |
| `org.jemu.micro.nes` | Nintendo Entertainment System: `Nes` (2A03 bus, DMA, joypads), `NesPpu` (2C02, dot by dot), `NesApu` (sound), `NesPalette`, `Cartridge` (.nes), `Mapper`/`Mappers` (0, 1, 2, 3, 4, 7, 11, 66), `ui.NesViewer` |
| `org.jemu.micro.sms` | Sega Master System: `MasterSystem` (memory, mapper, ports, joypads), `SmsVdp` (video, mode 4), `Sn76489` (sound), `ui.SmsViewer` |
| `org.jemu.micro.zx81` | Sinclair ZX81: `ZX81` (machine with ULA), `ZX81Tape` (cassette), `ui.ZX81Viewer` |
| `org.jemu.micro.spectrum` | Sinclair ZX Spectrum 48K and 128K: `ZXSpectrum` (machine with ULA, contended memory, beeper; 128K paging and AY), `SpectrumTape` (tape blocks and their signal), `Tzx` (.tzx files), `SpectrumSnapshot` (.z80, .sna), `ui.SpectrumViewer`, `ui.SpectrumKeyboard` |
| `org.jemu.micro.z80.cpm` | CP/M machine: `CpmRunner` (runs .COM console programs), `ui.CpmViewer` (window with terminal) |
| `org.jemu.micro.i4004` | Intel 4004 with the MCS-4 chips around it (ROMs 4001, RAMs 4002), debugger |
| `org.jemu.micro.i4004.tools` | 4004 assembler `I4004Asm`, disassembler `I4004Disasm`, symbol files |
| `org.jemu.micro.busicom` | Busicom 141-PF calculator (4004, shift registers 4003, keyboard, drum printer), viewer |
| `org.jemu.micro.uc2000` | Seiko UC-2000 emulation: CPU, memory, LCD controller, watch |
| `org.jemu.micro.uc2000.tools` | UC-2000 assemblers, disassemblers, symbol files |
| `org.jemu.micro.uc2000.ui` | UC-2000 viewer, debugger window, sound |

The original NetBeans 8 / Ant project files were removed in favour of the Maven build;
they are still available in the Git history.

## Zilog Z80

`Z80` (package `org.jemu.micro.z80`) emulates the complete Z80 instruction set:
the documented instructions, the undocumented ones (SLL, IXH/IXL/IYH/IYL,
DDCB with copy into a register, the ED mirrors, `IN F,(C)`, `OUT (C),0`), the
undocumented flags 3 and 5 including the internal MEMPTR register, exact
T-states per instruction, the R register, HALT, NMI and INT in modes 0, 1 and 2.
A machine connects to the CPU through `Z80Bus` (memory, opcode fetch, 16-bit
I/O ports); `Z80RamBus` is plain 64 KB RAM.

The **CP/M machine** (`JEmu cpm`, package `org.jemu.micro.z80.cpm`) is a Z80
with 64 KB RAM and an 80x24 terminal (VT52/ADM-3A cursor control). It loads a
CP/M .COM program at 0x0100 and emulates the console functions of the BDOS
(1, 2, 6, 9, 10, 11, 12); disk files are not supported yet. *File → Open
program* (F2 restarts), speed 4 MHz or full speed, F5 pauses. Without a
window, `CpmRunner` prints to the console:

    java -cp target/classes org.jemu.micro.z80.cpm.CpmRunner zexall.com

The core passes Frank D. Cringle's instruction exercisers ZEXDOC (documented
flags) and ZEXALL (all flags), about 47 billion T-states each, in roughly a minute.
The exercisers are GPL and not part of JEmu; get them e.g. from
[github.com/agn453/ZEXALL](https://github.com/agn453/ZEXALL) and run them as tests with

    mvn test -Djemu.zex=../z80tests

## MOS KIM-1

`JEmu kim1` starts the KIM-1 (1976), the single-board computer MOS Technology
built to show off the 6502: 1 KB RAM (5 KB with the expansion option), two
6530 RRIOTs with the monitor in ROM, six LED digits and a hex keypad. The
display is multiplexed by the monitor through the 6530 ports, as on the
board; ST gives an NMI, RS a reset, and the SST switch single-steps programs
outside the monitor. On power-on the NMI and IRQ vectors point to the
monitor, so ST and BRK work at once.

Keys: 0-9 and A-F, F1 = AD, F2 = DA, F3 = PC, Enter = GO, + or Space = +,
Esc = ST, F12 = RS, F9 = SST; the keys on the screen can be clicked.
*File → Load program* reads MOS paper tape (.ptp), Intel HEX or binary
files; the monitor then shows the start address and GO runs it.
*Save memory as paper tape* writes a range. *Examples → HELLO 6502* loads
and starts a scrolling message that drives the display itself
(`src/main/resources/kim1-examples/`, source in `hello6502.asm`, the same
with addresses and bytes for typing it in by hand in `hello6502.lst`).

The ROMs `6530-002.bin` and `6530-003.bin` (© MOS Technology) are not part of
JEmu; they are at bio.nic.funet.fi/pub/cbm/src/kim-1/ together with the
source of the monitor. Copy them to `src/main/resources/kim1/` (or choose
their folder when JEmu asks).

## Commodore 64

`JEmu c64` starts a PAL C64: the 6510 at 985 kHz, the VIC-II emulated cycle by
cycle (bad lines take the bus from the CPU - 43 cycles each, as on the real
machine -, raster interrupt, border, all text and bitmap modes, all eight sprites with
expansion, multicolour, priority and collisions - their DMA costs the CPU its
cycles too), two 6526 CIAs with timers, time of day and the keyboard matrix,
and the 6581 SID: three voices with triangle, sawtooth, pulse and noise, ring
modulation and sync, ADSR envelopes with the chip's rate table, the filter
(low, band and high pass with resonance) and the volume - played through
Java Sound (Machine → Sound switches it off). *Machine → SID chip* chooses
the 6581 of the original C64 or the 8580 of the C64C. They differ in their
analogue parts: the 6581's filter cutoff follows a curve (about 220 Hz to
11 kHz, low over the first half of the register - typical values, real
chips vary), the 8580's rises linearly to 12 kHz with stronger resonance;
combined waveforms (e.g. triangle + sawtooth) are thin and quiet on the
6581 and louder on the 8580 - JEmu models how the wired-together waveform
bits pull each other down, it does not copy measured tables; and only the
6581 plays samples ("digis") through its volume register.

Type as on the PC keyboard - symbols such as `" $ ( ) + - * / = < > : ;` give
the same character on the C64. Enter = RETURN, Backspace = DEL, Home = CLR/HOME,
cursor keys = CRSR, Esc = RUN/STOP, Page Up = RESTORE, F1-F8, Tab = CTRL,
Alt/Option = Commodore key. *Machine → Joystick*: port 1 or 2, on the
numeric keypad or - for laptops - on the letters Q W E / A S D / Y X C
(S or Space = fire; Cmd/Ctrl+J switches the joystick keys off for typing,
Cmd/Ctrl+Shift+J swaps port 1 and 2 - most games use port 2, some port 1).

*File → Open and run* takes a `.prg` (loaded into a freshly started C64,
then RUN or SYS) or a `.d64` disk image (put into drive 8, then
`LOAD"*",8,1` and RUN). Drive 8 serves the KERNAL's LOAD and SAVE straight
from the image - with the KERNAL's own SEARCHING FOR / LOADING / SAVING
lines, which many loaders count on: `LOAD"$",8` gives the directory, wildcards `*` and `?` work (DEL entries, often separator lines, are skipped),
`SAVE"NAME",8` writes to the disk, *File → Save disk image* keeps it; there
are also *Insert disk*, *Insert new empty disk* and *Eject*.

**Real 1541** (*Machine → Real 1541 drive*, on by default when its ROM is
there): drive 8 is then a complete 1541 - its own 6502 at 1 MHz running
Commodore DOS from the drive's ROM, the two 6522 VIAs, the stepper motor and
the disk as a ring of GCR bytes per track (sync marks, header and data
blocks, speed zones), written back into the .d64 when the drive writes. The
serial bus (ATN, CLK, DATA, with the drive's automatic ATN answer) runs
cycle by cycle between the two computers, so fast loaders that upload their
own code into the drive work (`Drive1541Test` has a two-bit fast loader that
only works if both run in step). It is as slow as the real drive; while the
drive motor runs JEmu goes at full speed (*Machine → Full speed while the
drive motor runs*). The 1541 ROM (`dos1541-325302-01+901229-05.bin`, 16 KB,
© Commodore) is not part of JEmu either: put it as `1541.rom` into
`src/main/resources/c64/` or next to the C64 ROMs, or choose it when JEmu asks.

**Cartridges** (`.crt`, also through *Open and run*) go into the expansion
port and start by themselves; they stay in through resets until *File →
Remove cartridge*. The PLA follows the cartridge's GAME and EXROM lines
(8 KB, 16 KB and Ultimax mode, where the VIC also sees the cartridge).
Supported hardware: normal 8/16 KB and Ultimax, Ocean, Magic Desk / Domark /
HES Australia, C64 Games System / System 3, Dinamic, Fun Play, Super Games,
Zaxxon, Simons' BASIC and EasyFlash (read only). **Tape archives** (`.t64`):
the first program is loaded and run; with several programs all of them are
also put on a disk in drive 8. An assembler source that starts at `$8000`
with the `CBM80` signature becomes a cartridge: *Examples → JEMU CARTRIDGE*
shows how, and *File → Save assembled program* then writes a `.crt`.
*Edit → Paste* types the clipboard, e.g. a BASIC listing.
*Examples* runs three BASIC programs from a demo disk (`src/main/resources/c64-examples/`,
listings as `.bas`): SPRITES (eight bouncing sprites), MUSIK (a tune on the SID)
and JOYSTICK (move a sprite with the joystick in port 2); the assembler
examples RASTER BARS and JEMU CARTRIDGE come as sources.

The ROMs (© Commodore) are not part of JEmu: `basic.901226-01.bin`,
`kernal.901227-03.bin` and `characters.901225-01.bin` from
bio.nic.funet.fi/pub/cbm/firmware/computers/c64/ go to
`src/main/resources/c64/` (or choose their folder when JEmu asks).

## Z80 and 8080 debugger and assemblers

*Debug → Debugger* (Cmd/Ctrl+D) in the windows of the ZX Spectrum, ZX81,
CP/M machine and Altair 8800 opens the debugger; *Pause here*
(Cmd/Ctrl+B) stops the machine first. It shows the disassembly (all Z80
instructions including the undocumented ones, marked) with names from a
symbol file - `src/main/resources/z80/spectrum48.sym` (ROM routines such as
`CLS`, `CHAN_OPEN`, `BEEPER` and the system variables), `zx81.sym`,
`cpm.sym` - and the labels of an assembled program, the registers (editable
while paused; for the Z80 also the second set, I, R and IM), flags and
interrupt state, the stack, a memory dump (double-click to change a byte)
and the state of the machine. Keys as in the 6502 debugger: F5 run/pause,
F7 step, F8 step over (CALL, RST, DJNZ, LDIR & Co.), Shift+F8 step out (runs
until a RET has returned), F4 run to the line, F9 or a click in the first
column sets a breakpoint. *Assemble at* below the code writes single
instructions into memory.

`Z80Asm` (package `org.jemu.micro.z80.tools`) is a two-pass assembler with
Zilog's mnemonics: all instructions including the undocumented ones,
`(IX+d)`, labels, `EQU`/`SET`/`=`, `ORG`, `DB`/`DEFB`/`DEFM`, `DW`/`DEFW`,
`DS`/`DEFS`, `END entry`, numbers in the usual notations (`0FFH`, `$FF`,
`#FF`, `0xFF`, `%1010`, `'c'`, `"c"`) and expressions with `HIGH`, `LOW`,
`SHL`, `AND` and so on. Its instruction table is built from the
disassembler, so the two always agree (every instruction is tested both
ways). `I8080Asm` uses the same engine with Intel's 8080 mnemonics.

    java -cp jemu.jar org.jemu.micro.z80.tools.Z80Asm --spectrum prog.asm prog.bin -l prog.lst

Machine code in the machines:
- **ZX Spectrum:** *File → Load and run machine code (.asm)* (Cmd/Ctrl+R
  assembles again) resets the Spectrum, puts the code into memory and types
  `RANDOMIZE USR` with the entry address; the ROM names are known. Example:
  *File → Examples → RAINBOW*.
- **CP/M machine:** *File → Open program* also takes Z80 assembly (`ORG 100H`).
- **Altair 8800:** 8080 assembly, *File → Load and run*.

## 6502 debugger

*Debug → Debugger* (Cmd/Ctrl+D) in the C64 and KIM-1 windows opens the
6502 debugger; *Pause here* (Cmd/Ctrl+B) stops the machine first. It shows
the disassembly with names from a symbol file (`src/main/resources/mos6502/c64.sym`:
KERNAL, BASIC, system variables, VIC/SID/CIA registers; `kim1.sym`: the
monitor's routines and variables), the registers and flags (editable while
paused), the stack with the return address, a memory dump as the CPU sees it
(double-click to change a byte) and the state of the chips - for the C64
raster line and cycle, memory map, VIC modes and addresses, sprites, CIA
timers and ports, SID voices and filter. Reading for the debugger has no side
effects (looking at a CIA's interrupt register does not acknowledge it).

F5 run/pause, F7 step, F8 step over (a JSR runs until it returns), Shift+F8
step out, F4 run to the selected line, F9 or a click in the first column sets
a breakpoint; the address field takes hex or a name (`CHROUT`, `SCAND`).
`M6502Debugger` holds breakpoints and stepping; machines ask `check(pc)`
before every instruction. Below the code, *Assemble at* writes single
instructions into memory (`LDA #$01`, `JSR CHROUT`; Enter goes on to the
next address).

## 6502 assembler

`M6502Asm` (package `org.jemu.micro.mos6502.tools`) is a two-pass assembler
for the 6502/6510 with all undocumented opcodes:

    START   LDA #$7F        ; label in column 1 (colon optional), comment after ;
    @loop   DEX             ; local label, valid up to the next normal label
    -       BNE -           ; anonymous labels: "-" back, "+" forward
    PORT    = $1740         ; or PORT EQU $1740
            * = $C000       ; or .org $C000
            .byte 1, $02, %11, 'x', "text"    (also !byte, DB, DFB)
            .word label     (DW)   .fill 10, $EA   .align 256
            .text "HELLO"   ; PETSCII,  .screen "HELLO": screen codes,  .ascii: as written
            .basic          ; C64: the BASIC line 10 SYS nnnn at $0801, so RUN starts the code

Numbers `42`, `$2A`, `0x2A`, `%101010`, `'A'`; `*` is the current address;
operators `+ - * / % & | ^ << >> ~ ( )`, `<x` low byte, `>x` high byte. Zero
page addressing is used when the address is known in the first pass and below
$100. Errors come with their line numbers; `JMP ($xxFF)` gets a warning
(the 6502 page bug).

In the C64 window, *File → Open and run* also takes `.asm` sources: they are
assembled with the KERNAL names known (`JSR CHROUT`, `STA EXTCOL`), loaded and
started (RUN after `.basic`, otherwise SYS to the first byte). Cmd/Ctrl+R
assembles the same file again after you changed it in an editor; *Save
assembled program as .prg* writes the result. *Examples → RASTER BARS*
(`src/main/resources/c64-examples/rasterbars.asm`) changes the colour in every
raster line from a raster interrupt and returns to BASIC; *Save its source*
gives you a copy to play with. The KIM-1 window does the same with *File →
Load program* (monitor names like `SCAND` are known; GO starts the program).
The debugger shows the program's labels.

    java -cp target/classes org.jemu.micro.mos6502.tools.M6502Asm source.asm [out.prg|out.ptp|out.bin] [-l listing.txt] [--c64|--kim1]

The output's extension decides the format: `.prg` (C64, with load address),
`.ptp` (KIM-1 paper tape) or `.bin`; `--c64`/`--kim1` make the KERNAL or
monitor names known.

## MOS 6502 / 6510

`MOS6502` (package `org.jemu.micro.mos6502`) is the NMOS 6502 with all 256
opcodes – the undocumented ones included (SLO, RLA, SRE, RRA, SAX, LAX, DCP,
ISC, ANC, ALR, ARR, ANE, LXA, SBX, LAS, SHA, SHX, SHY, TAS, JAM) – the
decimal mode with its NMOS flags, IRQ and NMI with the interrupt delay of
CLI/SEI/PLP. Every bus cycle is one call of `M6502Bus` in the order of the
real chip, including the dummy reads and the double write of
read-modify-write instructions; so the cycle count is exact and devices see
what they would see on a real machine. `MOS6510` adds the I/O port of the
C64 at $00/$01. `M6502Opcodes` has the opcode table and a disassembler.

The core passes Klaus Dormann's functional test and all 2.44 million of Tom
Harte's single step tests for the 6502 (registers, memory and every bus
cycle). Both suites are not part of JEmu:

    git clone https://github.com/Klaus2m5/6502_65C02_functional_tests.git ../6502tests
    git clone --depth 1 --filter=blob:none --sparse https://github.com/SingleStepTests/65x02.git ../65x02
    (cd ../65x02 && git sparse-checkout set 6502/v1)
    mvn test -Djemu.6502tests=../6502tests -Djemu.harte=../65x02/6502/v1

## MITS Altair 8800

`JEmu altair` starts the Altair 8800 from 1975: an Intel 8080 at 2 MHz with
64 KB of RAM and the front panel. Programs are entered as in 1975 with the
switches (EXAMINE, DEPOSIT, DEPOSIT NEXT, RUN) - or written in 8080
assembly and loaded with *File → Load and run* (.asm, Intel .hex, .bin);
Cmd/Ctrl+R assembles again. While a program runs, the lamps glow as bright
as the address, data and status lines are active, so programs can draw on
the address lamps. The high 8 switches are the sense switches (`IN 0FFH`).
A terminal (*View → Terminal*) is connected to an 88-2SIO serial board at
ports 10H/11H (the older 88-SIO at ports 0/1 works too).

Examples (*File → Examples*, all new programs): BIT HUNT (put out the
running bit with the sense switches, after the famous "Kill the Bit"),
SCANNER, HELLO (terminal echo) and GUESS (guess the number).

The 8080 core (`org.jemu.micro.i8080`) passes TST8080, 8080PRE, CPUTEST and
Ian Bartholomew's 8080EXM exerciser. The test programs are not part of
JEmu; with `-Djemu.8080tests=<directory>` `I8080SuiteTest` runs them.
`I8080Asm` is a two-pass assembler in the style of CP/M's ASM
(`java -cp jemu.jar org.jemu.micro.i8080.tools.I8080Asm prog.asm prog.hex`).

## Vectrex

`JEmu vectrex` starts the Vectrex from 1982: a Motorola 6809 at 1.5 MHz,
1 KB of RAM, a 6522 VIA, the AY-3-8912 sound chip and the vector screen.
Without a cartridge it runs Mine Storm from the system ROM. The display is
emulated the way the hardware draws: the VIA's port A feeds a DAC, an
analog multiplexer (PB0-PB2) loads the sample-and-hold circuits for Y, the
zero reference, the brightness and the sound, timer 1 drives /RAMP (PB7),
CA2 is /ZERO and the shift register on CB2 is /BLANK. The integrators run
cycle by cycle; the beam's path is shown as glowing lines that fade like
the phosphor. The joystick's potentiometers are compared with the DAC on
PB5, the buttons are read through the PSG's I/O port.

Keys: arrow keys = joystick, A S D F (or 1-4) = buttons 1-4, the space bar
is button 4 too. *File → Insert cartridge or program* takes cartridge
images (.bin, .vec) and 6809 programs (.asm, starting at `ORG 0` with a
cartridge header); Cmd/Ctrl+R assembles again. The example JEMU STAR
(*File → Examples*) turns a star that the joystick moves. The debugger
(Cmd/Ctrl+D) knows the names of the ROM routines (`Wait_Recal`,
`Moveto_d`, `Draw_VLc`, `Print_Str_d`, ...) and shows the VIA, the beam and
the PSG.

**System ROM:** the Vectrex ROM is not included. Smith Engineering allowed
copies of the Vectrex software for non-commercial use; JEmu asks for the
8 KB file once (e.g. `rom.dat` of the vecx emulator, or `exec_rom.bin` from
MAME's `vectrex.zip`). For a private build it can be put into
`src/main/resources/vectrex/system.rom` (ignored by Git and left out of
releases).

The 6809 core (`org.jemu.micro.m6809`) was written from the Motorola
datasheet. Every clock cycle is one call to the bus, so cycle counts are
exact and the VIA runs in step with the CPU. It was compared with an
independent 6809 emulator on hundreds of thousands of random instructions
(registers, memory accesses, cycles) and handles the undocumented opcodes
and the undefined flags as found on real chips.

### 6809 assembler and disassembler

`M6809Asm` assembles Motorola syntax: `LDA #$12`, `STA <$C8` (direct),
`JSR >$F192` (extended), indexed `,X+ ,X++ ,-X ,--X 5,X A,X D,X`,
`[...]` indirect, `LABEL,PCR`; `FCB`, `FDB`, `FCC "TEXT"`, `RMB`, `ZMB`,
`FILL value,count`, `SETDP page` (addresses in that page become direct),
`*` is the current address, comment lines start with `*` or `;`. Index
offsets take the shortest form (`<<`, `<`, `>` force 5, 8 or 16 bits).
`M6809Disasm` writes the same syntax, so its output assembles back to the
same bytes. Command line:

    java -cp jemu.jar org.jemu.micro.m6809.tools.M6809Asm --vectrex star.asm star.bin -l star.lst
    java -cp jemu.jar org.jemu.micro.m6809.tools.M6809Disasm star.bin 0

## Sega Master System

`JEmu sms` starts the Sega Master System from 1986: a Z80 at 3.58 MHz
(3.55 MHz on PAL consoles), 8 KB of RAM, the VDP with 16 KB of video RAM
and the SN76489 sound chip. The VDP's mode 4 is drawn line by line: tiles
of 8x8 pixels in 16 colours from two palettes of 64, horizontal and
vertical scrolling (with the locks for the top two rows and the right
eight columns), the left column blanked, line and frame interrupts, the V
and H counters, and 64 sprites (8x8 or 8x16, zoomed, eight per line with
the overflow and collision flags). The sound chip has three square-wave
tones and the noise channel with the console's 16-bit shift register.

Cartridges (.sms, .bin) use the Sega mapper with up to 32 KB of
cartridge RAM; the Codemasters mapper is detected by its header. JEmu has
no BIOS: the cartridge starts directly, as on the export consoles without
a built-in game. *Machine* switches between NTSC (60 Hz) and PAL (50 Hz).

Keys: joypad 1 = arrow keys, Z (or Y) = button 1, X = button 2;
joypad 2 = W A S D, F and G; P or Enter is the console's pause button
(the NMI), F12 reset, F5 holds the emulation. Z80 programs (.asm)
start at `ORG 0`; the example JEMU MASTER SYSTEM (*File → Examples*) has a
title that stays put above a scrolling background, a ball moved by the
joypad, a beep on button 1 and a zoom on button 2 - its font is JEmu's
own. *File → Save assembled program* writes a .sms with the `TMR SEGA`
header and its checksum filled in, for other emulators or a flash
cartridge. The debugger (Cmd/Ctrl+D) shows the VDP, the sound chip and
the mapper; `Z80Asm --sms` knows the names `RAM` and `MAPPER_SLOT0..2`.

## Nintendo Entertainment System

`JEmu nes` starts the NES (the Famicom of 1983, the NES of 1985): the
Ricoh 2A03 - a 6502 without the decimal mode, with the sound on the chip -
2 KB of RAM and the 2C02 picture processor. Every bus cycle of the CPU
advances the PPU by three dots (3.2 on PAL) and the APU by one cycle, so
raster effects, split screens and the sprite 0 hit happen at the right
dot.

The **PPU** fetches the background eight dots per tile into shift
registers and scrolls with the internal v/t/x/w registers; sprites are
searched during the line (eight at most, with the chip's faulty overflow
search and its timing) and fetched at dots 257-320. The vertical blank
flag, its NMI and their races with reading $2002, the skipped dot of odd
frames, the $2007 read buffer and the decaying open bus behave as on the
chip. Its colours are computed from the 2C02's video signal (twelve
phases, measured voltage levels, YIQ decoding) instead of taken from a
table. The **APU** has the two pulse channels with envelopes and sweeps,
the triangle, the noise channel, the DMC with its DMA and interrupt, and
the frame counter in both modes; the channels are mixed with the DAC's
non-linear curves and the console's filters.

Cartridges are .nes files (iNES and NES 2.0, with trainer) with the
mappers NROM (0), MMC1 (1), UxROM (2), CNROM (3), MMC3 (4, with the scan
line counter on A12), AxROM (7), Color Dreams (11) and GxROM (66);
battery-backed RAM is kept in a .sav file next to the .nes file.

Keys: joypad 1 = arrow keys, X = A, Z (or Y) = B, Enter = Start, Space
or Shift = Select; joypad 2 = W A S D, G, F, T, R. F12 reset, F5 holds
the emulation; *Machine* switches NTSC/PAL and hides the 8 lines at the
top and bottom that a TV doesn't show. 6502 programs (.asm) at $8000 or
$C000 with the vectors at $FFFA become an NROM cartridge with CHR RAM;
the example JEMU NES (*File → Examples*) holds a title still above a
scrolling playfield with the sprite 0 hit, moves a ball with the joypad,
beeps on A and changes colour on B - with JEmu's own font. `M6502Asm
--nes` knows the PPU and APU registers by name (`PPUCTRL`, `OAMDMA`,
`JOY1`, `SQ1_VOL` ...) and writes .nes files; the debugger (Cmd/Ctrl+D)
shows the PPU, the APU and the mapper.

The emulation passes blargg's CPU, PPU (vertical blank and NMI timing,
open bus, read buffer, sprite 0 hit, sprite overflow), APU and MMC3 test
ROMs; `NesSuiteTest` runs them with `-Djemu.nestests=<path to
nes-test-roms>`. Not yet: an NMI or IRQ hijacking BRK and the
interrupt delay of taken branches.

## Sinclair ZX81

`JEmu zx81` starts a ZX81 (Z80 at 3.25 MHz, 1 or 16 KB RAM). The picture is
made as on the real machine: the CPU executes the display file, the ULA
turns the bytes into characters, bit 6 of R ends each text line (INT), the
NMI generator counts the lines in SLOW mode and IN/OUT on port FE make the
vertical sync. So FAST mode (no picture while computing) and SLOW mode work
like the original.

Hi-res works the way the hardware allows it: the ULA can only change the
ROM's address lines, so with the I register in the ROM the patterns come
from the ROM (pseudo hi-res, other ROM bytes as patterns), and with I in RAM
the RAM itself answers the refresh address I * 256 + R - WRX true hi-res,
where a row of NOPs lets R count through a bitmap line. *Machine → RAM
answers during refresh* (on by default) is the internal RAM or a RAM pack
that can do this; switched off, patterns from RAM stay white, as with most
unmodified 16 KB packs. *Machine → Static RAM at 8-16K* adds the RAM that
many hi-res programs need there.

Keys: letters, digits, Enter, Space, Shift and `.` as on the ZX81; symbols
such as `"` `$` `(` `+` `=` as on the PC keyboard; Backspace = RUBOUT, cursor
keys = Shift+5..8, Esc = BREAK. *View → ZX81 keyboard* (Cmd/Ctrl+K) shows the
original keyboard with all keywords, shifted symbols and functions; its keys
can be clicked (SHIFT stays down until the next key). *File → Load program*
loads a .P file through the cassette: JEmu types `LOAD ""` and plays the
file as a tape signal into the ROM's own LOAD routine (fast forward). A
`SAVE "NAME"` typed on the ZX81 is recorded and stored as a .P file.
*Machine*: reset (F12), pause (F5), 1 KB / 16 KB RAM, ROM edition, real
speed or full speed.

The ROM is not part of JEmu (copyright Sinclair Research / Nine Tiles;
whether Amstrad's permission for the Spectrum ROMs covers it is unclear).
Copy it to `src/main/resources` as `zx81.rom` or as `zx81.edition1.rom`,
`zx81.edition2.rom`, `zx81.edition3.rom` (all three are offered in the
menu), or choose the file when the window asks for it. Without a ROM the
ZX81 tests are skipped.

## Sinclair ZX Spectrum 48K and 128K

`JEmu spectrum` starts a ZX Spectrum - the 48K or, after *Machine → ZX
Spectrum 128K*, the 128K (remembered). The ULA of the 48K is
emulated T-state by T-state: 224 T-states per line, 312 lines, 69,888 per
frame, the interrupt at the start of each frame, contended memory (the CPU
waits while the ULA reads the screen at 0x4000-0x7FFF), the floating bus, a
border that changes in the middle of a line (raster effects and the loading
stripes are visible) and the beeper (port FE bit 4) filtered down to 44.1 kHz.

The **128K** runs at 3.5469 MHz with 228 T-states per line and 311 lines
(70,908 per frame). It has two ROMs (the 128 editor with its menu, and 48
BASIC) and 128 KB RAM in eight banks of 16 KB: port 7FFD chooses the bank at
C000, the ROM, the screen (bank 5 or 7) and can lock the paging until the
next reset; the odd banks are contended like the screen memory. The
AY-3-8912 sound chip (ports FFFD and BFFD, 1.77 MHz) plays through the same
sound output as the beeper.

*File → Open* takes a tape (.tap or .tzx) or a snapshot (.z80 versions 1-3
or .sna; a 128K snapshot switches to the 128K and back). For a tape JEmu
resets the machine and types `LOAD ""` (on the 128K: chooses *Tape Loader*
in the menu), and the game loads: with *Tape → Fast load* (default) the
ROM's LD-BYTES routine is skipped and each standard block is copied into
memory at once; without it, and for everything a .tzx file describes
differently (turbo blocks, pure tones, pulse sequences, pure data, direct
recordings, generalized data, pauses, loops, "stop the tape"), the tape is
played as a real signal - stripes and noise included, JEmu running at full
speed while it plays. Loaders with their own tape routine start the tape
themselves: when a program keeps reading the EAR input while the tape
stands still, JEmu presses PLAY (F8 plays and stops it by hand). Machine
code (*File → Load and run machine code*) runs on the 128K in its 48 BASIC.
`SAVE` writes blocks that JEmu offers to store as a .tap file; *File → Save
snapshot* stores the machine as .z80 or .sna.

Keys: letters, digits, Enter and Space as on the Spectrum; Shift = CAPS
SHIFT, Ctrl = SYMBOL SHIFT, Tab = extended mode; symbols such as `"` `$` `(`
`+` `=` as on the PC keyboard; Backspace = DELETE, Esc = BREAK. The cursor
keys are a Kempston joystick (fire = Alt) or, with the joystick switched off
in the *Machine* menu, CAPS SHIFT + 5..8. *View → Spectrum keyboard*
(Cmd/Ctrl+K) shows the original keyboard with all keywords and symbols;
its keys can be clicked. *Machine*: reset (F12), pause (F5), real speed or
full speed, sound.

The ROMs are included (`src/main/resources/zxspectrum/spectrum48.bin`,
`spectrum128-0.bin` and `spectrum128-1.bin`): Amstrad have kindly given their permission for the redistribution of their
copyrighted material but retain that copyright. It is not covered by the
LGPL; see `zxspectrum/README.txt`.

## Busicom 141-PF

The printing calculator the Intel 4004 was designed for (1971). `Busicom141PF`
(package `org.jemu.micro.busicom`) runs the original program on the emulated
4004 with the hardware around it: three 4003 shift registers for the keyboard
columns and the 18 print hammers, the keyboard matrix with the digit point
and rounding switches, the drum printer (13 rows of 28 ms, the sector signal on
the TEST pin, red ink for negative numbers) and the three lamps. Start it with
`JEmu busicom`. Keys: digits, `. + - * / =`/Enter, Backspace = CE, Esc = C,
D = diamond (subtotal), S = sign, X = EX, Q = square root, M/N = M+/M-,
R = RM, K = CM, F = paper feed; or click the keys and switches.
The printer can be heard (*Paper → Printer sound*): the hammers strike row by
row, louder the more of them fire, the paper advances with its ratchet, and
the drum mechanism whirrs while it prints - a sound model made of damped
resonances and noise (`PrinterSound`), driven by what the emulated printer
does, not a recording.
*Debug → Debugger* (Ctrl/Cmd+D) opens a debugger like the UC-2000 one: disassembly
with names and notes (`busicom-141pf.sym`, tables and pseudo code shown as data),
breakpoints, run/pause (F5), step (F7), step over (F8), step out (Shift+F8),
run to cursor (F4), editable registers, RAM (with the names of the number
registers) and ROM (type an instruction to assemble it), and the state of the
shifters, the drum and the printer.

The program (`src/main/resources/busicom-141pf.bin`, 1280 bytes in five 4001
ROMs) was recovered by Tim McNerney and Fred Huettig in collaboration with the
Computer History Museum (2005); disassembly and analysis by Barry Silverman,
Brian Silverman, Tim McNerney and Lajos Kintli, see [4004.com](https://www.4004.com).
In their words, "the original Busicom binary code is not a copyrighted work and
may be freely distributed without restriction". The bytes were taken from their
annotated listing (release 1.0.1); the listing itself (CC BY-NC-SA 2.5) is not
part of JEmu.

## Intel 4004 assembler

`I4004Asm` (package `org.jemu.micro.i4004.tools`) assembles 4004 sources with
Intel's mnemonics: labels, `EQU`/`=`, `ORG`, `DB` (numbers, 'c', "text"), `DS`,
expressions (`$` = current address), registers `R0`-`R15`, pairs `P0`-`P7`
(or `0P`-`7P`), JCN conditions `TZ C1 AZ TN C0 AN` or letters (`NZ`, `NC`, ...).
JCN and ISZ can only jump within the current page; a target in another page
is an error instead of a silent jump somewhere else.

    java -cp target/classes org.jemu.micro.i4004.tools.I4004Asm [-o out.bin] [-l out.lst] source.asm
    java -cp target/classes org.jemu.micro.i4004.tools.I4004Disasm [-s names.sym] [-o out.asm] image.bin

`I4004Disasm` turns a ROM image into a source that assembles to the same bytes
(the Busicom ROM with its names from `busicom-141pf.sym` is a test case).

In the Busicom window, *Program → Load program* runs your own 4004 program
(.asm is assembled, .bin loaded) on the calculator hardware: keyboard, drum
printer, lamps. *Program → Example: Zahlenraten* is a guessing game written
for it (`src/main/resources/i4004/zahlenraten.asm`): the calculator thinks of
a number from 0 to 99, type a guess and `=`; it prints `+` (bigger), a red `-`
(smaller) or `=` and the number of tries. *Example: Mastermind*
(`mastermind.asm`): guess a code of 4 digits from 1 to 6; every try is printed
with the digits in the right place and the right digits in the wrong place;
after 10 tries the code comes out in red.

## Seiko UC-2000 firmware

`UC2000Cpu` (package `org.jemu.micro.uc2000`) emulates the UC-2000 hardware and runs the original
firmware ROM. The ROM image is not part of this repository. Copy `UC2000.rom`
(6144 bytes) from [Emulator2000](https://github.com/azya52/Emulator2000)
(`assets/UC2000.rom`) to `src/main/resources/UC2000.rom`; without it the
firmware test is skipped.

Run `org.jemu.micro.uc2000.ui.UC2000Viewer` (or `JEmu uc2000`). Keys: 1/Left = SET,
2/M = MODE, 3/Space = TRANSMIT, 4/Right = SELECT, +/- = contrast (sent like the
CNT key of the UC-2200 keyboard). Applications are uploaded
through the emulated TRANSMIT interface (menu *Application*); afterwards they
appear in the MODE cycle and are started with SELECT.

Own applications are in [apps](apps) - currently **Space Invaders**
(SET/SELECT move, TRANSMIT fires, MODE exits) and **Vier gewinnt** (graphic
mode, against the watch or two players), **Minensuche** (Minesweeper),
**Schiffe versenken** (Battleship, graphic mode, against the watch),
**Mastermind**, **Lights Out**, **Froschsprung** (Frogger-like: over the
road and the river into the hedge), **Galgenmännchen** (hangman), **Echo**
(Simon-like, with all four buttons), **Reversi** (against the watch), **Snake**
(steered with two buttons), **17 und 4** (blackjack against the watch), **Backgammon**, **Breakout**, **Kniffel**, **Flattervogel** (a Flappy Bird game), **Dino-Lauf**, **Türme von Hanoi** and **Autorennen**. They are written in UC-2000 assembler and
built with JEmu's own assembler `UC2000Asm` (compatible with azya52's axasm
sources) during the Maven build; the viewer can also assemble and upload a
source directly (*Application → Assemble and upload source*); see apps/README.md.

Built-in applications: the original Seiko applications (Tetris is azya52's
homebrew) plus the homebrew programs *The Platformer*, *FacePack* (watch faces,
SELECT+MODE switches the face) and the graphic mode demo by azya52 from
https://github.com/azya52/seiko/tree/master/apps.

### Debugger

Menu *Debug - Debugger...* (Ctrl+D) opens the debugger in a separate window:

- Disassembly of the whole program memory (ROM 0x000-0xBFF, application RAM
  0xC00-0xFFF) in the syntax of azya52's instruction set documentation.
  A click in the *BP* column sets or removes a breakpoint; the current PC is
  highlighted. Right click: toggle breakpoint, run to here, set PC here.
- **Inline assembler:** type an instruction into the *Instruction* column
  (e.g. `ldi RA2, 7`, `inc RC4, RC6`, `btjr RA0, 1, 0xC24`, `stli 'A'`) and
  press Enter - it is stored at that address and the next line is selected.
  The *Opcode* column takes a hex word. Numbers: `0x1F`, `$1F`, `1Fh`, `0b101`,
  `31`, `'A'`; `$` is the address of the instruction.
- Registers (PC, CB, AB, C, Z, SA, all general registers of the four banks -
  editable), status registers SR0-SR15, return stack, data memory as hex dump
  (editable).
- Run/Pause (F5), Step (F7), Step over (F8), Step out (Shift+F8), Run to
  cursor (F4); *Debug - Pause / continue* (Ctrl+P) in the watch window.

`UC2000Disassembler` and `UC2000Assembler` can also be used on their own.
The *Note* column shows the names and comments of the firmware routines
(from `uc2000-firmware.sym`) and the labels of a source loaded with
*Assemble and upload source*; *Go to* accepts these names.

### Firmware source

`UC2000Disasm` turns the firmware ROM (or an application `.bin`) into a source
file that `UC2000Asm` assembles back to exactly the same bytes (this is
checked every time). Names and comments come from
[`src/main/resources/uc2000-firmware.sym`](src/main/resources/uc2000-firmware.sym):
JEmu's own description of the firmware, without any firmware code. Improve the
names and comments there - the source is generated again by every build
(`target/firmware/UC2000.asm`, only if `UC2000.rom` is present) or by hand:

    java -cp target/classes org.jemu.micro.uc2000.tools.UC2000Disasm -o firmware.asm src/main/resources/UC2000.rom
    java -cp target/classes org.jemu.micro.uc2000.tools.UC2000Disasm -o tetris.asm target/classes/tetris.bin

The firmware is Seiko's copyrighted work: the generated source is for your own
use and is not part of this repository (like the ROM itself).

Symbol file format (word addresses):

    0x142  TIME_TICK      ; comment at the instruction
        ; block comment above the address (any number of lines)
    0x190  -              ; comment only
    0xBEB..0xBFF  data    ; words that are data, written as dw

The hardware emulation is a port of Emulator2000 by azya52 (CC0); see also the
[UC-2000 reverse engineering project](https://github.com/azya52/seiko).
