    ;Reversi
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Graphic mode. The board (8 x 8) fills the left four character columns,
    ;every cell 2 x 3 pixels like in Schiffe versenken:
    ;   empty: dot      you: block      the watch: checker      cursor: "="
    ;Right of it your stones (block) and the stones of the watch (checker) with
    ;their numbers; the arrow shows whose turn it is.
    ;You play first. Put a stone so that it encloses stones of the watch in a
    ;line (also diagonally) - they turn into yours. Who cannot move, passes.
    ;SET = cursor right, SELECT = cursor down (both wrap), TRANSMIT = put the
    ;stone, MODE = exit.
    ;
    ;The watch takes a corner if it can, avoids the cells next to the corners
    ;diagonally, likes the edges and otherwise turns the most stones.
    ;
    ;Memory: BOARD 8 x 8 bytes, cell (r, c) at BOARD + r * 8 + c (0 empty,
    ;1 you, 2 the watch); DIRTY: one byte per row to redraw; FONT: digits 3 x 5.

    ;--- registers (bank 3) ---
    ##define a0 RA0
    ##define a1 RA1
    ##define a2 RA2
    ##define lo RA3
    ##define hi RA4
    ##define t0 RA5
    ##define t1 RA6
    ##define t2 RA7

    ;framebuffer byte and drawing temporaries; Ao..Bo also the best move of the watch
    ;and the counts of the stones (BCD)
    ##define pL RB0
    ##define pH RB1
    ##define Ao RB2
    ##define Am RB3
    ##define Bo RB4
    ##define Bm RB5
    ##define half RB6
    ##define st RB7
        ;1 = evalCell turns the stones (RB6, not used while drawing)
    ##define flip RB6
    ##define bestR RB2
    ##define bestC RB3
    ##define bestS RB4
    ##define youL RB2
    ##define youH RB3
    ##define watchL RB4
    ##define watchH RB5

    ;framebuffer address
    ##define f0 RC0
    ##define f1 RC1
    ##define f2 RC2
    ##define dir RC3
    ##define r RC4
    ##define c RC5
    ##define curR RC6
    ##define curC RC7

        ;1 = you, 2 = the watch
    ##define me RD0
        ;stones to turn in one direction, in all directions (at most 15)
    ##define k RD1
    ##define tot RD2
    ##define r0 RD3
    ##define c0 RD4
        ;1 = show the cursor
    ##define ovOn RD5
    ##define dr RD6
    ##define dc RD7

    ;--- memory ---
        ;FB + 310 = BOARD; DIRTY lies in framebuffer line 7, which the LCD does not show
    ##define FB 0x64A
    ##define DIRTY (FB + 70)
    ##define BOARD 0x780

    ##define clearScreen 0x7D
    ##define resetScanline 0x7F
    ##define autoRedraw 0x78
    ##define enableAutoRedraw 0x7EF
    ##define OS_PRINT 0xBD0

    ##define tremoloOn 0b0100
    ##define tremoloOff 0b0010
    ##define beep 0b0001

    ##define btnRight 0
    ##define btnDown 1
    ##define btnTransmit 2
    ##define btnMode 3

    ##define FBL0(n) ((FB + (n) * 10) & 0x0F)
    ##define FBL1(n) (((FB + (n) * 10) >> 4) & 0x0F)
    ##define FBL2(n) (((FB + (n) * 10) >> 8) & 0x0F)
        ;framebuffer byte of line n, character column x
    ##define FBX(n, x) (FB + (n) * 10 + (x))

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

title:
    stlia clearScreen
    plai 2
    psai strTitle
    call OS_PRINT-7
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
    call waitStart


