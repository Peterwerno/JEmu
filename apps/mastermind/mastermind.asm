    ;Mastermind
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Text mode. The watch picks a code of 4 digits from 1..N (N = 4..9,
    ;digits may repeat); you have 10 tries.
    ;Title: SET = number of digits N, SELECT = start.
    ;Game: SET = next position, SELECT = digit + 1, TRANSMIT = try the code,
    ;TRANSMIT held for 1/2 s = show older tries, MODE = exit.
    ;
    ;Screen: rows 0-2 show three tries "gggg rrrr" (guess, result), row 3
    ;the input and the number of the try ("gggg  n/10").
    ;Result: one diamond per right digit on the right place, one "o" per
    ;right digit on a wrong place, a dot for the rest.
    ;History in RAM: try k at HIST + k * 8: 4 digits, black, white (bytes).

    ;--- registers (bank 3) ---
    ##define a0 RA0
    ##define a1 RA1
    ##define a2 RA2
    ##define lo RA3
    ##define hi RA4
    ##define laL RA5
    ##define laH RA6
    ##define t0 RA7

    ;copies of code and guess for the evaluation; t1-t3 share them
    ##define tc0 RB0
    ##define tc1 RB1
    ##define tc2 RB2
    ##define tc3 RB3
    ##define tg0 RB4
    ##define tg1 RB5
    ##define tg2 RB6
    ##define tg3 RB7
    ##define t1 RB4
    ##define t2 RB5
    ##define t3 RB6

    ;the guess being entered
    ##define g0 RC0
    ##define g1 RC1
    ##define g2 RC2
    ##define g3 RC3
    ##define cur RC4
    ;tries so far (0..10)
    ##define n RC5
    ;first try shown in row 0
    ##define view RC6
    ;number of different digits
    ##define syms RC7

    ;random number (rndL/rndH next to each other for movm/adm)
    ##define rndL RD0
    ##define rndH RD1
    ##define black RD2
    ##define white RD3
    ;the secret code
    ##define c0 RD4
    ##define c1 RD5
    ##define c2 RD6
    ##define c3 RD7

    ;--- constants ---
    ##define HIST 0x700

    ##define CHR_BLACK 0x99
    ##define CHR_WHITE 0x6F
    ##define CHR_NONE 0x95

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
; title: choose the number of digits
;=====================================================================
start:
    lcrb B3
    plai 0x78                   ;auto redraw on (needed for blinking)
    stli 1
    plai 0x75                   ;blink between character and full block
    stli 1
    stlia clearBlink
    ldi syms, 6
    in rndL, SR14
    ldi rndH, 3

title:
    stlia clearScreen
    plai 0
    psai strTitle
    call OS_PRINT-10
    plai 10
    psai strDigits
    call OS_PRINT-9
    stl syms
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
    btjr t0, btnLeft, titleDigits
    btjr t0, btnRight, newGame
    jmp titleLoop
titleExit:
    jmp exitGame
titleDigits:
    inc syms, syms % 8
    cpi syms, 10
    jc title
    ldi syms, 4
    jmp title


;=====================================================================
; new game
;=====================================================================
newGame:
    outi SR7, 0                 ;forget the SELECT that started the game
    in t0, SR14                 ;the moment of the start mixes the code
    add rndL, t0
    call randDigit
    mov c0, lo
    call randDigit
    mov c1, lo
    call randDigit
    mov c2, lo
    call randDigit
    mov c3, lo
    ldi g0, 1
    ldi g1, 1
    ldi g2, 1
    ldi g3, 1
    ldi cur, 0
    ldi n, 0
    ldi view, 0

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
    btjr t0, btnLeft, gameNext
    btjr t0, btnRight, gameDigit
    btjr t0, btnTransmit, gameTryJump
    jmp gameWait
gameExit:
    jmp exitGame
gameTryJump:
    jmp gameTry

gameNext:
    inc cur, cur % 8
    cpi cur, 4
    jc gameCursor
    ldi cur, 0
gameCursor:
    call drawCursor
    jmp gameWait

gameDigit:
    ijmr cur
    jmp gameDigit0
    jmp gameDigit1
    jmp gameDigit2
    inc g3, g3 % 8
    cmp syms, g3
    jnc gameLoop
    ldi g3, 1
    jmp gameLoop
gameDigit0:
    inc g0, g0 % 8
    cmp syms, g0
    jnc gameLoop
    ldi g0, 1
    jmp gameLoop
gameDigit1:
    inc g1, g1 % 8
    cmp syms, g1
    jnc gameLoop
    ldi g1, 1
    jmp gameLoop
