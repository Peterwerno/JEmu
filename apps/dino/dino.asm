    ;Dino-Lauf (a runner game)
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Text mode, in the style of the old LCD games:
    ;
    ;        0123       row 0: metres run
    ;    X              row 1: the runner at the top of a jump
    ;      w            row 2: birds
    ;    X    Y   Y     row 3: the runner, cacti
    ;
    ;TRANSMIT (or SET or SELECT) jumps. Jump over the cacti - but a bird hits
    ;a jumping runner, so stay on the ground when one comes. Faster every 100
    ;metres. MODE = exit.
    ;
    ;A jump lasts 4 frames (rows 2, 1, 1, 2). The rows are kept as text in
    ;memory, moved one character to the left per frame and printed with
    ;OS_PRINT; the runner is put into its row only while it is printed.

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
        ;jump: 0 = on the ground, 1..4 in the air
    ##define jump RB2
        ;cells until the next obstacle may come
    ##define gap RB3
        ;ticks per frame
    ##define delay RB4
    ##define i RB5
    ##define dead RB6
        ;the runner's row (1..3)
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

    ;--- memory: the rows 1..3 as text, 10 characters each ---
    ##define ROW1 0x700
    ##define ROW2 0x710
    ##define ROW3 0x720

    ##define CHR_RUNNER 0x9E
    ##define CHR_CACTUS 0x5C
    ##define CHR_BIRD 'w'
    ##define CHR_CRASH '*'

    ##define clearScreen 0x7D
    ##define resetScanline 0x7F
    ##define autoRedraw 0x78
    ##define enableAutoRedraw 0x7EF
    ##define OS_PRINT 0xBD0

    ##define beep 0b0001
    ##define tremoloOn 0b0100
    ##define tremoloOff 0b0010

    ##define btnSelect 1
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
    plai 1
    psai strTitle
    call OS_PRINT-9
    plai 21
    stli CHR_RUNNER
    plai 25
    stli CHR_CACTUS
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
    ldi jump, 0
    ldi gap, 8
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
    in t0, SR14
    sub t0, lastTick
    cmp t0, delay
    jc gameLoop
gameFrame:
    in lastTick, SR14

    ;--- the runner: jump on a button, else along the jump ---
    in t0, SR7
    btjr t0, btnMode, gameExit  ;(leave SR7 untouched for the firmware)
    outi SR7, 0
    cpi jump, 0
    jz gameJump
    inc jump, jump % 8
    cpi jump, 5
    jnz gameMove
    ldi jump, 0
    jmp gameMove
gameJump:
    cpi t0, 0
    jz gameMove
    ldi jump, 1
    outi SR15, beep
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

;--- rows 2 and 3 one character to the left, maybe a new obstacle ---
scroll:
    ldi a0, (ROW2 & 0x0F)
    ldi a1, ((ROW2 >> 4) & 0x0F)
    ldi a2, ((ROW2 >> 8) & 0x0F)
    call scrollRow
    ldi a0, (ROW3 & 0x0F)
    ldi a1, ((ROW3 >> 4) & 0x0F)
    call scrollRow
    ;a new one in column 9?
    cpi gap, 0
    jz scrollNew
    dec gap, gap % 8
    ret
scrollNew:
    call random
    cpi rndH, 6                 ;6 of 16 frames
    jnc scrollDone
    ldi a0, ((ROW3 + 9) & 0x0F) ;a cactus ...
    ldi a1, (((ROW3 + 9) >> 4) & 0x0F)
    ldi lo, (CHR_CACTUS & 0x0F)
    ldi hi, ((CHR_CACTUS >> 4) & 0x0F)
    cpi rndH, 2                 ;... or (2 of 6) a bird, from 50 metres on
    jnc scrollPut
    cpi s1, 5
    jnc scrollBird
    cpi s2, 0
    jz scrollPut
scrollBird:
    ldi a0, ((ROW2 + 9) & 0x0F)
    ldi a1, (((ROW2 + 9) >> 4) & 0x0F)
    ldi lo, (CHR_BIRD & 0x0F)
    ldi hi, ((CHR_BIRD >> 4) & 0x0F)
scrollPut:
    psam a0, a2 % 8
    stsm lo, hi % 8
    mov gap, rnd                ;then 5..8 free cells
    andi gap, 3
    adi gap, 5
scrollDone:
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

;--- the runner's row from the jump (3, 2, 1, 1, 2); dead if an obstacle
;    is in its place (column 1) ---
check:
    ldi row, 3
    cpi jump, 0
    jz checkPlace
    ldi row, 2
    cpi jump, 1
    jz checkPlace
    cpi jump, 4
    jz checkPlace
    ldi row, 1
checkPlace:
    call rowAddr
    inc a0, a2 % 8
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
    ;the runner into its row (a crash: "*")
    call rowAddr
    inc a0, a2 % 8
    psam a0, a2 % 8
    ldsm t1, t2 % 8             ;(what was there)
    psam a0, a2 % 8
    ldi lo, (CHR_RUNNER & 0x0F)
    ldi hi, ((CHR_RUNNER >> 4) & 0x0F)
    cpi dead, 0
    jz $+6
    ldi lo, (CHR_CRASH & 0x0F)
    ldi hi, ((CHR_CRASH >> 4) & 0x0F)
    stsm lo, hi % 8
    ;row 0: metres at the right, rows 1..3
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
    ;take the runner out again
    call rowAddr
    inc a0, a2 % 8
    psam a0, a2 % 8
    stsm t1, t2 % 8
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
    ds "DINO-LAUF"
strStart:
    ds "START"
strGameOver:
    ds "GAME OVER"
strMetres:
    ds "METER "
strBest:
    ds "BEST  "

    ;guard: the assembler reports an error if the code reaches the rows
    org (0x1800 + ROW1)
