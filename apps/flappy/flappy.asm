    ;Flattervogel (a Flappy Bird game)
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Graphic mode, the whole screen. A bird (2 x 2 pixels) falls; TRANSMIT
    ;(or SET or SELECT) lets it flap upwards. Pipes come from the right with
    ;a gap of 10 pixels; every pipe passed is a point. Touching a pipe or the
    ;ground ends the game. MODE = exit.
    ;
    ;Speed: a pipe is 3 pixels wide and moves 3 pixels per frame. It is not
    ;drawn pixel by pixel: each frame whole framebuffer bytes are written in
    ;the 1 or 2 character columns it touches (a mask per position, MASKS),
    ;only for its solid lines - the gap stays empty anyway. The lower half of
    ;the screen is mirrored in the framebuffer, so from the bottom edge upwards
    ;it runs like the upper half from the top: one loop for both.

    ;--- registers (bank 3) ---
    ##define t0 RA0
    ##define t1 RA1
    ##define t2 RA2
    ##define lastTick RA3
    ##define a0 RA4
    ##define a1 RA5
    ##define a2 RA6
    ##define rnd RA7

        ;a pixel for pixelAddr (character column, pixel, row, line)
    ##define x RB0
    ##define p RB1
    ##define r RB2
    ##define l RB3
        ;a framebuffer byte, line counter, lines until the invisible line
    ##define vL RB4
    ##define vH RB5
    ##define cnt RB6
    ##define skip RB7

        ;bird: row / line of its upper pixels, speed + 8 (6 = up 2 .. 10 = down 2)
    ##define br RC0
    ##define bl RC1
    ##define vel RC2
        ;pipe in work: number, position (character column, pixel), gap top
    ##define k RC3
    ##define pc RC4
    ##define pp RC5
    ##define g RC6
    ##define dead RC7

        ;score and best score (BCD)
    ##define s0 RD0
    ##define s1 RD1
    ##define s2 RD2
    ##define b0 RD3
    ##define b1 RD4
    ##define b2 RD5
        ;high nibble of the random number
    ##define rndH RD6

    ;--- memory ---
    ##define FB 0x6AA
        ;2 pipes, 2 bytes each: column (low) + pixel (high), gap top
    ##define PIPES 0x7F0

    ##define GAP 10
    ##define FRAME_TICKS 4

    ##define clearScreen 0x7D
    ##define resetScanline 0x7F
    ##define autoRedraw 0x78
    ##define enableAutoRedraw 0x7EF
    ##define OS_PRINT 0xBD0

    ##define beep 0b0001
    ##define tremoloOn 0b0100
    ##define tremoloOff 0b0010

    ##define btnLeft 0
    ##define btnRight 1
    ##define btnTransmit 2
    ##define btnMode 3

    jmp start
    jmp 0x190
    jmp 0x11A
    jmp 0x109
    jmp 0x0E0
    jmp 0x243
    jmp 0x283
    jmp 0x2DF
    jmp 0x383
    jmp 0x2A9
    jmp 0x307
    jmp 0x39C
    jmp 0x09B
    jmp 0x98F
    ret


;=====================================================================
; title
;=====================================================================
start:
    lcrb B3
    stlia autoRedraw
    ldi b0, 0
    ldi b1, 0
    ldi b2, 0
title:
    stlia clearScreen
    plai 1
    psai strTitle1
    call OS_PRINT-7
    plai 13
    psai strTitle2
    call OS_PRINT-5
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
    call waitStart
    in rnd, SR14


;=====================================================================
; new game
;=====================================================================
newGame:
    call clearFB
    ldi s0, 0
    ldi s1, 0
    ldi s2, 0
    ldi dead, 0
    ldi br, 1                   ;the bird at y = 10
    ldi bl, 3
    ldi vel, 6                  ;starting with a flap
    ;pipe 0 at x = 50 (column 10), pipe 1 at x = 74 (column 14, pixel 4)
    ldi pc, 10
    ldi pp, 0
    ldi k, 0
    call newGap
    call pipeStore
    ldi pc, 14
    ldi pp, 4
    ldi k, 1
    call newGap
    call pipeStore
    call birdSet
    call refresh
    outi SR7, 0
    in lastTick, SR14


