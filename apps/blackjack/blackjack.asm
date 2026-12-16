    ;17 und 4 (Blackjack)
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Text mode. You play against the watch as the bank. Top row: the cards of
    ;the watch and their value, second row: yours. Cards: A 2..9 Z(ehn) B D K,
    ;ace 11 or 1, pictures 10. Who comes closer to 21 without going over wins;
    ;21 with the first two cards ("17 und 4") pays 3:2. The watch draws up to 16
    ;and stands from 17.
    ;You start with 100; bet 10 to 50. Bust at less than 10.
    ;Bet: SET = +10, SELECT = deal. Play: TRANSMIT = card, SELECT = stand.
    ;MODE = exit.
    ;
    ;Money and bet are 3-digit BCD numbers in register groups with the same
    ;positions, so adbm/sbbm add and subtract them in one instruction.
    ;The cards (rank 1..13) are kept at PCARDS/DCARDS for drawing.

    ;--- registers (bank 3) ---
    ##define t0 RA0
    ##define t1 RA1
    ##define t2 RA2
    ##define lastTick RA3
    ##define rnd RA4
    ##define a0 RA5
    ##define a1 RA6
    ##define a2 RA7

        ;a byte read with ldsm
    ##define chL RB0
    ##define chH RB1
        ;the extra half of a "17 und 4" win (BCD, same positions as the money)
    ##define h0 RB0
    ##define h1 RB1
    ##define h2 RB2
    ##define rank RB3
    ##define val RB4
        ;dealer (the watch): total units, tens, aces counted as 11
    ##define dU RB5
    ##define dT RB6
    ##define dA RB7

        ;bet (BCD, same positions as the money)
    ##define b0 RC0
    ##define b1 RC1
    ##define b2 RC2
        ;working total for addCard
    ##define wU RC3
    ##define wT RC4
    ##define wA RC5
        ;1 = second card of the watch hidden
    ##define hidden RC6
    ##define who RC7

        ;money (BCD)
    ##define m0 RD0
    ##define m1 RD1
    ##define m2 RD2
        ;player: total units, tens, aces counted as 11, number of cards
    ##define pU RD3
    ##define pT RD4
    ##define pA RD5
    ##define pN RD6
    ##define dN RD7

    ;--- memory ---
    ##define PCARDS 0x7E0
    ##define DCARDS 0x7F0

    ##define clearScreen 0x7D
    ##define resetScanline 0x7F
    ##define autoRedraw 0x78
    ##define enableAutoRedraw 0x7EF
    ##define OS_PRINT 0xBD0

    ##define tremoloOn 0b0100
    ##define tremoloOff 0b0010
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
    psai strTitle
    call OS_PRINT-8
    plai 10
    psai strTop
    call OS_PRINT-10
    plai 20
    psai strBottom
    call OS_PRINT-10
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
; new game: 100 to play with
;=====================================================================
newGame:
    ldi m0, 0
    ldi m1, 0
    ldi m2, 1
    ldi b0, 0
    ldi b1, 1
    ldi b2, 0


;=====================================================================
; bet
;=====================================================================
betting:
    cpi m2, 0                   ;less than 10 left: bust
    jnz bettingCheck
    cpi m1, 0
    jz broke
bettingCheck:
    cpi m2, 0                   ;the bet must not be more than the money
    jnz bettingShow
    cmp m1, b1
    jnc bettingShow
    ldi b1, 1
bettingShow:
    stlia clearScreen
    plai 0
    psai strBet
    call OS_PRINT-8
    stl b1
    stl b0
    plai 10
    psai strMoney
    call OS_PRINT-7
    stl m2
    stl m1
    stl m0
    plai 20
    psai strSetBet
    call OS_PRINT-10
    plai 30
    psai strSelDeal
    call OS_PRINT-10
    stlia resetScanline
    call waitKey
    btjr t0, btnSelect, deal
    btjr t0, btnSet, +1
    jmp bettingShow
    inc b1, b1 % 8              ;+ 10, after 50 back to 10
    cpi b1, 6
    jc bettingCheck
    ldi b1, 1
    jmp bettingCheck


;=====================================================================
; deal: you, the watch, you, the watch (hidden)
;=====================================================================
deal:
    ldi pU, 0
    ldi pT, 0
    ldi pA, 0
    ldi pN, 0
    ldi dU, 0
    ldi dT, 0
    ldi dA, 0
    ldi dN, 0
    ldi hidden, 1
    call playerCard
    ldi t0, 8                   ;(the pauses here: delayT0 must be called from
    call delayT0                ;the top level, its clock block needs 2 levels)
    call dealerCard
    ldi t0, 8
    call delayT0
    call playerCard
    ldi t0, 8
    call delayT0
    call dealerCard
    ldi t0, 8
    call delayT0
    ;"17 und 4" (21 with two cards)?
    cpi pT, 2
    jnz playerTurn
    cpi pU, 1
    jnz playerTurn
    ldi hidden, 0
    call drawTable
    cpi dT, 2                   ;the watch has it, too: a draw
    jnz natural
    cpi dU, 1
    jz push