;=====================================================================
; new game
;=====================================================================
newGame:
    call clearAll
    ;the four stones in the middle, rows/columns 2..5 marked "next to a stone"
    ;(high nibble 1)
    ldi lo, 0
    ldi hi, 1
    ldi pL, 2
    ldi pH, 1
    ldi Ao, 1
    ldi Am, 1
    psai (BOARD + 2 * 8 + 2)
    stsm lo, hi % 8
    stsm lo, hi % 8
    stsm lo, hi % 8
    stsm lo, hi % 8
    psai (BOARD + 3 * 8 + 2)
    stsm lo, hi % 8
    stsm pL, pH % 8             ;(3, 3) the watch
    stsm Ao, Am % 8             ;(3, 4) you
    stsm lo, hi % 8
    psai (BOARD + 4 * 8 + 2)
    stsm lo, hi % 8
    stsm Ao, Am % 8             ;(4, 3) you
    stsm pL, pH % 8             ;(4, 4) the watch
    stsm lo, hi % 8
    psai (BOARD + 5 * 8 + 2)
    stsm lo, hi % 8
    stsm lo, hi % 8
    stsm lo, hi % 8
    stsm lo, hi % 8
    ;the markers right of the board
    ldi pL, 0b1110              ;your stone: block
    ldi pH, 0
    psai FBX(2, 5)
    stsm pL, pH % 8
    psai FBX(3, 5)
    stsm pL, pH % 8
    psai FBX(4, 5)
    stsm pL, pH % 8
    ldi pL, 0b1010              ;stone of the watch: checker
    psai FBX(10, 5)
    stsm pL, pH % 8
    psai FBX(12, 5)
    stsm pL, pH % 8
    ldi pL, 0b0100
    psai FBX(11, 5)
    stsm pL, pH % 8
    ldi curR, 2
    ldi curC, 3
    ldi ovOn, 0
    call drawAll


;=====================================================================
; your move
;=====================================================================
playerTurn:
    ldi me, 1
    call showTurn
    call hasMove
    cpi tot, 0
    jnz playerTurnGo
    ldi me, 2                   ;you cannot move: does the watch have a move?
    call hasMove
    cpi tot, 0
    jz gameOver
    outi SR15, beep             ;you pass
    ldi t0, 8
    call delayT0
    jmp watchTurn
playerTurnGo:
    ldi me, 1
    ldi ovOn, 1
    call drawCursor
    outi SR7, 0
    in t2, SR14
    ldi dir, 0                  ;ticks until the cursor blinks
playerWait:
    ;--- clock: on the 1 s timer event the firmware counts the time (as it does at 0x74E) ---
    in t0, SR12
    btjr t0, 0, +1
    jmp playerWaitClock
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    ldi RC0, 0                  ;firmware inactivity counter: no return to the time after 10 min
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3
    larb B1
playerWaitClock:
    in t0, SR7
    cpi t0, 0
    jnz playerKey
    in t0, SR14                 ;blink the cursor
    cmp t0, t2
    jz playerWait
    mov t2, t0
    inc dir, dir % 8
    cpi dir, 5
    jc playerWait
    ldi dir, 0
    xori ovOn, 1
    call drawCursor
    in t2, SR14
    jmp playerWait
playerKey:
    btjr t0, btnMode, playerExit
    outi SR7, 0
    btjr t0, btnRight, playerRight
    btjr t0, btnDown, playerDown
    btjr t0, btnTransmit, playerPut
    jmp playerWait
playerExit:
    jmp exitGame
playerRight:
    call eraseCursor
    inc curC, curC % 8
    cpi curC, 8
    jc playerMoved
    ldi curC, 0
    jmp playerMoved
playerDown:
    call eraseCursor
    inc curR, curR % 8
    cpi curR, 8
    jc playerMoved
    ldi curR, 0
playerMoved:
    ldi ovOn, 1
    ldi dir, 0
    call drawCursor
    in t2, SR14
    jmp playerWait

playerPut:
    mov r0, curR
    mov c0, curC
    call setPtr
    ldi flip, 0
    call evalCell
    cpi tot, 0
    jnz playerPutOk
    outi SR15, tremoloOn        ;not possible here
    ldi t0, 2
    call delayT0
    outi SR15, tremoloOff
    jmp playerWait
playerPutOk:
    outi SR15, beep
    ldi ovOn, 0
    ldi flip, 1
    call setPtr
    call evalCell
    call redrawDirty


;=====================================================================
; the watch moves
;=====================================================================
watchTurn:
    ldi me, 2
    call showArrow
    call aiChoose               ;-> bestR, bestC, bestS (0 = no move)
    cpi bestS, 0
    jnz watchPut
    ldi me, 1                   ;the watch cannot move: can you?
    call hasMove
    cpi tot, 0
    jz gameOver
    outi SR15, beep             ;the watch passes
    ldi t0, 8
    call delayT0
    jmp playerTurn
