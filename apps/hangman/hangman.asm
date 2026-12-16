    ;Galgenmaennchen (Hangman)
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Text mode. Guess the German word (up to 8 letters) letter by letter;
    ;the seventh wrong letter completes the gallows. Every solved word is a
    ;point, a lost word ends the series.
    ;SET = previous letter, SELECT = next letter (hold to scroll),
    ;TRANSMIT = guess the letter, MODE = exit. Letters already tried are
    ;shown in lower case.
    ;
    ;Screen: row 0 the word ('_' = not found yet), rows 1-3 columns 0-2 the
    ;gallows, row 1 columns 4-9 the wrong letters, row 2 the points, row 3
    ;the selected letter.
    ;
    ;Memory: the 64 words of 8 bytes at WORDS (0x600), so the address of
    ;word n is WORDS + n * 8. Tried letters: one byte per letter at
    ;0x500 + letter code (0x541..0x55A); the word as shown at DISP, the wrong
    ;letters at WRONG - all in the free space between the code and WORDS.

    ;--- registers (bank 3) ---
    ##define t0 RA0
    ##define t1 RA1
    ##define t2 RA2
    ##define lastTick RA3
        ;a character read with ldsm (low/high nibble)
    ##define chL RA6
    ##define chH RA7

        ;address of the current word
    ##define a0 RB0
    ##define a1 RB1
    ##define a2 RB2
        ;position in the word (0..7)
    ##define pos RB3
        ;scratch address for psam
    ##define d0 RB4
    ##define d1 RB5
    ##define d2 RB6
    ##define found RB7

        ;selected letter (character code)
    ##define curL RC0
    ##define curH RC1
    ##define misses RC2
    ##define moveCool RC3
    ##define rnd1 RC4
    ##define rnd2 RC5
        ;1 = draw the screen
    ##define dirty RC6

        ;points (solved words in a row), BCD
    ##define ptsL RD0
    ##define ptsH RD1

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

    ##define btnPrev 0
    ##define btnNext 1
    ##define btnTransmit 2
    ##define btnMode 3

        ;page of the tried-letter flags (address = USEDPAGE * 256 + letter)
    ##define USEDPAGE 5
    ##define DISP 0x560
    ##define WRONG 0x570
        ;wrong letters until the gallows is complete
    ##define MAXMISS 7

    ##define CHR_POLE 0x83
    ##define CHR_CORNER 0x8A
    ##define CHR_BEAM 0x2D
    ##define CHR_ROPE 0x8E
    ##define CHR_HEAD 0x4F
    ##define CHR_BODY 0x83
    ##define CHR_ARMS 0x2B
    ##define CHR_MAN 0x9E
    ##define CHR_HIDDEN 0x5F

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

    stlia clearScreen
    plai 2
    psai strGalgen
    call OS_PRINT-7
    plai 10
    psai strMaennchen
    call OS_PRINT-10
    plai 20
    stli CHR_CORNER
    stli CHR_BEAM
    stli CHR_ROPE
    plai 30
    stli CHR_POLE
    stli ' '
    stli CHR_MAN
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
    call waitStart
    in rnd1, SR14               ;seed for the random generator
    ldi rnd2, 7


;=====================================================================
; new series / new word
;=====================================================================
newSeries:
    ldi ptsL, 0
    ldi ptsH, 0

newWord:
    ;word n = 0..63: a0 = 8 * bit 0, a1 = bits 1..4, a2 = 6 + bit 5
    call random
    ldi a0, 0
    btjr rnd1, 3, +1
    jmp $+4
    ldi a0, 8
    mov a1, rnd2
    ldi a2, 6
    btjr rnd1, 2, +1
    jmp $+4
    ldi a2, 7

    ;the word as shown: '_' for every letter, ' ' after the end
    ldi pos, 0
newWordDisp:
    mov d0, a0
    add d0, pos
    mov d1, a1
    mov d2, a2
    psam d0, d2 % 8
    ldsm chL, chH % 8
    ldi d0, (DISP & 0x0F)
    add d0, pos
    ldi d1, ((DISP >> 4) & 0x0F)
    ldi d2, ((DISP >> 8) & 0x0F)
    psam d0, d2 % 8
    cpi chH, 2                  ;a space stays a space
    jz newWordSpace
    ldi chL, (CHR_HIDDEN & 0x0F)
    ldi chH, (CHR_HIDDEN >> 4)
newWordSpace:
    stsm chL, chH % 8
    inc pos, pos % 8
    cpi pos, 8
    jnz newWordDisp

    ;no wrong letters yet
    psai WRONG
    ldi chL, 0
    ldi chH, 2
    ldi t0, 6
