    ;Echo
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Text mode. Four fields, one for each button, in the order of the buttons
    ;(in JEmu keys 1-4): top left SET, top right MODE, bottom left TRANSMIT,
    ;bottom right SELECT. The watch lights a sequence of fields; play it back.
    ;Every round adds one field, and the watch plays faster. One wrong button
    ;ends the game. Holding MODE for two seconds ends the game, too; on the
    ;title and the game over screen MODE leaves the game and SELECT starts.
    ;
    ;The sequence: one byte per step at SEQ (0x700), the field in the low
    ;nibble.

    ;--- registers (bank 3) ---
    ##define t0 RA0
    ##define t1 RA1
    ##define t2 RA2
    ##define lastTick RA3
        ;a byte read with ldsm (low/high nibble)
    ##define chL RA6
    ##define chH RA7

        ;position in the sequence and its length (binary)
    ##define idxL RB0
    ##define idxH RB1
    ##define lenL RB2
    ##define lenH RB3
        ;field 0..3, 4 = none
    ##define field RB4
    ##define holdCnt RB6

    ##define rnd1 RC0
    ##define rnd2 RC1
        ;ticks a field is lit when the watch plays
    ##define onTime RC2
        ;address for psam
    ##define d0 RC3
    ##define d1 RC4
    ##define d2 RC5
        ;best result (BCD)
    ##define bestL RC6
    ##define bestH RC7

        ;round being played and rounds completed (BCD)
    ##define roundL RD0
    ##define roundH RD1
    ##define doneL RD2
    ##define doneH RD3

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

    ##define btnSet 0
    ##define btnSelect 1
    ##define btnTransmit 2
    ##define btnMode 3

    ##define SEQPAGE 7
    ##define NONE 4
    ##define CHR_LIT 0xFF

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
    ldi bestL, 0
    ldi bestH, 0

title:
    stlia clearScreen
    plai 3
    psai strEcho
    call OS_PRINT-4
    plai 11
    psai strMerk
    call OS_PRINT-9
    plai 21
    psai strFolge
    call OS_PRINT-9
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
    call waitStart


;=====================================================================
; new game
;=====================================================================
newGame:
    ldi lenL, 0
    ldi lenH, 0
    ldi roundL, 0
    ldi roundH, 0
    ldi doneL, 0
    ldi doneH, 0

nextRound:
    incb roundL, roundH % 8
    ;one more field at the end of the sequence
    call random
    ldi t0, 0                   ;t0 = bits 3..2 of the generator (the most random ones)
    btjr rnd1, 3, +1
    jmp $+4
    ldi t0, 2
    btjr rnd1, 2, +1
    jmp $+4
    adi t0, 1
    mov d0, lenL
    mov d1, lenH
    ldi d2, SEQPAGE
    psam d0, d2 % 8
    ldi chH, 0
    mov chL, t0
    stsm chL, chH % 8
    inc lenL, lenH % 8

    ;the longer the sequence, the faster the watch plays
    ldi onTime, 6
    cpi lenH, 0
    jnz nextRoundFast
    cpi lenL, 5
    jc nextRoundSpeed
    ldi onTime, 5
    cpi lenL, 9
    jc nextRoundSpeed
    ldi onTime, 4
    cpi lenL, 13
    jc nextRoundSpeed
nextRoundFast:
    ldi onTime, 3
nextRoundSpeed:

    ldi field, NONE
    call draw
    ldi t0, 10
    call delayT0

;--- the watch plays the sequence ---
    ldi idxL, 0
    ldi idxH, 0
play:
    call readStep
    mov field, chL
    call draw
    outi SR15, beep
    mov t0, onTime
    call delayT0
    ldi field, NONE
    call draw
    ldi t0, 2
    call delayT0
    inc idxL, idxH % 8
    cmp idxL, lenL
    jnz play
    cmp idxH, lenH
    jnz play

;--- the player repeats it ---
    ldi idxL, 0
    ldi idxH, 0
    outi SR7, 0
    in lastTick, SR14
input:
    ;--- clock: on the 1 s timer event the firmware counts the time (as it does at 0x74E) ---
    in t0, SR12
    btjr t0, 0, +1
    jmp inputClock
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    ldi RC0, 0                  ;firmware inactivity counter: no return to the time after 10 min
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3
    larb B1
inputClock:
    in t0, SR14
    cmp t0, lastTick
    jz input
    mov lastTick, t0
    call random                 ;the player's timing makes the next field random

