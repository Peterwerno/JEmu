    ;Kniffel
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Text mode. Five dice, up to three rolls per round, then the roll is
    ;entered in one of the 13 categories; after 13 rounds the game is over.
    ;
    ;   >3 5 5 1 6     the dice, ">" = cursor
    ;      ^ ^         held dice
    ;    DREIER        the category shown (">" when the cursor is here)
    ;   W2 +06 123     roll, points of the category for these dice, total
    ;
    ;SET = cursor to the next die / to the category, SELECT = hold the die
    ;(or: next free category), TRANSMIT = roll the dice that are not held
    ;(or: enter the category). After the third roll the cursor stays on the
    ;category and SET also shows the next one. MODE = exit.
    ;Categories: ones .. sixes (sum of these), three / four of a kind (sum of
    ;all dice), full house 25, small straight (4) 30, large straight (5) 40,
    ;Kniffel (5 of a kind) 50, chance (sum). Bonus 35 for 63 or more in the
    ;upper section.

    ;--- registers (bank 3) ---
    ##define t0 RA0
    ##define t1 RA1
    ##define t2 RA2
    ##define t3 RA3
    ##define a0 RA4
    ##define a1 RA5
    ##define a2 RA6
    ##define rnd RA7

        ;a byte from memory: low and high nibble
    ##define lo RB0
    ##define hi RB1
        ;0..4 dice, 5 category
    ##define cur RB2
    ##define rolls RB3
        ;category 0..12 and its points for the dice (BCD)
    ##define cat RB4
    ##define sc0 RB5
    ##define sc1 RB6
        ;categories entered (sc0 .. rounds also make a 3-digit BCD number)
    ##define rounds RB7

        ;total (BCD)
    ##define tot0 RC0
    ##define tot1 RC1
    ##define tot2 RC2
        ;upper section (binary)
    ##define upL RC3
    ##define upH RC4
        ;the dice: most of one kind, bit 0 = a triple, bit 1 = a pair, longest run
    ##define maxC RC5
    ##define flags RC6
    ##define run RC7

        ;sum of the dice (BCD)
    ##define sum0 RD0
    ##define sum1 RD1
    ##define i RD2
    ##define crun RD3
    ##define v RD4
        ;random number: rndH:rnd (8 bits)
    ##define rndH RD5

    ;--- memory ---
        ;5 bytes: value (low nibble), held (high nibble)
    ##define DICE 0x700
        ;count of each face: COUNT + 1 .. COUNT + 6
    ##define COUNT 0x710
        ;13 bytes: 1 = category entered
    ##define BOOK 0x720

    ##define clearScreen 0x7D
    ##define resetScanline 0x7F
    ##define autoRedraw 0x78
    ##define enableAutoRedraw 0x7EF
    ##define OS_PRINT 0xBD0

    ##define beep 0b0001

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
title:
    stlia clearScreen
    plai 1
    psai strKniffel
    call OS_PRINT-7
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
titleWait:
    call waitKey
    btjr t0, btnSelect, +1
    jmp titleWait
    in rnd, SR14


;=====================================================================
; new game
;=====================================================================
newGame:
    ldi tot0, 0
    ldi tot1, 0
    ldi tot2, 0
    ldi upL, 0
    ldi upH, 0
    ldi rounds, 0
    ldi cat, 0
    psai BOOK                   ;no category entered
    ldi lo, 0
    ldi hi, 0
    ldi t0, 13
newGameBook:
    stsm lo, hi % 8
    dec t0, t0 % 8
    jnz newGameBook


;=====================================================================
; a round: up to three rolls, then a category
;=====================================================================
round:
    psai DICE                   ;no die held
    ldi lo, 1
    ldi hi, 0
    ldi t0, 5
roundDice:
    stsm lo, hi % 8
    dec t0, t0 % 8
    jnz roundDice
    ldi rolls, 0

roll:
    inc rolls, rolls % 8
    ;roll the dice that are not held, shown a few times
    ldi t3, 6
rollAnim:
    call rollFree
    call draw
    ldi t0, 1
    call delayT0
    dec t3, t3 % 8
    jnz rollAnim
    outi SR15, beep
    call stats
    ldi cur, 0
    cpi rolls, 3
    jnz $+4
    ldi cur, 5
    call bookedCat              ;the category shown must be free
    cpi t0, 0
    jz show
    call nextCat

show:
    call calcScore
    call draw
