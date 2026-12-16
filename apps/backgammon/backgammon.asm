    ;Backgammon
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Graphic mode, you against the watch. The board fills the left seven
    ;character columns: points 13..24 at the top, 12..1 at the bottom, the bar
    ;in the middle. Your stones are solid 2 x 2 pixels and move from 24 to 1
    ;(home 1..6, bottom right), the stones of the watch are diagonal and move
    ;from 1 to 24 (home 19..24, top right). At most 4 stones are drawn per
    ;point, a line below the fourth means more. Right: whose turn it is (a
    ;stone) and the dice still to play.
    ;SET = cursor to the next of your points (the top stone blinks),
    ;SELECT = swap the two dice, TRANSMIT = move the stone under the cursor by
    ;the first die. MODE = exit.
    ;Rules: hit single stones, enter from the bar first, bear off when all
    ;stones are home (a higher die may bear off any stone). Simplified: no
    ;doubling cube, and you need not use the dice in the "best" order.
    ;
    ;Points are numbered 0..25 ("abs"): 0 = bar of the watch, 25 = your bar.
    ;POS + abs holds (owner << 4) | count, owner 1 = you, 2 = the watch.
    ;An abs value is kept in two registers (low, high: 0..1).

    ;--- registers (bank 3) ---
    ##define t0 RA0
    ##define t1 RA1
    ##define t2 RA2
        ;the pressed key while the cursor is redrawn
    ##define lastTick RA3
    ##define a0 RA4
    ##define a1 RA5
    ##define a2 RA6
    ##define rnd RA7

    ##define lo RB0
    ##define hi RB1
        ;source and target point (abs)
    ##define sL RB2
    ##define sH RB3
    ##define tL RB4
    ##define tH RB5
        ;1 = you, 2 = the watch
    ##define side RB6
    ##define die RB7

        ;dice to play (0 = none); d0 is played next
    ##define d0 RC0
    ##define d1 RC1
    ##define d2 RC2
    ##define d3 RC3
        ;stones outside the home (bar included), stones borne off
    ##define outY RC4
    ##define outW RC5
    ##define offY RC6
    ##define offW RC7

        ;cursor (abs), 1 = top stone of the cursor point hidden
    ##define curL RD0
    ##define curH RD1
    ##define blink RD2
        ;best move of a scan: score (0 = none) and source
    ##define bestS RD3
    ##define bestL RD4
    ##define bestH RD5
        ;result of "legal": 0 not possible, 1 move, 2 hit, 3 bear off
    ##define sc RD6
    ##define kind RD7

    ;--- registers while drawing ---
    ##define nA RB2
    ##define oA RB3
    ##define nB RB4
    ##define oB RB5
    ##define half RB7
    ##define pL RD6
    ##define pH RD7

    ;--- memory ---
    ##define FB 0x6AA
        ;POS..POS+25; a1 = 0xE + abs high
    ##define POS 0x7E0

    ##define clearScreen 0x7D
    ##define resetScanline 0x7F
    ##define autoRedraw 0x78
    ##define enableAutoRedraw 0x7EF
    ##define OS_PRINT 0xBD0

    ##define tremoloOn 0b0100
    ##define tremoloOff 0b0010
    ##define beep 0b0001

    ##define btnNext 0
    ##define btnSwap 1
    ##define btnMove 2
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
title:
    stlia clearScreen
    plai 0
    psai strTitle
    call OS_PRINT-10
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
titleWait:
    call waitKey
    btjr t0, btnSwap, +1
    jmp titleWait
    in rnd, SR14


;=====================================================================
; new game
;=====================================================================
newGame:
    ;framebuffer empty, POS = INIT
    psai FB
    ldi lo, 0
    ldi hi, 0
    ldi t1, 10                  ;310 bytes = 10 x 31
newGameClear:
    ldi t0, 15
newGameClear31:
    stsm lo, hi % 8
    stsm lo, hi % 8
    dec t0, t0 % 8
    jnz newGameClear31
    stsm lo, hi % 8
    dec t1, t1 % 8
    jnz newGameClear
    ldi a0, (INIT & 0x0F)
    ldi a1, ((INIT >> 4) & 0x0F)
    ldi a2, ((INIT >> 8) & 0x0F)
    ldi sL, 0
    ldi sH, 0x0E
    ldi tL, 7