natural:
    ;you win 1.5 times the bet: h = bet / 2 (10 -> 5, 20 -> 10, ...)
    ldi h0, 0
    ldi h1, 0
    ldi h2, 0
    mov t0, b1
naturalHalf:
    cpi t0, 2
    jc naturalOdd
    inc h1, h1 % 8
    sbi t0, 2
    jmp naturalHalf
naturalOdd:
    cpi t0, 1
    jnz naturalPay
    ldi h0, 5
naturalPay:
    adbm m0, h2
    call addBet
    call drawTable
    psai strNatural
    jmp result


;=====================================================================
; your turn: TRANSMIT = card, SELECT = stand
;=====================================================================
playerTurn:
    call drawTable
    psai strYourTurn
    call showMsg
    plai 30
    psai strHold
    call OS_PRINT-10
    stlia resetScanline
    call waitKey
    btjr t0, btnTransmit, playerHit
    btjr t0, btnSelect, dealerTurn
    jmp playerTurn
playerHit:
    call playerCard
    ldi t0, 6
    call delayT0
    cpi pT, 2                   ;over 21?
    jc playerTurn
    jnz playerBust
    cpi pU, 2
    jc playerTurn
playerBust:
    ldi hidden, 0
    sbbm m0, b2
    call drawTable
    psai strBust
    jmp result


;=====================================================================
; the watch draws up to 16
;=====================================================================
dealerTurn:
    ldi hidden, 0
    call drawTable
    psai strBankTurn
    call showMsg
    ldi t0, 10
    call delayT0
dealerDraw:
    cpi dT, 2                   ;17 or more: stand
    jnc dealerStands
    cpi dT, 1
    jnz dealerHit
    cpi dU, 7
    jnc dealerStands
dealerHit:
    call dealerCard
    ldi t0, 10
    call delayT0
    jmp dealerDraw
dealerStands:
    cpi dT, 2                   ;over 21: you win
    jc compare
    jnz dealerBust
    cpi dU, 2
    jc compare
dealerBust:
    call addBet
    call drawTable
    psai strBankBust
    jmp result

;--- who is nearer to 21? ---
compare:
    cmp pT, dT
    jc compareLose
    jnz compareWin
    cmp pU, dU
    jc compareLose
    jz push
compareWin:
    call addBet
    call drawTable
    psai strWon
    jmp result
compareLose:
    sbbm m0, b2
    call drawTable
    psai strLost
result:
    call showMsg
    outi SR15, beep
    ldi t0, 4
    call delayT0
    call waitKey
    jmp betting
push:
    call drawTable
    psai strPush
    jmp result


;=====================================================================
; no money left
;=====================================================================
broke:
    stlia clearScreen
    plai 1
    psai strBroke
    call OS_PRINT-8
    plai 35
    psai strStart
    call OS_PRINT-5
    stlia resetScanline
    outi SR15, tremoloOn
    ldi t0, 10
    call delayT0
    outi SR15, tremoloOff
brokeWait:
    call waitKey
    btjr t0, btnSelect, +1
    jmp brokeWait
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

;--- money + bet (at most 999) ---
addBet:
    adbm m0, b2
    jnc addBetDone
    ldi m0, 9
    ldi m1, 9
    ldi m2, 9
addBetDone:
    ret

;--- a card for you / for the watch: draw, count, show ---
playerCard:
    call drawCard
    ldi a0, (PCARDS & 0x0F)
    ldi a1, ((PCARDS >> 4) & 0x0F)
    add a0, pN
    inc pN, pN % 8
    mov wU, pU
    mov wT, pT
    mov wA, pA
    call addCard
    mov pU, wU
    mov pT, wT
    mov pA, wA
    jmp showCard
dealerCard:
    call drawCard
    ldi a0, (DCARDS & 0x0F)
    ldi a1, ((DCARDS >> 4) & 0x0F)
    add a0, dN
    inc dN, dN % 8
    mov wU, dU
    mov wT, dT
    mov wA, dA
    call addCard
    mov dU, wU
    mov dT, wT
    mov dA, wA
showCard:
    call drawTable
    plai 20                     ;(row 2 empty while dealing)
    stlia resetScanline
    outi SR15, beep
    ret

;--- rank = random card 1..13 ---
drawCard:
    call random
    mov rank, rnd
    cpi rank, 0
    jz drawCard
    cpi rank, 14
    jnc drawCard
    ret

