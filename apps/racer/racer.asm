    ;Autorennen (a racing game)
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Text mode, in the style of the old LCD games:
    ;
    ;        0123       row 0: metres driven
    ;   CC      cc      rows 1..3: three lanes; your car (left) and the
    ;        cc         oncoming cars
    ;
    ;SET = one lane up, SELECT = one lane down, TRANSMIT held = more speed.
    ;There is always a free lane - reach it in time. Faster every 100
    ;metres. MODE = exit.
    ;
    ;The lanes are kept as text in memory, moved one character to the left
    ;per frame and printed with OS_PRINT; your car is put into its lane only
    ;while it is printed. A new car comes at least 3 cells after the last
    ;one, so in every column at most one lane is taken.

    ;--- registers (bank 3) ---
    ##define t0 RA0
    ##define t1 RA1
    ##define t2 RA2
    ##define lastTick RA3
    ##define a0 RA4
    ##define a1 RA5
    ##define a2 RA6
    ##define rnd RA7

        ;a character (low, high nibble)
    ##define lo RB0
    ##define hi RB1
        ;your lane (1..3)
    ##define lane RB2
        ;cells until the next obstacle may come
    ##define gap RB3
        ;ticks per frame
    ##define delay RB4
    ##define i RB5
    ##define dead RB6
        ;the lane to look at
    ##define row RB7

        ;metres (BCD) and the best of the session
    ##define s0 RC0
    ##define s1 RC1
    ##define s2 RC2
    ##define s3 RC3
    ##define b0 RC4
    ##define b1 RC5
    ##define b2 RC6
    ##define b3 RC7

    ##define rndH RD0
        ;the lane of a car whose rear comes next frame (0 = none)
    ##define v RD1
        ;what is under your car while it is printed
    ##define sum0 RD2
    ##define sum1 RD3
    ##define sum2 RD4
    ##define sum3 RD5

    ;--- memory: the lanes (rows 1..3) as text, 10 characters each ---
    ##define ROW1 0x700
    ##define ROW2 0x710
    ##define ROW3 0x720

    ##define CHR_YOU1 0xFD
    ##define CHR_YOU2 0xFE
    ##define CHR_CAR1 0xF2
    ##define CHR_CAR2 0xF3
    ##define CHR_CRASH '*'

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
; title
;=====================================================================
start:
    lcrb B3
    stlia autoRedraw
    ldi b0, 0
    ldi b1, 0
    ldi b2, 0
    ldi b3, 0
title:
    stlia clearScreen
    plai 0
    psai strTitle
    call OS_PRINT-10
    plai 21
    stli CHR_YOU1
    stli CHR_YOU2
    plai 26
    stli CHR_CAR1
    stli CHR_CAR2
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
    psai ROW1                   ;empty rows (3 x 16 bytes)
    ldi lo, (' ' & 0x0F)
    ldi hi, ((' ' >> 4) & 0x0F)
    ldi t1, 3
newGameClearRow:
    ldi t0, 0
newGameClear:
    stsm lo, hi % 8
    dec t0, t0 % 8
    jnz newGameClear
    dec t1, t1 % 8
    jnz newGameClearRow
    ldi s0, 0
    ldi s1, 0
    ldi s2, 0
    ldi s3, 0
    ldi lane, 2
    ldi gap, 6
    ldi v, 0
    ldi dead, 0
    stlia clearScreen
    outi SR7, 0
    in lastTick, SR14
    call draw


;=====================================================================
; main loop: a frame every "delay" ticks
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
    call random
    ;faster every 100 metres: 4, 3, then 2 ticks per frame
    ldi delay, 2
    cpi s3, 0
    jnz gameLoopWait
    cpi s2, 2
    jnc gameLoopWait
    ldi delay, 4
    sub delay, s2
gameLoopWait:
    in t0, SR8                  ;TRANSMIT held: one tick less
    btjr t0, btnTransmit, +1
    jmp gameLoopTicks
    cpi delay, 1
    jz gameLoopTicks
    dec delay, delay % 8
gameLoopTicks:
    in t0, SR14
    sub t0, lastTick
    cmp t0, delay
    jc gameLoop
gameFrame:
    in lastTick, SR14

    ;--- your car: SET up, SELECT down ---
    in t0, SR7
    btjr t0, btnMode, gameExit  ;(leave SR7 untouched for the firmware)
    outi SR7, 0
    btjr t0, btnSet, gameUp
    btjr t0, btnSelect, gameDown
    jmp gameMove
gameUp:
    cpi lane, 1
    jz gameMove
    dec lane, lane % 8
    jmp gameMove
gameDown:
    cpi lane, 3
    jz gameMove
    inc lane, lane % 8
gameMove:
    call scroll
    incb s0, s3 % 8             ;a metre more
    call check
    call draw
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
    ldi t0, 15
    call delayT0
    cmp b3, s3                  ;a new best?
    jc gameOverBest
    jnz gameOverText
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
    mov b3, s3
gameOverText:
    stlia clearScreen
    plai 0
    psai strGameOver
    call OS_PRINT-9
    plai 10
    psai strMetres
    call OS_PRINT-6
    stl s3
    stl s2
    stl s1
    stl s0
    psai strBest
    call OS_PRINT-6
    stl b3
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
; the obstacles
;=====================================================================

