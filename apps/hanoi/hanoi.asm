    ;Tuerme von Hanoi (Towers of Hanoi)
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Choose the number of discs (3..8) with SET (-) and SELECT (+), start
    ;with TRANSMIT. Graphic mode: three pegs, each 15 pixels wide, the move
    ;counter in the right column. SET / SELECT move the cursor (below the
    ;pegs), TRANSMIT lifts the top disc of the peg (it hovers above the peg
    ;and moves with the cursor) or puts the lifted disc down - on an empty
    ;peg or a bigger disc only. Move the whole tower to the right peg.
    ;MODE = exit.
    ;
    ;A peg is drawn line by line: first the width of every line goes into
    ;LINES (28 bytes), then each line is a pattern of 3 framebuffer bytes
    ;(PATTERNS, per width), written as a whole. Discs are 2 lines high with a
    ;free line between them and above the base.

    ;--- registers (bank 3) ---
    ##define t0 RA0
        ;source pointer (LINES)
    ##define sp0 RA1
    ##define sp1 RA2
    ##define sp2 RA3
    ##define a0 RA4
    ##define a1 RA5
    ##define a2 RA6
    ##define w RA7

        ;framebuffer pointer
    ##define dp0 RB0
    ##define dp1 RB1
    ##define dp2 RB2
        ;discs, cursor (peg 0..2), lifted disc (0 = none), lifted from peg
    ##define n RB3
    ##define cur RB4
    ##define held RB5
    ##define from RB6
        ;the peg being worked on
    ##define p RB7

    ##define lo RC0
    ##define hi RC1
    ##define cnt RC2
    ##define skip RC3
        ;moves (BCD)
    ##define m0 RC4
    ##define m1 RC5
    ##define m2 RC6
    ##define m3 RC7

        ;3 framebuffer bytes
    ##define v0L RD0
    ##define v0H RD1
    ##define v1L RD2
    ##define v1H RD3
    ##define v2L RD4
    ##define v2H RD5
    ##define t1 RD6
    ##define t2 RD7

    ;--- memory ---
    ##define PAT 0x500
    ##define FONT 0x600
    ##define FB 0x668
        ;widths of the 28 screen lines of a peg
    ##define LINES 0x7A0
        ;peg p: STACKS + 16 p: discs from the bottom, + 15: how many
    ##define STACKS 0x7C0
        ;width of disc d (1 = the smallest): WIDTH + d
    ##define WIDTH 0x7F0

    ##define clearScreen 0x7D
    ##define resetScanline 0x7F
    ##define autoRedraw 0x78
    ##define enableAutoRedraw 0x7EF
    ##define OS_PRINT 0xBD0

    ##define beep 0b0001
    ##define tremoloOn 0b0100
    ##define tremoloOff 0b0010

    ##define btnSet 0
    ##define btnSelect 1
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
; choose the number of discs
;=====================================================================
start:
    lcrb B3
    stlia autoRedraw
    ldi n, 5
choose:
    stlia clearScreen
    plai 2
    psai strTitle
    call OS_PRINT-5
    plai 10
    psai strDiscs
    call OS_PRINT-9
    stl n

    plai 20
    psai strMin
    call OS_PRINT-6
    call minMoves               ;m3..m0 = 2^n - 1
    stl m3
    stl m2
    stl m1
    stl m0
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
chooseKey:
    call waitKey
    btjr t0, btnSet, chooseLess
    btjr t0, btnSelect, chooseMore
    btjr t0, btnTransmit, newGame
    jmp chooseKey
chooseLess:
    cpi n, 3
    jz chooseKey
    dec n, n % 8
    jmp choose
chooseMore:
    cpi n, 8
    jz chooseKey
    inc n, n % 8
    jmp choose


