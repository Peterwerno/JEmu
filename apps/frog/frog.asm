    ;Froschsprung
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Text mode. Bring the frog from the bottom row over the road (row 2,
    ;cars drive to the right) and the river (row 1, logs drift to the left -
    ;the frog must stand on a log and drifts with it) into one of the five
    ;holes in the hedge (row 0, columns 1, 3, 5, 7, 9). When all five holes
    ;are filled, the next level starts with more cars and faster lanes.
    ;SET = left, SELECT = right, TRANSMIT = jump forward, MODE = exit.
    ;
    ;The lanes are patterns of 16 cells; the screen shows 10 of them from an
    ;offset that moves on (the first 10 cells are repeated after the 16, so
    ;the 10 cells from any offset are in one piece and can be printed with
    ;stls). Road and river use pattern set "pat" (0..2), chosen by the level.

    ;--- registers (bank 3) ---
    ##define t0 RA0
    ##define t1 RA1
    ##define t2 RA2
    ##define lastTick RA3
        ;LCD address computed by calcLA
    ##define laL RA4
    ##define laH RA5
        ;a lane cell read with ldsm (low/high nibble)
    ##define cL RA6
    ##define cH RA7

        ;data address for psam (3 nibbles)
    ##define a0 RB0
    ##define a1 RB1
    ##define a2 RB2
        ;frog column (0..9) and row (0..3)
    ##define fx RB3
    ##define fy RB4
    ##define moveCool RB5
        ;filled holes: homesA bit 0..3 = columns 1, 3, 5, 7; homesB bit 0 = column 9
    ##define homesA RB6
    ##define homesB RB7

    ##define roadOff RC0
    ##define riverOff RC1
        ;frames until the lanes move on
    ##define roadCnt RC2
    ##define riverCnt RC3
    ##define roadDelay RC4
    ##define riverDelay RC5
        ;pattern set 0..2
    ##define pat RC6
    ##define rnd RC7

        ;score / 10, BCD
    ##define scoreL RD0
    ##define scoreM RD1
    ##define scoreH RD2
    ##define lives RD3
    ##define level RD4

    ;--- constants ---
    ##define clearScreen 0x7D
    ##define resetScanline 0x7F
    ##define autoRedraw 0x78
    ##define enableAutoRedraw 0x7EF
        ;print n chars from SA: call OS_PRINT-n
    ##define OS_PRINT 0xBD0

    ##define tremoloOn 0b0100
    ##define tremoloOff 0b0010
    ##define beep 0b0001

    ##define btnLeft 0
    ##define btnRight 1
    ##define btnTransmit 2
    ##define btnMode 3

    ##define CHR_FROG 0x9C
    ##define CHR_HEDGE 0xFF
    ##define CHR_BOOM 0x2A
    ##define CHR_LIFE 0x98
    ##define CHR_CAR1 0xF2
    ##define CHR_CAR2 0xF3
    ##define CHR_LOG 0xF1
    ##define CHR_WATER 0x2D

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
; title screen
;=====================================================================
start:
    lcrb B3
    stlia autoRedraw            ;disable auto redraw, we redraw ourselves

title:
    stlia clearScreen
    plai 2
    psai strFrosch
    call OS_PRINT-6
    plai 12
    psai strSprung
    call OS_PRINT-6
    plai 21
    stli CHR_CAR1
    stli CHR_CAR2
    stli ' '
    stli CHR_FROG
    stli ' '
    stli CHR_LOG
    stli CHR_LOG
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
    call waitStart
    in rnd, SR14                ;seed for the random generator


;=====================================================================
; new game / next level
;=====================================================================
newGame:
    clrm scoreL, scoreH % 8
    ldi lives, 3
    ldi level, 0

nextLevel:
    inc level, level % 8
    cpi level, 10
    jc nextLevelCapped
    ldi level, 9
nextLevelCapped:
    ldi homesA, 0
    ldi homesB, 0
    ;pattern set: level 1 -> 0, 2..3 -> 1, 4.. -> 2
    ldi pat, 0
    cpi level, 2
    jc nextLevelPat
    ldi pat, 1
    cpi level, 4
    jc nextLevelPat
    ldi pat, 2
nextLevelPat:
    ;road: 7 - level frames per step, at least 2; river: 9 - level, at least 3
    ldi roadDelay, 7
    sub roadDelay, level
    jc nextLevelRoadMin
    cpi roadDelay, 2
    jnc nextLevelRoadOk