newGameCopy:
    psam a0, a2 % 8
    ldsm lo, hi % 8
    inc a0, a2 % 8
    psam sL, tL % 8
    stsm lo, hi % 8
    inc sL, tL % 8
    cpi sL, 0x0A                ;up to POS + 25
    jnz newGameCopy
    cpi sH, 0x0F
    jnz newGameCopy
    ldi outY, 10
    ldi outW, 10
    ldi offY, 0
    ldi offW, 0
    ;draw the whole board: every second point 1, 3, .. 25, then the bar of the watch
    ldi bestL, 1
    ldi bestH, 0
newGameDraw:
    call clockTick
    call drawAbs
    adi bestL, 2
    jnc $+4
    inc bestH, bestH % 8
    cpi bestH, 1
    jnz newGameDraw
    cpi bestL, 11
    jc newGameDraw
    ldi bestL, 0
    ldi bestH, 0
    call drawAbs
    call refresh
    ldi side, 1


;=====================================================================
; a turn: roll, play the dice
;=====================================================================
turn:
    call rollDie
    mov d0, t0
    call rollDie
    mov d1, t0
    ldi d2, 0
    ldi d3, 0
    cmp d0, d1
    jnz turnShow
    mov d2, d0                  ;doubles: four moves
    mov d3, d0
turnShow:
    ldi blink, 0
    call drawPanel
    ldi t0, 10
    call delayT0
    cpi side, 1
    jz playerTurn


;=====================================================================
; the watch plays
;=====================================================================
watchTurn:
    cpi d0, 0
    jz turnEnd
    call scanBoth               ;best move with d0 (or d1 after a swap)
    cpi bestS, 0
    jz turnEnd                  ;no move possible
    mov sL, bestL
    mov sH, bestH
    call clockTick
    call play
    ldi t0, 8
    call delayT0
    cpi offW, 15
    jz watchWon
    jmp watchTurn


;=====================================================================
; your turn
;=====================================================================
playerTurn:
    outi SR7, 0                 ;forget buttons pressed while the board was drawn
                                ;or the watch played
    cpi d0, 0
    jz turnEnd
    call scanBoth               ;any move possible? (also with d1)
    cpi bestS, 0
    jz turnEnd
    call drawPanel
    ;the cursor on your bar if there is a stone, else on your point nearest to 24
    ldi curL, 9                 ;25
    ldi curH, 1
    call readCur
    cpi lo, 0
    jnz playerShow
    call nextPoint
playerShow:
    ldi blink, 0
    call drawCur
    ldi t2, 0                   ;ticks since the last blink
playerWait:
    ldi t0, 1
    call delayT0                ;(keeps the clock running)
    in t0, SR7
    cpi t0, 0
    jnz playerKey
    call random
    inc t2, t2 % 8
    cpi t2, 5
    jc playerWait
    ldi t2, 0
    xori blink, 1
    call drawCur
    jmp playerWait
playerKey:
    btjr t0, btnMode, playerExit
    outi SR7, 0
    ldi blink, 0
    mov lastTick, t0            ;(keep the key: drawing changes t0..t2)
    call drawCur
    mov t0, lastTick
    btjr t0, btnMove, playerMove
    btjr t0, btnSwap, playerSwap
    ;SET: the next point
    call nextPoint
    jmp playerShow
playerExit:
    jmp exitGame
playerSwap:
    call swapDice
    call drawPanel
    jmp playerWait
playerMove:
    mov sL, curL
    mov sH, curH
    mov die, d0
    call legal
    cpi kind, 0
    jnz playerMoveOk
    outi SR15, tremoloOn        ;not possible
    ldi t0, 3
    call delayT0
    outi SR15, tremoloOff
    jmp playerWait
playerMoveOk:
    call clockTick
    call play
    cpi offY, 15
    jz playerWon
    jmp playerTurn

turnEnd:
    ldi d0, 0
    ldi d1, 0
    ldi d2, 0
    ldi d3, 0
    call drawPanel
    ldi t0, 6
    call delayT0
    xori side, 3                ;1 <-> 2
    jmp turn


