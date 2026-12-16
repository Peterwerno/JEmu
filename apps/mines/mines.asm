    ;Minensuche (Minesweeper)
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Text mode, 10 x 4 cells. The cursor is the blinking cell (the LCD
    ;controller blinks it between the character and a full block).
    ;Title: SET = number of mines (4..8), SELECT = start.
    ;Game: SET = cursor right, SELECT = cursor down (both wrap around),
    ;TRANSMIT = uncover, TRANSMIT held for 1/2 s = set/remove flag,
    ;MODE = exit. The first cell uncovered never has a mine nearby.
    ;
    ;Field in RAM: 16 x 6 bytes at FIELD with a border, cell (row, col) at
    ;FIELD + (row + 1) * 16 + col + 1, so neighbours only change one nibble.
    ;Low nibble: number of neighbouring mines, 9 = mine.
    ;High nibble: 0 = covered, 1 = flag, 2 = uncovered, 3 = border,
    ;4 = uncovered but neighbours still to open, 5 = exploded mine.

    ;--- registers (bank 3) ---
    ;current cell
    ##define a0 RA0
    ##define a1 RA1
    ##define a2 RA2
    ;its content (lo) and state (hi)
    ##define lo RA3
    ##define hi RA4
    ;LCD address for calcLA
    ##define laL RA5
    ##define laH RA6
    ##define t0 RA7

    ;neighbour cell
    ##define b0 RB0
    ##define b1 RB1
    ##define b2 RB2
    ##define n RB3
    ##define t1 RB4
    ##define t2 RB5
    ##define t3 RB6
    ##define changed RB7

    ##define curX RC0
    ##define curY RC1
    ##define mines RC2
    ;uncovered cells still missing until the game is won (binary)
    ##define safeL RC3
    ##define safeH RC4
    ##define rndL RC5
    ##define rndH RC6
    ;0 = before the first move, 1 = running, 2 = finished
    ##define phase RC7

    ;seconds, BCD
    ##define secL RD0
    ##define secM RD1
    ##define secH RD2
    ##define tickCnt RD3
    ##define lastTick RD4
    ##define placed RD5
    ;neighbour content and state
    ##define nlo RD6
    ##define nhi RD7

    ;--- constants ---
    ##define FIELD 0x700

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

    ##define CHR_COVER 0x23
    ##define CHR_FLAG 0x99
    ##define CHR_MINE 0x2A
    ##define CHR_BOOM 0x9E
    ##define CHR_EMPTY 0x20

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
; title: choose the number of mines
;=====================================================================
start:
    lcrb B3
    plai 0x78                   ;auto redraw on (needed for blinking)
    stli 1
    plai 0x75                   ;blink between character and full block
    stli 1
    stlia clearBlink
    ldi mines, 6
    in rndL, SR14
    ldi rndH, 5

title:
    stlia clearScreen
    plai 0
    psai strTitle
    call OS_PRINT-10
    plai 10
    psai strMines
    call OS_PRINT-8
    stl mines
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
    btjr t0, btnLeft, titleMines
    btjr t0, btnRight, newGame
    jmp titleLoop
titleExit:
    jmp exitGame
titleMines:
    inc mines, mines % 8
    cpi mines, 9
    jc title
    ldi mines, 4
    jmp title


;=====================================================================
; new game
;=====================================================================
newGame:
    outi SR7, 0                 ;forget the SELECT that started the game
    call fieldInit
    ldi safeH, 2                ;40 - mines cells to uncover
    ldi safeL, 8
    sub safeL, mines
    clrm secL, secH % 8
    ldi tickCnt, 0
    ldi phase, 0
    ldi curX, 4
    ldi curY, 1
    in lastTick, SR14
    call render

gameLoop:
    call drawCursor
gameWait:
    call waitKey
    btjr t0, btnMode, gameExit
    outi SR7, 0
    btjr t0, btnLeft, gameRight
    btjr t0, btnRight, gameDown
    btjr t0, btnTransmit, gameAction
    jmp gameWait
gameExit:
    jmp exitGame
gameRight:
    inc curX, curX % 8
    cpi curX, 10
    jc gameLoop
    ldi curX, 0
    jmp gameLoop
gameDown:
    inc curY, curY % 8
    cpi curY, 4
    jc gameLoop
    ldi curY, 0
    jmp gameLoop

gameAction:
    call holdCheck
    call cursorCell
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi t3, 0
    jz gameUncover

;--- long press: flag on / off ---
    cpi hi, 2
    jnc gameWait                ;already uncovered
    xori hi, 1
    psam a0, a2 % 8
    stsm lo, hi % 8
    outi SR15, beep
    call render
    jmp gameLoop

;--- short press: uncover ---
gameUncover:
    cpi hi, 0
    jnz gameWait                ;flag or already uncovered
    cpi phase, 0
    jnz gameUncoverCell
    call placeMines             ;first move: now place the mines
    ldi phase, 1
    call cursorCell
    psam a0, a2 % 8
    ldsm lo, hi % 8
gameUncoverCell:
    cpi lo, 9
    jz gameLost
    ldi hi, 2
    cpi lo, 0
    jnz gameUncoverStore
    ldi hi, 4                   ;empty: open the neighbours too