watchPut:
    mov r0, bestR
    mov c0, bestC
    ldi me, 2
    ldi flip, 1
    call setPtr
    call evalCell
    outi SR15, beep
    call redrawDirty
    jmp playerTurn


;=====================================================================
; end of the game
;=====================================================================
gameOver:
    call showTurn               ;(counts the stones)
    ldi t0, 15
    call delayT0
    ldi t0, 15
    call delayT0
    stlia clearScreen
    plai 0
    cmp youH, watchH
    jc gameOverLost
    jnz gameOverWon
    cmp youL, watchL
    jc gameOverLost
    jnz gameOverWon
    plai 3
    psai strDraw
    call OS_PRINT-5
    jmp gameOverCounts
gameOverWon:
    psai strWon
    call OS_PRINT-9
    jmp gameOverCounts
gameOverLost:
    plai 1
    psai strLost
    call OS_PRINT-8
gameOverCounts:
    plai 11
    psai strYou
    call OS_PRINT-4
    stl youH
    stl youL
    plai 21
    psai strWatch
    call OS_PRINT-4
    stl watchH
    stl watchL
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
; rules
;=====================================================================

;--- tot = stones player "me" turns with a stone at (r0, c0), at most 15 ---
;f0..f2 = board address of (r0, c0) (setPtr).
;0 if the cell is not empty or the move is not possible. flip = 1: make the
;move (the new stone and the turned ones, rows to redraw marked in DIRTY).
evalCell:
    psam f0, f2 % 8
    ldsm lo, hi % 8
    ldi tot, 0
    cpi lo, 0
    jnz evalCellDone
    cpi hi, 0                   ;no stone next to it: no move possible
    jz evalCellDone
    ;the 8 directions: dr, dc and the cell offset dr * 8 + dc as a byte (t1, t2)
    ldi dr, 15                  ;up left, -9 (15 = -1)
    ldi dc, 15
    ldi t1, 7
    ldi t2, 15
    call scanDir
    ldi dr, 15                  ;up, -8
    ldi dc, 0
    ldi t1, 8
    call scanDir
    ldi dr, 15                  ;up right, -7
    ldi dc, 1
    ldi t1, 9
    call scanDir
    ldi dr, 0                   ;left, -1
    ldi dc, 15
    ldi t1, 15
    call scanDir
    ldi dr, 0                   ;right, +1
    ldi dc, 1
    ldi t1, 1
    ldi t2, 0
    call scanDir
    ldi dr, 1                   ;down left, +7
    ldi dc, 15
    ldi t1, 7
    call scanDir
    ldi dr, 1                   ;down, +8
    ldi dc, 0
    ldi t1, 8
    call scanDir
    ldi dr, 1                   ;down right, +9
    ldi dc, 1
    ldi t1, 9
    call scanDir
evalCellDone:
    ret

;--- f0..f2 = board address of (r0, c0): BOARD + r0 * 8 + c0 ---
setPtr:
    ldi f2, 7
    ldi f1, 8                   ;BOARD = 0x780
    mov f0, c0
    btjr r0, 0, +1
    jmp $+4
    adi f0, 8
    btjr r0, 1, +1
    jmp $+4
    inc f1, f1 % 8
    btjr r0, 2, +1
    jmp $+4
    adi f1, 2
    ret

;--- one direction (dr, dc; offset t1/t2) from (r0, c0): tot += stones turned ---
;Walks with (r, c) for the edges of the board and with the board address
;(a0, a1 + t1/t2 = cell offset dr * 8 + dc as a byte) for the stones.
;(third stack level: no calls in here)
scanDir:
    mov r, r0
    mov c, c0
    mov a0, f0
    mov a1, f1
    ldi a2, 7
    ldi k, 0
scanDirStep:
    add r, dr
    add c, dc
    cpi r, 8                    ;left the board (0 - 1 = 15)
    jnc scanDirFail
    cpi c, 8
    jnc scanDirFail
    add a0, t1
    jnc $+4
    adi a1, 1
    add a1, t2
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi lo, 0
    jz scanDirEmpty
    cmp lo, me
    jz scanDirOwn
    inc k, k % 8                ;a stone of the other side
    jmp scanDirStep
