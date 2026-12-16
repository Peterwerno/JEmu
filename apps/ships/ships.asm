    ;Schiffe versenken (Battleship)
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Graphic mode: left your fleet (8 x 8), right the sea of the watch (8 x 8).
    ;Every cell is 2 x 3 pixels: two cells per character column, two cell
    ;rows per character row. Character columns 4 and 5 separate the seas.
    ;   water / unknown: short dash      miss: empty
    ;   ship / sunk ship: block          hit: checker pattern
    ;   cursor (and the shot of the watch): "="
    ;Fleet: 4, 3, 2, 2 cells, placed at random.
    ;SET = cursor right, SELECT = cursor down (both wrap), TRANSMIT = fire,
    ;MODE = exit.
    ;
    ;Boards: 8 x 8 bytes, cell (r, c) at base + r * 8 + c, low nibble = ship
    ;number (0 = water, 1..4), high nibble = 1 if shot at.
    ;Remaining cells per ship: CNT + ship (own), CNT + 4 + ship (watch). CNT lies
    ;in framebuffer line 7, which the LCD does not show (no room elsewhere).

    ;--- registers (bank 3) ---
    ##define a0 RA0
    ##define a1 RA1
    ##define a2 RA2
    ##define lo RA3
    ##define hi RA4
    ##define t0 RA5
    ##define t1 RA6
    ##define t2 RA7

    ;byte pattern for the framebuffer and drawing temporaries
    ##define pL RB0
    ##define pH RB1
    ##define Ao RB2
    ##define Am RB3
    ##define Bo RB4
    ##define Bm RB5
    ##define half RB6
    ##define st RB7

    ;framebuffer address
    ##define f0 RC0
    ##define f1 RC1
    ##define f2 RC2
    ;0 = own sea, 1 = sea of the watch
    ##define grid RC3
    ##define r RC4
    ##define c RC5
    ;cursor / marked cell (ovGrid)
    ##define curR RC6
    ##define curC RC7

    ##define rndL RD0
    ##define rndH RD1
    ##define ownCells RD2
    ##define enemyCells RD3
    ;shots of the player, BCD
    ##define shotsL RD4
    ##define shotsH RD5
    ;0 = no mark, 1 = mark (cursor) at ovGrid/curR/curC, 2 = reveal the fleet of the watch
    ##define ovOn RD6
    ##define ovGrid RD7

    ;--- memory ---
    ;FB + 70 (line 7) = CNT must be a multiple of 16
    ##define FB 0x63A
    ##define CNT 0x680
    ##define OWN 0x780
    ##define ENEMY 0x7C0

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

    ##define FBL0(n) ((FB + (n) * 10) & 0x0F)
    ##define FBL1(n) (((FB + (n) * 10) >> 4) & 0x0F)
    ##define FBL2(n) (((FB + (n) * 10) >> 8) & 0x0F)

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
    larb B2                     ;bank 2 keeps the cursor during the watch's turn
    stlia autoRedraw
    in rndL, SR14
    ldi rndH, 9

title:
    stlia clearScreen
    plai 1
    psai strTitle1
    call OS_PRINT-7
    plai 10
    psai strTitle2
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
    stlia clearScreen
    plai 11
    psai strWait1
    call OS_PRINT-7
    plai 22
    psai strWait2
    call OS_PRINT-6
    plai 30
    psai strWait3
    call OS_PRINT-9
    stlia resetScanline
    call boardsClear
    call fbClear                ;(before placeFleet: the counters live in the framebuffer)
    ldi grid, 0
    call placeFleet
    ldi grid, 1
    call placeFleet
    ldi ownCells, 11
    ldi enemyCells, 11
    ldi shotsL, 0
    ldi shotsH, 0
    ldi curR, 0
    ldi curC, 0
    ldi ovGrid, 1
    ldi ovOn, 1
    call drawAll


;=====================================================================
; the player shoots
;=====================================================================
playerTurn:
    ldi ovGrid, 1
    ldi ovOn, 1
    ldi grid, 1
    mov r, curR
    mov c, curC
    call drawPair
    call refresh
    outi SR7, 0
playerWait:
    ;--- clock: on the 1 s timer event the firmware counts the time (as it does at 0x74E) ---
    in t0, SR12
    btjr t0, 0, +1
    jmp playerWaitClock
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    ldi RC0, 0                  ;firmware inactivity counter: no return to the time after 10 min
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3
    larb B2