gameDigit2:
    inc g2, g2 % 8
    cmp syms, g2
    jnc gameLoop
    ldi g2, 1
    jmp gameLoop

gameTry:
    call holdCheck
    cpi t3, 0
    jz gameTryCode
;--- long press: show older tries ---
    cpi n, 4
    jc gameWait                 ;all tries visible anyway
    cpi view, 0
    jz gameTryLatest
    cpi view, 3
    jc gameTryFirst
    adi view, 13                ;view - 3
    jmp gameLoop
gameTryFirst:
    ldi view, 0
    jmp gameLoop
gameTryLatest:
    mov view, n
    adi view, 13                ;n - 3
    jmp gameLoop

;--- short press: evaluate the guess ---
gameTryCode:
    call evaluate
    call storeTry
    outi SR15, beep
    inc n, n % 8
    ldi view, 0
    cpi n, 4
    jc gameTryCheck
    mov view, n
    adi view, 13
gameTryCheck:
    cpi black, 4
    jz gameWon
    cpi n, 10
    jz gameLost
    jmp gameLoop


;=====================================================================
; end of the game
;=====================================================================
gameWon:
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
    plai 1
    psai strWon
    call OS_PRINT-8
    plai 10
    psai strTries
    call OS_PRINT-8
    cpi n, 10
    jz gameWonTen
    stli ' '
    stl n
    jmp showCode
gameWonTen:
    stli '1'
    stli '0'
    jmp showCode

gameLost:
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
    plai 1
    psai strLost
    call OS_PRINT-8

showCode:
    plai 20
    psai strCode
    call OS_PRINT-4
    plai 26
    stl c0
    stl c1
    stl c2
    stl c3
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
;--- black / white for the guess g0..g3 against the code c0..c3 ---
evaluate:
    mov tc0, c0
    mov tg0, g0
    mov tc1, c1
    mov tg1, g1
    mov tc2, c2
    mov tg2, g2
    mov tc3, c3
    mov tg3, g3
    ldi black, 0
    ldi white, 0
    cmp g0, c0
    jnz evalExact0
    inc black, black % 8
    ldi tc0, 0
    ldi tg0, 15
evalExact0:
    cmp g1, c1
    jnz evalExact1
    inc black, black % 8
    ldi tc1, 0
    ldi tg1, 15
evalExact1:
    cmp g2, c2
    jnz evalExact2
    inc black, black % 8
    ldi tc2, 0
    ldi tg2, 15
evalExact2:
    cmp g3, c3
    jnz evalExact3
    inc black, black % 8
    ldi tc3, 0
    ldi tg3, 15
evalExact3:
    cmp tg0, tc1
    jnz evalWhite01
    inc white, white % 8
    ldi tc1, 0
    jmp evalWhiteDone0
evalWhite01:
    cmp tg0, tc2
    jnz evalWhite02
    inc white, white % 8
    ldi tc2, 0
    jmp evalWhiteDone0
evalWhite02:
    cmp tg0, tc3
    jnz evalWhite03
    inc white, white % 8
    ldi tc3, 0
    jmp evalWhiteDone0
evalWhite03:
evalWhiteDone0:
    cmp tg1, tc0
    jnz evalWhite10
    inc white, white % 8
    ldi tc0, 0
    jmp evalWhiteDone1
evalWhite10:
    cmp tg1, tc2
    jnz evalWhite12
    inc white, white % 8
    ldi tc2, 0
    jmp evalWhiteDone1
evalWhite12:
    cmp tg1, tc3
    jnz evalWhite13
    inc white, white % 8
    ldi tc3, 0
    jmp evalWhiteDone1
evalWhite13:
evalWhiteDone1:
    cmp tg2, tc0
    jnz evalWhite20
    inc white, white % 8
    ldi tc0, 0
    jmp evalWhiteDone2
evalWhite20:
    cmp tg2, tc1
    jnz evalWhite21
    inc white, white % 8
    ldi tc1, 0
    jmp evalWhiteDone2
evalWhite21:
    cmp tg2, tc3
    jnz evalWhite23
    inc white, white % 8
    ldi tc3, 0
    jmp evalWhiteDone2
evalWhite23:
evalWhiteDone2:
    cmp tg3, tc0
    jnz evalWhite30
    inc white, white % 8
    ldi tc0, 0
    jmp evalWhiteDone3
evalWhite30:
    cmp tg3, tc1
    jnz evalWhite31
    inc white, white % 8
    ldi tc1, 0
    jmp evalWhiteDone3