;=====================================================================
; new game: all discs on peg 0
;=====================================================================
newGame:
    ;widths: up to 7 discs 3, 5, .. 15, 8 discs 6, 7, .. 13
    ldi a0, ((WIDTH + 1) & 0x0F)
    ldi a1, ((WIDTH >> 4) & 0x0F)
    ldi a2, ((WIDTH >> 8) & 0x0F)
    psam a0, a2 % 8
    ldi lo, 3
    ldi hi, 0
    ldi t1, 2                   ;step
    cpi n, 8
    jc $+6
    ldi lo, 6
    ldi t1, 1
    mov cnt, n
newGameWidth:
    stsm lo, hi % 8
    add lo, t1
    dec cnt, cnt % 8
    jnz newGameWidth
    ;peg 0: n, n - 1, .. 1; pegs 1 and 2 empty
    psai STACKS
    mov lo, n
newGameDisc:
    stsm lo, hi % 8
    dec lo, lo % 8
    jnz newGameDisc
    psai (STACKS + 15)
    mov lo, n
    stsm lo, hi % 8
    ldi lo, 0
    psai (STACKS + 31)
    stsm lo, hi % 8
    psai (STACKS + 47)
    stsm lo, hi % 8
    ldi cur, 0
    ldi held, 0
    ldi m0, 0
    ldi m1, 0
    ldi m2, 0
    ldi m3, 0
    call clearFB
    ldi p, 0
    call drawPeg
    ldi p, 1
    call drawPeg
    ldi p, 2
    call drawPeg
    call drawMoves
    call refresh


;=====================================================================
; play
;=====================================================================
play:
    call waitKey
    btjr t0, btnSet, playLeft
    btjr t0, btnSelect, playRight
    btjr t0, btnTransmit, playTake
    jmp play

playLeft:
    mov p, cur
    cpi cur, 0
    jnz $+6
    ldi cur, 2
    jmp playMoved
    dec cur, cur % 8
    jmp playMoved
playRight:
    mov p, cur
    inc cur, cur % 8
    cpi cur, 3
    jnz playMoved
    ldi cur, 0
playMoved:
    call drawPeg                ;the old peg (p), then the new one
    mov p, cur
    call drawPeg
    call refresh
    jmp play

playTake:
    cpi held, 0
    jnz playPut
    call topDisc                ;lift the top disc
    cpi lo, 0
    jz play
    mov held, lo
    mov from, cur
    call popDisc
    outi SR15, beep
    jmp playShow
playPut:
    call topDisc                ;on an empty peg or a bigger disc only
    cpi lo, 0
    jz playPutOk
    cmp held, lo
    jc playPutOk
    outi SR15, tremoloOn
    ldi t0, 4
    call delayT0
    outi SR15, tremoloOff
    jmp play
playPutOk:
    call pushDisc
    ldi held, 0
    outi SR15, beep
    cmp cur, from               ;a move (not just put back)
    jz playShow
    incb m0, m3 % 8
    call drawMoves
playShow:
    mov p, cur
    call drawPeg
    call refresh
    ;the whole tower on peg 2?
    cpi held, 0
    jnz play
    psai (STACKS + 47)
    ldsm lo, hi % 8
    cmp lo, n
    jnz play


;=====================================================================
; solved
;=====================================================================
solved:
    ldi t0, 15
    call delayT0
    stlia clearScreen
    plai 0
    psai strSolved
    call OS_PRINT-9
    plai 10
    psai strMoves
    call OS_PRINT-6
    stl m3
    stl m2
    stl m1
    stl m0
    plai 20
    psai strMin
    call OS_PRINT-6
    call minMoves
    stl m3
    stl m2
    stl m1
    stl m0
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
    outi SR15, beep
solvedKey:
    call waitKey
    btjr t0, btnTransmit, +1
    jmp solvedKey
    jmp choose


;=====================================================================
; leave the game (MODE)
;=====================================================================
exitGame:
    call enableAutoRedraw
    jmp 0x243


;=====================================================================
; the pegs
;=====================================================================