;=====================================================================
; end of the game
;=====================================================================
playerWon:
    psai strWon
    jmp gameEnd
watchWon:
    psai strLost
gameEnd:
    stlia clearScreen
    plai 1
    call OS_PRINT-9
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
    outi SR15, beep
gameEndWait:
    call waitKey
    btjr t0, btnSwap, +1
    jmp gameEndWait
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

;--- move from s with d0 (legal), redraw, remove the die ---
play:
    mov die, d0
    call legal
    call doMove
    mov bestL, sL               ;redraw source and target (drawing uses s, t)
    mov bestH, sH
    mov curL, tL
    mov curH, tH
    call drawAbs
    mov bestL, curL
    mov bestH, curH
    call drawAbs
    ldi bestL, 0                ;and both bars (hits)
    ldi bestH, 0
    call drawAbs
    ldi bestL, 9
    ldi bestH, 1
    call drawAbs
    mov d0, d1                  ;the next die
    mov d1, d2
    mov d2, d3
    ldi d3, 0
    outi SR15, beep
    jmp drawPanel

;--- swap d0 and d1 (not with doubles or a single die) ---
swapDice:
    cpi d1, 0
    jz swapDiceDone
    mov t0, d0
    mov d0, d1
    mov d1, t0
swapDiceDone:
    ret

;--- bestS/L/H = the best move of "side" with die d0 (the watch takes the
;    highest score, for you any move counts); none: try d1 (the dice stay
;    swapped then). Scores: 5, hit + 5, bear off + 4, makes a point + 3,
;    a new single stone - 2, leaves a single stone behind - 2 ---
scanBoth:
    ldi t2, 0
scan:
    ldi bestS, 0
    mov die, d0
    ldi sL, 0
    ldi sH, 0
scanNext:
    call legal
    cpi kind, 0
    jz scanSkip
    ldi sc, 5
    cpi kind, 2
    jnz $+4
    adi sc, 5
    cpi kind, 3
    jnz $+4
    adi sc, 4
    cpi kind, 1                 ;target: one own stone -> a point, none -> a blot
    jnz scanSource
    cpi lo, 1
    jnz $+4
    adi sc, 3
    cpi lo, 0
    jnz $+4
    sbi sc, 2
scanSource:
    call readS                  ;leaves a single stone?
    cpi lo, 2
    jnz $+4
    sbi sc, 2
    cmp bestS, sc
    jnc scanSkip
    mov bestS, sc
    mov bestL, sL
    mov bestH, sH
scanSkip:
    inc sL, sH % 8
    cpi sH, 1                   ;up to 25
    jnz scanNext
    cpi sL, 10
    jnz scanNext
    cpi bestS, 0
    jnz scanDone
    cpi t2, 0
    jnz scanDone
    ldi t2, 1
    call swapDice
    jmp scan
scanDone:
    ret

;--- kind = what moving a stone of "side" from s by "die" does (t = target):
;    0 not possible, 1 move (lo = own stones on t), 2 hit, 3 bear off ---
legal:
    ldi kind, 0
    call readS
    cmp hi, side
    jnz legalDone
    cpi lo, 0
    jz legalDone
    ;a stone on the own bar must enter first
    cpi side, 1
    jz legalBarY
    ldi a0, 0                   ;bar of the watch: 0
    ldi a1, 0x0E
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi lo, 0
    jz legalTarget
    cpi sL, 0                   ;stones on the bar: only from there
    jnz legalDone
    cpi sH, 0
    jnz legalDone
    jmp legalTarget
legalBarY:
    ldi a0, 9                   ;your bar: 25
    ldi a1, 0x0F
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi lo, 0
    jz legalTarget
    cpi sL, 9
    jnz legalDone
    cpi sH, 1
    jnz legalDone
legalTarget:
    mov tL, sL
    mov tH, sH
    cpi side, 1
    jnz legalUp
    sub tL, die                 ;you: down
    jnc $+4
    dec tH, tH % 8
    cpi tH, 0                   ;0 or below: bear off
    jnz $+4
    cpi tL, 0
    jz legalOff
    cpi tH, 15
    jz legalOff
    jmp legalPoint