newWordWrong:
    stsm chL, chH % 8
    dec t0, t0 % 8
    jnz newWordWrong

    ;no letter tried yet (0x541..0x55A)
    psai ((USEDPAGE << 8) | 0x41)
    ldi chL, 0
    ldi chH, 0
    ldi t0, 13
newWordUsed:
    stsm chL, chH % 8
    stsm chL, chH % 8
    dec t0, t0 % 8
    jnz newWordUsed

    ldi misses, 0
    ldi curL, 1                 ;'A'
    ldi curH, 4
    ldi moveCool, 0
    ldi dirty, 1
    outi SR7, 0
    in lastTick, SR14


;=====================================================================
; main loop, every 1/16 s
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
    call random                 ;the player's timing makes the next word random

;--- input ---
    in t0, SR7                  ;buttons pressed since the last frame
    btjr t0, btnMode, inputExit ;leave SR7 untouched for the firmware
    outi SR7, 0
    in t1, SR8                  ;buttons held
    btjr t0, btnTransmit, inputGuess
    cpi moveCool, 0
    jz inputMove
    dec moveCool, moveCool % 8
    jmp inputDone
inputExit:
    jmp exitGame
inputGuess:
    jmp guess
inputMove:
    btjr t0, btnPrev, inputPrev
    btjr t1, btnPrev, inputPrev
    btjr t0, btnNext, inputNext
    btjr t1, btnNext, inputNext
    jmp inputDone
inputPrev:
    ldi moveCool, 2
    ldi dirty, 1
    cpi curH, 4                 ;'A' -> 'Z'
    jnz inputPrevDec
    cpi curL, 1
    jnz inputPrevDec
    ldi curL, 0xA
    ldi curH, 5
    jmp inputDone
inputPrevDec:
    dec curL, curH % 8
    jmp inputDone
inputNext:
    ldi moveCool, 2
    ldi dirty, 1
    cpi curH, 5                 ;'Z' -> 'A'
    jnz inputNextInc
    cpi curL, 0xA
    jnz inputNextInc
    ldi curL, 1
    ldi curH, 4
    jmp inputDone
inputNextInc:
    inc curL, curH % 8
inputDone:
    cpi dirty, 0
    jz gameLoop
    call draw
    jmp gameLoop


;=====================================================================
; guess the selected letter
;=====================================================================
guess:
    ldi dirty, 1
    mov d0, curL                ;already tried?
    mov d1, curH
    ldi d2, USEDPAGE
    psam d0, d2 % 8
    ldsm chL, chH % 8
    cpi chL, 0
    jnz inputDone
    psam d0, d2 % 8
    ldi chL, 1
    ldi chH, 0
    stsm chL, chH % 8

    ;uncover the letter everywhere in the word
    ldi found, 0
    ldi pos, 0
guessLoop:
    mov d0, a0
    add d0, pos
    mov d1, a1
    mov d2, a2
    psam d0, d2 % 8
    ldsm chL, chH % 8
    cmp chL, curL
    jnz guessNext
    cmp chH, curH
    jnz guessNext
    ldi d0, (DISP & 0x0F)
    add d0, pos
    ldi d1, ((DISP >> 4) & 0x0F)
    ldi d2, ((DISP >> 8) & 0x0F)
    psam d0, d2 % 8
    stsm curL, curH % 8
    ldi found, 1
guessNext:
    inc pos, pos % 8
    cpi pos, 8
    jnz guessLoop

    cpi found, 0
    jz guessWrong
    outi SR15, beep
    ;solved? no '_' left
    psai DISP
    ldi pos, 8
guessCheck:
    ldsm chL, chH % 8
    cpi chH, (CHR_HIDDEN >> 4)
    jnz guessCheckNext
    cpi chL, (CHR_HIDDEN & 0x0F)
    jz inputDone                ;still letters to find
guessCheckNext:
    dec pos, pos % 8
    jnz guessCheck
    jmp solved

guessWrong:
    ldi d0, (WRONG & 0x0F)      ;append to the wrong letters
    add d0, misses
    ldi d1, ((WRONG >> 4) & 0x0F)
    ldi d2, ((WRONG >> 8) & 0x0F)
    psam d0, d2 % 8
    stsm curL, curH % 8
    inc misses, misses % 8
    outi SR15, tremoloOn
    ldi t0, 3
    call delayT0
    outi SR15, tremoloOff
    cpi misses, MAXMISS
    jnz inputDone
    jmp lost


;=====================================================================
; word solved / lost
;=====================================================================
solved:
    call draw
    ldi t0, 12
    call delayT0
    incb ptsL, ptsH % 8
    stlia clearScreen
    plai 0
    call printWord
    plai 11
    psai strRichtig
    call OS_PRINT-8
    call printPoints
    plai 34
    psai strWeiter
    call OS_PRINT-6
    stlia resetScanline
    call waitStart
    jmp newWord