nextLevelRoadMin:
    ldi roadDelay, 2
nextLevelRoadOk:
    ldi riverDelay, 9
    sub riverDelay, level
    cpi riverDelay, 3
    jnc nextLevelRiverOk
    ldi riverDelay, 3
nextLevelRiverOk:
    call random
    mov roadOff, rnd
    call random
    mov riverOff, rnd

    call showStatus
    ldi t0, 15
    call delayT0
    ldi t0, 9
    call delayT0

resumeGame:
    ldi fx, 4
    ldi fy, 3
    ldi moveCool, 0
    mov roadCnt, roadDelay
    mov riverCnt, riverDelay
    outi SR7, 0
    in lastTick, SR14


;=====================================================================
; main loop, one frame every 1/16 s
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

;--- input ---
input:
    in t0, SR7                  ;buttons pressed since the last frame
    btjr t0, btnMode, inputExit ;leave SR7 untouched for the firmware
    outi SR7, 0
    in t1, SR8                  ;buttons held
    btjr t0, btnTransmit, inputJump
    cpi moveCool, 0
    jz inputMove
    dec moveCool, moveCool % 8
    jmp inputDone
inputExit:
    jmp exitGame
inputMove:
    btjr t0, btnLeft, inputLeft
    btjr t1, btnLeft, inputLeft
    btjr t0, btnRight, inputRight
    btjr t1, btnRight, inputRight
    jmp inputDone
inputLeft:
    cpi fx, 0
    jz inputDone
    dec fx, fx % 8
    ldi moveCool, 2
    jmp inputDone
inputRight:
    cpi fx, 9
    jz inputDone
    inc fx, fx % 8
    ldi moveCool, 2
    jmp inputDone
inputJump:
    dec fy, fy % 8
    cpi fy, 0
    jnz inputDone
    jmp reachHedge
inputDone:

;--- move the lanes ---
road:
    dec roadCnt, roadCnt % 8
    jnz roadDone
    mov roadCnt, roadDelay
    dec roadOff, roadOff % 8    ;cars move right (15 after 0)
roadDone:
river:
    dec riverCnt, riverCnt % 8
    jnz riverDone
    mov riverCnt, riverDelay
    inc riverOff, riverOff % 8  ;logs drift left (0 after 15)
    cpi fy, 1
    jnz riverDone
    cpi fx, 0                   ;the frog drifts with its log
    jz frogLost                 ;... out of the screen
    dec fx, fx % 8
riverDone:

;--- is the frog safe? ---
check:
    cpi fy, 2
    jnz checkRiver
    call roadSA
    call addFx
    psam a0, a2 % 8
    ldsm cL, cH % 8
    cpi cH, 2                   ;only a space (0x20) is safe on the road
    jnz frogLost
    cpi cL, 0
    jnz frogLost
    jmp checkDone
checkRiver:
    cpi fy, 1
    jnz checkDone
    call riverSA
    call addFx
    psam a0, a2 % 8
    ldsm cL, cH % 8
    cpi cH, 0xF                 ;only a log (0xF1) is safe on the river
    jnz frogLost
checkDone:
    call draw
    jmp gameLoop


;=====================================================================
; the frog jumped into the hedge row
;=====================================================================
reachHedge:
    ijmr fx
    jmp frogLost                ;column 0: hedge
    jmp home0
    jmp frogLost
    jmp home1
    jmp frogLost
    jmp home2
    jmp frogLost
    jmp home3
    jmp frogLost
home4:
    btjr homesB, 0, homeTaken   ;already taken
    ori homesB, 1
    jmp homeReached
home0:
    btjr homesA, 0, homeTaken
    ori homesA, 0b0001
    jmp homeReached
home1:
    btjr homesA, 1, homeTaken
    ori homesA, 0b0010
    jmp homeReached
home2:
    btjr homesA, 2, homeTaken
    ori homesA, 0b0100
    jmp homeReached
home3:
    btjr homesA, 3, homeTaken
    ori homesA, 0b1000
    jmp homeReached
homeTaken:
    jmp frogLost
homeReached:
    ldi fy, 15                  ;no frog on the screen, it sits in its hole
    call draw
    outi SR15, beep
    incb scoreL, scoreH % 8
    ldi t0, 6
    call delayT0
    cpi homesA, 15
    jnz homeNext
    cpi homesB, 1
    jnz homeNext
    ;all holes filled: bonus of 5 for the level
    ldi t2, 5