legalUp:
    add tL, die                 ;the watch: up
    jnc $+4
    inc tH, tH % 8
    cpi tH, 1                   ;25 or above: bear off
    jnz legalPoint
    cpi tL, 9
    jnc legalOff
legalPoint:
    call readT
    cpi lo, 0
    jz legalMove
    cmp hi, side
    jz legalMove
    cpi lo, 2                   ;two or more of the other side: closed
    jnc legalDone
    ldi kind, 2
    ret
legalMove:
    ldi kind, 1
    ret
legalOff:
    cpi side, 1                 ;all stones home?
    jnz $+6
    cpi outY, 0
    jmp $+4
    cpi outW, 0
    jnz legalDone
    ldi tL, 0                   ;(the target to redraw: a bar, not off the board)
    ldi tH, 0
    ldi kind, 3
legalDone:
    ret

;--- make the move "kind" of "side" from s to t ---
doMove:
    ;out--: from outside the home into it (or off)
    mov t1, sL
    mov t2, sH
    call isHome
    mov sc, t0                  ;sc = 1 if s is home
    call readS                  ;one stone less on s
    dec lo, lo % 8
    psam a0, a2 % 8
    stsm lo, hi % 8
    cpi kind, 3
    jnz doMoveTarget
    cpi side, 1                 ;bear off
    jnz $+6
    inc offY, offY % 8
    jmp $+4
    inc offW, offW % 8
    ret
doMoveTarget:
    cpi kind, 2
    jz doMoveHit
    call readT
    jmp doMovePut
doMoveHit:
    ;hit: the single stone goes to its bar
    xori side, 3                ;(the other side for isHome)
    mov t1, tL
    mov t2, tH
    call isHome
    xori side, 3
    cpi t0, 0
    jz doMoveBar
    cpi side, 1                 ;it was home: one more outside
    jnz $+6
    inc outW, outW % 8
    jmp $+4
    inc outY, outY % 8
doMoveBar:
    cpi side, 1
    jnz doMoveBarY
    ldi a0, 0                   ;bar of the watch
    ldi a1, 0x0E
    jmp doMoveBarAdd
doMoveBarY:
    ldi a0, 9                   ;your bar
    ldi a1, 0x0F
doMoveBarAdd:
    ldi a2, 7
    psam a0, a2 % 8
    ldsm lo, hi % 8
    inc lo, lo % 8
    psam a0, a2 % 8
    stsm lo, hi % 8
    call readT
    ldi lo, 0                   ;the target becomes empty, then ours
doMovePut:
    inc lo, lo % 8
    mov hi, side
    psam a0, a2 % 8
    stsm lo, hi % 8
    cpi sc, 1                   ;from outside into the home?
    jz doMoveDone
    mov t1, tL
    mov t2, tH
    call isHome
    cpi t0, 0
    jz doMoveDone
    cpi side, 1
    jnz $+6
    dec outY, outY % 8
    jmp $+4
    dec outW, outW % 8
doMoveDone:
    ret

;--- t0 = 1 if abs t1/t2 is in the home of "side" (you 1..6, watch 19..24) ---
isHome:
    ldi t0, 0
    cpi side, 1
    jnz isHomeW
    cpi t2, 0
    jnz isHomeDone
    cpi t1, 1
    jc isHomeDone
    cpi t1, 7
    jnc isHomeDone
    ldi t0, 1
    ret
isHomeW:
    cpi t2, 1
    jnz isHomeDone
    cpi t1, 3
    jc isHomeDone
    cpi t1, 9
    jnc isHomeDone
    ldi t0, 1
isHomeDone:
    ret

;--- lo = count, hi = owner of point s / t / cursor; a0..a2 its address ---
readS:
    mov a0, sL
    mov a1, sH
    jmp readA
readT:
    mov a0, tL
    mov a1, tH
    jmp readA
readCur:
    mov a0, curL
    mov a1, curH
readA:
    adi a1, 0x0E
    ldi a2, 7
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi blink, 0                ;the blinking cursor: one stone less
    jz readADone
    cmp a0, curL
    jnz readADone
    mov a2, curH
    adi a2, 0x0E
    cmp a1, a2
    ldi a2, 7
    jnz readADone
    cpi lo, 0
    jz readADone
    dec lo, lo % 8