playerWaitClock:
    in t0, SR7
    cpi t0, 0
    jz playerWait
    btjr t0, btnMode, playerExit
    outi SR7, 0
    btjr t0, btnLeft, playerRight
    btjr t0, btnRight, playerDown
    btjr t0, btnTransmit, playerFire
    jmp playerWait
playerExit:
    jmp exitGame
playerRight:
    call eraseCursor
    inc curC, curC % 8
    cpi curC, 8
    jc playerMoved
    ldi curC, 0
    jmp playerMoved
playerDown:
    call eraseCursor
    inc curR, curR % 8
    cpi curR, 8
    jc playerMoved
    ldi curR, 0
playerMoved:
    ldi ovOn, 1
    ldi grid, 1
    mov r, curR
    mov c, curC
    call drawPair
    call refresh
    jmp playerWait

playerFire:
    ldi grid, 1
    mov r, curR
    mov c, curC
    call cellAddr
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi hi, 0
    jz playerFireNew
    outi SR15, beep             ;already shot there
    jmp playerWait
playerFireNew:
    ldi hi, 1
    psam a0, a2 % 8
    stsm lo, hi % 8
    incb shotsL, shotsH % 8
    ldi ovOn, 0                 ;hide the cursor
    cpi lo, 0
    jz playerFireShow
    outi SR15, beep             ;hit
    dec enemyCells, enemyCells % 8
    mov ovGrid, lo              ;(ovGrid is free while ovOn = 0)
    ldi a2, ((CNT >> 8) & 0x0F)
    ldi a1, ((CNT >> 4) & 0x0F)
    mov a0, lo
    adi a0, 4
    psam a0, a2 % 8
    ldsm lo, hi % 8
    dec lo, lo % 8
    psam a0, a2 % 8
    stsm lo, hi % 8
    cpi lo, 0
    jnz playerFireShow
    call redrawShip             ;sunk: show the whole ship
    call refresh
    outi SR15, tremoloOn
    ldi t0, 6
    call delayT0
    outi SR15, tremoloOff
    jmp playerFireDone
playerFireShow:
    ldi grid, 1
    mov r, curR
    mov c, curC
    call drawPair
    call refresh
playerFireDone:
    cpi enemyCells, 0
    jz gameWon


;=====================================================================
; the watch shoots
;=====================================================================
watchTurn:
    ldi t0, 8
    call delayT0
    call aiChoose               ;-> r, c
    mvac RA0, curR              ;keep the cursor of the player in bank 2
    mvac RA1, curC
    mov curR, r
    mov curC, c
    ldi ovGrid, 0               ;show where the watch shoots
    ldi ovOn, 1
    ldi grid, 0
    call drawPair
    call refresh
    ldi t0, 8
    call delayT0
    ldi grid, 0
    mov r, curR
    mov c, curC
    call cellAddr
    psam a0, a2 % 8
    ldsm lo, hi % 8
    ldi hi, 1
    psam a0, a2 % 8
    stsm lo, hi % 8
    cpi lo, 0
    jz watchShow
    outi SR15, beep
    dec ownCells, ownCells % 8
    ldi a2, ((CNT >> 8) & 0x0F)
    ldi a1, ((CNT >> 4) & 0x0F)
    mov a0, lo
    psam a0, a2 % 8
    ldsm lo, hi % 8
    dec lo, lo % 8
    psam a0, a2 % 8
    stsm lo, hi % 8
watchShow:
    ldi ovOn, 0
    ldi grid, 0
    mov r, curR
    mov c, curC
    call drawPair
    call refresh
    mvca curR, RA0
    mvca curC, RA1
    cpi ownCells, 0
    jz gameLost
    jmp playerTurn


;=====================================================================
; end of the game
;=====================================================================
gameWon:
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
    plai 0
    psai strWon
    call OS_PRINT-10
    jmp showShots

gameLost:
    ldi ovOn, 2                 ;show the fleet of the watch
    call drawAll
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

showShots:
    plai 11
    psai strShots
    call OS_PRINT-8
    plai 24
    stl shotsH
    stl shotsL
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

;--- remove the cursor from the screen (no refresh) ---
eraseCursor:
    ldi ovOn, 0
    ldi grid, 1
    mov r, curR
    mov c, curC
    call drawPair
    ret

;--- a0..a2 = board address of (grid, r, c) ---
cellAddr:
    ldi a2, 7
    ldi a1, 8                   ;OWN = 0x780
    btjr grid, 0, +1
    jmp $+4
    ldi a1, 0xC                 ;ENEMY = 0x7C0
    mov a0, c
    btjr r, 0, +1
    jmp $+4
    adi a0, 8
    btjr r, 1, +1
    jmp $+4
    inc a1, a1 % 8
    btjr r, 2, +1
    jmp $+4
    adi a1, 2
    ret

