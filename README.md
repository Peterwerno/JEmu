# JEmu

Website: https://jemu.org (UC-2000 games with screenshots and downloads)

This project is a Java-based emulator for various retro computer systems from Z80 and 6502 processor-based models such as the Sinclair or Commodore computers to some very special items such as 1980s digital watches, etc.

## Building and running

The project is built with Maven and targets Java 26.

```
mvn package                 # compile and build target/jemu-0.2.0-SNAPSHOT.jar
mvn exec:java               # start the Seiko UC-2000 emulator (needs UC2000.rom)
```

In NetBeans (or any other IDE with Maven support) simply open the folder
containing `pom.xml` as a project; *Run Project* starts `org.jemu.micro.UC2000Viewer`; the old
debugger GUI is `org.jemu.micro.DebuggerGUI`.

The original NetBeans 8 / Ant project files were removed in favour of the Maven build;
they are still available in the Git history.

## Seiko UC-2000 firmware

`SeikoUC2000Hardware` emulates the UC-2000 hardware and runs the original
firmware ROM. The ROM image is not part of this repository. Copy `UC2000.rom`
(6144 bytes) from [Emulator2000](https://github.com/azya52/Emulator2000)
(`assets/UC2000.rom`) to `src/main/resources/UC2000.rom`; without it the
firmware test is skipped.

Run `org.jemu.micro.UC2000Viewer` (default for *Run Project*). Keys: 1/Left = SET,
2/M = MODE, 3/Space = TRANSMIT, 4/Right = SELECT, +/- = contrast (sent like the
CNT key of the UC-2200 keyboard). Applications are uploaded
through the emulated TRANSMIT interface (menu *Application*); afterwards they
appear in the MODE cycle and are started with SELECT.

Own applications are in [apps](apps) - currently **Space Invaders**
(SET/SELECT move, TRANSMIT fires, MODE exits) and **Vier gewinnt** (graphic
mode, against the watch or two players), **Minensuche** (Minesweeper),
**Schiffe versenken** (Battleship, graphic mode, against the watch),
**Mastermind** and **Lights Out**; see
apps/README.md for building.

Built-in applications: the original Seiko applications (Tetris is azya52's
homebrew) plus the homebrew programs *The Platformer*, *FacePack* (watch faces,
SELECT+MODE switches the face) and the graphic mode demo by azya52 from
https://github.com/azya52/seiko/tree/master/apps.

The hardware emulation is a port of Emulator2000 by azya52 (CC0); see also the
[UC-2000 reverse engineering project](https://github.com/azya52/seiko).