readADone:
    ret

;--- cursor to the next of your points in your direction (24 .. 1, 25) ---
nextPoint:
    ldi t2, 0
nextPointStep:
    cpi curL, 0                 ;cur - 1, from 1 to 25
    jnz nextPointDec
    cpi curH, 0
    jnz nextPointDec
    ldi curL, 9
    ldi curH, 1
    jmp nextPointTest
nextPointDec:
    dec curL, curH % 8
    cpi curH, 0                 ;(0 is the bar of the watch: skip)
    jnz nextPointTest
    cpi curL, 0
    jz nextPointStep
nextPointTest:
    call readCur
    cpi lo, 0
    jz nextPointStep
    cpi hi, 1
    jnz nextPointStep
    ret

;--- t0 = random die 1..6 ---
rollDie:
    call random
    mov t0, rnd
    andi t0, 7
    cpi t0, 0
    jz rollDie
    cpi t0, 7
    jz rollDie
    ret

;--- rnd = 5 * rnd + 3 mixed with the 1/16 s counter ---
random:
    mov t1, rnd
    add t1, t1
    add t1, t1
    add rnd, t1
    adi rnd, 3
    in t1, SR14
    add rnd, t1
    ret


;=====================================================================
; drawing
;=====================================================================

;--- the cursor's column, then show ---
drawCur:
    mov bestL, curL
    mov bestH, curH
    call drawAbs
    jmp refresh

;--- draw the column (two points) of abs bestL/bestH ---
;top (13..24): left point odd, column (p - 13) / 2 (+ 1 right of the bar);
;bottom (1..12): left point even, column (12 - p) / 2; bars in column 3
drawAbs:
    mov sL, bestL
    mov sH, bestH
    cpi sH, 1
    jnz drawAbsLow
    cpi sL, 9                   ;25: your bar, bottom
    jnz drawAbsTop
    ldi tL, 0                   ;(right half of the bar column: nothing)
    ldi tH, 2
    ldi half, 1
    ldi t0, 3
    jmp drawColumn
drawAbsLow:
    cpi sL, 13
    jnc drawAbsTop13
    cpi sL, 0
    jnz drawAbsBottom
    ldi tL, 0                   ;0: bar of the watch, top
    ldi tH, 2
    ldi half, 0
    ldi t0, 3
    jmp drawColumn
drawAbsBottom:
    btjr sL, 0, +1              ;left point even
    jmp $+4
    inc sL, sL % 8
    mov tL, sL
    dec tL, tL % 8
    ldi tH, 0
    ldi half, 1
    ldi t0, 12                  ;column = (12 - left) / 2
    sub t0, sL
    jmp drawAbsHalve
drawAbsTop13:
drawAbsTop:
    btjr sL, 0, +1              ;left point odd
    dec sL, sH % 8
    mov tL, sL
    mov tH, sH
    inc tL, tH % 8
    ldi half, 0
    mov t0, sL                  ;column = (left - 13) / 2
    cpi sH, 0
    jz $+4
    adi t0, 3                   ;(16 + l - 13)
    cpi sH, 0
    jnz drawAbsHalve
    sbi t0, 13
drawAbsHalve:
    ldi t1, 0
drawAbsHalveLoop:
    cpi t0, 2
    jc drawAbsHalveDone
    sbi t0, 2
    inc t1, t1 % 8
    jmp drawAbsHalveLoop
drawAbsHalveDone:
    mov t0, t1
    cpi t0, 3
    jc drawColumn
    inc t0, t0 % 8

;--- column t0 (0..6), half (0 top, 1 bottom), left point s, right point t
;    (tH = 2: none) ---
drawColumn:
    mov bestS, t0               ;(the bar column 3: no dots for empty points)
    mov a0, sL
    mov a1, sH
    call readA
    mov t1, lo
    mov t2, hi
    ldi lo, 0
    ldi hi, 0
    cpi tH, 2
    jz drawColumnR
    mov a0, tL
    mov a1, tH
    call readA