evalWhite31:
    cmp tg3, tc2
    jnz evalWhite32
    inc white, white % 8
    ldi tc2, 0
    jmp evalWhiteDone3
evalWhite32:
evalWhiteDone3:
    ret

;--- a0..a2 = history address of try t0 (HIST + t0 * 8) ---
histAddr:
    ldi a2, ((HIST >> 8) & 0x0F)
    ldi a1, ((HIST >> 4) & 0x0F)
    ldi a0, 0
    btjr t0, 0, +1
    jmp $+4
    ldi a0, 8
    btjr t0, 1, +1
    jmp $+4
    inc a1, a1 % 8
    btjr t0, 2, +1
    jmp $+4
    adi a1, 2
    btjr t0, 3, +1
    jmp $+4
    adi a1, 4
    ret

;--- store guess and result as try n ---
storeTry:
    mov t0, n
    call histAddr
    psam a0, a2 % 8
    ldi hi, 0
    mov lo, g0
    stsm lo, hi % 8
    mov lo, g1
    stsm lo, hi % 8
    mov lo, g2
    stsm lo, hi % 8
    mov lo, g3
    stsm lo, hi % 8
    mov lo, black
    stsm lo, hi % 8
    mov lo, white
    stsm lo, hi % 8
    ret

;--- write the whole screen ---
render:
    plai 0
    mov t0, view
    call renderRow
    mov t0, view
    inc t0, t0 % 8
    call renderRow
    mov t0, view
    adi t0, 2
    call renderRow
    stl g0                      ;input row
    stl g1
    stl g2
    stl g3
    stli ' '
    mov lo, n                   ;number of the try: " n/10" or "10/10"
    inc lo, lo % 8
    cpi lo, 10
    jz renderLast
    stli ' '
    stl lo
    jmp renderInput
renderLast:
    stli '1'
    stli '0'
renderInput:
    stli '/'
    stli '1'
    stli '0'
    stlia resetScanline
    ret

;--- one history row for try t0 (blank if it does not exist) ---
renderRow:
    cmp t0, n
    jc renderRowTry
    ldi t1, 10
renderRowBlank:
    stli ' '
    dec t1, t1 % 8
    jnz renderRowBlank
    ret
renderRowTry:
    call histAddr
    psam a0, a2 % 8
    ldsm lo, hi % 8
    stl lo
    ldsm lo, hi % 8
    stl lo
    ldsm lo, hi % 8
    stl lo
    ldsm lo, hi % 8
    stl lo
    stli ' '
    ldsm lo, hi % 8
    mov laL, lo                 ;black
    ldsm lo, hi % 8
    mov laH, lo                 ;white
    ldi t1, 4
renderRowBlack:
    cpi laL, 0
    jz renderRowWhite
    stli CHR_BLACK
    dec laL, laL % 8
    dec t1, t1 % 8
    jmp renderRowBlack
renderRowWhite:
    cpi laH, 0
    jz renderRowNone
    stli CHR_WHITE
    dec laH, laH % 8
    dec t1, t1 % 8
    jmp renderRowWhite
renderRowNone:
    cpi t1, 0
    jz renderRowEnd
    stli CHR_NONE
    dec t1, t1 % 8
    jmp renderRowNone
renderRowEnd:
    stli ' '
    ret

;--- let the digit under the cursor blink (LCD 30 + cur, blink + 0x40) ---
drawCursor:
    stlia clearBlink
    ldi laH, 5
    mov laL, cur
    adi laL, 0xE
    jnc drawCursorSet
    inc laH, laH % 8
drawCursorSet:
    plam laL, laH % 8
    stli 1
    stlia resetScanline
    ret

;--- lo = random digit 1..syms ---
randDigit:
    call random
    mov lo, rndL
randDigitMod:
    cmp lo, syms
    jc randDigitEnd
    sub lo, syms
    jmp randDigitMod
randDigitEnd:
    inc lo, lo % 8
    ret

;--- rnd = 5 * rnd + 3 + SR14 (uses a0, a1) ---
random:
    movm a0, rndH
    adm a0, a1
    adm a0, a1
    adm rndL, a1
    adi rndL, 3
    jnc randomTimer
    inc rndH, rndH % 8
randomTimer:
    in a0, SR14
    add rndL, a0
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
    ds "MASTERMIND"
strDigits:
    ds "<ZIFFERN:"
strStart:
    ds "START"
strWon:
    ds "GELOEST!"
strLost:
    ds "VERLOREN"
strTries:
    ds "VERSUCHE"
strCode:
    ds "CODE"
