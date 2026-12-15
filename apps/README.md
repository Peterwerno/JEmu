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
| [hangman](hangman/hangman.asm) | Galgenmännchen (hangman) in text mode with 64 German words of up to 8 letters; the seventh wrong letter completes the gallows, solved words in a row count as points. SET/SELECT = previous/next letter (hold to scroll), TRANSMIT = guess, MODE exits |
| [blackjack](blackjack/blackjack.asm) | 17 und 4 (Blackjack) in text mode against the watch as the bank: top row its cards, second row yours (A 2-9 Z B D K), values on the right. Start with 100, bet 10-50 (SET = +10, SELECT = deal), TRANSMIT = card, SELECT = stand; the watch draws to 16, "17 und 4" with two cards pays 3:2. Money and bet are BCD register groups added with adbm/sbbm. MODE exits |
| [backgammon](backgammon/backgammon.asm) | Backgammon in graphic mode against the watch: points 13-24 at the top, 12-1 at the bottom, bar in the middle, your stones solid, those of the watch diagonal (up to 4 drawn per point, a line means more), whose turn and the dice on the right. SET = cursor to your next point (the top stone blinks), SELECT = swap the dice, TRANSMIT = move by the first die. Hitting, entering from the bar and bearing off; simplified: no doubling cube, no "use both dice" rule. The watch scores its moves (hit, bear off, make a point, avoid single stones). MODE exits |
| [breakout](breakout/breakout.asm) | Breakout in graphic mode on the whole screen: a wall of 3 x 10 bricks (3, 2 and 1 points), an 8-pixel paddle at the bottom. SET / SELECT move the paddle (hold to keep moving, then faster than the ball), TRANSMIT launches the ball. Where the ball hits the paddle decides the direction (left half left, right half right, the outermost pixels steeply). 3 balls; every cleared wall starts a faster level. The framebuffer is the brick map; 10 x line comes from a table instead of a loop, so a frame takes about 3/16 s. MODE exits |
| [kniffel](kniffel/kniffel.asm) | Kniffel (Yahtzee) in text mode: five dice, up to three rolls, then one of 13 categories (ones .. sixes, three / four of a kind, full house 25, small / large straight 30 / 40, Kniffel 50, chance), bonus 35 for 63 above. Row 0 the dice with the cursor ">", row 1 "^" below held dice, row 2 the category, row 3 roll, the points of the category for these dice and the total. SET = cursor (dice, category), SELECT = hold the die / next free category, TRANSMIT = roll / enter. An 8-bit random generator (a 4-bit one rolled a Kniffel every 7th time). MODE exits |
| [flappy](flappy/flappy.asm) | Flattervogel, a Flappy Bird game in graphic mode: the bird (2 x 2 pixels) falls, TRANSMIT (or SET / SELECT) lets it flap up; pipes with a gap of 10 pixels come from the right, every pipe passed is a point, a pipe or the ground ends the game (best score of the session). The pipes are written as whole framebuffer bytes per character column (a mask per pixel position), only their solid lines; the mirrored lower half runs from the bottom up like the upper half from the top. About 2.3 frames per second, a pipe moves 3 pixels per frame. MODE exits |
| [dino](dino/dino.asm) | Dino-Lauf, a runner game in text mode like the old LCD games: the runner (bottom left) jumps with TRANSMIT (or SET / SELECT) over cacti; birds fly one row higher and hit a jumping runner, so stay on the ground for them. A jump lasts 4 frames (rows 2, 1, 1, 2). Metres are counted, faster every 100 metres (4, 3, 2 ticks per frame), best of the session. The rows are text in memory, moved one character per frame and printed with OS_PRINT. MODE exits |
| [hanoi](hanoi/hanoi.asm) | Türme von Hanoi (Towers of Hanoi): choose 3..8 discs with SET / SELECT (the minimum number of moves is shown), TRANSMIT starts. Graphic mode: three pegs of 15 pixels, discs 2 pixels high with a free line between them and above the base, widths in steps of 2 pixels up to 7 discs (8 discs: 1), the move counter as small digits in the right column. SET / SELECT move the cursor below the pegs, TRANSMIT lifts the top disc (it hovers above the cursor's peg) or puts it down, on an empty peg or a bigger disc only. Move the tower to the right peg. Each line of a peg is a pattern of 3 framebuffer bytes per disc width. MODE exits |
| [racer](racer/racer.asm) | Autorennen, a racing game in text mode like the old LCD games: your car (left) in one of three lanes, oncoming cars from the right. SET = one lane up, SELECT = one lane down, TRANSMIT held = more speed. A new car comes at least 3 cells after the last one, so there is always a free lane. Metres are counted, faster every 100 metres, best of the session. Built like Dino-Lauf (lanes as text, OS_PRINT). MODE exits |
| [snake](snake/snake.asm) | Snake in graphic mode on the whole 50x28-pixel screen, steered relative to the head like on two-key phones: SET = turn left, SELECT = turn right. Eat the blinking food, avoid the edges and yourself; faster after 8 and 16 bites. The body is a ring buffer of 128 positions, the framebuffer tells which pixels are taken. MODE exits |
| [reversi](reversi/reversi.asm) | Reversi in graphic mode against the watch: 8x8 board of 2x3-pixel cells, counts of both sides drawn with an own 3x5 digit font. The watch takes corners, avoids the cells diagonally next to them, likes edges and otherwise turns the most stones (2-4 s per move). SET = right, SELECT = down, TRANSMIT = put the stone, MODE exits |
| [echo](echo/echo.asm) | Echo, a Simon-like memory game in text mode with four fields, one per button in the order of the buttons (SET, MODE, TRANSMIT, SELECT - keys 1-4 in JEmu): play back the sequence, one more field each round. MODE held for two seconds ends the game; on the title and game over screens MODE exits |
| [frog](frog/frog.asm) | Froschsprung, a Frogger-like game in text mode: cross the road and the river (on the logs) into the five holes of the hedge; faster lanes and more cars per level. SET = left, SELECT = right, TRANSMIT = jump forward, MODE exits |

## Building

JEmu has its own assembler, `org.jemu.micro.uc2000.tools.UC2000Asm`. It reads the source
format of azya52's applications for axasm (https://github.com/azya52/seiko) and
produces the same binaries - axasm (and bash, awk, gcc) is not needed any more.

```
java -cp target/classes org.jemu.micro.uc2000.tools.UC2000Asm apps/invaders/invaders.asm            -> apps/invaders/invaders.bin
java -cp target/classes org.jemu.micro.uc2000.tools.UC2000Asm -o x.bin -l x.lst apps/mines/mines.asm  (with a listing)
java -cp target/classes org.jemu.micro.uc2000.tools.UC2000Asm -d out apps                            (all .asm files below apps)
```

The Maven build does this automatically: right after compiling (phase
`process-classes`) it assembles every `.asm` file below `apps` into
`target/classes/<name>.bin`, where the viewer menu *Application* and the tests
find it. The `.bin` files of the own applications are therefore not in git; a
new application only needs its source in `apps/<name>/<name>.asm` (and an entry
in `UC2000Viewer`'s menu list). An assembly error stops the build.

For trying out a change there is no need to build at all: the viewer menu
*Application → Assemble and upload source (.asm)...* assembles a source file and
uploads it to the watch (an application that is running is left with MODE
first). Errors and warnings are shown with file and line; *Reload* (Ctrl+R)
assembles and uploads the same file again after the next edit. The labels of
the source appear in the debugger's column *Note*, and *Go to* accepts them.

Errors name the file and line, e.g. `ships.asm:182: btjr: target playerFire is
33 instructions ahead, at most 31 are possible (use a jmp in between)`.

Source format (as for axasm):

- one instruction per line, operands separated by commas, comments after `;`
- labels `name:`; `##define NAME value`, `##define NAME(a, b) expression`,
  `##undef`, `##ifdef`/`##ifndef`/`##else`/`##endif`, `##include "file"`
- operands are C expressions (`((BOARD >> 8) & 0x0F)`, `RC6 % 8`, `'A'`,
  `0b0100`); registers RA0..RD7, SR0..SR15, banks B0..B3; the firmware entry
  points of azya52's `uc2000.inc` (`OS_PRINT0` = 0xBD0 etc.) are predefined
- labels and `$` are byte offsets in the application RAM; jumps and calls
  turn them into word addresses, plain numbers (`call 0x243`) stay as they are;
  `jmp $+4` skips one instruction
- btjr/cpjr/cpfjr take a label or the raw offset (`btjr t0, 0, +1` skips one
  instruction)
- `ds "text"` (escapes `\x21` etc.), `db 1, 2`, `dw 0x1234`, `org`

Write operands with low-priority operators (`&`, `|`, `^`) in parentheses: axasm
inserts operands into C macros without parentheses, so `ldi r, x & 0x0F`
becomes `... | (x & 0x0F << 1)`. UC2000Asm reproduces this (azya52's Platformer
depends on it) and prints a warning.

Unlike axasm, UC2000Asm keeps the last byte of an image with an odd size (the
`ds "  "` at the end of the sources is not needed any more), relative jumps to
labels in the first 32 bytes work, and a conditional jump into another 1K
page is an error.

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