drawColumnR:
    mov nB, lo
    mov oB, hi
    mov nA, t1
    mov oA, t2
    ;framebuffer address: top FB + column, bottom FB + 169 - column (line 16,
    ;mirrored byte order)
    cpi half, 0
    jnz drawColumnBottom
    ldi a0, (FB & 0x0F)
    ldi a1, ((FB >> 4) & 0x0F)
    ldi a2, ((FB >> 8) & 0x0F)
    add a0, t0
    jnc drawColumnLines
    inc a1, a2 % 8
    jmp drawColumnLines
drawColumnBottom:
    ldi a0, ((FB + 169) & 0x0F)
    ldi a1, (((FB + 169) >> 4) & 0x0F)
    ldi a2, (((FB + 169) >> 8) & 0x0F)
    sub a0, t0
    jnc drawColumnLines
    dec a1, a2 % 8
drawColumnLines:
    ldi t0, 0                   ;e = line from the edge 0..13
drawColumnLine:
    mov t1, nA
    mov t2, oA
    call pattern
    mov pL, t1                  ;(left, kept in pL until compose)
    mov t1, nB
    mov t2, oB
    call pattern
    mov t2, t1
    mov t1, pL
    call compose
    psam a0, a2 % 8
    stsm pL, pH % 8
    adi a0, 10
    jnc $+4
    inc a1, a2 % 8
    cpi t0, 6                   ;line 7 of the half is not shown: skip it
    jnz drawColumnNext
    adi a0, 10
    jnc $+4
    inc a1, a2 % 8
drawColumnNext:
    inc t0, t0 % 8
    cpi t0, 14
    jnz drawColumnLine
    ret

;--- t1 = 2-pixel pattern (bit 0 = left) of a point with t1 stones of owner
;    t2 in line e = t0 from the edge ---
;stone k in lines 0-1, 3-4, 7-8, 10-11 (k = 0..3); line 12: a line
;if more than 4; line 0 of an empty point: a dot (not in the bar column)
pattern:
    mov lo, t1
    ijmr t0
    jmp patternK0a              ;0
    jmp patternK0b              ;1
    jmp patternNone             ;2
    jmp patternK1a              ;3
    jmp patternK1b              ;4
    jmp patternNone             ;5
    jmp patternNone             ;6
    jmp patternK2a              ;7
    jmp patternK2b              ;8
    jmp patternNone             ;9
    jmp patternK3a              ;10
    jmp patternK3b              ;11
    jmp patternMore             ;12
    ldi t1, 0                   ;13: nothing
    ret
patternMore:
    cpi lo, 5                   ;more than 4 stones: a line
    jc patternNone
    ldi t1, 3
    ret
patternK0a:
    ldi hi, 0
    cpi lo, 0
    jnz patternA
    cpi bestS, 3
    jz patternNone
    ldi t1, 1                   ;empty point: a dot
    ret
patternK1a:
    ldi hi, 1
    jmp patternA
patternK2a:
    ldi hi, 2
    jmp patternA
patternK3a:
    ldi hi, 3
patternA:
    cmp hi, lo                  ;stone k there?
    jnc patternNone
    ldi t1, 3
    cpi t2, 1
    jz patternDone
    ldi t1, 1                   ;the watch: diagonal, first line left
    ret
patternK0b:
    ldi hi, 0
    jmp patternB
patternK1b:
    ldi hi, 1
    jmp patternB
patternK2b:
    ldi hi, 2
    jmp patternB
patternK3b:
    ldi hi, 3
patternB:
    cmp hi, lo
    jnc patternNone
    ldi t1, 3
    cpi t2, 1
    jz patternDone
    ldi t1, 2                   ;second line right
    ret
patternNone:
    ldi t1, 0
patternDone:
    ret

;--- pL/pH = framebuffer byte with left pixels t1 and right pixels t2 ---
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