;--- a0..a2 = the count of peg cur (STACKS + 16 cur + 15) ---
countAddr:
    ldi a0, 15
    ldi a1, ((STACKS >> 4) & 0x0F)
    add a1, cur
    ldi a2, ((STACKS >> 8) & 0x0F)
    ret

;--- lo = the top disc of peg cur (0: empty), hi = 0; a0..a2 its place ---
topDisc:
    call countAddr
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi lo, 0
    jz topDiscDone
    mov a0, lo
    dec a0, a0 % 8
    psam a0, a2 % 8
    ldsm lo, hi % 8
topDiscDone:
    ret

;--- take the top disc off peg cur ---
popDisc:
    call countAddr
    psam a0, a2 % 8
    ldsm lo, hi % 8
    dec lo, lo % 8
    psam a0, a2 % 8
    stsm lo, hi % 8
    ret

;--- put disc "held" on peg cur ---
pushDisc:
    call countAddr
    psam a0, a2 % 8
    ldsm lo, hi % 8
    mov a0, lo                  ;the place: STACKS + 16 cur + count
    psam a0, a2 % 8
    mov t1, lo
    mov lo, held
    ldi hi, 0
    stsm lo, hi % 8
    ldi a0, 15
    psam a0, a2 % 8
    mov lo, t1
    inc lo, lo % 8
    stsm lo, hi % 8
    ret

;--- draw peg p ---
drawPeg:
    ;LINES: the width of each of the 28 lines
    ldi sp0, (LINES & 0x0F)
    ldi sp1, ((LINES >> 4) & 0x0F)
    ldi sp2, ((LINES >> 8) & 0x0F)
    ;lines 0, 1: the lifted disc above the cursor's peg
    ldi w, 0
    cpi held, 0
    jz drawPegHeld
    cmp p, cur
    jnz drawPegHeld
    mov t0, held
    call discWidth
drawPegHeld:
    call put2
    ldi w, 0                    ;lines 2, 3: empty
    call put2
    ldi w, 1                    ;lines 4 .. 25: the peg
    ldi cnt, 11
drawPegPole:
    call put2
    dec cnt, cnt % 8
    jnz drawPegPole
    ldi w, 15                   ;line 26: the base
    call put1
    ldi w, 0                    ;line 27: the cursor
    cmp p, cur
    jnz $+4
    ldi w, 3
    call put1
    ;the discs from line 24 up: 2 lines each and a free line below them,
    ;where the peg shows
    ldi sp0, ((LINES + 24) & 0x0F)
    ldi sp1, (((LINES + 24) >> 4) & 0x0F)
    ldi a1, ((STACKS >> 4) & 0x0F) ;the count of peg p
    add a1, p
    ldi a2, ((STACKS >> 8) & 0x0F)
    ldi a0, 15
    psam a0, a2 % 8
    ldsm cnt, skip % 8          ;(cnt = count)
    ldi skip, 0                 ;place
drawPegDisc:
    cmp skip, cnt
    jnc drawPegDone
    mov a0, skip                ;the disc there
    ldi a1, ((STACKS >> 4) & 0x0F)
    add a1, p
    ldi a2, ((STACKS >> 8) & 0x0F)
    psam a0, a2 % 8
    ldsm lo, hi % 8
    mov t0, lo
    call discWidth
    call putDown
    call putDown
    dec sp0, sp2 % 8            ;the free line
    inc skip, skip % 8
    jmp drawPegDisc
drawPegDone:
    ;the upper half: lines 0 .. 13 from FB + 3 p, down
    ldi sp0, (LINES & 0x0F)
    ldi sp1, ((LINES >> 4) & 0x0F)
    ldi dp0, (FB & 0x0F)
    ldi dp1, ((FB >> 4) & 0x0F)
    ldi dp2, ((FB >> 8) & 0x0F)
    mov t0, p
    add t0, p
    add t0, p
    add dp0, t0
    jnc $+4
    inc dp1, dp2 % 8
    ldi cnt, 14
    ldi skip, 7
