; RAINBOW - Z80 machine code for the ZX Spectrum in JEmu
;
; Prints a line in each of the seven bright colours on black paper and
; returns to BASIC. JEmu starts it with RANDOMIZE USR 32768. The names of
; the ROM routines (CHAN_OPEN, ...) and system variables come with JEmu.

        ORG  8000H
START:  LD   A,2             ; stream 2 = the upper part of the screen
        CALL CHAN_OPEN
        LD   C,1             ; ink colour 1 (blue) to 7 (white)
LINE:   LD   HL,COLOUR
        LD   (HL),C          ; the ink colour into the control codes
        LD   B,LENGTH
        LD   HL,CODES
NEXT:   LD   A,(HL)          ; control codes and text
        PUSH BC
        PUSH HL
        RST  10H             ; print the character in A
        POP  HL
        POP  BC
        INC  HL
        DJNZ NEXT
        INC  C
        LD   A,C
        CP   8
        JR   NZ,LINE
        RET                  ; back to BASIC

CODES:  DEFB 16              ; INK ...
COLOUR: DEFB 1
        DEFB 17,0            ; PAPER 0
        DEFB 19,1            ; BRIGHT 1
        DEFM " Z80 MACHINE CODE IN JEMU "
        DEFB 13
LENGTH  EQU  $-CODES
        END  START