;--- the right side: whose turn (a stone in column 7) and the dice
;    (d0 d1 in lines 1-5, d2 d3 in lines 9-13, columns 8 and 9), then show ---
drawPanel:
    ldi pL, 0b0110              ;you: a solid stone
    ldi pH, 0
    mov t1, pL
    cpi side, 1
    jz $+6
    ldi pL, 0b0010              ;the watch: diagonal
    ldi t1, 0b0100
    psai (FB + 2 * 10 + 7)
    stsm pL, pH % 8
    mov pL, t1
    psai (FB + 3 * 10 + 7)
    stsm pL, pH % 8
    ldi sL, ((FB + 10 + 8) & 0x0F)
    ldi sH, (((FB + 10 + 8) >> 4) & 0x0F)
    ldi tL, (((FB + 10 + 8) >> 8) & 0x0F)
    mov t0, d0
    call drawDigit
    mov t0, d1
    call drawDigit
    ldi sL, ((FB + 90 + 8) & 0x0F)
    ldi sH, (((FB + 90 + 8) >> 4) & 0x0F)
    ldi tL, (((FB + 90 + 8) >> 8) & 0x0F)
    mov t0, d2
    call drawDigit
    mov t0, d3
    call drawDigit
    jmp refresh

;--- glyph t0 (0 empty, 1..6) into 5 lines from sL/sH/tL; then the next column ---
drawDigit:
    ldi a0, (FONT & 0x0F)
    ldi a1, ((FONT >> 4) & 0x0F)
    ldi a2, ((FONT >> 8) & 0x0F)
drawDigitMul:
    cpi t0, 0
    jz drawDigitLines
    adi a0, 5
    jnc $+4
    inc a1, a2 % 8
    dec t0, t0 % 8
    jmp drawDigitMul
drawDigitLines:
    ldi t0, 5
drawDigitLine:
    psam a0, a2 % 8
    ldsm pL, pH % 8
    add pL, pL                  ;centre the 3 pixels in the column
    ldi pH, 0
    psam sL, tL % 8
    stsm pL, pH % 8
    inc a0, a2 % 8
    adi sL, 10
    jnc $+4
    inc sH, tL % 8
    dec t0, t0 % 8
    jnz drawDigitLine
    sbi sL, 1                   ;- 49 (5 lines - 1 column)
    jnc $+4
    dec sH, tL % 8
    sbi sH, 3
    jnc $+4
    dec tL, tL % 8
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


;=====================================================================
; waiting (only from the top level: the clock block needs two stack levels)
;=====================================================================

;--- the clock: on the 1 s timer event the firmware counts the time (as it
;    does at 0x74E); only from the top level ---
clockTick:
    in t0, SR12
    btjr t0, 0, +1
    ret
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    ldi RC0, 0                  ;firmware inactivity counter: no return to the time after 10 min
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3                     ;(AB is still B1: TIME_TICK does not change it)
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
    lcrb B3                     ;(AB is still B1: TIME_TICK does not change it)
waitKeyLoopClock:
    call random
    in t0, SR7
    cpi t0, 0
    jz waitKeyLoop
    btjr t0, btnMode, waitKeyExit
    outi SR7, 0
    ret
waitKeyExit:
    jmp exitGame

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
    lcrb B3                     ;(AB is still B1: TIME_TICK does not change it)
delayT0LoopClock:
    in t2, SR14
    cmp t2, t1
    jz delayT0Loop
    mov t1, t2
    dec t0, t0 % 8
    jnz delayT0Loop
    ret


;=====================================================================
; texts and data
;=====================================================================
strTitle:
    ds "BACKGAMMON"
strStart:
    ds "START"
strWon:
    ds "GEWONNEN!"
strLost:
    ds "VERLOREN "

    ;start position (owner << 4 | count) for abs 0..25
INIT:
    db 0x20, 0x22, 0x00, 0x00, 0x00, 0x00, 0x15, 0x00, 0x13, 0x00, 0x00, 0x00, 0x25
    db 0x15, 0x00, 0x00, 0x00, 0x23, 0x00, 0x25, 0x00, 0x00, 0x00, 0x00, 0x12, 0x10

    ;dice glyphs 3 x 5 (bit 0 = left pixel): empty, 1..6
FONT:
    db 0, 0, 0, 0, 0
    db 2, 3, 2, 2, 7
    db 7, 4, 7, 1, 7
    db 7, 4, 7, 4, 7
    db 5, 5, 7, 4, 4
    db 7, 1, 7, 4, 7
    db 7, 1, 7, 5, 7

    ;guard: the assembler reports an error if the code reaches the framebuffer
    org (0x1800 + FB)
