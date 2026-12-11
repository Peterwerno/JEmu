# UC-2000 applications

Own applications for the Seiko UC-2000, written in UC-2000 assembler.

| App | Description |
|-----|-------------|
| [invaders](invaders/invaders.asm) | Space Invaders in text mode: SET/SELECT move, TRANSMIT fires, MODE exits |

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

The application then appears in the viewer menu *Application*. Instruction set
and firmware details: https://github.com/azya52/seiko/wiki

## Structure of an application

An application starts with a jump table that the firmware calls
(start, timer, buttons, ...; see the existing sources). `start` is called when
the application is selected in the MODE cycle. Games like Space Invaders or
azya52's The Platformer run their own main loop from there, read the buttons
from SR7 (pressed) / SR8 (held), time their frames with SR14 (1/16 s) and leave
with `jmp 0x243` when MODE is pressed.