lost:
    call draw
    outi SR15, tremoloOn
    ldi t0, 12
    call delayT0
    outi SR15, tremoloOff
    stlia clearScreen
    plai 0
    call printWord
    plai 11
    psai strVerloren
    call OS_PRINT-8
    call printPoints
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
    call waitStart
    jmp newSeries


;=====================================================================
; leave the game (MODE)
;=====================================================================
exitGame:
    call enableAutoRedraw
    jmp 0x243


;=====================================================================
; subroutines
;=====================================================================

;draws the game screen
draw:
    ldi dirty, 0
    stlia clearScreen
;--- the word ---
    plai 0
    psai DISP
    call OS_PRINT-8
;--- gallows ---
    cpi misses, 1
    jc drawGallowsDone
    plai 20
    stli CHR_POLE
    plai 30
    stli CHR_POLE
    cpi misses, 2
    jc drawGallowsDone
    plai 10
    stli CHR_CORNER
    stli CHR_BEAM
    cpi misses, 3
    jc drawGallowsDone
    stli CHR_ROPE
    cpi misses, 4
    jc drawGallowsDone
    plai 22
    stli CHR_HEAD
    cpi misses, 5
    jc drawGallowsDone
    plai 32
    stli CHR_BODY
    cpi misses, 6
    jc drawGallowsDone
    plai 32
    stli CHR_ARMS
    cpi misses, MAXMISS
    jc drawGallowsDone
    plai 32
    stli CHR_MAN
drawGallowsDone:
;--- wrong letters ---
    plai 14
    psai WRONG
    call OS_PRINT-6
;--- points ---
    plai 24
    psai strPkt
    call OS_PRINT-4
    stl ptsH
    stl ptsL
;--- selected letter, lower case if tried ---
    mov d0, curL
    mov d1, curH
    ldi d2, USEDPAGE
    psam d0, d2 % 8
    ldsm chL, chH % 8
    mov t0, curL
    mov t1, curH
    cpi chL, 0
    jz drawLetter
    adi t1, 2                   ;0x41.. -> 0x61..
drawLetter:
    plai 35
    stli '<'
    stlm t0, t1 % 8
    stli '>'
    stlia resetScanline         ;show the new frame
    ret

;the whole word from its address (LA set by the caller)
printWord:
    psam a0, a2 % 8
    jmp OS_PRINT-8

;"PKT nn" in row 2
printPoints:
    plai 22
    psai strPkt
    call OS_PRINT-4
    stl ptsH
    stl ptsL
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
    btjr t0, btnNext, waitStartEnd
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
strGalgen:
    ds "GALGEN-"
strMaennchen:
    ds "MAENNCHEN "
strStart:
    ds "START"
strWeiter:
    ds "WEITER"
strRichtig:
    ds "RICHTIG!"
strVerloren:
    ds "VERLOREN"
strPkt:
    ds "PKT "


;=====================================================================
; 64 words of 8 characters
;=====================================================================
    org 0x1E00
WORDS:
    ds "HAUS    "
    ds "BAUM    "
    ds "KATZE   "
    ds "HUND    "
    ds "SONNE   "
    ds "MOND    "
    ds "STERN   "
    ds "BLUME   "
    ds "APFEL   "
    ds "BIRNE   "
    ds "TISCH   "
    ds "STUHL   "
    ds "FENSTER "
    ds "GARTEN  "
    ds "SCHULE  "
    ds "AUTO    "
    ds "FAHRRAD "
    ds "FLUGZEUG"
    ds "KUCHEN  "
    ds "KAFFEE  "
    ds "WASSER  "
    ds "FEUER   "
    ds "WOLKE   "
    ds "REGEN   "
    ds "SCHNEE  "
    ds "WINTER  "
    ds "SOMMER  "
    ds "HERBST  "
    ds "COMPUTER"
    ds "TASTATUR"
    ds "DRUCKER "
    ds "KAMERA  "
    ds "GITARRE "
    ds "KLAVIER "
    ds "TROMMEL "
    ds "PIRAT   "
    ds "RITTER  "
    ds "DRACHE  "
    ds "SCHLOSS "
    ds "KRONE   "
    ds "PRINZ   "
    ds "FROSCH  "
    ds "ELEFANT "
    ds "GIRAFFE "
    ds "TIGER   "
    ds "PINGUIN "
    ds "DELFIN  "
    ds "SCHIFF  "
    ds "ANKER   "
    ds "INSEL   "
    ds "STRAND  "
    ds "WALD    "
    ds "KERZE   "
    ds "GESCHENK"
    ds "RAKETE  "
    ds "PLANET  "
    ds "ROBOTER "
    ds "SPIEGEL "
    ds "BRILLE  "
    ds "SCHERE  "
    ds "KOFFER  "
    ds "ZEITUNG "
    ds "KALENDER"
    ds "LAMPE   "