;=====================================================================
; main loop: a frame every FRAME_TICKS ticks (or slower, if it takes longer)
;=====================================================================
gameLoop:
    ;--- clock: on the 1 s timer event the firmware counts the time (as it does at 0x74E) ---
    in t0, SR12
    btjr t0, 0, +1
    jmp gameLoopClock
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    ldi RC0, 0                  ;firmware inactivity counter: no return to the time after 10 min
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3
    larb B1
gameLoopClock:
    in t0, SR14
    sub t0, lastTick
    cpi t0, FRAME_TICKS
    jc gameLoop
gameFrame:
    in lastTick, SR14

    in t0, SR7
    btjr t0, btnMode, gameExit  ;(leave SR7 untouched for the firmware)
    outi SR7, 0
    andi t0, 0b0111             ;any other button: flap
    cpi t0, 0
    jz $+4
    ldi vel, 6

    call birdClear
    ldi k, 0
    call pipe
    ldi k, 1
    call pipe
    call birdMove
    call birdSet
    call refresh
    cpi dead, 0
    jz gameLoop
    jmp gameOver
gameExit:
    jmp exitGame


;=====================================================================
; game over
;=====================================================================
gameOver:
    outi SR15, tremoloOn
    ldi t0, 8
    call delayT0
    outi SR15, tremoloOff
    ldi t0, 8
    call delayT0
    ;a new best score?
    cmp b2, s2
    jc gameOverBest
    jnz gameOverText
    cmp b1, s1
    jc gameOverBest
    jnz gameOverText
    cmp b0, s0
    jnc gameOverText
gameOverBest:
    mov b0, s0
    mov b1, s1
    mov b2, s2
gameOverText:
    stlia clearScreen
    plai 0
    psai strGameOver
    call OS_PRINT-9
    plai 10
    psai strScore
    call OS_PRINT-7
    stl s2
    stl s1
    stl s0
    psai strBest
    call OS_PRINT-7
    stl b2
    stl b1
    stl b0
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
    call waitStart
    jmp newGame


;=====================================================================
; leave the game (MODE)
;=====================================================================
exitGame:
    call enableAutoRedraw
    jmp 0x243


;=====================================================================
; pipes
;=====================================================================

;--- pipe k: 3 pixels left, draw, a point when it passes the bird, back to
;    the right side when it has left the screen. Pipe 0 starts at x = 50,
;    pipe 1 at x = 74: both reach x = 5 (just past the bird) and x = -4
;    (gone, back at x = 47) ---
pipe:
    ldi a0, (PIPES & 0x0F)
    add a0, k
    add a0, k
    ldi a1, ((PIPES >> 4) & 0x0F)
    ldi a2, ((PIPES >> 8) & 0x0F)
    psam a0, a2 % 8
    ldsm pc, pp % 8
    ldsm vL, vH % 8
    mov g, vL
    call pipeLeft
    call pipeLeft
    call pipeLeft
    ;draw: column pc (if on the screen) and column pc + 1 (the pipe or its
    ;old place reaches into it)
    cpi pc, 10
    jnc pipeC1
    mov x, pc
    ldi p, 0
    call column
pipeC1:
    mov x, pc
    inc x, x % 8                ;(column -1 + 1 = 0)
    cpi x, 10
    jnc pipeScore
    ldi p, 1
    call column
pipeScore:
    cpi pc, 1                   ;x = 5: just passed the bird (x = 10)
    jnz pipeBack
    cpi pp, 0
    jnz pipeBack
    incb s0, s2 % 8
    outi SR15, beep
pipeBack:
    cpi pc, 15                  ;x = -4: gone, comes back at x = 47
    jnz pipeStore
    cpi pp, 1
    jnz pipeStore
    ldi pc, 9
    ldi pp, 2
    call newGap
;--- store pipe k (pc, pp, g) ---
pipeStore:
    ldi a0, (PIPES & 0x0F)
    add a0, k
    add a0, k
    ldi a1, ((PIPES >> 4) & 0x0F)
    ldi a2, ((PIPES >> 8) & 0x0F)
    psam a0, a2 % 8
    stsm pc, pp % 8
    mov vL, g
    ldi vH, 0
    stsm vL, vH % 8
    ret

;--- one pixel left (column 0 - 1 = 15) ---
pipeLeft:
    cpi pp, 0
    jnz pipeLeftPixel
    ldi pp, 4
    dec pc, pc % 8
    ret
pipeLeftPixel:
    dec pp, pp % 8
    ret