gameUncoverStore:
    psam a0, a2 % 8
    stsm lo, hi % 8
    dec safeL, safeH % 8
    cpi hi, 4
    jnz gameUncoverDone
    call flood
gameUncoverDone:
    call render
    cpi safeL, 0
    jnz gameLoop
    cpi safeH, 0
    jnz gameLoop
    jmp gameWon


;=====================================================================
; end of the game
;=====================================================================
gameLost:
    ldi hi, 5                   ;the exploded mine
    psam a0, a2 % 8
    stsm lo, hi % 8
    call showMines
    ldi phase, 2
    stlia clearBlink
    call render
    outi SR15, tremoloOn
    ldi t0, 15
    call delayT0
    outi SR15, tremoloOff
    ldi t0, 15
    call delayT0
    ldi t0, 15
    call delayT0
    stlia clearScreen
    plai 2
    psai strBoom
    call OS_PRINT-5
    plai 11
    psai strLost
    call OS_PRINT-8
    jmp showTime

gameWon:
    ldi phase, 2
    call showMines
    stlia clearBlink
    call render
    outi SR15, beep
    ldi t0, 4
    call delayT0
    outi SR15, beep
    ldi t0, 4
    call delayT0
    outi SR15, beep
    ldi t0, 15
    call delayT0
    ldi t0, 15
    call delayT0
    stlia clearScreen
    plai 0
    psai strWon
    call OS_PRINT-10

showTime:
    plai 20
    psai strTime
    call OS_PRINT-5
    stl secH
    stl secM
    stl secL
    stli ' '
    stli 'S'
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
    plai 0x75                   ;normal blinking for the firmware
    stli 0
    stlia clearBlink
    call enableAutoRedraw
    jmp 0x243


;=====================================================================
; subroutines
;=====================================================================

;--- a0..a2 = cell under the cursor ---
cursorCell:
    ldi a2, ((FIELD >> 8) & 0x0F)
    mov a1, curY
    inc a1, a1 % 8
    mov a0, curX
    inc a0, a0 % 8
    ret

;--- b0..b2 = neighbour n (0..7) of a0..a2 ---
neighbor:
    mov b0, a0
    mov b1, a1
    mov b2, a2
    ijmr n
    jmp neighbor0
    jmp neighbor1
    jmp neighbor2
    jmp neighbor3
    jmp neighbor4
    jmp neighbor5
    jmp neighbor6
    inc b1, b1 % 8              ;7: below right
    inc b0, b0 % 8
    ret
neighbor0:
    dec b1, b1 % 8              ;above left
    dec b0, b0 % 8
    ret
neighbor1:
    dec b1, b1 % 8              ;above
    ret
neighbor2:
    dec b1, b1 % 8              ;above right
    inc b0, b0 % 8
    ret
neighbor3:
    dec b0, b0 % 8              ;left
    ret
neighbor4:
    inc b0, b0 % 8              ;right
    ret
neighbor5:
    inc b1, b1 % 8              ;below left
    dec b0, b0 % 8
    ret
neighbor6:
    inc b1, b1 % 8              ;below
    ret

;--- field: border everywhere, then 40 covered empty cells ---
fieldInit:
    psai FIELD
    ldi lo, 0
    ldi hi, 3
    ldi t1, 6                   ;6 rows of 16 bytes
fieldInitBorder:
    ldi t2, 8
fieldInitBorderRow:
    stsm lo, hi % 8
    stsm lo, hi % 8
    dec t2, t2 % 8
    jnz fieldInitBorderRow
    dec t1, t1 % 8
    jnz fieldInitBorder
    ldi hi, 0
    ldi a2, ((FIELD >> 8) & 0x0F)
    ldi a1, 1
fieldInitRow:
    ldi a0, 1
    psam a0, a2 % 8
    ldi t2, 10
fieldInitCell:
    stsm lo, hi % 8
    dec t2, t2 % 8
    jnz fieldInitCell
    inc a1, a1 % 8
    cpi a1, 5
    jc fieldInitRow
    ret

;--- random number rnd = 5 * rnd + 3 + SR14 ---
random:
    movm t2, rndH
    adm t2, t3
    adm t2, t3
    adm rndL, t3
    adi rndL, 3
    jnc randomTimer
    inc rndH, rndH % 8
randomTimer:
    in t2, SR14
    add rndL, t2
    ret

;--- place the mines, not on or next to the cursor ---
placeMines:
    ldi placed, 0
placeMinesLoop:
    call random
    mov t2, rndL                ;column: 0..9
    cpi t2, 10
    jnc placeMinesLoop
    mov t3, rndH                ;row: 0..3
    andi t3, 3
    mov t1, t2                  ;next to the cursor (column)?
    inc t1, t1 % 8
    sub t1, curX
    jc placeMinesFar
    cpi t1, 3
    jnc placeMinesFar
    mov t1, t3                  ;... and row?
    inc t1, t1 % 8
    sub t1, curY
    jc placeMinesFar
    cpi t1, 3
    jc placeMinesLoop