input:
    call waitKey
    btjr t0, btnSet, keySet
    btjr t0, btnSelect, keySelect
    btjr t0, btnTransmit, keyTransmit
    jmp input

keySet:
    cpi rolls, 3                ;no more rolls: the next category
    jz keyNextCat
    inc cur, cur % 8
    cpi cur, 6
    jnz show
    ldi cur, 0
    jmp show

keySelect:
    cpi cur, 5
    jz keyNextCat
    ;hold / release the die under the cursor
    mov a0, cur
    ldi a1, ((DICE >> 4) & 0x0F)
    ldi a2, ((DICE >> 8) & 0x0F)
    psam a0, a2 % 8
    ldsm lo, hi % 8
    xori hi, 1
    psam a0, a2 % 8
    stsm lo, hi % 8
    jmp show
keyNextCat:
    call nextCat
    jmp show

keyTransmit:
    cpi cur, 5
    jz enter
    cpi rolls, 3
    jz input
    jmp roll

;--- enter the category: total, upper section, the next round ---
enter:
    mov a0, cat
    ldi a1, ((BOOK >> 4) & 0x0F)
    ldi a2, ((BOOK >> 8) & 0x0F)
    psam a0, a2 % 8
    ldi lo, 1
    ldi hi, 0
    stsm lo, hi % 8
    mov t0, sc1                 ;total + points (tens, then ones)
enterTens:
    cpi t0, 0
    jz enterOnes
    incb tot1, tot2 % 8
    cpi cat, 6                  ;upper section: + 10 (binary)
    jnc enterTensNext
    adi upL, 10
    jnc $+4
    inc upH, upH % 8
enterTensNext:
    dec t0, t0 % 8
    jmp enterTens
enterOnes:
    mov t0, sc0
enterOnesLoop:
    cpi t0, 0
    jz enterDone
    incb tot0, tot2 % 8
    cpi cat, 6
    jnc enterOnesNext
    inc upL, upH % 8
enterOnesNext:
    dec t0, t0 % 8
    jmp enterOnesLoop
enterDone:
    outi SR15, beep
    inc rounds, rounds % 8
    cpi rounds, 13
    jz gameOver
    call nextCat
    jmp round


;=====================================================================
; end: bonus, upper section, total
;=====================================================================
gameOver:
    ldi t2, 0                   ;bonus 35 for 63 or more above
    cpi upH, 4
    jnc gameOverBonus
    cpi upH, 3
    jnz gameOverShow
    cpi upL, 15
    jnz gameOverShow
gameOverBonus:
    ldi t2, 1
    incb tot1, tot2 % 8
    incb tot1, tot2 % 8
    incb tot1, tot2 % 8
    ldi t0, 5
gameOverBonus5:
    incb tot0, tot2 % 8
    dec t0, t0 % 8
    jnz gameOverBonus5
gameOverShow:
    ;the upper section as a decimal number (in sc0, sc1, rounds)
    ldi sc0, 0
    ldi sc1, 0
    ldi rounds, 0
gameOverUp:
    cpi upL, 0
    jnz $+6
    cpi upH, 0
    jz gameOverText
    dec upL, upH % 8
    incb sc0, rounds % 8
    jmp gameOverUp
gameOverText:
    stlia clearScreen
    plai 0
    psai strUpper
    call OS_PRINT-7
    stl rounds
    stl sc1
    stl sc0
    psai strBonus               ;"BONUS   35" or "BONUS    0"
    call OS_PRINT-8
    cpi t2, 0
    jz gameOverNoBonus
    stli '3'
    stli '5'
    jmp gameOverTotal
gameOverNoBonus:
    stli ' '
    stli '0'
gameOverTotal:
    psai strTotal
    call OS_PRINT-7
    stl tot2
    stl tot1
    stl tot0
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
    outi SR15, beep
gameOverWait:
    call waitKey
    btjr t0, btnSelect, +1
    jmp gameOverWait
    jmp newGame


;=====================================================================
; leave the game (MODE)
;=====================================================================
exitGame:
    call enableAutoRedraw
    jmp 0x243


;=====================================================================
; the dice
;=====================================================================

;--- new values for the dice that are not held ---
rollFree:
    ldi i, 0
rollFreeDie:
    mov a0, i
    ldi a1, ((DICE >> 4) & 0x0F)
    ldi a2, ((DICE >> 8) & 0x0F)
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi hi, 0
    jnz rollFreeNext