homeBonus:
    incb scoreL, scoreH % 8
    dec t2, t2 % 8
    jnz homeBonus
    outi SR15, tremoloOn
    ldi t0, 8
    call delayT0
    outi SR15, tremoloOff
    jmp nextLevel
homeNext:
    ldi fx, 4
    ldi fy, 3
    ldi moveCool, 0
    outi SR7, 0
    jmp gameLoop


;=====================================================================
; the frog was run over, fell into the water or into the hedge
;=====================================================================
frogLost:
    cpi fy, 0
    jnz frogLostDraw
    ldi fy, 15                  ;hedge row: draw the hedge, then the splat
frogLostDraw:
    call draw
    ldi t0, 0
    mov t1, fx
    cpi fy, 15
    jz frogLostBoom
    mov t0, fy
frogLostBoom:
    call calcLA
    plam laL, laH % 8
    stli CHR_BOOM
    stlia resetScanline
    outi SR15, tremoloOn
    ldi t0, 12
    call delayT0
    outi SR15, tremoloOff
    dec lives, lives % 8
    jz gameOver
    call showStatus
    ldi t0, 15
    call delayT0
    jmp resumeGame


;=====================================================================
; game over
;=====================================================================
gameOver:
    outi SR15, tremoloOn
    stlia clearScreen
    plai 0
    psai strGameOver
    call OS_PRINT-9
    call printScore
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
    ldi t0, 15
    call delayT0
    outi SR15, tremoloOff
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

;draws the screen; the frog at (fy, fx) unless fy = 15
draw:
;--- hedge with the holes ---
    plai 0
    stli CHR_HEDGE
    btjr homesA, 0, +2
    stli ' '
    jmp $+4
    stli CHR_FROG
    stli CHR_HEDGE
    btjr homesA, 1, +2
    stli ' '
    jmp $+4
    stli CHR_FROG
    stli CHR_HEDGE
    btjr homesA, 2, +2
    stli ' '
    jmp $+4
    stli CHR_FROG
    stli CHR_HEDGE
    btjr homesA, 3, +2
    stli ' '
    jmp $+4
    stli CHR_FROG
    stli CHR_HEDGE
    btjr homesB, 0, +2
    stli ' '
    jmp $+4
    stli CHR_FROG
;--- river and road: 10 cells from the lane offset ---
    call riverSA
    psam a0, a2 % 8
    stls
    stls
    stls
    stls
    stls
    stls
    stls
    stls
    stls
    stls
    call roadSA
    psam a0, a2 % 8
    stls
    stls
    stls
    stls
    stls
    stls
    stls
    stls
    stls
    stls
;--- bank ---
    psai strBlank
    stls
    stls
    stls
    stls
    stls
    stls
    stls
    stls
    stls
    stls
;--- frog ---
    cpi fy, 15
    jz drawDone
    mov t0, fy
    mov t1, fx
    call calcLA
    plam laL, laH % 8
    stli CHR_FROG
drawDone:
    stlia resetScanline         ;show the new frame
    ret

;a0..a2 = address of the road pattern (set pat) + roadOff
roadSA:
    mov t2, roadOff
    cpi pat, 1
    jz roadSA1
    jc roadSA0
    ldi a0, (ROAD2 & 0x0F)
    ldi a1, ((ROAD2 >> 4) & 0x0F)
    ldi a2, ((ROAD2 >> 8) & 0x0F)
    jmp addT2
roadSA1:
    ldi a0, (ROAD1 & 0x0F)
    ldi a1, ((ROAD1 >> 4) & 0x0F)
    ldi a2, ((ROAD1 >> 8) & 0x0F)
    jmp addT2
roadSA0:
    ldi a0, (ROAD0 & 0x0F)
    ldi a1, ((ROAD0 >> 4) & 0x0F)
    ldi a2, ((ROAD0 >> 8) & 0x0F)
    jmp addT2

;a0..a2 = address of the river pattern (set pat) + riverOff
riverSA:
    mov t2, riverOff
    cpi pat, 1
    jz riverSA1
    jc riverSA0
    ldi a0, (RIVER2 & 0x0F)
    ldi a1, ((RIVER2 >> 4) & 0x0F)
    ldi a2, ((RIVER2 >> 8) & 0x0F)
    jmp addT2
riverSA1:
    ldi a0, (RIVER1 & 0x0F)
    ldi a1, ((RIVER1 >> 4) & 0x0F)
    ldi a2, ((RIVER1 >> 8) & 0x0F)
    jmp addT2