inputKeys:
    in t0, SR7                  ;buttons pressed since the last tick
    cpi t0, 0
    jz input
    outi SR7, 0
    ldi field, 0
    btjr t0, btnSet, inputPressed
    ldi field, 1
    btjr t0, btnMode, inputPressed
    ldi field, 2
    btjr t0, btnTransmit, inputPressed
    ldi field, 3
inputPressed:
    call draw
    outi SR15, beep
    cpi field, 1
    jnz inputCheck
    ;MODE: held for two seconds it ends the game (game over screen, where MODE
    ;leaves - the firmware needs a fresh MODE press for that), released earlier
    ;it is field 1
    ldi holdCnt, 0
inputModeHold:
    ldi t0, 2
    call delayT0
    in t1, SR8
    btjr t1, btnMode, +1
    jmp inputCheck
    inc holdCnt, holdCnt % 8
    cpi holdCnt, 15
    jnz inputModeHold
    jmp gameEnd
inputCheck:
    call readStep
    cmp chL, field
    jnz wrong
    ldi t0, 3
    call delayT0
    ldi field, NONE
    call draw
    inc idxL, idxH % 8
    cmp idxL, lenL
    jnz input
    cmp idxH, lenH
    jnz input

    ;round complete
    incb doneL, doneH % 8
    ldi t0, 8
    call delayT0
    jmp nextRound


;=====================================================================
; wrong button: show the right field, game over
;=====================================================================
wrong:
    outi SR15, tremoloOn
    ldi t0, 6
    call delayT0
    outi SR15, tremoloOff
    call readStep
    mov field, chL              ;this one would have been right
    call draw
    ldi t0, 4
    call delayT0
    ldi field, NONE
    call draw
    ldi t0, 4
    call delayT0
    mov field, chL
    call draw
    ldi t0, 4
    call delayT0

gameEnd:
    ;new best result?
    cmp doneH, bestH
    jc gameOver
    jnz gameOverBest
    cmp doneL, bestL
    jc gameOver
gameOverBest:
    mov bestL, doneL
    mov bestH, doneH
gameOver:
    stlia clearScreen
    plai 0
    psai strGameOver
    call OS_PRINT-9
    plai 11
    psai strRunden
    call OS_PRINT-7
    stl doneH
    stl doneL
    plai 21
    psai strBest
    call OS_PRINT-7
    stl bestH
    stl bestL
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

;chL = field of step idx of the sequence
readStep:
    mov d0, idxL
    mov d1, idxH
    ldi d2, SEQPAGE
    psam d0, d2 % 8
    ldsm chL, chH % 8
    ret

;draws the four fields, "field" lit (NONE: all dark), the round in the middle
draw:
    stlia clearScreen
;--- top left: SET ---
    cpi field, 0
    jnz drawField0
    plai 0
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    plai 10
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    jmp drawField1
drawField0:
    plai 0
    psai strSet
    call OS_PRINT-4
;--- top right: MODE ---
drawField1:
    cpi field, 1
    jnz drawField1Dark
    plai 6
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    plai 16
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    jmp drawField2
drawField1Dark:
    plai 6
    psai strMode
    call OS_PRINT-4
;--- bottom left: TRANSMIT ---
drawField2:
    cpi field, 2
    jnz drawField2Dark
    plai 20
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    plai 30
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    jmp drawField3
drawField2Dark:
    plai 30
    psai strTransmit
    call OS_PRINT-4
;--- bottom right: SELECT ---
drawField3:
    cpi field, 3
    jnz drawField3Dark
    plai 26
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    plai 36
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    stli CHR_LIT
    jmp drawRound
drawField3Dark:
    plai 36
    psai strSelect
    call OS_PRINT-4
;--- round in the middle ---
drawRound:
    plai 14
    stl roundH
    stl roundL
    stlia resetScanline         ;show the new frame
    ret

;next random number: rnd1 = 5 * rnd1 + 3, rnd2 the same every 16th time
random:
    mov t2, rnd1
    add t2, t2
    add t2, t2
    add rnd1, t2
    adi rnd1, 3
    cpi rnd1, 0
    jnz randomDone
    mov t2, rnd2
    add t2, t2
    add t2, t2
    add rnd2, t2
    adi rnd2, 7
    add rnd1, rnd2
randomDone:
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
strEcho:
    ds "ECHO"
strMerk:
    ds "MERK DIR "
strFolge:
    ds "DIE FOLGE"
strStart:
    ds "START"
strGameOver:
    ds "GAME OVER"
strRunden:
    ds "RUNDEN "
strBest:
    ds "BESTE  "
strSet:
    ds "SET "
strMode:
    ds "MODE"
strTransmit:
    ds "TRAN"
strSelect:
    ds " SEL"
