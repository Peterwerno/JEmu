    ;Breakout
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Graphic mode, the whole screen (50 x 28 pixels) is the field. A wall of
    ;3 x 10 bricks at the top, the paddle (8 pixels) at the bottom.
    ;SET = paddle left, SELECT = paddle right (hold to keep moving - faster
    ;than the ball),
    ;TRANSMIT = launch the ball. Where the ball hits the paddle decides where
    ;it flies: the left half sends it to the left, the right half to the
    ;right, the outermost pixels steeply.
    ;Bricks give 3, 2 and 1 points (top to bottom). 3 balls; a cleared wall
    ;starts the next, faster level. MODE = exit.
    ;
    ;A pixel is given as character column x (0..9), pixel in it p (0..4),
    ;character row r (0..3) and line in it l (0..6), like in Snake. The
    ;framebuffer itself is the map of the bricks: a brick is the low nibble
    ;(pixels 0..3) of one byte in two lines of the upper half.

    ;--- registers (bank 3) ---
    ##define t0 RA0
        ;framebuffer byte (bits 0..3, bit 4)
    ##define t1 RA1
    ##define t2 RA2
    ##define lastTick RA3
    ##define a0 RA4
    ##define a1 RA5
    ##define a2 RA6
    ##define rnd RA7

        ;pixel for the pixel routines
    ##define x RB0
    ##define p RB1
    ##define r RB2
    ##define l RB3
        ;ball
    ##define bx RB4
    ##define bp RB5
    ##define br RB6
    ##define bl RB7

        ;paddle: leftmost and rightmost pixel (row 3, line 6)
    ##define lx RC0
    ##define lp RC1
    ##define rx RC2
    ##define rp RC3
        ;bit 0: 0 = right, 1 = left; bit 1: steep (sideways only every
        ;second step), bit 2: this step not sideways / dy: 0 = down, 1 = up
    ##define dx RC4
    ##define dy RC5
        ;a counter; ball steps (and paddle pixels) per frame
    ##define cnt RC6
    ##define speed RC7

        ;score (BCD)
    ##define s0 RD0
    ##define s1 RD1
    ##define s2 RD2
        ;bricks left
    ##define cntL RD3
    ##define cntH RD4
    ##define balls RD5
        ;0 = the ball lies on the paddle, 1 = it flies
    ##define fly RD6
    ##define level RD7

    ;--- memory ---
    ##define FB 0x6AA

    ##define clearScreen 0x7D
    ##define resetScanline 0x7F
    ##define autoRedraw 0x78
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
; title
;=====================================================================
start:
    lcrb B3
    stlia autoRedraw

title:
    stlia clearScreen
    plai 1
    psai strBreakout
    call OS_PRINT-8
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
    call waitStart
    in rnd, SR14


;=====================================================================
; new game, new level, new ball
;=====================================================================
newGame:
    ldi s0, 0
    ldi s1, 0
    ldi s2, 0
    ldi balls, 3
    ldi level, 1
    ldi speed, 2

newLevel:
    call clearFB
    ;the wall: framebuffer lines 1, 2, 4, 5 (row 0) and 8, 9 (row 1)
    ldi t1, 0x0F
    ldi t2, 0
    psai (FB + 10)
    call fillLine
    call fillLine
    psai (FB + 40)
    call fillLine
    call fillLine
    psai (FB + 80)
    call fillLine
    call fillLine
    ldi cntL, 14                ;30 bricks
    ldi cntH, 1
    ldi fly, 2                  ;(show the level, not the ball)
    jmp newBallPaddle

newBall:
    ;the paddle line: framebuffer line 16 (row 3, line 6, mirrored)
    ldi t1, 0
    ldi t2, 0
    psai (FB + 160)
    call fillLine
    mov x, bx                   ;the lost ball
    mov p, bp
    mov r, br
    mov l, bl
    call pixelClear
newBallPaddle:
    ldi lx, 4                   ;paddle in the middle: pixels 21..28
    ldi lp, 1
    ldi rx, 5
    ldi rp, 3
    mov x, lx
    mov p, lp
    ldi r, 3
    ldi l, 6
