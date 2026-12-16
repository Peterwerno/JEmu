    ;Snake
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Graphic mode, the whole screen (50 x 28 pixels) is the field, the snake
    ;is one pixel wide. It is steered relative to its head, like on the old
    ;two-key phones: SET = turn left, SELECT = turn right. Eat the blinking
    ;food to grow; the edge of the screen and the snake itself are deadly.
    ;The snake gets faster after 8 and 16 bites. MODE = exit.
    ;
    ;A pixel is given as character column x (0..9), pixel in it p (0..4),
    ;character row r (0..3) and line in it l (0..6) - no division needed.
    ;The framebuffer itself tells which pixels the snake covers. The body
    ;is a ring buffer of 128 positions (2 bytes: p:x, l:r) at RING.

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

        ;head
    ##define hx RB0
    ##define hp RB1
    ##define hr RB2
    ##define hl RB3
        ;0 right, 1 down, 2 left, 3 up
    ##define dir RB4
        ;steps the snake still grows
    ##define grow RB5
        ;ticks per step and ticks counted
    ##define delay RB6
    ##define ticks RB7

        ;pixel for the pixel routines
    ##define x RC0
    ##define p RC1
    ##define r RC2
    ##define l RC3
    ##define blink RC4
    ##define cnt RC5
        ;food eaten (BCD)
    ##define sL RC6
    ##define sH RC7

        ;ring buffer offsets of head and tail (bytes)
    ##define hoL RD0
    ##define hoH RD1
    ##define toL RD2
    ##define toH RD3
        ;food
    ##define fx RD4
    ##define fp RD5
    ##define fr RD6
    ##define fl RD7

    ;--- memory ---
    ##define FB 0x5CA
    ##define RING 0x700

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
    plai 3
    psai strSnake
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
    ldi sL, 0
    ldi sH, 0
    ldi delay, 5
    ldi grow, 4
    ldi dir, 0
    ldi hx, 2                   ;head in the middle of the left side
    ldi hp, 0
    ldi hr, 1
    ldi hl, 6
    ldi hoL, 0
    ldi hoH, 0
    ldi toL, 0
    ldi toH, 0
    mov x, hx
    mov p, hp
    mov r, hr
    mov l, hl
    call pixelSet
    call ringPut
    call newFood
    call refresh
    ldi t0, 12
    call delayT0
    outi SR7, 0
    in lastTick, SR14
    ldi ticks, 0


;=====================================================================
; main loop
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
    mov t1, t0                  ;ticks since the last look (a step takes 2 to 3)
    sub t1, lastTick
    mov lastTick, t0
    call random
    add ticks, t1
    cmp ticks, delay
    jc gameLoop
    sub ticks, delay

;--- turn ---
    in t0, SR7
    btjr t0, btnMode, gameExit  ;leave SR7 untouched for the firmware
    outi SR7, 0
    btjr t0, btnLeft, turnLeft
    btjr t0, btnRight, turnRight
    jmp move
gameExit:
    jmp exitGame
turnLeft:
    btjr t0, btnRight, move     ;both: no turn
    dec dir, dir % 8
    andi dir, 3
    jmp move
turnRight:
    inc dir, dir % 8
    andi dir, 3

;--- the new head position ---
move:
    mov x, hx
    mov p, hp
    mov r, hr
    mov l, hl
    ijmr dir
    jmp moveRight
    jmp moveDown
    jmp moveLeft
moveUp:
    cpi l, 0
    jnz moveUpLine
    cpi r, 0
    jz dead
    dec r, r % 8
    ldi l, 6
    jmp moved
moveUpLine:
    dec l, l % 8
    jmp moved
moveRight:
    inc p, p % 8
    cpi p, 5
    jnz moved
    ldi p, 0
    inc x, x % 8
    cpi x, 10
    jz dead
    jmp moved
moveDown:
    inc l, l % 8
    cpi l, 7
    jnz moved
    ldi l, 0
    inc r, r % 8
    cpi r, 4
    jz dead
    jmp moved
moveLeft:
    cpi p, 0
    jnz moveLeftPixel
    cpi x, 0
    jz dead
    dec x, x % 8
    ldi p, 4
    jmp moved
moveLeftPixel:
    dec p, p % 8
moved:
    mov hx, x
    mov hp, p
    mov hr, r
    mov hl, l