placeMinesFar:
    ldi a2, ((FIELD >> 8) & 0x0F)
    mov a1, t3
    inc a1, a1 % 8
    mov a0, t2
    inc a0, a0 % 8
    psam a0, a2 % 8
    ldsm nlo, nhi % 8
    cpi nlo, 9
    jz placeMinesLoop           ;already a mine
    ldi nlo, 9
    psam a0, a2 % 8
    stsm nlo, nhi % 8
    ldi n, 0                    ;count it in the neighbours
placeMinesCount:
    call neighbor
    psam b0, b2 % 8
    ldsm nlo, nhi % 8
    cpi nhi, 3
    jz placeMinesNext
    cpi nlo, 9
    jz placeMinesNext
    inc nlo, nlo % 8
    psam b0, b2 % 8
    stsm nlo, nhi % 8
placeMinesNext:
    inc n, n % 8
    cpi n, 8
    jc placeMinesCount
    inc placed, placed % 8
    cmp placed, mines
    jc placeMinesLoop
    ret

;--- open all neighbours of empty cells (state 4) ---
flood:
    ldi changed, 0
    ldi a2, ((FIELD >> 8) & 0x0F)
    ldi a1, 1
floodRow:
    ldi a0, 1
floodCell:
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi hi, 4
    jnz floodNext
    ldi hi, 2
    psam a0, a2 % 8
    stsm lo, hi % 8
    ldi changed, 1
    ldi n, 0
floodNeighbor:
    call neighbor
    psam b0, b2 % 8
    ldsm nlo, nhi % 8
    cpi nhi, 0
    jnz floodNeighborNext       ;flag, uncovered or border
    ldi nhi, 2
    cpi nlo, 0
    jnz floodNeighborStore
    ldi nhi, 4
floodNeighborStore:
    psam b0, b2 % 8
    stsm nlo, nhi % 8
    dec safeL, safeH % 8
floodNeighborNext:
    inc n, n % 8
    cpi n, 8
    jc floodNeighbor
floodNext:
    inc a0, a0 % 8
    cpi a0, 11
    jc floodCell
    inc a1, a1 % 8
    cpi a1, 5
    jc floodRow
    cpi changed, 0
    jnz flood
    ret

;--- uncover all mines that are not flagged (end of the game) ---
showMines:
    ldi a2, ((FIELD >> 8) & 0x0F)
    ldi a1, 1
showMinesRow:
    ldi a0, 1
showMinesCell:
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi lo, 9
    jnz showMinesNext
    cpi hi, 0
    jnz showMinesNext
    ldi hi, 2
    psam a0, a2 % 8
    stsm lo, hi % 8
showMinesNext:
    inc a0, a0 % 8
    cpi a0, 11
    jc showMinesCell
    inc a1, a1 % 8
    cpi a1, 5
    jc showMinesRow
    ret

;--- write the whole field to the LCD ---
render:
    plai 0
    ldi a2, ((FIELD >> 8) & 0x0F)
    ldi a1, 1
renderRow:
    ldi a0, 1
renderCell:
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi hi, 0
    jz renderCovered
    cpi hi, 1
    jz renderFlag
    cpi hi, 5
    jz renderBoom
    cpi lo, 9
    jz renderMine
    cpi lo, 0
    jz renderEmpty
    stl lo
    jmp renderNext
renderCovered:
    stli CHR_COVER
    jmp renderNext
renderFlag:
    stli CHR_FLAG
    jmp renderNext
renderBoom:
    stli CHR_BOOM
    jmp renderNext
renderMine:
    stli CHR_MINE
    jmp renderNext
renderEmpty:
    stli CHR_EMPTY
renderNext:
    inc a0, a0 % 8
    cpi a0, 11
    jc renderCell
    inc a1, a1 % 8
    cpi a1, 5
    jc renderRow
    stlia resetScanline
    ret

;--- let the cell under the cursor blink ---
drawCursor:
    stlia clearBlink
    mov t0, curY
    mov t1, curX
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

;--- wait for a button (t0 = SR7), count the playing time ---
waitKey:
    ;--- clock: on the 1 s timer event the firmware counts the time (as it does at 0x74E) ---
    in t1, SR12
    btjr t1, 0, +1
    jmp waitKeyClock
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    ldi RC0, 0                  ;firmware inactivity counter: no return to the time after 10 min
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3
    larb B1
waitKeyClock:
    in t1, SR14
    cmp t1, lastTick
    jz waitKeyButtons
    mov lastTick, t1
    cpi phase, 1
    jnz waitKeyButtons
    inc tickCnt, tickCnt % 8    ;16 ticks = 1 second
    jnc waitKeyButtons
    cpi secH, 9                 ;stop at 999
    jz waitKeyButtons
    incb secL, secH % 8
waitKeyButtons:
    in t0, SR7
    cpi t0, 0
    jz waitKey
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
    ds "MINENSUCHE"
strMines:
    ds "<MINEN: "
strStart:
    ds "START"
strBoom:
    ds "BOOM!"
strLost:
    ds "VERLOREN"
strWon:
    ds "GEWONNEN! "
strTime:
    ds "ZEIT "