;--- g = new gap top 4..13 ---
newGap:
    call random
    mov g, rndH
    cpi g, 10
    jnc newGap
    adi g, 4
    ret

;--- write character column x of the pipe (p = 0: its first column, 1: the
;    next one): the upper part (lines 0 .. g - 1 from the top) and the lower
;    part (18 - g lines from the bottom) ---
column:
    ldi a0, (MASKS & 0x0F)      ;mask: MASKS + 4 pp + p
    ldi a1, ((MASKS >> 4) & 0x0F)
    ldi a2, ((MASKS >> 8) & 0x0F)
    add a0, p
    mov cnt, pp
columnMask:
    cpi cnt, 0
    jz columnTop
    adi a0, 4
    jnc $+4
    inc a1, a2 % 8
    dec cnt, cnt % 8
    jmp columnMask
columnTop:
    psam a0, a2 % 8
    ldsm vL, vH % 8             ;upper half
    ldsm t1, t2 % 8             ;(skip one byte)
    ldsm t1, t2 % 8             ;lower half
    ldi a0, (FB & 0x0F)         ;FB + x
    ldi a1, ((FB >> 4) & 0x0F)
    ldi a2, ((FB >> 8) & 0x0F)
    add a0, x
    jnc $+4
    inc a1, a2 % 8
    mov cnt, g
    call columnLines
    mov vL, t1                  ;the lower half: FB + 160 + 9 - x, upwards
    mov vH, t2
    ldi a0, ((FB + 169) & 0x0F)
    ldi a1, (((FB + 169) >> 4) & 0x0F)
    ldi a2, (((FB + 169) >> 8) & 0x0F)
    sub a0, x
    jnc $+4
    dec a1, a2 % 8
    ldi cnt, 2                  ;18 - g
    sub cnt, g                  ;(16 + 2 - g, 4 bits)
;--- cnt lines of vL/vH from a0..a2 in steps of 10 bytes: up to 7, then
;    the invisible line is skipped (falls through from column) ---
columnLines:
    ldi skip, 7                 ;skip = lines before, cnt = after the gap line
    cmp cnt, skip
    jnc $+4
    mov skip, cnt
    sub cnt, skip
columnLinesA:
    psam a0, a2 % 8
    stsm vL, vH % 8
    adi a0, 10
    jnc $+4
    inc a1, a2 % 8
    dec skip, skip % 8
    jnz columnLinesA
    cpi cnt, 0
    jz columnLinesDone
    adi a0, 10                  ;the invisible line
    jnc $+4
    inc a1, a2 % 8
columnLinesB:
    psam a0, a2 % 8
    stsm vL, vH % 8
    adi a0, 10
    jnc $+4
    inc a1, a2 % 8
    dec cnt, cnt % 8
    jnz columnLinesB
columnLinesDone:
    ret


;=====================================================================
; the bird (column 2, pixels 0 and 1)
;=====================================================================

;--- erase it ---
birdClear:
    mov r, br
    mov l, bl
    call birdClearRow
    call stepDown
birdClearRow:
    ldi x, 2
    ldi p, 0
    call pixelAddr
    psam a0, a2 % 8
    ldsm vL, vH % 8
    cpi r, 2
    jnc birdClearLow
    andi vL, 0b1100             ;upper half: bits 0, 1
    jmp birdWrite
birdClearLow:
    andi vL, 0b0111             ;lower half (mirrored): bits 3, 4
    andi vH, 0b1110
    jmp birdWrite

;--- draw it; dead = 1 if a pipe is there ---
birdSet:
    mov r, br
    mov l, bl
    call birdSetRow
    call stepDown
birdSetRow:
    ldi x, 2
    ldi p, 0
    call pixelAddr
    psam a0, a2 % 8
    ldsm vL, vH % 8
    cpi r, 2
    jnc birdSetLow
    mov t1, vL
    andi t1, 0b0011
    cpi t1, 0
    jz $+4
    ldi dead, 1
    ori vL, 0b0011
    jmp birdWrite
birdSetLow:
    mov t1, vL
    andi t1, 0b1000
    cpi t1, 0
    jz $+4
    ldi dead, 1
    btjr vH, 0, +1
    jmp $+4
    ldi dead, 1
    ori vL, 0b1000
    ori vH, 0b0001
birdWrite:
    psam a0, a2 % 8
    stsm vL, vH % 8
    ret