scanDirOwn:
    cpi k, 0
    jz scanDirFail
    add tot, k
    jnc scanDirTurn
    ldi tot, 15
scanDirTurn:
    cpi flip, 0
    jz scanDirFail
    ;the new stone and the k stones it encloses
    mov r, r0
    mov a0, f0
    mov a1, f1
    inc k, k % 8
    ldi pL, 1
    ldi pH, 0
scanDirTurnStep:
    psam a0, a2 % 8
    mov lo, me
    ldi hi, 1
    stsm lo, hi % 8
    ldi lo, (DIRTY & 0x0F)      ;DIRTY + r: row to redraw
    add lo, r
    ldi hi, ((DIRTY >> 4) & 0x0F)
    ldi t0, ((DIRTY >> 8) & 0x0F)
    psam lo, t0 % 8
    stsm pL, pH % 8
    add r, dr
    add a0, t1
    jnc $+4
    adi a1, 1
    add a1, t2
    dec k, k % 8
    jnz scanDirTurnStep
scanDirFail:
    ret
scanDirEmpty:
    cpi flip, 0                 ;making the move: the empty neighbours of the
    jz scanDirFail              ;new stone get the "next to a stone" mark
    cpi k, 0
    jnz scanDirFail
    ldi hi, 1
    psam a0, a2 % 8
    stsm lo, hi % 8
    ret

;--- tot > 0 if player "me" can move somewhere ---
hasMove:
    ldi flip, 0
    ldi f0, (BOARD & 0x0F)
    ldi f1, ((BOARD >> 4) & 0x0F)
    ldi f2, ((BOARD >> 8) & 0x0F)
    ldi r0, 0
hasMoveRow:
    ;--- clock: on the 1 s timer event the firmware counts the time (as it does at 0x74E) ---
    in t0, SR12
    btjr t0, 0, +1
    jmp hasMoveRowClock
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    ldi RC0, 0                  ;firmware inactivity counter: no return to the time after 10 min
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3
    larb B1
hasMoveRowClock:
    ldi c0, 0
hasMoveCell:
    call evalCell
    cpi tot, 0
    jnz hasMoveDone
    inc f0, f1 % 8
    inc c0, c0 % 8
    cpi c0, 8
    jnz hasMoveCell
    inc r0, r0 % 8
    cpi r0, 8
    jnz hasMoveRow
hasMoveDone:
    ret

;--- the move of the watch: bestR, bestC with the highest bestS (0 = none) ---
;score = stones turned, edge + 4, corner 15, next to a corner diagonally 1
aiChoose:
    ldi me, 2
    ldi flip, 0
    ldi bestS, 0
    ldi f0, (BOARD & 0x0F)
    ldi f1, ((BOARD >> 4) & 0x0F)
    ldi f2, ((BOARD >> 8) & 0x0F)
    ldi r0, 0
aiChooseRow:
    ;--- clock: on the 1 s timer event the firmware counts the time (as it does at 0x74E) ---
    in t0, SR12
    btjr t0, 0, +1
    jmp aiChooseRowClock
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    ldi RC0, 0                  ;firmware inactivity counter: no return to the time after 10 min
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3
    larb B1
aiChooseRowClock:
    ldi c0, 0
aiChooseCell:
    call evalCell
    cpi tot, 0
    jz aiChooseNext
    ;t0 = 1 if r0 is 0 or 7 (edge row), t1 the same for c0; X = row/column 1 or 6
    ldi t0, 0
    cpi r0, 0
    jz $+6
    cpi r0, 7
    jnz $+4
    ldi t0, 1
    ldi t1, 0
    cpi c0, 0
    jz $+6
    cpi c0, 7
    jnz $+4
    ldi t1, 1
    add t0, t1                  ;2 = corner, 1 = edge, 0 = inner
    cpi t0, 0
    jz aiChooseInner
    cpi t0, 1
    jz aiChooseEdge
    ldi tot, 15                 ;corner
    jmp aiChooseCompare
