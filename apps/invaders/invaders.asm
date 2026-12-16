    ;Space Invaders
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Text mode game on the 10x4 character screen.
    ;SET = left, SELECT = right, TRANSMIT = fire, MODE = exit.
    ;
    ;Screen positions: LCD address = row * 10 + column.
    ;Shots and bombs move in half rows (half 0 = upper, half 1 = lower part
    ;of a character cell).

    ;--- registers (bank 3) ---
    ##define t0 RA0
    ##define t1 RA1
        ;glyph of the current invader row (low/high nibble)
    ##define gL RA2
    ##define gH RA3
        ;LCD address computed by calcLA
    ##define laL RA4
    ##define laH RA5
    ##define lastTick RA6
    ##define t2 RA7

        ;invaders alive, upper row (bit = slot 0..3)
    ##define alive0 RB0
        ;invaders alive, lower row
    ##define alive1 RB1
        ;column of the formation (0..3)
    ##define formX RB2
        ;row of the upper invader row (0..2)
    ##define formY RB3
        ;0 = right, 1 = left
    ##define dir RB4
        ;frames between two invader steps
    ##define stepDelay RB5
    ##define stepCnt RB6
        ;reversals since the last descent
    ##define sweepCnt RB7

    ##define playerX RC0
    ##define shotX RC1
        ;15 = no shot
    ##define shotRow RC2
    ##define shotHalf RC3
    ##define bombX RC4
        ;15 = no bomb
    ##define bombRow RC5
    ##define bombHalf RC6
    ##define bombCnt RC7

        ;score / 10, BCD
    ##define scoreL RD0
    ##define scoreM RD1
    ##define scoreH RD2
    ##define lives RD3
    ##define wave RD4
    ##define rnd RD5
    ##define moveCool RD6
    ##define anim RD7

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

        ;reversals until the formation moves down
    ##define DESCEND 6

    ##define CHR_INV0A 0x9E
    ##define CHR_INV0B 0x5C
    ##define CHR_INV1A 0x96
    ##define CHR_INV1B 0x9A
    ##define CHR_CANNON 0xAD
    ##define CHR_SHOT_T 0x27
    ##define CHR_SHOT_B 0x2E
    ##define CHR_BOMB_T 0xE9
    ##define CHR_BOMB_B 0xED

    ;frames per half row of a bomb (1/16 s each); the shot moves every frame
    ##define BOMB_FRAMES 4
    ##define CHR_BOOM 0x2A
    ##define CHR_LIFE 0x98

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
    psai strSpace
    call OS_PRINT-5
    plai 11
    psai strInvaders
    call OS_PRINT-8
    plai 22
    stli CHR_INV0A
    stli ' '
    stli CHR_INV1A
    stli ' '
    stli CHR_INV0A
    stli ' '
    stli CHR_INV1A
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
    call waitStart
    in rnd, SR14                ;seed for the random generator


;=====================================================================
; new game / next wave
;=====================================================================
newGame:
    clrm scoreL, scoreH % 8
    ldi lives, 3
    ldi wave, 0

nextWave:
    inc wave, wave % 8
    cpi wave, 10
    jc nextWaveCapped
    ldi wave, 9
nextWaveCapped:
    ldi alive0, 15
    ldi alive1, 15
    ldi formX, 0
    ldi formY, 0
    ldi dir, 0
    ldi sweepCnt, 0
    ldi stepDelay, 10           ;10 - wave frames, at least 3
    sub stepDelay, wave
    cpi stepDelay, 3
    jnc nextWaveDelayOk
    ldi stepDelay, 3
nextWaveDelayOk:
    mov stepCnt, stepDelay
    ldi playerX, 4
    ldi anim, 0

    call showStatus
    ldi t0, 15
    call delayT0
    ldi t0, 9
    call delayT0

resumeGame:
    ldi shotRow, 15
    ldi bombRow, 15
    ldi bombCnt, BOMB_FRAMES
    ldi moveCool, 0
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
    cpi moveCool, 0
    jz inputMove
    dec moveCool, moveCool % 8
    jmp inputMoveDone
inputExit:
    jmp exitGame
inputMove:
    btjr t0, btnLeft, inputLeft
    btjr t1, btnLeft, inputLeft
    btjr t0, btnRight, inputRight
    btjr t1, btnRight, inputRight
    jmp inputMoveDone
inputLeft:
    cpi playerX, 0
    jz inputMoveDone
    dec playerX, playerX % 8
    ldi moveCool, 1
    jmp inputMoveDone
inputRight:
    cpi playerX, 9
    jz inputMoveDone
    inc playerX, playerX % 8
    ldi moveCool, 1
inputMoveDone:

;--- move the shot up by half a row ---
moveShot:
    cpi shotRow, 15
    jz moveShotDone
    cpi shotHalf, 0
    jz moveShotUp
    ldi shotHalf, 0
    jmp moveShotDone
moveShotUp:
    ldi shotHalf, 1
    dec shotRow, shotRow % 8    ;row 0 -> 15 = gone
moveShotDone:

;--- fire ---
fire:
    btjr t0, btnTransmit, fireShot
    btjr t1, btnTransmit, fireShot
    jmp fireDone
fireShot:
    cpi shotRow, 15
    jnz fireDone
    mov shotX, playerX
    ldi shotRow, 2
    ldi shotHalf, 1
fireDone:

;--- move the invaders ---
invStep:
    dec stepCnt, stepCnt % 8
    jnz invStepDone
    mov stepCnt, stepDelay
    xori anim, 1
    cpi dir, 0
    jnz invLeft
invRight:
    cpi formX, 3
    jz invReverse
    inc formX, formX % 8
    jmp invStepDone
invLeft:
    cpi formX, 0
    jz invReverse
    dec formX, formX % 8
    jmp invStepDone
invReverse:
    xori dir, 1
    inc sweepCnt, sweepCnt % 8
    cpi sweepCnt, DESCEND
    jnz invStepDone
    ldi sweepCnt, 0
    inc formY, formY % 8
    mov t0, formY               ;lowest row with invaders
    cpjr alive1, 0, +1
    inc t0, t0 % 8
    cpi t0, 3
    jc invStepDone
    jmp gameOver                ;the invaders have landed
invStepDone:

;--- did the shot hit an invader? ---
shotHit:
    cpi shotRow, 15
    jz shotDone
    mov t0, shotRow
    sub t0, formY
    jc shotDone                 ;above the formation
    cpi t0, 2
    jnc shotDone                ;below the formation
    mov t1, shotX
    sub t1, formX
    jc shotDone                 ;left of the formation
    cpi t1, 7
    jnc shotDone                ;right of the formation
    cpi t0, 0
    jnz shotHitRow1
shotHitRow0:
    ijmr t1
    jmp hit00
    jmp shotDone
    jmp hit01
    jmp shotDone
    jmp hit02
    jmp shotDone
    jmp hit03
shotHitRow1:
    ijmr t1
    jmp hit10
    jmp shotDone
    jmp hit11
    jmp shotDone
    jmp hit12
    jmp shotDone
    jmp hit13
hit00:
    btjr alive0, 0, +1
    jmp shotDone
    andi alive0, 0b1110
    jmp scored
hit01:
    btjr alive0, 1, +1
    jmp shotDone
    andi alive0, 0b1101
    jmp scored
hit02:
    btjr alive0, 2, +1
    jmp shotDone
    andi alive0, 0b1011
    jmp scored
hit03:
    btjr alive0, 3, +1
    jmp shotDone
    andi alive0, 0b0111
    jmp scored
hit10:
    btjr alive1, 0, +1
    jmp shotDone
    andi alive1, 0b1110
    jmp scored
hit11:
    btjr alive1, 1, +1
    jmp shotDone
    andi alive1, 0b1101
    jmp scored
hit12:
    btjr alive1, 2, +1
    jmp shotDone
    andi alive1, 0b1011
    jmp scored
hit13:
    btjr alive1, 3, +1
    jmp shotDone
    andi alive1, 0b0111
scored:
    ldi shotRow, 15
    incb scoreL, scoreH % 8
    outi SR15, beep
shotDone:

;--- wave cleared? ---
    cpi alive0, 0
    jnz waveRunning
    cpi alive1, 0
    jnz waveRunning
    jmp nextWave
waveRunning:

;--- bombs ---
bombs:
    dec bombCnt, bombCnt % 8
    jnz bombsDone
    ldi bombCnt, BOMB_FRAMES
    cpi bombRow, 15
    jz bombSpawn
    cpi bombHalf, 0
    jnz bombNextRow
    ldi bombHalf, 1
    jmp bombCheck
bombNextRow:
    ldi bombHalf, 0
    inc bombRow, bombRow % 8
    cpi bombRow, 4
    jc bombCheck
    ldi bombRow, 15
    jmp bombsDone
bombCheck:
    cpi bombRow, 3
    jnz bombsDone
    cmp bombX, playerX
    jnz bombsDone
    jmp playerHit

bombSpawn:
    mov t0, rnd                 ;rnd = 5 * rnd + 3
    add t0, t0
    add t0, t0
    add rnd, t0
    adi rnd, 3
    btjr rnd, 2, +1             ;drop a bomb only every second time
    jmp bombsDone
    mov t1, rnd
    andi t1, 3
    ijmr t1
    jmp bombSlot0
    jmp bombSlot1
    jmp bombSlot2