newBallPaddleDraw:
    call pixelSet
    call incXP
    cmp x, rx
    jnz newBallPaddleDraw
    cmp p, rp
    jnz newBallPaddleDraw
    call pixelSet
    ldi dy, 1
    call ballOnPaddle

    ;show level / ball and the score, then the field
    stlia clearScreen           ;"LEVEL n" or "BALL n", the score
    plai 2
    cpi fly, 2
    jnz newBallNumber
    psai strLevel
    call OS_PRINT-6
    stl level
    jmp newBallScore
newBallNumber:
    psai strBall
    call OS_PRINT-6
    ldi t0, 4                   ;the ball's number: 4 - balls left
    sub t0, balls
    stl t0
newBallScore:
    call showScore
    ldi fly, 0
    stlia resetScanline
    ldi t0, 15
    call delayT0
    ldi t0, 15
    call delayT0
    call refresh
    outi SR7, 0
    in lastTick, SR14


;=====================================================================
; main loop: a frame at most every 1/16 s (a frame takes about 3/16 s:
; the ball moves "speed" pixels per frame)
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
    cmp t0, lastTick
    jz gameLoop
    mov lastTick, t0
    call random

;--- buttons: pressed (SR7) or held (SR8) ---
    in t0, SR7
    btjr t0, btnMode, gameExit  ;leave SR7 untouched for the firmware
    outi SR7, 0
    in t1, SR8
    btjr t0, btnTransmit, launch
launched:
    btjr t0, btnLeft, left
    btjr t1, btnLeft, left
    btjr t0, btnRight, right
    btjr t1, btnRight, right
    jmp frame
gameExit:
    jmp exitGame
launch:
    cpi fly, 0
    jnz launched
    ldi fly, 1
    mov dx, rnd                 ;left or right, steep or not by chance
    andi dx, 3
    jmp launched
left:
    btjr t0, btnRight, frame    ;both: stay
    btjr t1, btnRight, frame
    call paddleSteps
leftLoop:
    call paddleLeft
    dec cnt, cnt % 8
    jnz leftLoop
    jmp moved
right:
    call paddleSteps
rightLoop:
    call paddleRight
    dec cnt, cnt % 8
    jnz rightLoop
moved:
    cpi fly, 0
    jnz frame
    mov x, bx                   ;the ball lying on the paddle moves with it
    mov p, bp
    mov r, br
    mov l, bl
    call pixelClear
    call ballOnPaddle

;--- the ball ---
frame:
    cpi fly, 0
    jz frameShow
    mov cnt, speed
frameBall:
    call ballStep
    cpi t0, 0
    jnz lost
    cpi cntL, 0
    jnz $+6
    cpi cntH, 0
    jz cleared
    dec cnt, cnt % 8
    jnz frameBall
frameShow:
    call refresh
    jmp gameLoop


;=====================================================================
; wall cleared: next level, faster
;=====================================================================
cleared:
    call refresh
    outi SR15, beep
    ldi t0, 8
    call delayT0
    cpi level, 9
    jz $+4
    inc level, level % 8
    cpi speed, 3                ;level 1: 2 pixels per frame, then 3
    jz $+4
    inc speed, speed % 8
    jmp newLevel


;=====================================================================
; ball lost
;=====================================================================
lost:
    call refresh
    outi SR15, tremoloOn
    ldi t0, 10
    call delayT0
    outi SR15, tremoloOff
    dec balls, balls % 8
    jnz newBall

    ;game over
    ldi t0, 8
    call delayT0
    stlia clearScreen
    plai 0
    psai strGameOver
    call OS_PRINT-9
    call showScore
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
; the ball
;=====================================================================

;--- one step of the ball: walls, paddle, bricks; t0 = 1 if it is lost ---
ballStep:
    btjr dx, 1, +1              ;steep: sideways only every second step
    jmp ballStepWalls
    xori dx, 4
ballStepWalls:
    btjr dx, 0, ballStepWallL
    cpi bx, 9                   ;right edge
    jnz ballStepWallT
    cpi bp, 4
    jnz ballStepWallT
    ori dx, 1
    jmp ballStepWallT
