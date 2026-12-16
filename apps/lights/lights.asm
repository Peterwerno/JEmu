    ;Lights Out
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Text mode. A grid of 5 x 4 lights (columns 0-4); pressing a light
    ;switches it and its neighbours above, below, left and right. Switch all
    ;lights off. Each level starts from the dark grid with level + 2 random
    ;presses (at most 15), so it can always be solved.
    ;Title: SET = start level (1..20), SELECT = start.
    ;Game: SET = cursor right, SELECT = cursor down (both wrap around),
    ;TRANSMIT = press, TRANSMIT held for 1/2 s = restart the level,
    ;MODE = exit.
    ;
    ;Grid in RAM: 16 x 6 bytes at GRID with a border, light (row, col) at
    ;GRID + (row + 1) * 16 + col + 1, 1 = on. The border is never shown,
    ;so a press can switch it without checks.

    ;--- registers (bank 3) ---
    ;grid address
    ##define a0 RA0
    ##define a1 RA1
    ##define a2 RA2
    ##define lo RA3
    ##define hi RA4
    ##define laL RA5
    ##define laH RA6
    ##define t0 RA7

    ##define t1 RB0
    ##define t2 RB1
    ##define t3 RB2
    ##define curR RB3
    ##define curC RB4
    ;lights on (binary, up to 20)
    ##define litL RB5
    ##define litH RB6
    ;random presses still to do
    ##define cnt RB7

    ;random number (rndL/rndH next to each other for movm/adm)
    ##define rndL RC0
    ##define rndH RC1
    ;level, BCD
    ##define lvL RC2
    ##define lvH RC3
    ;moves, BCD
    ##define movL RC4
    ##define movM RC5
    ##define movH RC6

    ;random number at the start of the level (to restart it)
    ##define seedL RD0
    ##define seedH RD1
    ;cell to press
    ##define r RD2
    ##define c RD3

    ;--- constants ---
    ##define GRID 0x700

    ##define CHR_ON 0xFF
    ##define CHR_OFF 0xDB

    ##define clearScreen 0x7D
    ##define clearBlink 0x7E
    ##define resetScanline 0x7F
    ##define enableAutoRedraw 0x7EF
    ##define OS_PRINT 0xBD0

    ##define tremoloOn 0b0100
    ##define tremoloOff 0b0010
    ##define beep 0b0001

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
; title: choose the start level
;=====================================================================
start:
    lcrb B3
    plai 0x78                   ;auto redraw on (needed for blinking)
    stli 1
    plai 0x75                   ;blink between character and blank
    stli 0
    stlia clearBlink
    ldi lvL, 1
    ldi lvH, 0
    in rndL, SR14
    ldi rndH, 7

title:
    stlia clearScreen
    plai 0
    psai strTitle
    call OS_PRINT-10
    plai 10
    psai strLevel
    call OS_PRINT-8
    stl lvH
    stl lvL
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
    outi SR7, 0
titleLoop:
    ;--- clock: on the 1 s timer event the firmware counts the time (as it does at 0x74E) ---
    in t0, SR12
    btjr t0, 0, +1
    jmp titleLoopClock
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    ldi RC0, 0                  ;firmware inactivity counter: no return to the time after 10 min
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3
    larb B1
titleLoopClock:
    in t0, SR7
    btjr t0, btnMode, titleExit
    btjr t0, btnLeft, titleLevel
    btjr t0, btnRight, titleStart
    jmp titleLoop
titleExit:
    jmp exitGame
titleStart:
    jmp newLevel
titleLevel:
    incb lvL, lvH % 8
    cpi lvH, 2
    jc title
    cpi lvL, 1
    jc title
    ldi lvL, 1                  ;after 20 back to 1
    ldi lvH, 0
    jmp title


;=====================================================================
; new level
;=====================================================================
newLevel:
    outi SR7, 0                 ;forget the SELECT that started the level
    in t0, SR14                 ;the moment of the start mixes the puzzle
    add rndL, t0
    mov seedL, rndL
    mov seedH, rndH