drawPegUp:
    psam sp0, sp2 % 8           ;the width
    ldsm t1, t2 % 8
    mov w, t1
    inc sp0, sp2 % 8
    ldi a0, (PAT & 0x0F)
    call patternAddr
    psam a0, a2 % 8
    ldsm v0L, v0H % 8           ;(memory goes byte by byte)
    ldsm v1L, v1H % 8
    ldsm v2L, v2H % 8
    call drawLine
    dec cnt, cnt % 8
    jnz drawPegUp
    ;the lower half: lines 27 .. 14 from FB + 160 + 7 - 3 p, up
    ldi sp0, ((LINES + 27) & 0x0F)
    ldi sp1, (((LINES + 27) >> 4) & 0x0F)
    ldi dp0, ((FB + 167) & 0x0F)
    ldi dp1, (((FB + 167) >> 4) & 0x0F)
    ldi dp2, (((FB + 167) >> 8) & 0x0F)
    mov t0, p
    add t0, p
    add t0, p
    sub dp0, t0
    jnc $+4
    dec dp1, dp2 % 8
    ldi cnt, 14
    ldi skip, 7
drawPegLow:
    psam sp0, sp2 % 8
    ldsm t1, t2 % 8
    mov w, t1
    dec sp0, sp2 % 8
    ldi a0, ((PAT + 3) & 0x0F)
    call patternAddr
    psam a0, a2 % 8
    ldsm v0L, v0H % 8           ;(memory goes byte by byte)
    ldsm v1L, v1H % 8
    ldsm v2L, v2H % 8
    call drawLine
    dec cnt, cnt % 8
    jnz drawPegLow
    ret

;--- a1..a2 = PATTERNS + 16 w (a0 set by the caller) ---
patternAddr:
    ldi a1, ((PAT >> 4) & 0x0F)
    ldi a2, ((PAT >> 8) & 0x0F)
    add a1, w
    jnc $+4
    inc a2, a2 % 8
    ret

;--- the 3 bytes to dp, then 10 bytes on (the invisible line after 7 skipped) ---
drawLine:
    psam dp0, dp2 % 8
    stsm v0L, v0H % 8
    stsm v1L, v1H % 8
    stsm v2L, v2H % 8
    adi dp0, 10
    jnc $+4
    inc dp1, dp2 % 8
    dec skip, skip % 8
    jnz $+8
    adi dp0, 10
    jnc $+4
    inc dp1, dp2 % 8
    ret

;--- w into LINES at sp, then one line up ---
putDown:
    psam sp0, sp2 % 8
    mov t1, w
    ldi t2, 0
    stsm t1, t2 % 8
    dec sp0, sp2 % 8
    ret

;--- w into LINES at sp, twice / once ---
put2:
    call put1
put1:
    psam sp0, sp2 % 8
    mov t1, w
    ldi t2, 0
    stsm t1, t2 % 8
    inc sp0, sp2 % 8
    ret

;--- w = width of disc t0 ---
discWidth:
    ldi a0, (WIDTH & 0x0F)
    add a0, t0
    ldi a1, ((WIDTH >> 4) & 0x0F)
    ldi a2, ((WIDTH >> 8) & 0x0F)
    psam a0, a2 % 8
    ldsm t1, t2 % 8
    mov w, t1
    ret