riverSA0:
    ldi a0, (RIVER0 & 0x0F)
    ldi a1, ((RIVER0 >> 4) & 0x0F)
    ldi a2, ((RIVER0 >> 8) & 0x0F)

;a0..a2 += t2 (0..15)
addT2:
    add a0, t2
    jnc addT2Done
    adi a1, 1
    jnc addT2Done
    adi a2, 1
addT2Done:
    ret

;a0..a2 += fx
addFx:
    mov t2, fx
    jmp addT2

;LCD address laL/laH = t0 * 10 + t1 (row t0 0..3, column t1)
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

;rnd = 5 * rnd + 3 (4 bit)
random:
    mov t0, rnd
    add t0, t0
    add t0, t0
    add rnd, t0
    adi rnd, 3
    ret

;screen with level, score and lives
showStatus:
    stlia clearScreen
    plai 1
    psai strLevel
    call OS_PRINT-6
    stl level
    call printScore
    plai 23
    mov t0, lives
showStatusLives:
    cpi t0, 0
    jz showStatusDone
    stli CHR_LIFE
    dec t0, t0 % 8
    jmp showStatusLives
showStatusDone:
    stlia resetScanline
    ret

;"SCORE nnnn" in the second row
printScore:
    plai 10
    psai strScore
    call OS_PRINT-6
    stl scoreH
    stl scoreM
    stl scoreL
    stli '0'
    ret

;wait t0 ticks of 1/16 s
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

;wait for SELECT (returns) or MODE (leaves the game)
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
; texts and lanes
;=====================================================================
strFrosch:
    ds "FROSCH"
strSprung:
    ds "SPRUNG"
strStart:
    ds "START"
strLevel:
    ds "LEVEL "
strScore:
    ds "SCORE "
strGameOver:
    ds "GAME OVER"
strBlank:
    ds "          "

    ;lanes: 16 cells + the first 10 again
    ;road: 0x20 = free, 0xF2 0xF3 = car
ROAD0:
    db 0x20, 0x20, 0xF2, 0xF3, 0x20, 0x20, 0x20, 0x20, 0x20, 0xF2, 0xF3, 0x20, 0x20, 0x20, 0x20, 0x20
    db 0x20, 0x20, 0xF2, 0xF3, 0x20, 0x20, 0x20, 0x20, 0x20, 0xF2
ROAD1:
    db 0x20, 0xF2, 0xF3, 0x20, 0x20, 0x20, 0xF2, 0xF3, 0x20, 0x20, 0x20, 0x20, 0xF2, 0xF3, 0x20, 0x20
    db 0x20, 0xF2, 0xF3, 0x20, 0x20, 0x20, 0xF2, 0xF3, 0x20, 0x20
ROAD2:
    db 0xF2, 0xF3, 0x20, 0x20, 0xF2, 0xF3, 0x20, 0x20, 0x20, 0xF2, 0xF3, 0x20, 0x20, 0xF2, 0xF3, 0x20
    db 0xF2, 0xF3, 0x20, 0x20, 0xF2, 0xF3, 0x20, 0x20, 0x20, 0xF2
    ;river: 0xF1 = log, 0x2D = water
RIVER0:
    db 0xF1, 0xF1, 0xF1, 0xF1, 0xF1, 0x2D, 0x2D, 0xF1, 0xF1, 0xF1, 0xF1, 0x2D, 0x2D, 0xF1, 0xF1, 0xF1
    db 0xF1, 0xF1, 0xF1, 0xF1, 0xF1, 0x2D, 0x2D, 0xF1, 0xF1, 0xF1
RIVER1:
    db 0xF1, 0xF1, 0xF1, 0xF1, 0x2D, 0x2D, 0x2D, 0xF1, 0xF1, 0xF1, 0x2D, 0x2D, 0x2D, 0xF1, 0xF1, 0x2D
    db 0xF1, 0xF1, 0xF1, 0xF1, 0x2D, 0x2D, 0x2D, 0xF1, 0xF1, 0xF1
RIVER2:
    db 0xF1, 0xF1, 0xF1, 0x2D, 0x2D, 0x2D, 0x2D, 0xF1, 0xF1, 0x2D, 0x2D, 0x2D, 0x2D, 0xF1, 0xF1, 0x2D
    db 0xF1, 0xF1, 0xF1, 0x2D, 0x2D, 0x2D, 0x2D, 0xF1, 0xF1, 0x2D
