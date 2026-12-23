* JEMU STAR - a little Vectrex program for JEmu (6809 assembler)
*
* A star turns in a frame; the joystick moves it.
*   button 1  dimmer          button 2  brighter
*   button 3  turn the other way
*   button 4  a sound
*
* The names of the system ROM (Wait_Recal, Moveto_d, ...) are known to
* JEmu's assembler. Assemble and run: File > Load and run program.
*
* Copyright (C) 2026 Peter Werno - free to use, change and pass on.

POSX     EQU  $C880           ; position of the star
POSY     EQU  $C881
ANGLE    EQU  $C882           ; 0..63 = one turn
SPIN     EQU  $C883           ; +1 or -1 per frame
BRIGHT   EQU  $C884
SNDVOL   EQU  $C885           ; volume of the sound, falls to 0
ROT      EQU  $C890           ; the turned star (11 points)

         ORG  $0000
         SETDP $D0             ; the ROM routines leave DP at $D0 (the VIA):
                               ; $D0xx is direct, everything else extended

* the cartridge header: the system ROM shows the title with this tune
         FCC  "g GCE 2026"
         FCB  $80
         FDB  Vec_Music_1
         FCB  $F8,$50,$20,$D0  ; title: height, width, y, x
         FCC  "JEMU STAR"
         FCB  $80
         FCB  0                ; end of the header, the program starts here

START    JSR  DP_to_D0
         LDA  #1               ; read the joystick of player 1: X ...
         STA  Vec_Joy_Mux_1_X
         LDA  #3               ; ... and Y, not player 2
         STA  Vec_Joy_Mux_1_Y
         CLR  Vec_Joy_Mux_2_X
         CLR  Vec_Joy_Mux_2_Y
         CLR  POSX
         CLR  POSY
         CLR  ANGLE
         LDA  #1
         STA  SPIN
         LDA  #$6F
         STA  BRIGHT
         CLR  SNDVOL
         LDD  #$F848           ; text height and width
         STD  Vec_Text_HW
         JSR  Clear_Sound

LOOP     JSR  Wait_Recal       ; next frame (50 per second), beam to the centre

* buttons
         JSR  Read_Btns        ; A = buttons pressed since the last frame
         BITA #$01             ; button 1: dimmer
         BEQ  NOB1
         LDB  BRIGHT
         CMPB #$30
         BLS  NOB1
         SUBB #$10
         STB  BRIGHT
NOB1     BITA #$02             ; button 2: brighter
         BEQ  NOB2
         LDB  BRIGHT
         CMPB #$6F
         BHS  NOB2
         ADDB #$10
         STB  BRIGHT
NOB2     BITA #$04             ; button 3: turn the other way
         BEQ  NOB3
         NEG  SPIN
NOB3     BITA #$08             ; button 4: a sound
         BEQ  NOB4
         LDA  #$0F
         STA  SNDVOL

* sound: tone A, the volume falls by one step per frame
NOB4     LDD  #$0060           ; register 0: tone A period (low)
         JSR  Sound_Byte
         LDD  #$0100           ; register 1: period (high)
         JSR  Sound_Byte
         LDD  #$073E           ; register 7: tone A only, I/O port reads the buttons
         JSR  Sound_Byte
         LDA  #8               ; register 8: volume of A
         LDB  SNDVOL
         JSR  Sound_Byte
         LDA  SNDVOL
         BEQ  JOY
         DEC  SNDVOL

* joystick: move the star, but stay in the frame
JOY      CLR  Vec_Misc_Count   ; digital reading
         JSR  Joy_Digital
         LDA  Vec_Joy_1_X
         BEQ  NOX
         BMI  LEFT
         LDA  POSX
         CMPA #60
         BGE  NOX
         ADDA #2
         STA  POSX
         BRA  NOX
LEFT     LDA  POSX
         CMPA #-60
         BLE  NOX
         SUBA #2
         STA  POSX
NOX      LDA  Vec_Joy_1_Y
         BEQ  TURN
         BMI  DOWN
         LDA  POSY
         CMPA #70
         BGE  TURN
         ADDA #2
         STA  POSY
         BRA  TURN
DOWN     LDA  POSY
         CMPA #-70
         BLE  TURN
         SUBA #2
         STA  POSY

* turn the star: the ROM rotates the vector list from STAR into ROT
TURN     LDA  ANGLE
         ADDA SPIN
         ANDA #$3F
         STA  ANGLE
         LDX  #STAR
         LDU  #ROT
         LDB  #10              ; 11 points
         JSR  Rot_VL_ab

* draw the star
         JSR  Reset0Ref        ; beam to the centre
         LDA  BRIGHT
         JSR  Intensity_a
         LDA  #$7F             ; scale: how long each vector is drawn
         STA  VIA_t1_cnt_lo
         LDA  POSY
         LDB  POSX
         JSR  Moveto_d         ; to the centre of the star
         LDD  ROT
         JSR  Moveto_d         ; to its first tip
         LDX  #ROT+2
         LDA  #9               ; 10 lines
         JSR  Draw_VL_a

* the frame
         JSR  Reset0Ref
         LDA  #$4F
         JSR  Intensity_a
         LDA  #$7F
         STA  VIA_t1_cnt_lo
         LDD  #$6E9C           ; y 110, x -100
         JSR  Moveto_d
         LDX  #FRAME
         JSR  Draw_VLc

* text
         JSR  Reset0Ref
         LDA  #$7F
         JSR  Intensity_a
         LDU  #BANNER
         LDD  #$5CC8           ; y 92, x -56
         JSR  Print_Str_d
         JMP  LOOP

* a star: the move from its centre to the first tip, then ten lines (y, x)
STAR     FCB  36,0
         FCB  -25,8, 0,26, -15,-21, -25,8, 15,-21
         FCB  -15,-21, 25,8, 15,-21, 0,26, 25,8

* the frame: number of lines - 1, then the lines (y, x)
FRAME    FCB  7
         FCB  0,100, 0,100, -110,0, -110,0, 0,-100, 0,-100, 110,0, 110,0

BANNER   FCC  "JEMU STAR"
         FCB  $80

         END