;--- the move counter in column 9: one digit per row ---
drawMoves:
    ;rows 0, 1 (upper half): lines 1..5 and 9..13 of column 9, down
    ldi dp0, ((FB + 19) & 0x0F)
    ldi dp1, (((FB + 19) >> 4) & 0x0F)
    ldi dp2, (((FB + 19) >> 8) & 0x0F)
    mov t0, m3
    ldi a0, (FONT & 0x0F)
    call digitAddr
    call digitDown
    ldi dp0, ((FB + 99) & 0x0F)
    ldi dp1, (((FB + 99) >> 4) & 0x0F)
    ldi dp2, (((FB + 99) >> 8) & 0x0F)
    mov t0, m2
    ldi a0, (FONT & 0x0F)
    call digitAddr
    call digitDown
    ;rows 2, 3 (lower half, mirrored, column 0): lines 29..25 and 21..17, up
    ldi dp0, ((FB + 290) & 0x0F)
    ldi dp1, (((FB + 290) >> 4) & 0x0F)
    ldi dp2, (((FB + 290) >> 8) & 0x0F)
    mov t0, m1
    ldi a0, ((FONT + 50) & 0x0F)
    call digitAddr
    call digitUp
    ldi dp0, ((FB + 210) & 0x0F)
    ldi dp1, (((FB + 210) >> 4) & 0x0F)
    ldi dp2, (((FB + 210) >> 8) & 0x0F)
    mov t0, m0
    ldi a0, ((FONT + 50) & 0x0F)
    call digitAddr
    jmp digitUp

;--- a0..a2 = FONT (+ 50) + 5 t0 (a0 set by the caller) ---
digitAddr:
    ldi a1, ((FONT >> 4) & 0x0F)
    ldi a2, ((FONT >> 8) & 0x0F)
    cpi a0, 2                   ;(FONT + 50: a0 = 2, a1 + 3)
    jnz $+4
    adi a1, 3
digitAddrNext:
    cpi t0, 0
    jz digitAddrDone
    adi a0, 5
    jnc $+4
    inc a1, a2 % 8
    dec t0, t0 % 8
    jmp digitAddrNext
digitAddrDone:
    ret

;--- 5 font bytes from a0..a2 to dp, dp + 10 each (down) / dp - 10 (up) ---
digitDown:
    ldi cnt, 5
digitDownNext:
    psam a0, a2 % 8
    ldsm lo, hi % 8
    inc a0, a2 % 8
    psam dp0, dp2 % 8
    stsm lo, hi % 8
    adi dp0, 10
    jnc $+4
    inc dp1, dp2 % 8
    dec cnt, cnt % 8
    jnz digitDownNext
    ret
digitUp:
    ldi cnt, 5
digitUpNext:
    psam a0, a2 % 8
    ldsm lo, hi % 8
    inc a0, a2 % 8
    psam dp0, dp2 % 8
    stsm lo, hi % 8
    sbi dp0, 10
    jnc $+4
    dec dp1, dp2 % 8
    dec cnt, cnt % 8
    jnz digitUpNext
    ret

;--- m3..m0 = 2^n - 1 (BCD) ---
minMoves:
    ldi m0, 1
    ldi m1, 0
    ldi m2, 0
    ldi m3, 0
    mov cnt, n
    dec cnt, cnt % 8
minMovesNext:
    adbm m0, m3                 ;x 2 + 1
    incb m0, m3 % 8
    dec cnt, cnt % 8
    jnz minMovesNext
    ret

;=====================================================================
; subroutines
;=====================================================================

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

;--- wait for a button: t0 = SR7 (MODE leaves the game) ---
waitKey:
    outi SR7, 0
waitKeyLoop:
    ;--- clock: on the 1 s timer event the firmware counts the time (as it does at 0x74E) ---
    in t0, SR12
    btjr t0, 0, +1
    jmp waitKeyLoopClock
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    ldi RC0, 0                  ;firmware inactivity counter: no return to the time after 10 min
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3
    larb B1
waitKeyLoopClock:
    in t0, SR7
    cpi t0, 0
    jz waitKeyLoop
    btjr t0, btnMode, waitKeyExit
    outi SR7, 0
    ret
waitKeyExit:
    jmp exitGame

;=====================================================================
; texts
;=====================================================================
strTitle:
    ds "HANOI"
strDiscs:
    ds "SCHEIBEN "
strMin:
    ds "MIN   "