bombSlot3:
    ldi t2, 6
    btjr alive1, 3, bombLow
    btjr alive0, 3, bombHigh
    jmp bombsDone
bombSlot2:
    ldi t2, 4
    btjr alive1, 2, bombLow
    btjr alive0, 2, bombHigh
    jmp bombsDone
bombSlot1:
    ldi t2, 2
    btjr alive1, 1, bombLow
    btjr alive0, 1, bombHigh
    jmp bombsDone
bombSlot0:
    ldi t2, 0
    btjr alive1, 0, bombLow
    btjr alive0, 0, bombHigh
    jmp bombsDone
bombLow:
    mov bombRow, formY
    inc bombRow, bombRow % 8
    jmp bombSet
bombHigh:
    mov bombRow, formY
bombSet:
    inc bombRow, bombRow % 8    ;start below the invader
    mov bombX, formX
    add bombX, t2
    ldi bombHalf, 0
bombsDone:


;=====================================================================
; draw the frame
;=====================================================================
draw:
    stlia clearScreen

;--- upper invader row ---
    ldi gL, (CHR_INV0A & 0x0F)
    ldi gH, (CHR_INV0A >> 4)
    cpjr anim, 0, +2
    ldi gL, (CHR_INV0B & 0x0F)
    ldi gH, (CHR_INV0B >> 4)
    mov t0, formY
    mov t1, formX
    call calcLA
    plam laL, laH % 8
    btjr alive0, 0, +2
    stli ' '
    jmp $+4
    stlm gL, gH % 8
    stli ' '
    btjr alive0, 1, +2
    stli ' '
    jmp $+4
    stlm gL, gH % 8
    stli ' '
    btjr alive0, 2, +2
    stli ' '
    jmp $+4
    stlm gL, gH % 8
    stli ' '
    btjr alive0, 3, +2
    stli ' '
    jmp $+4
    stlm gL, gH % 8

;--- lower invader row ---
    ldi gL, (CHR_INV1A & 0x0F)
    ldi gH, (CHR_INV1A >> 4)
    cpjr anim, 0, +2
    ldi gL, (CHR_INV1B & 0x0F)
    ldi gH, (CHR_INV1B >> 4)
    mov t0, formY
    inc t0, t0 % 8
    mov t1, formX
    call calcLA
    plam laL, laH % 8
    btjr alive1, 0, +2
    stli ' '
    jmp $+4
    stlm gL, gH % 8
    stli ' '
    btjr alive1, 1, +2
    stli ' '
    jmp $+4
    stlm gL, gH % 8
    stli ' '
    btjr alive1, 2, +2
    stli ' '
    jmp $+4
    stlm gL, gH % 8
    stli ' '
    btjr alive1, 3, +2
    stli ' '
    jmp $+4
    stlm gL, gH % 8

;--- shot ---
    cpi shotRow, 15
    jz drawShotDone
    mov t0, shotRow
    mov t1, shotX
    call calcLA
    plam laL, laH % 8
    cpjr shotHalf, 0, +2
    stli CHR_SHOT_B
    jmp drawShotDone
    stli CHR_SHOT_T
drawShotDone:

;--- bomb ---
    cpi bombRow, 15
    jz drawBombDone
    mov t0, bombRow
    mov t1, bombX
    call calcLA
    plam laL, laH % 8
    cpjr bombHalf, 0, +2
    stli CHR_BOMB_B
    jmp drawBombDone
    stli CHR_BOMB_T
drawBombDone:

;--- cannon ---
    ldi t0, 3
    mov t1, playerX
    call calcLA
    plam laL, laH % 8
    stli CHR_CANNON

    stlia resetScanline         ;show the new frame
    jmp gameLoop


;=====================================================================
; the cannon was hit
;=====================================================================
playerHit:
    plai 30                     ;clear the cannon row (the cannon may just have moved)
    stli ' '
    stli ' '
    stli ' '
    stli ' '
    stli ' '
    stli ' '
    stli ' '
    stli ' '
    stli ' '
    stli ' '
    ldi t0, 3
    mov t1, playerX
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

;screen with wave, score and lives
showStatus:
    stlia clearScreen
    plai 2
    psai strWave
    call OS_PRINT-5
    stl wave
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
; texts
;=====================================================================
strSpace:
    ds "SPACE"
strInvaders:
    ds "INVADERS"
strStart:
    ds "START"
strWave:
    ds "WAVE "
strScore:
    ds "SCORE "
strGameOver:
    ds "GAME OVER"