restartLevel:
    mov rndL, seedL
    mov rndH, seedH
    call makePuzzle
    stlia clearScreen
    call render                 ;(counts the lights)
    cpi litL, 0                 ;all dark by chance: next puzzle
    jnz levelReady
    cpi litH, 0
    jnz levelReady
    mov seedL, rndL
    mov seedH, rndH
    jmp restartLevel
levelReady:
    clrm movL, movH % 8
    ldi curR, 1
    ldi curC, 2

gameLoop:
    call render
    call drawCursor
gameWait:
    ;--- clock: on the 1 s timer event the firmware counts the time (as it does at 0x74E) ---
    in t0, SR12
    btjr t0, 0, +1
    jmp gameWaitClock
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    ldi RC0, 0                  ;firmware inactivity counter: no return to the time after 10 min
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3
    larb B1
gameWaitClock:
    in t0, SR7
    cpi t0, 0
    jz gameWait
    btjr t0, btnMode, gameExit
    outi SR7, 0
    btjr t0, btnLeft, gameRight
    btjr t0, btnRight, gameDown
    btjr t0, btnTransmit, gamePress
    jmp gameWait
gameExit:
    jmp exitGame
gameRight:
    inc curC, curC % 8
    cpi curC, 5
    jc gameCursor
    ldi curC, 0
    jmp gameCursor
gameDown:
    inc curR, curR % 8
    cpi curR, 4
    jc gameCursor
    ldi curR, 0
gameCursor:
    call drawCursor
    jmp gameWait

gamePress:
    call holdCheck
    cpi t3, 0
    jz gamePressCell
    outi SR15, beep             ;long press: the level from the start
    jmp restartLevel
gamePressCell:
    mov r, curR
    mov c, curC
    call press
    cpi movH, 9                 ;count moves up to 999
    jz gamePressDone
    incb movL, movH % 8
gamePressDone:
    call render
    cpi litL, 0
    jnz gameLoop
    cpi litH, 0
    jnz gameLoop


;=====================================================================
; level solved
;=====================================================================
    stlia clearBlink
    outi SR15, beep
    ldi t0, 4
    call delayT0
    outi SR15, beep
    ldi t0, 4
    call delayT0
    outi SR15, beep
    ldi t0, 15
    call delayT0
    ldi t0, 10
    call delayT0
    stlia clearScreen
    plai 0
    psai strWon
    call OS_PRINT-10
    plai 10
    psai strLevel1
    call OS_PRINT-5
    plai 18
    stl lvH
    stl lvL
    plai 20
    psai strMoves
    call OS_PRINT-5
    plai 27
    stl movH
    stl movM
    stl movL
    plai 34
    psai strNext
    call OS_PRINT-6
    stlia resetScanline
    call waitStart
    cpi lvH, 9                  ;next level, up to 99
    jnz nextLevel
    cpi lvL, 9
    jz newLevelJump
nextLevel:
    incb lvL, lvH % 8
newLevelJump:
    jmp newLevel


;=====================================================================
; leave the game (MODE)
;=====================================================================
exitGame:
    stlia clearBlink
    call enableAutoRedraw
    jmp 0x243


;=====================================================================
; subroutines
;=====================================================================

;--- dark grid plus level + 2 random presses (at most 15) ---
makePuzzle:
    psai GRID                   ;96 bytes to 0
    ldi lo, 0
    ldi hi, 0
    ldi t0, 6
makePuzzleClear:
    ldi t1, 0
makePuzzleClearRow:
    stsm lo, hi % 8
    dec t1, t1 % 8
    jnz makePuzzleClearRow
    dec t0, t0 % 8
    jnz makePuzzleClear
    ldi cnt, 15
    cpi lvH, 0
    jnz makePuzzlePress
    mov cnt, lvL
    adi cnt, 2
makePuzzlePress:
    call random
    mov r, rndL
    andi r, 3
    mov c, rndH
makePuzzleCol:
    cpi c, 5
    jc makePuzzleCell
    adi c, 11                   ;c - 5
    jmp makePuzzleCol
makePuzzleCell:
    call press
    dec cnt, cnt % 8
    jnz makePuzzlePress
    ret