;--- st = what cell (grid, r, c) shows ---
;0 water/unknown, 1 miss, 2 ship/sunk, 3 hit, 4 mark (cursor)
cellState:
    cpi ovOn, 1
    jnz cellStateBoard
    cmp grid, ovGrid
    jnz cellStateBoard
    cmp r, curR
    jnz cellStateBoard
    cmp c, curC
    jnz cellStateBoard
    ldi st, 4
    ret
cellStateBoard:
    ldi a2, 7                   ;(cellAddr, inline: no stack level left)
    ldi a1, 8
    btjr grid, 0, +1
    jmp $+4
    ldi a1, 0xC
    mov a0, c
    btjr r, 0, +1
    jmp $+4
    adi a0, 8
    btjr r, 1, +1
    jmp $+4
    inc a1, a1 % 8
    btjr r, 2, +1
    jmp $+4
    adi a1, 2
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi grid, 0
    jnz cellStateEnemy
    ldi st, 0                   ;own sea
    cpi hi, 0
    jnz cellStateOwnShot
    cpi lo, 0
    jz cellStateRet
    ldi st, 2
    ret
cellStateOwnShot:
    ldi st, 1
    cpi lo, 0
    jz cellStateRet
    ldi st, 3
    ret
cellStateEnemy:
    ldi st, 0
    cpi hi, 0
    jnz cellStateEnemyShot
    cpi ovOn, 2                 ;game lost: reveal the fleet
    jnz cellStateRet
    cpi lo, 0
    jz cellStateRet
    ldi st, 2
    ret
cellStateEnemyShot:
    ldi st, 1
    cpi lo, 0
    jz cellStateRet
    ldi a2, ((CNT >> 8) & 0x0F) ;hit: sunk already?
    ldi a1, ((CNT >> 4) & 0x0F)
    mov a0, lo
    adi a0, 4
    psam a0, a2 % 8
    ldsm lo, hi % 8
    ldi st, 3
    cpi lo, 0
    jnz cellStateRet
    ldi st, 2
cellStateRet:
    ret

;--- t1 = outer rows, t2 = middle row of the pattern for st ---
;(2 bits each, bit 0 = left pixel)
patternOf:
    ijmr st
    jmp patternOf0
    jmp patternOf1
    jmp patternOf2
    jmp patternOf3
    ldi t1, 3                   ;4: mark  ##/../##
    ldi t2, 0
    ret
patternOf0:
    ldi t1, 0                   ;water    ../##/..
    ldi t2, 3
    ret
patternOf1:
    ldi t1, 0                   ;miss     ../../..
    ldi t2, 0
    ret
patternOf2:
    ldi t1, 3                   ;ship     ##/##/##
    ldi t2, 3
    ret
patternOf3:
    ldi t1, 1                   ;hit      #./.#/#.
    ldi t2, 2
    ret

;--- pL/pH = framebuffer byte with left cell t1 and right cell t2 ---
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

;--- draw the two cells (grid, r, c and its neighbour) into the framebuffer ---
drawPair:
    mov pL, c                   ;keep c
    andi c, 0b1110
    call cellState
    call patternOf
    mov Ao, t1
    mov Am, t2
    inc c, c % 8
    call cellState
    call patternOf
    mov Bo, t1
    mov Bm, t2
    mov c, pL
    ijmr r
    jmp drawPairR0
    jmp drawPairR1
    jmp drawPairR2
    jmp drawPairR3
    jmp drawPairR4
    jmp drawPairR5
    jmp drawPairR6
    ldi f0, FBL0(16)            ;row 7
    ldi f1, FBL1(16)
    ldi f2, FBL2(16)
    ldi half, 1
    jmp drawPairColumn
drawPairR0:
    ldi f0, FBL0(0)
    ldi f1, FBL1(0)
    ldi f2, FBL2(0)
    ldi half, 0
    jmp drawPairColumn
drawPairR1:
    ldi f0, FBL0(4)
    ldi f1, FBL1(4)
    ldi f2, FBL2(4)
    ldi half, 0
    jmp drawPairColumn
drawPairR2:
    ldi f0, FBL0(8)
    ldi f1, FBL1(8)
    ldi f2, FBL2(8)
    ldi half, 0
    jmp drawPairColumn
drawPairR3:
    ldi f0, FBL0(12)
    ldi f1, FBL1(12)
    ldi f2, FBL2(12)
    ldi half, 0
    jmp drawPairColumn