ballStepWallL:
    cpi bx, 0                   ;left edge
    jnz ballStepWallT
    cpi bp, 0
    jnz ballStepWallT
    andi dx, 0b1110
ballStepWallT:
    cpi dy, 1
    jnz ballStepPaddle
    cpi br, 0                   ;top edge
    jnz ballStepBricks
    cpi bl, 0
    jnz ballStepBricks
    ldi dy, 0
    jmp ballStepBricks

ballStepPaddle:
    ;down in the line above the paddle: the paddle below or diagonally below?
    cpi br, 3
    jnz ballStepBricks
    cpi bl, 5
    jnz ballStepBricks
    call ballXY
    ldi l, 6
    call pixelRead
    cpi t0, 0
    jnz ballStepBounce
    call ballXY
    ldi l, 6
    call stepX
    call pixelRead
    cpi t0, 0
    jnz ballStepBounce
    ;missed: the ball drops into the paddle line
    call ballXY
    call pixelClear
    inc bl, bl % 8
    call ballXY
    call pixelSet
    ldi t0, 1
    ret
ballStepBounce:
    ldi dy, 1
    outi SR15, beep
    ;where on the paddle (pixels 0..7)? 0: steep left, 1..3: left,
    ;4..6: right, 7: steep right (so the ball gets out of the corners);
    ;then the walls again: at the edge the new direction may point outside
    ldi dx, 3
    mov x, lx
    mov p, lp
    call cmpBall
    jc ballStepWalls            ;(also diagonally beside the paddle)
    jz ballStepWalls
    ldi dx, 2
    mov x, rx
    mov p, rp
    call cmpBall
    jnc ballStepWalls
    ldi dx, 1
    mov x, lx
    mov p, lp
    call incXP
    call incXP
    call incXP
    call cmpBall
    jc ballStepWalls
    jz ballStepWalls
    ldi dx, 0
    jmp ballStepWalls

ballStepBricks:
    ;in the area of the wall (lines 0..9)?
    cpi br, 0
    jz ballStepBricksV
    cpi br, 1
    jnz ballStepMove
    cpi bl, 3
    jnc ballStepMove
ballStepBricksV:
    call ballXY                 ;straight above or below
    call stepY
    call pixelRead
    cpi t0, 0
    jz ballStepBricksH
    call hitBrick
    xori dy, 1
    btjr dx, 2, ballStepFree    ;(not sideways this step)
    jmp ballStepBricksH2
ballStepBricksH:
    btjr dx, 2, ballStepBricksNone
    call ballXY                 ;beside
    call stepX
    call pixelRead
    cpi t0, 0
    jz ballStepBricksD
    call hitBrick
    xori dx, 1
    jmp ballStepFree
ballStepBricksD:
    call ballXY                 ;diagonally
    call stepX
    call stepY
    call pixelRead
    cpi t0, 0
    jz ballStepMove
    call hitBrick
    xori dx, 1
    xori dy, 1
    jmp ballStepFree
ballStepBricksNone:
    jmp ballStepMove
ballStepBricksH2:
    call ballXY                 ;also beside (a corner)
    call stepX
    call pixelRead
    cpi t0, 0
    jz ballStepFree
    call hitBrick
    xori dx, 1
ballStepFree:
    ;after a bounce: stay this frame if the new place is a wall or a brick
    ldi t0, 0
    btjr dx, 2, ballStepFreeT
    btjr dx, 0, ballStepFreeL
    cpi bx, 9
    jnz ballStepFreeT
    cpi bp, 4
    jz ballStepStay
    jmp ballStepFreeT
ballStepFreeL:
    cpi bx, 0
    jnz ballStepFreeT
    cpi bp, 0
    jz ballStepStay
ballStepFreeT:
    cpi dy, 1
    jnz ballStepFreeP
    cpi br, 0
    jnz ballStepFreeP
    cpi bl, 0
    jz ballStepStay
