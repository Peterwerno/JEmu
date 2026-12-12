# UC-2000 applications

Own applications for the Seiko UC-2000, written in UC-2000 assembler.

| App | Description |
|-----|-------------|
| [invaders](invaders/invaders.asm) | Space Invaders in text mode: SET/SELECT move, TRANSMIT fires, MODE exits |
| [mines](mines/mines.asm) | Minensuche (Minesweeper) in text mode, 10x4 cells, 4-8 mines: SET = right, SELECT = down, TRANSMIT = uncover, TRANSMIT held = flag, MODE exits |
| [connect4](connect4/connect4.asm) | Vier gewinnt (Connect Four) in graphic mode, two players or against the watch: SET/SELECT move, TRANSMIT drops, MODE exits |
| [ships](ships/ships.asm) | Schiffe versenken (Battleship) in graphic mode against the watch, both 8x8 seas at once (cells of 2x3 pixels), fleet 4/3/2/2: SET = right, SELECT = down, TRANSMIT = fire, MODE exits |
| [mastermind](mastermind/mastermind.asm) | Mastermind in text mode: guess a 4-digit code from 1..N (N = 4..9) in 10 tries; SET = next position, SELECT = digit + 1, TRANSMIT = try, TRANSMIT held = older tries, MODE exits |
| [lights](lights/lights.asm) | Lights Out in text mode, 5x4 lights, levels with more and more random presses: SET = right, SELECT = down, TRANSMIT = press, TRANSMIT held = restart the level, MODE exits |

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
put comments of `##define` lines on a separate line. axasm drops the last byte
of the output file, so end the source with a dummy `ds "  "`.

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

**Keep the clock running.** The firmware counts the time in its own main loop
(`wfe` at 0x028): on the 1 second timer event it calls the routine 0x142. A game
with its own loop never gets there, and the seconds counter SR4 has only 2 bits,
so the watch loses time after 4 seconds. All games here therefore contain this
block in every loop that may wait longer (button waits, delays, frame loop) - the
same call the firmware makes itself at 0x74E:

    in t0, SR12                 ;1 s timer event pending?
    btjr t0, 0, +1
    jmp loopClock
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3
    larb B1                     ;(the bank the game uses as AB)
loopClock:

0x142 needs two more stack levels; that is fine in the main loop and in
subroutines called from it (only the return address of `start` may be lost).

Graphic mode (Vier gewinnt, Schiffe versenken): keep a framebuffer of 31 lines x 10 bytes in RAM
(5 pixels per byte, bit 0 = left; lines 0-15 upper half top to bottom, lines
16-30 lower half bottom to top with mirrored byte order) and copy it to the LCD
with azya52's graphic mode loop only when something changed. Auto redraw has to
stay disabled, otherwise the text mode redraw overwrites the picture.

The CPU is slow (4096 machine cycles per second): redrawing the whole screen
from the game state takes Schiffe versenken about 2.5 seconds, so it updates
only the cells that changed and shows a text while the fleets are placed.