;--- switch light (r, c) and its neighbours ---
press:
    ldi a2, ((GRID >> 8) & 0x0F)
    mov a1, r
    inc a1, a1 % 8
    mov a0, c
    inc a0, a0 % 8
    call toggle
    dec a0, a0 % 8              ;left
    call toggle
    adi a0, 2                   ;right
    call toggle
    dec a0, a0 % 8
    dec a1, a1 % 8              ;above
    call toggle
    adi a1, 2                   ;below
    call toggle
    ret

;--- switch the light at a0..a2 ---
toggle:
    psam a0, a2 % 8
    ldsm lo, hi % 8
    xori lo, 1
    psam a0, a2 % 8
    stsm lo, hi % 8
    ret

;--- write the whole screen, count the lights that are on ---
render:
    plai 0
    ldi litL, 0
    ldi litH, 0
    ldi a2, ((GRID >> 8) & 0x0F)
    ldi a1, 1
renderRow:
    ldi a0, 1
    psam a0, a2 % 8
renderCell:
    ldsm lo, hi % 8
    cpi lo, 0
    jz renderOff
    stli CHR_ON
    inc litL, litL % 8
    jnc renderNext
    inc litH, litH % 8
    jmp renderNext
renderOff:
    stli CHR_OFF
renderNext:
    inc a0, a0 % 8
    cpi a0, 6
    jc renderCell
    stli ' '                    ;right side: level and moves
    ijmr a1
    jmp renderSideNone          ;(a1 = 0 never happens)
    jmp renderSide1
    jmp renderSideNone
    jmp renderSide3
    stli ' '                    ;row 3: the moves
    stl movH
    stl movM
    stl movL
    jmp renderRowEnd
renderSide1:
    stli 'L'
    stli 'V'
    stl lvH
    stl lvL
    jmp renderRowEnd
renderSide3:
    stli 'Z'
    stli 'U'
    stli 'G'
    stli ':'
    jmp renderRowEnd
renderSideNone:
    stli ' '
    stli ' '
    stli ' '
    stli ' '
renderRowEnd:
    inc a1, a1 % 8
    cpi a1, 5
    jc renderRow
    stlia resetScanline
    ret

;--- let the cell under the cursor blink ---
drawCursor:
    stlia clearBlink
    mov t0, curR
    mov t1, curC
    call calcLA
    adi laH, 4                  ;blink attributes start at 0x40
    plam laL, laH % 8
    stli 1
    stlia resetScanline
    ret

;--- LCD address laL/laH = t0 * 10 + t1 ---
calcLA:
    ijmr t0
    jmp calcLA0
    jmp calcLA1
    jmp calcLA2
    ldi laL, 0xE                ;30
    ldi laH, 1
    jmp calcLAadd
calcLA2:
    ldi laL, 4                  ;20
    ldi laH, 1
    jmp calcLAadd
calcLA1:
    ldi laL, 0xA                ;10
    ldi laH, 0
    jmp calcLAadd
calcLA0:
    ldi laL, 0
    ldi laH, 0
calcLAadd:
    add laL, t1
    jnc calcLAret
    inc laH, laH % 8
calcLAret:
    ret

;--- rnd = 5 * rnd + 3 (uses a0, a1; no timer, so a level can be repeated) ---
random:
    movm a0, rndH
    adm a0, a1
    adm a0, a1
    adm rndL, a1
    adi rndL, 3
    jnc randomEnd
    inc rndH, rndH % 8
randomEnd:
    ret

;--- t3 = 1 if TRANSMIT is held for 1/2 s, 0 if released before ---
holdCheck:
    in t1, SR14
    ldi t2, 8
holdCheckLoop:
    in t3, SR8
    btjr t3, btnTransmit, holdCheckHeld
    ldi t3, 0
    ret
holdCheckHeld:
    in t0, SR14
    cmp t0, t1
    jz holdCheckLoop
    mov t1, t0
    dec t2, t2 % 8
    jnz holdCheckLoop
    ldi t3, 1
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
; texts
;=====================================================================
strTitle:
    ds "LIGHTS OUT"
strLevel:
    ds "<LEVEL: "
strLevel1:
    ds "LEVEL"
strMoves:
    ds "ZUEGE"
strWon:
    ds "GESCHAFFT!"
strNext:
    ds "WEITER"
strStart:
    ds "START"