ballStepFreeP:
    call ballXY
    call stepX
    call stepY
    call pixelRead
    cpi t0, 0
    jz ballStepMove
    ldi t0, 0
ballStepStay:
    ret

ballStepMove:
    call ballXY
    call pixelClear
    call ballXY
    call stepX
    call stepY
    mov bx, x
    mov bp, p
    mov br, r
    mov bl, l
    call pixelSet
    ldi t0, 0
    ret

;--- compare the ball (bx, bp) with (x, p): C = left of it, Z = there ---
cmpBall:
    cmp bx, x
    jnz cmpBallDone
    cmp bp, p
cmpBallDone:
    ret

;--- x..l = the ball ---
ballXY:
    mov x, bx
    mov p, bp
    mov r, br
    mov l, bl
    ret

;--- the ball on the paddle (pixel 3 of it, line above), drawn ---
ballOnPaddle:
    mov x, lx
    mov p, lp
    call incXP
    call incXP
    call incXP
    mov bx, x
    mov bp, p
    ldi br, 3
    ldi bl, 5
    mov r, br
    mov l, bl
    jmp pixelSet

;--- remove the brick with pixel (x, p, r, l), count the points ---
;bricks: row 0 lines 1-2 (3 points), 4-5 (2 points), row 1 lines 0-1 (1 point)
hitBrick:
    outi SR15, beep
    ldi t0, 1                   ;points
    cpi r, 0
    jnz hitBrickTop
    ldi t0, 2
    cpi l, 3
    jnc hitBrickTop
    ldi t0, 3
hitBrickTop:
    ;the upper line of the brick: 1, 4 (row 0) or 0 (row 1)
    cpi r, 0
    jz $+6
    ldi l, 0
    jmp hitBrickClear
    cpi l, 1
    jz hitBrickClear
    cpi l, 4
    jz hitBrickClear
    dec l, l % 8
hitBrickClear:
    incb s0, s2 % 8
    dec t0, t0 % 8
    jnz hitBrickClear
    ldi p, 0
    call pixelAddr
    ldi t0, 2
hitBrickLine:
    psam a0, a2 % 8
    ldsm t1, t2 % 8
    ldi t1, 0                   ;pixels 0..3 off, pixel 4 (the gap) stays
    psam a0, a2 % 8
    stsm t1, t2 % 8
    adi a0, 10
    jnc $+4
    inc a1, a2 % 8
    dec t0, t0 % 8
    jnz hitBrickLine
    dec cntL, cntH % 8
    ret

;--- x, p one pixel in direction dx; r, l one line in direction dy ---
stepX:
    btjr dx, 2, stepXNone
    btjr dx, 0, decXP
    jmp incXP
stepXNone:
    ret
decXP:
    cpi p, 0
    jnz decXPPixel
    dec x, x % 8
    ldi p, 4
    ret
decXPPixel:
    dec p, p % 8
    ret
incXP:
    inc p, p % 8
    cpi p, 5
    jnz $+6
    ldi p, 0
    inc x, x % 8
    ret
stepY:
    cpi dy, 0
    jnz stepYUp
    inc l, l % 8
    cpi l, 7
    jnz $+6
    ldi l, 0
    inc r, r % 8
    ret
stepYUp:
    cpi l, 0
    jnz stepYUpLine
    dec r, r % 8
    ldi l, 6
    ret
stepYUpLine:
    dec l, l % 8
    ret


;=====================================================================
; the paddle
;=====================================================================

;--- cnt = pixels the paddle moves this frame: as fast as the ball, held
;    down (SR8 in t1) two pixels faster, so it can catch up with a flat ball ---
paddleSteps:
    mov cnt, speed
    cpi t1, 0
    jz $+4
    adi cnt, 2
    ret

;--- one pixel left (if possible) ---
paddleLeft:
    cpi lx, 0
    jnz $+6
    cpi lp, 0
    jz paddleDone
    mov x, lx
    mov p, lp
    call decXP
    mov lx, x
    mov lp, p
    ldi r, 3
    ldi l, 6
    call pixelSet
    mov x, rx
    mov p, rp
    call pixelClear
    mov x, rx
    mov p, rp
    call decXP
    mov rx, x
    mov rp, p