rollFreeValue:
    call random                 ;the high nibble 0..11 gives 1..6
    mov lo, rndH
    cpi lo, 12
    jnc rollFreeValue
    cpi lo, 6
    jc $+4
    sbi lo, 6
    inc lo, lo % 8
    psam a0, a2 % 8
    stsm lo, hi % 8
rollFreeNext:
    inc i, i % 8
    cpi i, 5
    jnz rollFreeDie
    ret

;--- count the faces: sum, maxC, flags (triple, pair), run (straight) ---
stats:
    psai COUNT
    ldi lo, 0
    ldi hi, 0
    ldi t0, 7
statsClear:
    stsm lo, hi % 8
    dec t0, t0 % 8
    jnz statsClear
    ldi sum0, 0
    ldi sum1, 0
    ldi i, 0
statsDie:
    mov a0, i                   ;the value
    ldi a1, ((DICE >> 4) & 0x0F)
    ldi a2, ((DICE >> 8) & 0x0F)
    psam a0, a2 % 8
    ldsm lo, hi % 8
    mov v, lo
statsSum:
    incb sum0, sum1 % 8
    dec lo, lo % 8
    jnz statsSum
    mov a0, v                   ;count it
    ldi a1, ((COUNT >> 4) & 0x0F)
    psam a0, a2 % 8
    ldsm lo, hi % 8
    inc lo, lo % 8
    psam a0, a2 % 8
    stsm lo, hi % 8
    inc i, i % 8
    cpi i, 5
    jnz statsDie
    ;look at the counts of the faces 1..6
    ldi maxC, 0
    ldi flags, 0
    ldi run, 0
    ldi crun, 0
    psai (COUNT + 1)
    ldi i, 6
statsFace:
    ldsm lo, hi % 8
    cmp maxC, lo
    jnc $+4
    mov maxC, lo
    cpi lo, 3
    jnz $+4
    ori flags, 1
    cpi lo, 2
    jnz $+4
    ori flags, 2
    cpi lo, 0                   ;a run of faces that are there
    jnz statsRun
    ldi crun, 0
    jmp statsNext
statsRun:
    inc crun, crun % 8
    cmp run, crun
    jnc statsNext
    mov run, crun
statsNext:
    dec i, i % 8
    jnz statsFace
    ret

;--- sc1 sc0 = points of category cat for the dice (BCD) ---
calcScore:
    ldi sc0, 0
    ldi sc1, 0
    ijmr cat
    jmp calcUpper               ;0 ones
    jmp calcUpper
    jmp calcUpper
    jmp calcUpper
    jmp calcUpper
    jmp calcUpper               ;5 sixes
    jmp calcThree               ;6
    jmp calcFour                ;7
    jmp calcFull                ;8
    jmp calcSmall               ;9
    jmp calcLarge               ;10
    jmp calcKniffel             ;11
    jmp calcSum                 ;12 chance
calcUpper:
    mov a0, cat                 ;face cat + 1, count times
    inc a0, a0 % 8
    ldi a1, ((COUNT >> 4) & 0x0F)
    ldi a2, ((COUNT >> 8) & 0x0F)
    psam a0, a2 % 8
    ldsm lo, hi % 8
calcUpperDie:
    cpi lo, 0
    jz calcDone
    mov t0, a0
calcUpperFace:
    incb sc0, sc1 % 8
    dec t0, t0 % 8
    jnz calcUpperFace
    dec lo, lo % 8
    jmp calcUpperDie
calcThree:
    cpi maxC, 3
    jc calcDone
    jmp calcSum
calcFour:
    cpi maxC, 4
    jc calcDone
calcSum:
    mov sc0, sum0
    mov sc1, sum1
    ret
calcFull:
    cpi flags, 3
    jnz calcDone
    ldi sc1, 2
    ldi sc0, 5
    ret
calcSmall:
    cpi run, 4
    jc calcDone
    ldi sc1, 3
    ret
calcLarge:
    cpi run, 5
    jc calcDone
    ldi sc1, 4
    ret
calcKniffel:
    cpi maxC, 5
    jnz calcDone
    ldi sc1, 5
calcDone:
    ret

;--- the next category that is not entered yet ---
nextCat:
    inc cat, cat % 8
    cpi cat, 13
    jnz $+4
    ldi cat, 0
    call bookedCat
    cpi t0, 0
    jnz nextCat
    ret