aiChooseEdge:
    adi tot, 4                  ;edge
    jnc aiChooseCompare
    ldi tot, 15
    jmp aiChooseCompare
aiChooseInner:
    cpi r0, 1                   ;next to a corner diagonally?
    jz aiChooseXr
    cpi r0, 6
    jnz aiChooseCompare
aiChooseXr:
    cpi c0, 1
    jz aiChooseX
    cpi c0, 6
    jnz aiChooseCompare
aiChooseX:
    ldi tot, 1
aiChooseCompare:
    cmp bestS, tot              ;better than the best so far?
    jnc aiChooseNext
    mov bestS, tot
    mov bestR, r0
    mov bestC, c0
aiChooseNext:
    inc f0, f1 % 8
    inc c0, c0 % 8
    cpi c0, 8
    jnz aiChooseCell
    inc r0, r0 % 8
    cpi r0, 8
    jnz aiChooseRow
    ret


;=====================================================================
; drawing
;=====================================================================

;--- st = what cell (r, c) shows: 0 empty, 1 you, 2 the watch, 3 cursor ---
cellState:
    cpi ovOn, 0
    jz cellStateBoard
    cmp r, curR
    jnz cellStateBoard
    cmp c, curC
    jnz cellStateBoard
    ldi st, 3
    ret
cellStateBoard:
    ldi a2, 7                   ;(cellAddr, inline: no stack level left)
    ldi a1, 8
    mov a0, c
    btjr r, 0, +1
    jmp $+4
    adi a0, 8
    btjr r, 1, +1
    jmp $+4
    inc a1, a1 % 8
    btjr r, 2, +1
    jmp $+4
    adi a1, 2
    psam a0, a2 % 8
    ldsm lo, hi % 8
    mov st, lo
    ret

;--- t1 = outer rows, t2 = middle row of the pattern for st ---
;(2 bits each, bit 0 = left pixel)
patternOf:
    ijmr st
    jmp patternOf0
    jmp patternOf1
    jmp patternOf2
    ldi t1, 3                   ;3: cursor  ##/../##
    ldi t2, 0
    ret
patternOf0:
    ldi t1, 0                   ;empty      ../#./..
    ldi t2, 1
    ret
patternOf1:
    ldi t1, 3                   ;you        ##/##/##
    ldi t2, 3
    ret
patternOf2:
    ldi t1, 1                   ;the watch  #./.#/#.
    ldi t2, 2
    ret

;--- pL/pH = framebuffer byte with left cell t1 and right cell t2 ---
compose:
    ldi pL, 0
    ldi pH, 0
    btjr half, 0, composeBottom
    mov pL, t1                  ;upper half: bit 0 = left pixel
    btjr t2, 0, +1
    jmp $+4
    ori pL, 8
    btjr t2, 1, +1
    jmp $+4
    ldi pH, 1
    ret
composeBottom:
    btjr t2, 1, +1              ;lower half: mirrored, bit 0 = right pixel
    jmp $+4
    ori pL, 1
    btjr t2, 0, +1
    jmp $+4
    ori pL, 2
    btjr t1, 1, +1
    jmp $+4
    ori pL, 8
    btjr t1, 0, +1
    jmp $+4
    ldi pH, 1
    ret

;--- draw the two cells (r, c and its neighbour) into the framebuffer ---
drawPair:
    mov pL, c                   ;keep c
    andi c, 0b1110
    call cellState
    call patternOf
    mov Ao, t1
    mov Am, t2
    inc c, c % 8
    call cellState
    call patternOf
    mov Bo, t1
    mov Bm, t2
    mov c, pL
    ;first framebuffer line: rows 0..3 line 4 * r, rows 4..7 line 16 + 4 * (7 - r)
    ;(lower half from the bottom), 4 lines = 40 bytes
    ldi f0, FBL0(0)
    ldi f1, FBL1(0)
    ldi f2, FBL2(0)
    ldi half, 0
    mov t0, r
    cpi r, 4
    jc drawPairRow
    ldi f0, FBL0(16)
    ldi f1, FBL1(16)
    ldi f2, FBL2(16)
    ldi half, 1
    ldi t0, 7
    sub t0, r