strMoves:
    ds "ZUEGE "
strStart:
    ds "START"
strSolved:
    ds "GESCHAFFT"

    ;guard: the code must end before the tables
    ;disc patterns: per width w (0..15) 16 bytes: the 3 framebuffer bytes of
    ;the peg's 3 columns in the upper half, then (mirrored, in address order)
    ;in the lower half. w pixels centred on pixel 7 of the 15
    org (0x1800 + PAT)
PATTERNS:
    db 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;0
    db 0x00, 0x04, 0x00, 0x00, 0x04, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;1
    db 0x00, 0x0C, 0x00, 0x00, 0x06, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;2
    db 0x00, 0x0E, 0x00, 0x00, 0x0E, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;3
    db 0x00, 0x1E, 0x00, 0x00, 0x0F, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;4
    db 0x00, 0x1F, 0x00, 0x00, 0x1F, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;5
    db 0x00, 0x1F, 0x01, 0x10, 0x1F, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;6
    db 0x10, 0x1F, 0x01, 0x10, 0x1F, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;7
    db 0x10, 0x1F, 0x03, 0x18, 0x1F, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;8
    db 0x18, 0x1F, 0x03, 0x18, 0x1F, 0x03, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;9
    db 0x18, 0x1F, 0x07, 0x1C, 0x1F, 0x03, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;10
    db 0x1C, 0x1F, 0x07, 0x1C, 0x1F, 0x07, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;11
    db 0x1C, 0x1F, 0x0F, 0x1E, 0x1F, 0x07, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;12
    db 0x1E, 0x1F, 0x0F, 0x1E, 0x1F, 0x0F, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;13
    db 0x1E, 0x1F, 0x1F, 0x1F, 0x1F, 0x0F, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;14
    db 0x1F, 0x1F, 0x1F, 0x1F, 0x1F, 0x1F, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00   ;15

    ;digits 3 x 5 for the move counter in column 9: upper half (pixels 1..3),
    ;then mirrored for the lower half; 5 bytes per digit
    org (0x1800 + FONT)
FONTUP:
    db 0x0E, 0x0A, 0x0A, 0x0A, 0x0E   ;0
    db 0x04, 0x06, 0x04, 0x04, 0x0E   ;1
    db 0x0E, 0x08, 0x0E, 0x02, 0x0E   ;2
    db 0x0E, 0x08, 0x0E, 0x08, 0x0E   ;3
    db 0x0A, 0x0A, 0x0E, 0x08, 0x08   ;4
    db 0x0E, 0x02, 0x0E, 0x08, 0x0E   ;5
    db 0x0E, 0x02, 0x0E, 0x0A, 0x0E   ;6
    db 0x0E, 0x08, 0x04, 0x04, 0x04   ;7
    db 0x0E, 0x0A, 0x0E, 0x0A, 0x0E   ;8
    db 0x0E, 0x0A, 0x0E, 0x08, 0x0E   ;9
FONTLOW:
    db 0x0E, 0x0A, 0x0A, 0x0A, 0x0E   ;0
    db 0x04, 0x0C, 0x04, 0x04, 0x0E   ;1
    db 0x0E, 0x02, 0x0E, 0x08, 0x0E   ;2
    db 0x0E, 0x02, 0x0E, 0x02, 0x0E   ;3
    db 0x0A, 0x0A, 0x0E, 0x02, 0x02   ;4
    db 0x0E, 0x08, 0x0E, 0x02, 0x0E   ;5
    db 0x0E, 0x08, 0x0E, 0x0A, 0x0E   ;6
    db 0x0E, 0x02, 0x04, 0x04, 0x04   ;7
    db 0x0E, 0x0A, 0x0E, 0x0A, 0x0E   ;8
    db 0x0E, 0x0A, 0x0E, 0x02, 0x0E   ;9

    ;guard: the tables must end before the framebuffer
    org (0x1800 + FB)
