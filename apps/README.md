# UC-2000 applications

Own applications for the Seiko UC-2000, written in UC-2000 assembler.

| App | Description |
|-----|-------------|
| [invaders](invaders/invaders.asm) | Space Invaders in text mode: SET/SELECT move, TRANSMIT fires, MODE exits |
| [mines](mines/mines.asm) | Minensuche (Minesweeper) in text mode, 10x4 cells, 4-8 mines: SET = right, SELECT = down, TRANSMIT = uncover, TRANSMIT held = flag, MODE exits |
| [connect4](connect4/connect4.asm) | Vier gewinnt (Connect Four) in graphic mode, two players or against the watch: SET/SELECT move, TRANSMIT drops, MODE exits |

## Building

The programs are assembled with **axasm** and the UC-2000 instruction set
definition `uc2000.inc` from azya52's reverse engineering project
(https://github.com/azya52/seiko, folder `axasm`; axasm is GPL-3.0 and therefore
not part of this repository). Requirements: bash, awk and gcc.

```
git clone https://github.com/azya52/seiko
seiko/axasm/axasm -o invaders.bin apps/invaders/invaders.asm
cp invaders.bin src/main/resources/invaders.bin
```

Note: axasm passes instruction arguments unparenthesized into C macros, so
write expressions in full parentheses (`ldi a2, ((BOARD >> 8) & 0x0F)`), and
put comments of `##define` lines on a separate line.

The application then appears in the viewer menu *Application*. Instruction set
and firmware details: https://github.com/azya52/seiko/wiki

## Structure of an application

An application starts with a jump table that the firmware calls
(start, timer, buttons, ...; see the existing sources). `start` is called when
the application is selected in the MODE cycle. Games like Space Invaders or
azya52's The Platformer run their own main loop from there, read the buttons
from SR7 (pressed) / SR8 (held), time their frames with SR14 (1/16 s) and leave
with `jmp 0x243` when MODE is pressed (without clearing SR7 first, so the
firmware sees the MODE press).

Graphic mode (Vier gewinnt): keep a framebuffer of 31 lines x 10 bytes in RAM
(5 pixels per byte, bit 0 = left; lines 0-15 upper half top to bottom, lines
16-30 lower half bottom to top with mirrored byte order) and copy it to the LCD
with azya52's graphic mode loop only when something changed. Auto redraw has to
stay disabled, otherwise the text mode redraw overwrites the picture.