;--- fall or rise by the speed, then gravity ---
birdMove:
    cpi vel, 8
    jz birdMoveGravity
    jc birdMoveUp
    mov cnt, vel                ;down vel - 8 lines
    sbi cnt, 8
birdMoveDown:
    cpi br, 3                   ;the lower pixels on the ground line?
    jnz $+6
    cpi bl, 5
    jz birdMoveGround
    mov r, br
    mov l, bl
    call stepDown
    mov br, r
    mov bl, l
    dec cnt, cnt % 8
    jnz birdMoveDown
    jmp birdMoveGravity
birdMoveGround:
    ldi dead, 1
    jmp birdMoveGravity
birdMoveUp:
    ldi cnt, 8                  ;up 8 - vel lines
    sub cnt, vel
birdMoveUpLine:
    cpi br, 0                   ;the top: stop
    jnz $+6
    cpi bl, 0
    jz birdMoveGravity
    cpi bl, 0
    jnz birdMoveUpInRow
    dec br, br % 8
    ldi bl, 6
    jmp $+4
birdMoveUpInRow:
    dec bl, bl % 8
    dec cnt, cnt % 8
    jnz birdMoveUpLine
birdMoveGravity:
    cpi vel, 10
    jz $+4
    inc vel, vel % 8
    ret

;--- r, l one line down ---
stepDown:
    inc l, l % 8
    cpi l, 7
    jnz $+6
    ldi l, 0
    inc r, r % 8
    ret

;=====================================================================
; subroutines
;=====================================================================

;--- a0..a2 = framebuffer byte, t0 = bit of pixel (x, p, r, l) ---
;rows 0, 1: line 8 * r + l, column x, bit p; rows 2, 3 (lower half, mirrored):
;line 30 - l (row 2) or 22 - l (row 3), column 9 - x, bit 4 - p.
;10 * l comes from the table LINES (faster than a loop)
pixelAddr:
    mov t0, l
    ldi t1, ((LINES >> 4) & 0x0F)
    ldi t2, ((LINES >> 8) & 0x0F)
    psam t0, t2 % 8
    ldsm t1, t2 % 8             ;t1/t2 = 10 * l
    ijmr r
    jmp pixelAddr0
    jmp pixelAddr1
    jmp pixelAddr2
    ldi a0, ((FB + 22 * 10) & 0x0F)
    ldi a1, (((FB + 22 * 10) >> 4) & 0x0F)
    ldi a2, (((FB + 22 * 10) >> 8) & 0x0F)
    jmp pixelAddrDown
pixelAddr2:
    ldi a0, ((FB + 30 * 10) & 0x0F)
    ldi a1, (((FB + 30 * 10) >> 4) & 0x0F)
    ldi a2, (((FB + 30 * 10) >> 8) & 0x0F)
pixelAddrDown:
    sub a0, t1                  ;- 10 * l
    jnc $+4
    dec a1, a2 % 8
    sub a1, t2
    jnc $+4
    dec a2, a2 % 8
    ldi t0, 9                   ;column 9 - x
    sub t0, x
    add a0, t0
    jnc $+4
    inc a1, a2 % 8
    ldi t0, 4                   ;bit 4 - p
    sub t0, p
    ret
pixelAddr1:
    ldi a0, ((FB + 8 * 10) & 0x0F)
    ldi a1, (((FB + 8 * 10) >> 4) & 0x0F)
    ldi a2, (((FB + 8 * 10) >> 8) & 0x0F)
    jmp pixelAddrUp
pixelAddr0:
    ldi a0, (FB & 0x0F)
    ldi a1, ((FB >> 4) & 0x0F)
    ldi a2, ((FB >> 8) & 0x0F)
pixelAddrUp:
    add a0, t1                  ;+ 10 * l
    jnc $+4
    inc a1, a2 % 8
    add a1, t2
    jnc $+4
    inc a2, a2 % 8
    add a0, x
    jnc $+4
    inc a1, a2 % 8
    mov t0, p
    ret