;--- t0 = 1 if category cat is entered ---
bookedCat:
    mov a0, cat
    ldi a1, ((BOOK >> 4) & 0x0F)
    ldi a2, ((BOOK >> 8) & 0x0F)
    psam a0, a2 % 8
    ldsm t0, t1 % 8
    ret


;=====================================================================
; the display
;=====================================================================
draw:
    ;row 0: cursor and dice
    plai 0
    ldi i, 0
    ldi a0, (DICE & 0x0F)
    ldi a1, ((DICE >> 4) & 0x0F)
    ldi a2, ((DICE >> 8) & 0x0F)
drawDice:
    cmp i, cur
    jnz drawDiceSpace
    stli '>'
    jmp drawDiceValue
drawDiceSpace:
    stli ' '
drawDiceValue:
    psam a0, a2 % 8
    ldsm lo, hi % 8
    stl lo
    inc a0, a2 % 8
    inc i, i % 8
    cpi i, 5
    jnz drawDice
    ;row 1: "^" below the held dice
    ldi i, 0
    ldi a0, (DICE & 0x0F)
    ldi a1, ((DICE >> 4) & 0x0F)
drawHeld:
    stli ' '
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi hi, 0
    jz drawHeldNot
    stli '^'
    jmp drawHeldNext
drawHeldNot:
    stli ' '
drawHeldNext:
    inc a0, a2 % 8
    inc i, i % 8
    cpi i, 5
    jnz drawHeld
    ;row 2: cursor and category
    cpi cur, 5
    jnz drawCatSpace
    stli '>'
    jmp drawCatName
drawCatSpace:
    stli ' '
drawCatName:
    ldi a0, (NAMES & 0x0F)      ;NAMES + 9 * cat
    ldi a1, ((NAMES >> 4) & 0x0F)
    ldi a2, ((NAMES >> 8) & 0x0F)
    mov t0, cat
drawCatAddr:
    cpi t0, 0
    jz drawCatPrint
    adi a0, 9
    jnc $+4
    inc a1, a2 % 8
    dec t0, t0 % 8
    jmp drawCatAddr
drawCatPrint:
    psam a0, a2 % 8
    call OS_PRINT-9
    ;row 3: "W2 +25 123"
    stli 'W'
    stl rolls
    stli ' '
    stli '+'
    cpi sc1, 0
    jnz drawScoreTens
    stli ' '
    jmp drawScoreOnes
drawScoreTens:
    stl sc1
drawScoreOnes:
    stl sc0
    stli ' '
    stl tot2
    stl tot1
    stl tot0
    stlia resetScanline
    ret


;=====================================================================
; waiting (only from the top level: the clock block needs two stack levels)
;=====================================================================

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
    lcrb B3
    larb B1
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

;--- rndH:rnd = 13 * rndH:rnd + 91 (mod 256): the high nibble is random enough
;    for five dice in a row (a 4-bit generator gave a Kniffel in 1 of 7 rolls);
;    waitKey calls it all the time, so the moment of a button press decides ---
random:
    mov t1, rnd                 ;t2:t1 = 4 x
    mov t2, rndH
    call randomDouble
    call randomDouble
    call randomAdd              ;x = 5 x
    call randomDouble           ;8 x (of the old x)
    call randomAdd              ;x = 13 x
    adi rndH, 5                 ;+ 0x5B
    adi rnd, 11
    jnc $+4
    inc rndH, rndH % 8
    ret
randomDouble:
    add t2, t2
    add t1, t1
    jnc $+4
    inc t2, t2 % 8
    ret
randomAdd:
    add rndH, t2
    add rnd, t1
    jnc $+4
    inc rndH, rndH % 8
    ret


;=====================================================================
; texts
;=====================================================================
strKniffel:
    ds "KNIFFEL"
strStart:
    ds "START"
strUpper:
    ds "OBEN   "
strBonus:
    ds "BONUS   "
strTotal:
    ds "PUNKTE "
NAMES:
    ds "EINSER   "
    ds "ZWEIER   "
    ds "DREIER   "
    ds "VIERER   "
    ds "FUENFER  "
    ds "SECHSER  "
    ds "3ER PASCH"
    ds "4ER PASCH"
    ds "FULLHOUSE"
    ds "STRASSE 4"
    ds "STRASSE 5"
    ds "KNIFFEL  "
    ds "CHANCE   "

    ;guard: the assembler reports an error if the code reaches the data
    org (0x1800 + DICE)