drawPairRow:
    cpi t0, 0
    jz drawPairColumn
    adi f0, 8                   ;+ 0x28
    jnc $+4
    inc f1, f2 % 8
    adi f1, 2
    jnc $+4
    inc f2, f2 % 8
    dec t0, t0 % 8
    jmp drawPairRow
drawPairColumn:
    ldi t0, 0                   ;character column = c / 2
    btjr c, 1, +1
    jmp $+4
    inc t0, t0 % 8
    btjr c, 2, +1
    jmp $+4
    adi t0, 2
    btjr half, 0, +1
    jmp drawPairAdd
    ldi t1, 9                   ;lower half: mirrored byte order
    sub t1, t0
    mov t0, t1
drawPairAdd:
    add f0, t0
    jnc drawPairLine1
    inc f1, f2 % 8
drawPairLine1:
    mov t1, Ao
    mov t2, Bo
    call compose
    psam f0, f2 % 8
    stsm pL, pH % 8
    adi f0, 10
    jnc drawPairLine2
    inc f1, f2 % 8
drawPairLine2:
    mov t1, Am
    mov t2, Bm
    call compose
    psam f0, f2 % 8
    stsm pL, pH % 8
    adi f0, 10
    jnc drawPairLine3
    inc f1, f2 % 8
drawPairLine3:
    mov t1, Ao
    mov t2, Bo
    call compose
    psam f0, f2 % 8
    stsm pL, pH % 8
    ret

;--- remove the cursor from the framebuffer (no refresh) ---
eraseCursor:
    ldi ovOn, 0
    mov r, curR
    mov c, curC
    jmp drawPair

;--- the cursor cell (shown or not, ovOn) and refresh ---
drawCursor:
    mov r, curR
    mov c, curC
    call drawPair
    jmp refresh

;--- draw the whole board (about 1 s - no clock block: the next one comes soon) ---
drawAll:
    ldi r, 0
drawAllRow:
    ldi c, 0
drawAllPair:
    call drawPair
    adi c, 2
    cpi c, 8
    jc drawAllPair
    inc r, r % 8
    cpi r, 8
    jc drawAllRow
    ret

;--- redraw the rows marked in DIRTY ---
redrawDirty:
    ldi r, 0
redrawDirtyRow:
    ldi a0, (DIRTY & 0x0F)
    add a0, r
    ldi a1, ((DIRTY >> 4) & 0x0F)
    ldi a2, ((DIRTY >> 8) & 0x0F)
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi lo, 0
    jz redrawDirtyNext
    psam a0, a2 % 8
    ldi lo, 0
    ldi hi, 0
    stsm lo, hi % 8
    ldi c, 0
redrawDirtyPair:
    call drawPair
    adi c, 2
    cpi c, 8
    jc redrawDirtyPair
redrawDirtyNext:
    inc r, r % 8
    cpi r, 8
    jc redrawDirtyRow
    ret

;--- count the stones (youL/H, watchL/H BCD), draw the counts and the
;    arrow at the player "me", show the screen ---
showTurn:
    ldi youL, 0
    ldi youH, 0
    ldi watchL, 0
    ldi watchH, 0
    psai BOARD
    ldi t0, 0                   ;64 cells: 4 x 16
    ldi t1, 4
showTurnCount:
    ldsm lo, hi % 8
    cpi lo, 1
    jnz showTurnCount2
    incb youL, youH % 8
showTurnCount2:
    cpi lo, 2
    jnz showTurnCountNext
    incb watchL, watchH % 8
showTurnCountNext:
    dec t0, t0 % 8
    jnz showTurnCount
    dec t1, t1 % 8
    jnz showTurnCount
    ;yours: lines 1..5, columns 7 and 8 (drawDigit goes on to the next column)
    ldi f0, (FBX(1, 7) & 0x0F)
    ldi f1, ((FBX(1, 7) >> 4) & 0x0F)
    ldi f2, ((FBX(1, 7) >> 8) & 0x0F)
    mov t0, youH
    call drawDigit
    mov t0, youL
    call drawDigit
    ;the watch: lines 9..13
    ldi f0, (FBX(9, 7) & 0x0F)
    ldi f1, ((FBX(9, 7) >> 4) & 0x0F)
    ldi f2, ((FBX(9, 7) >> 8) & 0x0F)
    mov t0, watchH
    call drawDigit
    mov t0, watchL
    call drawDigit