paddleDone:
    ret

;--- one pixel right (if possible) ---
paddleRight:
    cpi rx, 9
    jnz $+6
    cpi rp, 4
    jz paddleDone
    mov x, rx
    mov p, rp
    call incXP
    mov rx, x
    mov rp, p
    ldi r, 3
    ldi l, 6
    call pixelSet
    mov x, lx
    mov p, lp
    call pixelClear
    mov x, lx
    mov p, lp
    call incXP
    mov lx, x
    mov lp, p
    ret


;=====================================================================
; subroutines
;=====================================================================

;--- write t1/t2 to 10 bytes from the pointer ---
fillLine:
    ldi t0, 10
fillLineLoop:
    stsm t1, t2 % 8
    dec t0, t0 % 8
    jnz fillLineLoop
    ret

;--- row 1: "PUNKTE nnn" ---
showScore:
    plai 10
    psai strScore
    call OS_PRINT-7
    stl s2
    stl s1
    stl s0
    ret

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

;--- t0 = 1 if pixel (x, p, r, l) is set (t1/t2 = its byte, a0..a2 its address) ---
pixelRead:
    call pixelAddr
    psam a0, a2 % 8
    ldsm t1, t2 % 8
    ijmr t0
    jmp pixelRead0
    jmp pixelRead1
    jmp pixelRead2
    jmp pixelRead3
    btjr t2, 0, pixelReadSet
    jmp pixelReadClear
pixelRead0:
    btjr t1, 0, pixelReadSet
    jmp pixelReadClear
pixelRead1:
    btjr t1, 1, pixelReadSet
    jmp pixelReadClear
pixelRead2:
    btjr t1, 2, pixelReadSet
    jmp pixelReadClear
pixelRead3:
    btjr t1, 3, pixelReadSet
pixelReadClear:
    ldi t0, 0
    ret
pixelReadSet:
    ldi t0, 1
    ret

;--- set pixel (x, p, r, l) ---
pixelSet:
    call pixelAddr
    psam a0, a2 % 8
    ldsm t1, t2 % 8
    ijmr t0
    jmp pixelSet0
    jmp pixelSet1
    jmp pixelSet2
    jmp pixelSet3
    ori t2, 1
    jmp pixelWrite
pixelSet0:
    ori t1, 1
    jmp pixelWrite
pixelSet1:
    ori t1, 2
    jmp pixelWrite
pixelSet2:
    ori t1, 4
    jmp pixelWrite
pixelSet3:
    ori t1, 8
pixelWrite:
    psam a0, a2 % 8
    stsm t1, t2 % 8
    ret

;--- clear pixel (x, p, r, l) ---
pixelClear:
    call pixelAddr
    psam a0, a2 % 8
    ldsm t1, t2 % 8
    ijmr t0
    jmp pixelClear0
    jmp pixelClear1
    jmp pixelClear2
    jmp pixelClear3
    andi t2, 0b1110
    jmp pixelWrite
pixelClear0:
    andi t1, 0b1110
    jmp pixelWrite
pixelClear1:
    andi t1, 0b1101
    jmp pixelWrite
pixelClear2:
    andi t1, 0b1011
    jmp pixelWrite
pixelClear3:
    andi t1, 0b0111
    jmp pixelWrite

;--- rnd = 5 * rnd + 3 mixed with the 1/16 s counter ---
random:
    mov t0, rnd
    add t0, t0
    add t0, t0
    add rnd, t0
    adi rnd, 3
    in t0, SR14
    add rnd, t0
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
strBreakout:
    ds "BREAKOUT"
strStart:
    ds "START"
strGameOver:
    ds "GAME OVER"
strScore:
    ds "PUNKTE "
strBall:
    ds "BALL  "
strLevel:
    ds "LEVEL "

    ;10 * line (a table at a 16-byte boundary)
    org 0x1E90
LINES:
    db 0, 10, 20, 30, 40, 50, 60

    ;guard: the assembler reports an error if the code reaches the framebuffer
    org (0x1800 + FB)