drawPairR4:
    ldi f0, FBL0(28)
    ldi f1, FBL1(28)
    ldi f2, FBL2(28)
    ldi half, 1
    jmp drawPairColumn
drawPairR5:
    ldi f0, FBL0(24)
    ldi f1, FBL1(24)
    ldi f2, FBL2(24)
    ldi half, 1
    jmp drawPairColumn
drawPairR6:
    ldi f0, FBL0(20)
    ldi f1, FBL1(20)
    ldi f2, FBL2(20)
    ldi half, 1
drawPairColumn:
    ldi t0, 0                   ;character column = c / 2 (+ 6 for the watch)
    btjr c, 1, +1
    jmp $+4
    inc t0, t0 % 8
    btjr c, 2, +1
    jmp $+4
    adi t0, 2
    btjr grid, 0, +1
    jmp $+4
    adi t0, 6
    btjr half, 0, +1
    jmp drawPairAdd
    ldi t1, 9                   ;lower half: mirrored byte order
    sub t1, t0
    mov t0, t1
drawPairAdd:
    add f0, t0
    jnc drawPairLine1
    inc f1, f2 % 8
drawPairLine1:
    mov t1, Ao
    mov t2, Bo
    call compose
    psam f0, f2 % 8
    stsm pL, pH % 8
    adi f0, 10
    jnc drawPairLine2
    inc f1, f2 % 8
drawPairLine2:
    mov t1, Am
    mov t2, Bm
    call compose
    psam f0, f2 % 8
    stsm pL, pH % 8
    adi f0, 10
    jnc drawPairLine3
    inc f1, f2 % 8
drawPairLine3:
    mov t1, Ao
    mov t2, Bo
    call compose
    psam f0, f2 % 8
    stsm pL, pH % 8
    ret

;--- draw both seas completely and show them ---
drawAll:
    ldi grid, 0
drawAllGrid:
    ldi r, 0
drawAllRow:
    ;--- clock: on the 1 s timer event the firmware counts the time (as it does at 0x74E) ---
    in t0, SR12
    btjr t0, 0, +1
    jmp drawAllRowClock
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    ldi RC0, 0                  ;firmware inactivity counter: no return to the time after 10 min
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3
    larb B2
drawAllRowClock:
    ldi c, 0
drawAllPair:
    call drawPair
    adi c, 2
    cpi c, 8
    jc drawAllPair
    inc r, r % 8
    cpi r, 8
    jc drawAllRow
    inc grid, grid % 8
    cpi grid, 2
    jc drawAllGrid
    call refresh
    ret

;--- redraw all cells of ship ovGrid in the sea of the watch ---
redrawShip:
    ldi grid, 1
    ldi r, 0
redrawShipRow:
    ldi c, 0
redrawShipCell:
    call cellAddr
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cmp lo, ovGrid
    jnz redrawShipNext
    call drawPair
redrawShipNext:
    inc c, c % 8
    cpi c, 8
    jc redrawShipCell
    inc r, r % 8
    cpi r, 8
    jc redrawShipRow
    ret

;--- choose where the watch shoots -> r, c ---
aiChoose:
    ldi grid, 0
    ldi Ao, 0                   ;a hit of a ship that is not sunk yet?
aiChooseRow:
    ldi Am, 0
aiChooseCol:
    mov r, Ao
    mov c, Am
    call cellAddr
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi hi, 1
    jnz aiChooseNext
    cpi lo, 0
    jz aiChooseNext
    ldi a2, ((CNT >> 8) & 0x0F)
    ldi a1, ((CNT >> 4) & 0x0F)
    mov a0, lo
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi lo, 0
    jz aiChooseNext
    ldi Bo, 0                   ;try the four neighbours
aiChooseDir:
    mov r, Ao
    mov c, Am
    ijmr Bo
    jmp aiChooseUp
    jmp aiChooseDown
    jmp aiChooseLeft
    cpi c, 7                    ;right
    jz aiChooseDirNext
    inc c, c % 8
    jmp aiChooseTry
aiChooseUp:
    cpi r, 0
    jz aiChooseDirNext
    dec r, r % 8
    jmp aiChooseTry
aiChooseDown:
    cpi r, 7
    jz aiChooseDirNext
    inc r, r % 8
    jmp aiChooseTry
aiChooseLeft:
    cpi c, 0
    jz aiChooseDirNext
    dec c, c % 8
aiChooseTry:
    call cellAddr
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi hi, 0
    jz aiChooseFound
aiChooseDirNext:
    inc Bo, Bo % 8
    cpi Bo, 4
    jc aiChooseDir