;--- rndH:rnd = 13 * rndH:rnd + 91 (mod 256): the high nibble is random enough
;    (inline: newGap calls it from level 2)
;    waitStart calls it all the time, so the moment of a button press decides ---
random:
    mov t1, rnd                 ;t2:t1 = x
    mov t2, rndH
    add t2, t2                  ;2 x
    add t1, t1
    jnc $+4
    inc t2, t2 % 8
    add t2, t2                  ;4 x
    add t1, t1
    jnc $+4
    inc t2, t2 % 8
    add rndH, t2                ;x = 5 x
    add rnd, t1
    jnc $+4
    inc rndH, rndH % 8
    add t2, t2                  ;8 x (of the old x)
    add t1, t1
    jnc $+4
    inc t2, t2 % 8
    add rndH, t2                ;x = 13 x
    add rnd, t1
    jnc $+4
    inc rndH, rndH % 8
    adi rndH, 5                 ;+ 0x5B
    adi rnd, 11
    jnc $+4
    inc rndH, rndH % 8
    ret

;--- clear the framebuffer (310 bytes: 9 x 32 + 22) ---
clearFB:
    psai FB
    ldi t1, 0
    ldi t2, 0
    ldi a0, 9
clearFBOuter:
    ldi t0, 0
clearFBInner:
    stsm t1, t2 % 8
    stsm t1, t2 % 8
    dec t0, t0 % 8
    jnz clearFBInner
    dec a0, a0 % 8
    jnz clearFBOuter
    ldi t0, 11
clearFBRest:
    stsm t1, t2 % 8
    stsm t1, t2 % 8
    dec t0, t0 % 8
    jnz clearFBRest
    ret

;--- copy the framebuffer to the LCD (azya52's graphic mode loop) ---
refresh:
    psai FB
    ldi t1, 0xF
    ldi t2, 0x1
    stlia 0x77
    plai 0x7F
    stli 0x00
refreshLoop:
    stlsa 0
    stlsa 0
    stlsa 0
    stlsa 0
    stlsa 0
    stlsa 0
    stlsa 0
    stlsa 0
    stlsa 0
    stlsa 0
    plai 0x77
    stli 0x00
    stlia 0x77
    dec t1, t1 % 8
    jnz refreshLoop
    dec t2, t2 % 8
    jnc refreshLoop
    plai 0x77
    stli 0x00
    ret

;--- wait t0 ticks of 1/16 s ---
delayT0:
    in t1, SR14
delayT0Loop:
    ;--- clock: on the 1 s timer event the firmware counts the time (as it does at 0x74E) ---
    in t2, SR12
    btjr t2, 0, +1
    jmp delayT0LoopClock
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    ldi RC0, 0                  ;firmware inactivity counter: no return to the time after 10 min
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3
    larb B1
delayT0LoopClock:
    in t2, SR14
    cmp t2, t1
    jz delayT0Loop
    mov t1, t2
    dec t0, t0 % 8
    jnz delayT0Loop
    ret

;--- wait for SELECT (returns) or MODE (leaves the game) ---
waitStart:
    outi SR7, 0
waitStartLoop:
    ;--- clock: on the 1 s timer event the firmware counts the time (as it does at 0x74E) ---
    in t0, SR12
    btjr t0, 0, +1
    jmp waitStartLoopClock
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    ldi RC0, 0                  ;firmware inactivity counter: no return to the time after 10 min
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3
    larb B1
waitStartLoopClock:
    call random
    in t0, SR7
    btjr t0, btnRight, waitStartEnd
    btjr t0, btnMode, waitStartExit
    jmp waitStartLoop
waitStartExit:
    jmp exitGame
waitStartEnd:
    outi SR7, 0
    ret


;=====================================================================
; texts and tables
;=====================================================================
strTitle1:
    ds "FLATTER"
strTitle2:
    ds "VOGEL"
strStart:
    ds "START"
strGameOver:
    ds "GAME OVER"
strScore:
    ds "PUNKTE "
strBest:
    ds "BEST   "

    ;masks of a pipe (3 pixels) at pixel pp of its column: per pp 4 bytes,
    ;upper half first column, next column, lower half (mirrored) first, next
MASKS:
    db 0x07, 0x00, 0x1C, 0x00
    db 0x0E, 0x00, 0x0E, 0x00
    db 0x1C, 0x00, 0x07, 0x00
    db 0x18, 0x01, 0x03, 0x10
    db 0x10, 0x03, 0x01, 0x18

    ;10 * line (a table at a 16-byte boundary)
    org 0x1E90
LINES:
    db 0, 10, 20, 30, 40, 50, 60

    ;guard: the assembler reports an error if the code reaches the framebuffer
    org (0x1800 + FB)