;--- food? ---
    cmp x, fx
    jnz notFood
    cmp p, fp
    jnz notFood
    cmp r, fr
    jnz notFood
    cmp l, fl
    jnz notFood
    outi SR15, beep
    incb sL, sH % 8
    cpi sH, 4                   ;at most ~120 segments (the ring holds 128)
    jnc $+4
    adi grow, 3
    ;faster: 5 ticks per step, from 8 eaten 4, from 16 eaten 3 (a step
    ;itself takes about 2.5 ticks)
    ldi delay, 5
    cpi sH, 0
    jz $+4
    ldi delay, 3
    cpi sH, 0
    jnz eatPut
    cpi sL, 8
    jc eatPut
    ldi delay, 4
eatPut:
    call pixelSet               ;the head where the food was
    call ringPut
    call newFood
    jmp step

notFood:
    ;the tail moves on first (the head may take its place)
    cpi grow, 0
    jz notFoodTail
    dec grow, grow % 8
    jmp notFoodHead
notFoodTail:
    call ringTail
notFoodHead:
    mov x, hx
    mov p, hp
    mov r, hr
    mov l, hl
    call pixelRead
    cpi t0, 0
    jnz dead                    ;bitten itself
    call pixelSet
    call ringPut

;--- blink the food, show ---
step:
    xori blink, 1
    mov x, fx
    mov p, fp
    mov r, fr
    mov l, fl
    cpi blink, 0
    jz stepFoodOff
    call pixelSet
    jmp stepShow
stepFoodOff:
    call pixelClear
stepShow:
    call refresh
    jmp gameLoop


;=====================================================================
; game over
;=====================================================================
dead:
    outi SR15, tremoloOn
    ldi t0, 12
    call delayT0
    outi SR15, tremoloOff
    ldi t0, 8
    call delayT0
    stlia clearScreen
    plai 0
    psai strGameOver
    call OS_PRINT-9
    plai 11
    psai strFood
    call OS_PRINT-7
    stl sH
    stl sL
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
; subroutines
;=====================================================================

;--- append the head (hx..hl) to the ring buffer ---
ringPut:
    adi hoL, 2                  ;next entry (wraps within 256 bytes)
    jnc $+4
    inc hoH, hoH % 8
    mov a0, hoL
    mov a1, hoH
    ldi a2, ((RING >> 8) & 0x0F)
    psam a0, a2 % 8
    stsm hx, hp % 8
    stsm hr, hl % 8
    ret

;--- remove the tail: clear its pixel, x..l = its position ---
ringTail:
    adi toL, 2
    jnc $+4
    inc toH, toH % 8
    mov a0, toL
    mov a1, toH
    ldi a2, ((RING >> 8) & 0x0F)
    psam a0, a2 % 8
    ldsm x, p % 8
    ldsm r, l % 8
    call pixelClear
    ret

;--- new food on a free pixel ---
newFood:
    call random                 ;x = 0..9
    mov fx, rnd
    cpi fx, 10
    jc $+4
    sbi fx, 6
    call random                 ;p = 0..4
    mov fp, rnd
    andi fp, 7
    cpi fp, 5
    jc $+4
    sbi fp, 3
    call random                 ;r = 0..3
    mov fr, rnd
    andi fr, 3
    call random                 ;l = 0..6
    mov fl, rnd
    andi fl, 7
    cpi fl, 7
    jnz $+4
    ldi fl, 3
    mov x, fx
    mov p, fp
    mov r, fr
    mov l, fl
    call pixelRead
    cpi t0, 0
    jnz newFood                 ;taken: try again
    call pixelSet
    ldi blink, 1
    ret

;--- a0..a2 = framebuffer byte, t0 = bit of pixel (x, p, r, l) ---
;rows 0, 1: line 8 * r + l, column x, bit p; rows 2, 3 (lower half, mirrored):
;line 30 - l (row 2) or 22 - l (row 3), column 9 - x, bit 4 - p
pixelAddr:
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
    mov t0, l                   ;- 10 per line
pixelAddrDownLine:
    cpi t0, 0
    jz pixelAddrDownCol
    sbi a0, 10
    jnc $+4
    dec a1, a2 % 8
    dec t0, t0 % 8
    jmp pixelAddrDownLine
pixelAddrDownCol:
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
    mov t0, l                   ;+ 10 per line
pixelAddrUpLine:
    cpi t0, 0
    jz pixelAddrUpCol
    adi a0, 10
    jnc $+4
    inc a1, a2 % 8
    dec t0, t0 % 8
    jmp pixelAddrUpLine
pixelAddrUpCol:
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
strSnake:
    ds "SNAKE"
strStart:
    ds "START"
strGameOver:
    ds "GAME OVER"
strFood:
    ds "FUTTER "

    ;guard: the assembler reports an error if the code reaches the framebuffer
    org (0x1800 + FB)