aiChooseNext:
    inc Am, Am % 8
    cpi Am, 8
    jc aiChooseCol
    inc Ao, Ao % 8
    cpi Ao, 8
    jc aiChooseRow
    ldi Bm, 0                   ;search: random cells of one checkerboard colour
aiChooseHunt:
    call random
    mov r, rndL
    andi r, 7
    mov c, rndH
    andi c, 7
    mov t0, r
    add t0, c
    btjr t0, 0, +1
    jmp $+4
    xori c, 1
    call cellAddr
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi hi, 0
    jz aiChooseFound
    inc Bm, Bm % 8
    jnc aiChooseHunt
    ldi r, 0                    ;after 16 tries: first free cell
aiChooseAnyRow:
    ldi c, 0
aiChooseAnyCol:
    call cellAddr
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi hi, 0
    jz aiChooseFound
    inc c, c % 8
    cpi c, 8
    jc aiChooseAnyCol
    inc r, r % 8
    cpi r, 8
    jc aiChooseAnyRow
aiChooseFound:
    ret

;--- place ships 1..4 (4, 3, 2, 2 cells) at random into 'grid' ---
placeFleet:
    ldi Ao, 1                   ;ship number
placeFleetShip:
    ldi Am, 2                   ;length
    cpi Ao, 3
    jnc placeFleetCount
    ldi Am, 3
    cpi Ao, 2
    jz placeFleetCount
    ldi Am, 4
placeFleetCount:
    ldi a2, ((CNT >> 8) & 0x0F)
    ldi a1, ((CNT >> 4) & 0x0F)
    mov a0, Ao
    btjr grid, 0, +1
    jmp $+4
    adi a0, 4
    ldi hi, 0
    mov lo, Am
    psam a0, a2 % 8
    stsm lo, hi % 8
placeFleetTry:
    call random
    mov r, rndL
    andi r, 7
    mov c, rndH
    andi c, 7
    mov Bm, rndL                ;bit 3: vertical
    andi Bm, 8
    ldi t1, 8                   ;highest start = 8 - length
    sub t1, Am
    cpi Bm, 0
    jnz placeFleetVertical
    cmp t1, c
    jc placeFleetTry
    jmp placeFleetCheck
placeFleetVertical:
    cmp t1, r
    jc placeFleetTry
placeFleetCheck:
    mov pL, r
    mov pH, c
    mov Bo, Am
placeFleetCheckCell:
    call cellAddr
    psam a0, a2 % 8
    ldsm lo, hi % 8
    cpi lo, 0
    jnz placeFleetTry
    btjr Bm, 3, +2
    inc c, c % 8
    jmp $+4
    inc r, r % 8
    dec Bo, Bo % 8
    jnz placeFleetCheckCell
    mov r, pL
    mov c, pH
    mov Bo, Am
placeFleetSet:
    call cellAddr
    mov lo, Ao
    ldi hi, 0
    psam a0, a2 % 8
    stsm lo, hi % 8
    btjr Bm, 3, +2
    inc c, c % 8
    jmp $+4
    inc r, r % 8
    dec Bo, Bo % 8
    jnz placeFleetSet
    inc Ao, Ao % 8
    cpi Ao, 5
    jc placeFleetShip
    ret

;--- both boards empty (128 bytes) ---
boardsClear:
    psai OWN
    ldi lo, 0
    ldi hi, 0
    ldi t0, 0
boardsClearLoop:
    stsm lo, hi % 8
    stsm lo, hi % 8
    stsm lo, hi % 8
    stsm lo, hi % 8
    stsm lo, hi % 8
    stsm lo, hi % 8
    stsm lo, hi % 8
    stsm lo, hi % 8
    dec t0, t0 % 8
    jnz boardsClearLoop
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

;--- clear the framebuffer (320 bytes) ---
fbClear:
    psai FB
    ldi lo, 0
    ldi hi, 0
    ldi t2, 10
fbClearOuter:
    ldi t1, 0
fbClearInner:
    stsm lo, hi % 8
    stsm lo, hi % 8
    dec t1, t1 % 8
    jnz fbClearInner
    dec t2, t2 % 8
    jnz fbClearOuter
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
    larb B2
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
    larb B2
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
strTitle1:
    ds "SCHIFFE"
strTitle2:
    ds "VERSENKEN"
strStart:
    ds "START"
strWon:
    ds "GEWONNEN! "
strLost:
    ds "VERLOREN"
strWait1:
    ds "FLOTTEN"
strWait2:
    ds "WERDEN"
strWait3:
    ds "PLATZIERT"
strShots:
    ds "SCHUESSE"