;--- the arrow "<" in column 9 at the player "me", show the screen ---
showArrow:
    ldi t1, 10
    ldi t2, 11
    cpi me, 1
    jz $+6
    ldi t1, 11
    ldi t2, 10
    ldi f0, (FBX(1, 9) & 0x0F)
    ldi f1, ((FBX(1, 9) >> 4) & 0x0F)
    ldi f2, ((FBX(1, 9) >> 8) & 0x0F)
    mov t0, t1
    call drawDigit
    ldi f0, (FBX(9, 9) & 0x0F)
    ldi f1, ((FBX(9, 9) >> 4) & 0x0F)
    ldi f2, ((FBX(9, 9) >> 8) & 0x0F)
    mov t0, t2
    call drawDigit
    call refresh
    ret

;--- glyph t0 (0..9 digits, 10 arrow, 11 empty) into 5 lines from f0..f2;
;    f0..f2 then points to the next column (keeps t1, t2) ---
drawDigit:
    mov pL, t0                  ;pH:pL = 5 * t0 = 4 * t0 + t0
    ldi pH, 0
    add pL, pL
    jnc $+4
    inc pH, pH % 8
    add pH, pH
    add pL, pL
    jnc $+4
    inc pH, pH % 8
    add pL, t0
    jnc $+4
    inc pH, pH % 8
    mov a0, pL                  ;a = FONT + 5 * t0 (FONT is a multiple of 16)
    ldi a1, ((FONT >> 4) & 0x0F)
    add a1, pH
    ldi a2, ((FONT >> 8) & 0x0F)
drawDigitLines:
    ldi t0, 5
drawDigitLine:
    psam a0, a2 % 8
    ldsm pL, pH % 8
    add pL, pL                  ;centre the 3 pixels in the column
    ldi pH, 0
    psam f0, f2 % 8
    stsm pL, pH % 8
    inc a0, a2 % 8
    adi f0, 10
    jnc $+4
    inc f1, f2 % 8
    dec t0, t0 % 8
    jnz drawDigitLine
    sbi f0, 1                   ;- 49 (5 lines - 1 column)
    jnc $+4
    dec f1, f2 % 8
    sbi f1, 3
    jnc $+4
    dec f2, f2 % 8
    ret

;--- clear the framebuffer, DIRTY and the board (up to 0x7BF) ---
clearAll:
    psai (FB + 22)              ;(the first 22 bytes are board cells, redrawn
    ldi lo, 0                   ;anyway, and columns 4..6 of lines 0..1, never used)
    ldi hi, 0
    ldi t2, 11                  ;11 x 32 bytes
clearAllOuter:
    ldi t1, 0
clearAllInner:
    stsm lo, hi % 8
    stsm lo, hi % 8
    dec t1, t1 % 8
    jnz clearAllInner
    dec t2, t2 % 8
    jnz clearAllOuter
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
    in t0, SR7
    btjr t0, btnDown, waitStartEnd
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
    ds "REVERSI"
strStart:
    ds "START"
strWon:
    ds "GEWONNEN!"
strLost:
    ds "VERLOREN"
strDraw:
    ds "REMIS"
strYou:
    ds "DU  "
strWatch:
    ds "UHR "


    ;guard: the assembler reports an error if the code reaches the framebuffer
    org (0x1800 + FB)


;=====================================================================
; digits 3 x 5 (bit 0 = left pixel), then "<" and empty
;=====================================================================
    org 0x1FC0                  ;BOARD + 64
FONT:
    db 7, 5, 5, 5, 7
    db 2, 3, 2, 2, 7
    db 7, 4, 7, 1, 7
    db 7, 4, 7, 4, 7
    db 5, 5, 7, 4, 4
    db 7, 1, 7, 4, 7
    db 7, 1, 7, 5, 7
    db 7, 4, 4, 2, 2
    db 7, 5, 7, 5, 7
    db 7, 5, 7, 4, 7
    db 4, 2, 1, 2, 4
    db 0, 0, 0, 0, 0
