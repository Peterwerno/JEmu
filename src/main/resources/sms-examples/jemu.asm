; JEMU MASTER SYSTEM - a program of its own for the Sega Master System
; JEmu example (https://jemu.org) - free to use
;
; Shows what the machine can do without a single byte of Sega's: a title
; that stays put in the top two rows while the background scrolls under
; it, a sprite moved with the joypad, button 1 beeps on the sound chip,
; button 2 doubles the sprite's size. The font is JEmu's own.
;
; In JEmu: Examples > JEMU MASTER SYSTEM assembles and starts it; File >
; Save assembled program writes a .sms file (with the header the BIOS of
; a real console checks) for other emulators or a flash cartridge.

VDPDATA EQU  0BEH            ; VDP data port
VDPCTRL EQU  0BFH            ; VDP control port / status
PSG     EQU  7FH             ; the sound chip
PAD1    EQU  0DCH            ; joypad 1 (active low)

VBLANK  EQU  0C000H          ; set by the interrupt once a frame
SCROLL  EQU  0C001H          ; horizontal scroll of the background
BALLX   EQU  0C002H
BALLY   EQU  0C003H
BEEP    EQU  0C004H          ; frames the beep still sounds

        ORG  0000H
        DI
        IM   1
        LD   SP,0DFF0H
        JP   MAIN

        ORG  0038H           ; the frame interrupt
IRQ:    PUSH AF
        IN   A,(VDPCTRL)     ; reading the status acknowledges it
        LD   A,1
        LD   (VBLANK),A
        POP  AF
        EI
        RETI

        ORG  0066H           ; the pause button
NMI:    RETN

MAIN:   LD   HL,REGS         ; the VDP registers: value, then 80H + register
        LD   B,REGLEN
        LD   C,VDPCTRL
        OTIR
        ; clear the 16 KB of video RAM
        XOR  A
        OUT  (VDPCTRL),A
        LD   A,40H           ; command 1: write VRAM from 0000
        OUT  (VDPCTRL),A
        LD   BC,4000H
CLEAR:  XOR  A
        OUT  (VDPDATA),A
        DEC  BC
        LD   A,B
        OR   C
        JR   NZ,CLEAR
        ; the 32 colours
        XOR  A
        OUT  (VDPCTRL),A
        LD   A,0C0H          ; command 3: write the colour RAM
        OUT  (VDPCTRL),A
        LD   HL,PALETTE
        LD   B,32
        LD   C,VDPDATA
        OTIR
        ; tiles 1-3: two background tiles and the ball (32 bytes each, from 0020)
        LD   A,20H
        OUT  (VDPCTRL),A
        LD   A,40H
        OUT  (VDPCTRL),A
        LD   HL,TILES
        LD   B,96
        OTIR
        ; the font: tiles 32-95 = the characters " " to "_", one plane (colour 1)
        XOR  A
        OUT  (VDPCTRL),A
        LD   A,44H           ; VRAM 0400 = tile 32
        OUT  (VDPCTRL),A
        LD   HL,FONT
        LD   DE,64*8
GLYPH:  LD   A,(HL)
        OUT  (VDPDATA),A
        XOR  A
        OUT  (VDPDATA),A
        OUT  (VDPDATA),A
        OUT  (VDPDATA),A
        INC  HL
        DEC  DE
        LD   A,D
        OR   E
        JR   NZ,GLYPH
        ; the name table at 3800: two rows of text, then a checkerboard of tiles 1 and 2
        XOR  A
        OUT  (VDPCTRL),A
        LD   A,78H
        OUT  (VDPCTRL),A
        LD   HL,TITLE
        LD   E,08H           ; the first row in the second palette (yellow)
        CALL TEXT
        LD   HL,HELP
        LD   E,00H
        CALL TEXT
        LD   D,26            ; 26 rows of background
ROWS:   LD   B,32
COLS:   LD   A,B
        XOR  D
        AND  1
        INC  A               ; tile 1 or 2
        OUT  (VDPDATA),A
        XOR  A
        OUT  (VDPDATA),A
        DJNZ COLS
        DEC  D
        JR   NZ,ROWS
        ; the sprite: Y at 3F00, end of the list after it; X and tile at 3F80
        LD   A,120
        LD   (BALLX),A
        LD   A,100
        LD   (BALLY),A
        CALL SPRITE
        LD   A,1
        OUT  (VDPCTRL),A
        LD   A,7FH
        OUT  (VDPCTRL),A
        LD   A,0D0H
        OUT  (VDPDATA),A
        ; silence: all four channels to volume 15
        LD   A,9FH
        OUT  (PSG),A
        LD   A,0BFH
        OUT  (PSG),A
        LD   A,0DFH
        OUT  (PSG),A
        LD   A,0FFH
        OUT  (PSG),A
        XOR  A
        LD   (VBLANK),A
        LD   (SCROLL),A
        LD   (BEEP),A
        ; display and frame interrupt on
        LD   A,0E0H
        OUT  (VDPCTRL),A
        LD   A,81H
        OUT  (VDPCTRL),A
        EI

LOOP:   LD   A,(VBLANK)      ; wait for the frame interrupt
        OR   A
        JR   Z,LOOP
        XOR  A
        LD   (VBLANK),A
        ; the background scrolls one pixel a frame (the top two rows stay: R0 bit 6)
        LD   A,(SCROLL)
        DEC  A
        LD   (SCROLL),A
        OUT  (VDPCTRL),A
        LD   A,88H
        OUT  (VDPCTRL),A
        IN   A,(PAD1)
        LD   C,A
        LD   HL,BALLY
        BIT  0,C             ; up
        JR   NZ,NOUP
        LD   A,(HL)
        CP   17
        JR   C,NOUP
        DEC  (HL)
NOUP:   BIT  1,C             ; down
        JR   NZ,NODOWN
        LD   A,(HL)
        CP   182
        JR   NC,NODOWN
        INC  (HL)
NODOWN: LD   HL,BALLX
        BIT  2,C             ; left
        JR   NZ,NOLEFT
        LD   A,(HL)
        CP   9
        JR   C,NOLEFT
        DEC  (HL)
NOLEFT: BIT  3,C             ; right
        JR   NZ,NORIGHT
        LD   A,(HL)
        CP   246
        JR   NC,NORIGHT
        INC  (HL)
NORIGHT: CALL SPRITE
        ; button 2: the sprite twice as large (R1 bit 0)
        LD   A,0E0H
        BIT  5,C
        JR   NZ,SMALL
        INC  A
SMALL:  OUT  (VDPCTRL),A
        LD   A,81H
        OUT  (VDPCTRL),A
        ; button 1: a beep that fades out
        BIT  4,C
        JR   NZ,NOBEEP
        LD   A,(BEEP)
        OR   A
        JR   NZ,NOBEEP
        LD   A,8EH           ; tone 0, period 0FEH (about 440 Hz)
        OUT  (PSG),A
        LD   A,0FH
        OUT  (PSG),A
        LD   A,15
        LD   (BEEP),A
NOBEEP: LD   A,(BEEP)
        OR   A
        JP   Z,LOOP
        DEC  A
        LD   (BEEP),A
        CPL                  ; volume = 15 - frames left
        AND  0FH
        OR   90H             ; tone 0, volume
        OUT  (PSG),A
        JP   LOOP

; the sprite's Y (at 3F00) and X with its tile (at 3F80)
SPRITE: XOR  A
        OUT  (VDPCTRL),A
        LD   A,7FH
        OUT  (VDPCTRL),A
        LD   A,(BALLY)
        OUT  (VDPDATA),A
        LD   A,80H
        OUT  (VDPCTRL),A
        LD   A,7FH
        OUT  (VDPCTRL),A
        LD   A,(BALLX)
        OUT  (VDPDATA),A
        LD   A,3             ; tile 3: the ball
        OUT  (VDPDATA),A
        RET

; a row of 32 characters into the name table, E = the high byte (palette)
TEXT:   LD   B,32
TEXT1:  LD   A,(HL)
        OUT  (VDPDATA),A
        LD   A,E
        OUT  (VDPDATA),A
        INC  HL
        DJNZ TEXT1
        RET

REGS:   DEFB 66H,80H         ; R0: mode 4, left column blank, top two rows don't scroll
        DEFB 0A0H,81H        ; R1: display off for now, frame interrupt
        DEFB 0FFH,82H        ; R2: name table at 3800
        DEFB 0FFH,83H
        DEFB 0FFH,84H
        DEFB 0FFH,85H        ; R5: sprite table at 3F00
        DEFB 0FBH,86H        ; R6: sprite tiles from 0000
        DEFB 00H,87H         ; R7: backdrop colour 16
        DEFB 00H,88H         ; R8: horizontal scroll
        DEFB 00H,89H         ; R9: vertical scroll
        DEFB 0FFH,8AH        ; R10: no line interrupt
REGLEN  EQU  $-REGS

        ; colours: --BBGGRR
PALETTE: DEFB 00H,3FH,10H,24H,34H,15H,2AH,3EH,0CH,08H,03H,0FH,30H,3CH,05H,3FH
        DEFB 00H,0FH,07H,3FH,03H,0CH,30H,3CH,10H,20H,15H,2AH,0BH,1BH,2FH,3FH

        ; tile 1: blue diamond on dark blue, tile 2: dark blue on blue (colours 2, 3, 4)
TILES:  DEFB 00H,0FFH,00H,00H, 00H,0E7H,18H,00H, 00H,0C3H,3CH,00H, 00H,81H,7EH,00H
        DEFB 00H,81H,7EH,00H, 00H,0C3H,3CH,00H, 00H,0E7H,18H,00H, 00H,0FFH,00H,00H
        DEFB 0FFH,0FFH,00H,00H, 0E7H,0FFH,00H,00H, 0C3H,0FFH,00H,00H, 81H,0FFH,00H,00H
        DEFB 81H,0FFH,00H,00H, 0C3H,0FFH,00H,00H, 0E7H,0FFH,00H,00H, 0FFH,0FFH,00H,00H
        ; tile 3: the ball (sprite colours 17 yellow, 18 orange, 19 white)
        DEFB 3CH,00H,00H,00H, 66H,18H,00H,00H, 0DBH,3CH,00H,00H, 0FFH,00H,00H,00H
        DEFB 0FFH,00H,00H,00H, 0FFH,00H,00H,00H, 7EH,00H,00H,00H, 3CH,00H,00H,00H

TITLE:  DEFM "   JEMU  -  SEGA MASTER SYSTEM  "
HELP:   DEFM " PAD MOVES  1 BEEPS  2 ZOOMS    "

FONT:
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ;  
        DEFB 10H,10H,10H,10H,10H,00H,10H,00H ; !
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; "
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; #
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; $
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; %
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; &
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; '
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; (
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; )
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; *
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; +
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; ,
        DEFB 00H,00H,00H,7CH,00H,00H,00H,00H ; -
        DEFB 00H,00H,00H,00H,00H,00H,10H,00H ; .
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; /
        DEFB 38H,44H,4CH,54H,64H,44H,38H,00H ; 0
        DEFB 10H,30H,10H,10H,10H,10H,38H,00H ; 1
        DEFB 38H,44H,04H,18H,20H,40H,7CH,00H ; 2
        DEFB 38H,44H,04H,18H,04H,44H,38H,00H ; 3
        DEFB 08H,18H,28H,48H,7CH,08H,08H,00H ; 4
        DEFB 7CH,40H,78H,04H,04H,44H,38H,00H ; 5
        DEFB 18H,20H,40H,78H,44H,44H,38H,00H ; 6
        DEFB 7CH,04H,08H,10H,20H,20H,20H,00H ; 7
        DEFB 38H,44H,44H,38H,44H,44H,38H,00H ; 8
        DEFB 38H,44H,44H,3CH,04H,08H,30H,00H ; 9
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; :
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; ;
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; <
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; =
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; >
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; ?
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; @
        DEFB 38H,44H,44H,7CH,44H,44H,44H,00H ; A
        DEFB 78H,44H,44H,78H,44H,44H,78H,00H ; B
        DEFB 38H,44H,40H,40H,40H,44H,38H,00H ; C
        DEFB 78H,44H,44H,44H,44H,44H,78H,00H ; D
        DEFB 7CH,40H,40H,78H,40H,40H,7CH,00H ; E
        DEFB 7CH,40H,40H,78H,40H,40H,40H,00H ; F
        DEFB 38H,44H,40H,5CH,44H,44H,3CH,00H ; G
        DEFB 44H,44H,44H,7CH,44H,44H,44H,00H ; H
        DEFB 38H,10H,10H,10H,10H,10H,38H,00H ; I
        DEFB 1CH,08H,08H,08H,08H,48H,30H,00H ; J
        DEFB 44H,48H,50H,60H,50H,48H,44H,00H ; K
        DEFB 40H,40H,40H,40H,40H,40H,7CH,00H ; L
        DEFB 44H,6CH,54H,54H,44H,44H,44H,00H ; M
        DEFB 44H,64H,54H,4CH,44H,44H,44H,00H ; N
        DEFB 38H,44H,44H,44H,44H,44H,38H,00H ; O
        DEFB 78H,44H,44H,78H,40H,40H,40H,00H ; P
        DEFB 38H,44H,44H,44H,54H,48H,34H,00H ; Q
        DEFB 78H,44H,44H,78H,50H,48H,44H,00H ; R
        DEFB 3CH,40H,40H,38H,04H,04H,78H,00H ; S
        DEFB 7CH,10H,10H,10H,10H,10H,10H,00H ; T
        DEFB 44H,44H,44H,44H,44H,44H,38H,00H ; U
        DEFB 44H,44H,44H,44H,44H,28H,10H,00H ; V
        DEFB 44H,44H,44H,54H,54H,54H,28H,00H ; W
        DEFB 44H,44H,28H,10H,28H,44H,44H,00H ; X
        DEFB 44H,44H,28H,10H,10H,10H,10H,00H ; Y
        DEFB 7CH,04H,08H,10H,20H,40H,7CH,00H ; Z
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; [
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; \
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; ]
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; ^
        DEFB 00H,00H,00H,00H,00H,00H,00H,00H ; _

        ORG  7FF0H           ; the header a real console's BIOS looks for
        DEFM "TMR SEGA"
        DEFB 00H,00H         ; reserved
        DEFW 0000H           ; checksum - JEmu fills it in when it saves the .sms
        DEFB 00H,00H,00H     ; product code, version
        DEFB 4CH             ; Master System export, 32 KB