;--- store rank at a0/a1 (list + count, page 7), add its value to wU/wT
;    (aces counted as 11: wA) ---
addCard:
    ldi a2, 7
    psam a0, a2 % 8
    mov chL, rank
    ldi chH, 0
    stsm chL, chH % 8
    ;value: ace 11, pictures 10
    cpi rank, 1
    jz addCardAce
    cpi rank, 10
    jnc addCardTen
    adb wU, rank                ;2..9
    jnc addCardCheck
    inc wT, wT % 8
    jmp addCardCheck
addCardAce:
    inc wA, wA % 8
    inc wT, wT % 8
    adbi wU, 1
    jnc addCardCheck
    inc wT, wT % 8
    jmp addCardCheck
addCardTen:
    inc wT, wT % 8
addCardCheck:
    ;over 21 with an ace counted as 11: count it as 1
    cpi wT, 2
    jc addCardDone
    jnz addCardSoft
    cpi wU, 2
    jc addCardDone
addCardSoft:
    cpi wA, 0
    jz addCardDone
    dec wA, wA % 8
    dec wT, wT % 8
    jmp addCardCheck
addCardDone:
    ret

;--- the text at SA (10 characters) in row 2, show the screen ---
showMsg:
    plai 20
    call OS_PRINT-10
    stlia resetScanline
    ret

;--- rows 0 and 1: the cards and values; row 3: the money ---
drawTable:
    stlia clearScreen
    ;--- the watch ---
    plai 0
    ldi a0, (DCARDS & 0x0F)
    ldi a1, ((DCARDS >> 4) & 0x0F)
    mov who, dN
    mov t0, hidden
    call drawCards
    plai 8
    cpi hidden, 0
    jnz drawTableHidden
    mov t0, dT
    mov t1, dU
    call drawValue
drawTableHidden:
    ;--- you ---
    plai 10
    ldi a0, (PCARDS & 0x0F)
    ldi a1, ((PCARDS >> 4) & 0x0F)
    mov who, pN
    ldi t0, 0                   ;(never hidden)
    call drawCards
    plai 18
    mov t0, pT
    mov t1, pU
    call drawValue
    ;--- money ---
    plai 30
    psai strMoney
    call OS_PRINT-5
    cpi m2, 0                   ;(no leading zero)
    jnz $+6
    stli ' '
    jmp $+4
    stl m2
    stl m1
    stl m0
    ret

;--- "who" cards from a0/a1 (page 7); the second one as '#' if t0 = 1;
;    with a space between up to 4 cards ---
drawCards:
    ldi a2, 7
    ldi t2, 0                   ;position
drawCardsNext:
    cmp t2, who
    jz drawCardsDone
    psam a0, a2 % 8
    ldsm chL, chH % 8
    inc a0, a0 % 8
    cpi t2, 1
    jnz drawCardsShow
    cpi t0, 0
    jz drawCardsShow
    stli '#'
    jmp drawCardsSpace
drawCardsShow:
    psai strRanks               ;the character of rank chL: the rank-th byte
    mov t1, chL
drawCardsSkip:
    ldsm chL, chH % 8
    dec t1, t1 % 8
    jnz drawCardsSkip
    stlm chL, chH % 8
drawCardsSpace:
    cpi who, 5
    jnc $+4
    stli ' '
    inc t2, t2 % 8
    jmp drawCardsNext
drawCardsDone:
    ret

;--- value t0 (tens) t1 (units) at LA, tens 0 as a space ---
drawValue:
    cpi t0, 0
    jnz $+6
    stli ' '
    jmp $+4
    stl t0
    stl t1
    ret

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

;--- wait for a button: t0 = SR7 (MODE leaves the game) ---
;(only from the top level: the clock block needs two more stack levels)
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


;=====================================================================
; texts
;=====================================================================
strTitle:
    ds "17 UND 4"
strTop:
    ds "OBEN:  UHR"
strBottom:
    ds "UNTEN: DU "
strStart:
    ds "START"
strBet:
    ds "EINSATZ "
strMoney:
    ds "GELD   "
strSetBet:
    ds "SET = +10 "
strSelDeal:
    ds "SEL= GEBEN"
strYourTurn:
    ds "TRM: KARTE"
strHold:
    ds "SEL: HALT "
strBankTurn:
    ds "UHR ZIEHT "
strBust:
    ds "UEBER 21! "
strBankBust:
    ds "UHR > 21! "
strWon:
    ds "GEWONNEN! "
strLost:
    ds "VERLOREN  "
strPush:
    ds "GLEICHSTND"
strNatural:
    ds "17 UND 4! "
strBroke:
    ds "PLEITE! "
strRanks:
    ds "A23456789ZBDK"