;--- the lanes one character to the left, maybe a new car (2 characters
;    at the right end: the first now, the second in the next frame) ---
scroll:
    ldi a0, (ROW1 & 0x0F)
    ldi a1, ((ROW1 >> 4) & 0x0F)
    ldi a2, ((ROW1 >> 8) & 0x0F)
    call scrollRow
    ldi a0, (ROW2 & 0x0F)
    ldi a1, ((ROW2 >> 4) & 0x0F)
    call scrollRow
    ldi a0, (ROW3 & 0x0F)
    ldi a1, ((ROW3 >> 4) & 0x0F)
    call scrollRow
    ;the rear of a car that came in the last frame
    cpi v, 0
    jz scrollNew
    mov row, v
    ldi v, 0
    call rowAddr
    adi a0, 9
    ldi lo, (CHR_CAR2 & 0x0F)
    ldi hi, ((CHR_CAR2 >> 4) & 0x0F)
    psam a0, a2 % 8
    stsm lo, hi % 8
    ret
scrollNew:
    cpi gap, 0
    jz scrollCar
    dec gap, gap % 8
    ret
scrollCar:
    call random                 ;a lane 1..3
    mov row, rndH
    andi row, 3
    cpi row, 0
    jz scrollCar
    mov v, row                  ;(the rear next frame)
    call rowAddr
    adi a0, 9
    ldi lo, (CHR_CAR1 & 0x0F)
    ldi hi, ((CHR_CAR1 >> 4) & 0x0F)
    psam a0, a2 % 8
    stsm lo, hi % 8
    mov gap, rnd                ;then 2..5 more frames (3..6 cells apart)
    andi gap, 3
    adi gap, 2
    ret

;--- the 10 characters from a0..a2 one to the left, a space at the end ---
scrollRow:
    ldi i, 9
scrollRowNext:
    inc a0, a2 % 8
    psam a0, a2 % 8
    ldsm lo, hi % 8
    dec a0, a2 % 8
    psam a0, a2 % 8
    stsm lo, hi % 8
    inc a0, a2 % 8
    dec i, i % 8
    jnz scrollRowNext
    psam a0, a2 % 8
    ldi lo, (' ' & 0x0F)
    ldi hi, ((' ' >> 4) & 0x0F)
    stsm lo, hi % 8
    ret

;--- dead if a car is in the place of yours (columns 0, 1 of your lane) ---
check:
    mov row, lane
    call rowAddr
    call checkCell
    inc a0, a2 % 8
checkCell:
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi hi, ((' ' >> 4) & 0x0F)
    jnz checkDead
    cpi lo, (' ' & 0x0F)
    jz checkDone
checkDead:
    ldi dead, 1
checkDone:
    ret

;--- a0..a2 = start of row "row" (1..3) ---
rowAddr:
    ldi a0, (ROW1 & 0x0F)
    ldi a1, ((ROW1 >> 4) & 0x0F)
    ldi a2, ((ROW1 >> 8) & 0x0F)
    mov t0, row
rowAddrNext:
    dec t0, t0 % 8
    jz rowAddrDone
    inc a1, a2 % 8              ;+ 16
    jmp rowAddrNext
rowAddrDone:
    ret


;=====================================================================
; the display
;=====================================================================
draw:
    ;your car into its lane (a crash: "**")
    mov row, lane
    call rowAddr
    psam a0, a2 % 8
    ldsm sum0, sum1 % 8         ;(what was there)
    ldsm sum2, sum3 % 8
    psam a0, a2 % 8
    ldi lo, (CHR_YOU1 & 0x0F)
    ldi hi, ((CHR_YOU1 >> 4) & 0x0F)
    cpi dead, 0
    jz $+6
    ldi lo, (CHR_CRASH & 0x0F)
    ldi hi, ((CHR_CRASH >> 4) & 0x0F)
    stsm lo, hi % 8
    ldi lo, (CHR_YOU2 & 0x0F)
    ldi hi, ((CHR_YOU2 >> 4) & 0x0F)
    cpi dead, 0
    jz $+6
    ldi lo, (CHR_CRASH & 0x0F)
    ldi hi, ((CHR_CRASH >> 4) & 0x0F)
    stsm lo, hi % 8
    ;row 0: metres at the right, the lanes
    plai 6
    stl s3
    stl s2
    stl s1
    stl s0
    psai ROW1
    call OS_PRINT-10
    psai ROW2
    call OS_PRINT-10
    psai ROW3
    call OS_PRINT-10
    stlia resetScanline
    ;take your car out again
    call rowAddr
    psam a0, a2 % 8
    stsm sum0, sum1 % 8
    stsm sum2, sum3 % 8
    ret


;=====================================================================
; subroutines
;=====================================================================

;--- rndH:rnd = 13 * rndH:rnd + 91 (mod 256): the high nibble is random enough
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
    btjr t0, btnSelect, waitStartEnd
    btjr t0, btnMode, waitStartExit
    jmp waitStartLoop
waitStartExit:
    jmp exitGame
waitStartEnd:
    outi SR7, 0
    ret


;=====================================================================
; texts
;=====================================================================
strTitle:
    ds "AUTORENNEN"
strStart:
    ds "START"
strGameOver:
    ds "GAME OVER"
strMetres:
    ds "METER "
strBest:
    ds "BEST  "

    ;guard: the assembler reports an error if the code reaches the lanes
    org (0x1800 + ROW1)
