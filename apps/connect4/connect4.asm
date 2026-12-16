    ;Vier gewinnt (Connect Four)
    ;Game for Seiko UC-2000
    ;Peter Werno & Claude, 2026 - based on the tools and examples of azya52
    ;(https://github.com/azya52/seiko)
    ;
    ;Graphic mode game. Title: SET = against the watch, SELECT = two players.
    ;In the game: SET/SELECT move the disc, TRANSMIT drops it, MODE exits.
    ;
    ;Picture: a framebuffer of 31 lines x 10 bytes in RAM (5 pixels per
    ;byte, bit 0 = left) is copied to the LCD with azya52's graphic mode
    ;loop. Lines 0-15 are the upper half (top to bottom, line 7 and 15
    ;invisible), lines 16-30 the lower half, scanned bottom to top with
    ;mirrored byte order. All disc patterns are symmetric, so only the
    ;byte position has to be mirrored.
    ;
    ;Board: char columns 1-7, two board rows per char row in char rows 1-3,
    ;char row 0 shows the disc of the player to move above the selected
    ;column.
    ;
    ;Logic: board of 8x8 bytes at BOARD with a border (value 3) around the
    ;7x6 cells, cell (r, c) at BOARD + (r + 1) * 8 + c.
    ;Directions: +-1, +-8, +-9, +-7.

    ;--- registers (bank 3) ---
    ;board address of the current cell
    ##define a0 RA0
    ##define a1 RA1
    ##define a2 RA2
    ;cell value read / written, vz is always 0
    ##define v RA3
    ##define vz RA4
    ##define cnt RA5
    ##define dirD RA6
    ##define player RA7

    ;scan position for the win check
    ##define b0 RB0
    ##define b1 RB1
    ##define b2 RB2
    ##define win RB3
    ##define t0 RB4
    ##define t1 RB5
    ##define t2 RB6
    ##define t3 RB7

    ;framebuffer address and patterns for drawCell
    ##define f0 RC0
    ##define f1 RC1
    ##define f2 RC2
    ##define oL RC3
    ##define oH RC4
    ##define mL RC5
    ##define mH RC6
    ##define kind RC7

    ##define row RD0
    ##define col RD1
    ##define cursor RD2
    ;player to move: 1 = filled disc, 2 = hollow disc
    ##define turn RD3
    ;0 = two players, 1 = against the watch (the watch plays 2)
    ##define mode RD4
    ##define winsP1 RD5
    ##define winsP2 RD6
    ##define aiCol RD7

    ;--- constants ---
    ##define FB 0x580
    ##define BOARD 0x7C0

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

    ;framebuffer address of line n, split into nibbles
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
    stlia autoRedraw            ;we control the redraw ourselves
    ldi winsP1, 0
    ldi winsP2, 0

title:
    stlia clearScreen
    plai 3
    psai strVier
    call OS_PRINT-4
    plai 11
    psai strGewinnt
    call OS_PRINT-7
    plai 30
    psai strMenu
    call OS_PRINT-10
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
    btjr t0, btnLeft, titleWatch
    btjr t0, btnRight, titleTwo
    jmp titleLoop
titleExit:
    jmp exitGame
titleWatch:
    ldi mode, 1
    jmp newGame
titleTwo:
    ldi mode, 0


;=====================================================================
; new game
;=====================================================================
newGame:
    outi SR7, 0
    stlia clearScreen           ;no old text in the character RAM
    call boardInit
    call fbClear
    ldi kind, 0                 ;empty cells: a small dot
    ldi row, 0
newGameRow:
    ldi col, 0
newGameCol:
    call drawCell
    inc col, col % 8
    cpi col, 7
    jc newGameCol
    inc row, row % 8
    cpi row, 6
    jc newGameRow
    ldi turn, 1
    ldi cursor, 3

;--- start of a turn: show the disc of the player to move ---
turnStart:
    ldi row, 6
    mov col, cursor
    mov kind, turn
    call drawCell
    call refresh
    cpi mode, 1
    jnz humanTurn
    cpi turn, 2
    jnz humanTurn
    jmp aiTurn


;=====================================================================
; human player
;=====================================================================
humanTurn:
    in t0, SR7
    btjr t0, btnMode, humanExit
    outi SR7, 0
humanWait:
    ;--- clock: on the 1 s timer event the firmware counts the time (as it does at 0x74E) ---
    in t0, SR12
    btjr t0, 0, +1
    jmp humanWaitClock
    larb B1
    lcrb B0
    ldi RB4, 5                  ;firmware mode "busy": no display, no alarm
    ldi RC0, 0                  ;firmware inactivity counter: no return to the time after 10 min
    call 0x142
    ldi RB4, 1                  ;firmware mode "application"
    lcrb B3
    larb B1
humanWaitClock:
    in t0, SR7
    cpi t0, 0
    jz humanWait
    btjr t0, btnMode, humanExit
    outi SR7, 0
    btjr t0, btnLeft, humanLeft
    btjr t0, btnRight, humanRight
    btjr t0, btnTransmit, humanDrop
    jmp humanWait
humanExit:
    jmp exitGame
humanLeft:
    cpi cursor, 0
    jz humanWait
    call eraseCursor
    dec cursor, cursor % 8
    jmp humanMoved
humanRight:
    cpi cursor, 6
    jz humanWait
    call eraseCursor
    inc cursor, cursor % 8
humanMoved:
    ldi row, 6
    mov col, cursor
    mov kind, turn
    call drawCell
    call refresh
    jmp humanWait
humanDrop:
    mov col, cursor
    call findDrop
    cpi t3, 0
    jnz doMove
    outi SR15, beep             ;column is full
    jmp humanWait


;=====================================================================
; the watch plays
;=====================================================================
aiTurn:
    ldi t0, 6
    call delayT0
    call aiChoose
aiWalk:
    cmp cursor, aiCol
    jz aiDrop
    call eraseCursor
    cmp cursor, aiCol
    jc aiWalkRight
    dec cursor, cursor % 8
    jmp aiWalkDraw
aiWalkRight:
    inc cursor, cursor % 8
aiWalkDraw:
    ldi row, 6
    mov col, cursor
    mov kind, turn
    call drawCell
    call refresh
    ldi t0, 2
    call delayT0
    jmp aiWalk
aiDrop:
    mov col, cursor
    call findDrop


;=====================================================================
; drop the disc of 'turn' into column 'col'
; (findDrop has set row and the board address a0..a2)
;=====================================================================
doMove:
    mov aiCol, row              ;target row
    call eraseCursor
    ldi row, 0
doMoveFall:
    mov kind, turn
    call drawCell
    call refresh
    cmp row, aiCol
    jz doMoveLanded
    ldi t0, 1
    call delayT0
    ldi kind, 0
    call drawCell
    inc row, row % 8
    jmp doMoveFall
doMoveLanded:
    outi SR15, beep
    mov v, turn                 ;store the disc in the board
    ldi vz, 0
    psam a0, a2 % 8
    stsm v, vz % 8
    mov player, turn
    call checkWin
    cpi win, 0
    jnz gameWon
    call boardFull
    cpi t3, 0
    jnz gameDraw
    ldi t0, 3                   ;other player
    sub t0, turn
    mov turn, t0
    jmp turnStart


;=====================================================================
; end of the game
;=====================================================================
gameWon:
    outi SR15, tremoloOn
    ldi t0, 15
    call delayT0
    outi SR15, tremoloOff
    ldi t0, 15
    call delayT0
    cpi turn, 1
    jnz gameWonP2
    cpi winsP1, 9
    jz gameWonText
    inc winsP1, winsP1 % 8
    jmp gameWonText
gameWonP2:
    cpi winsP2, 9
    jz gameWonText
    inc winsP2, winsP2 % 8
gameWonText:
    stlia clearScreen
    cpi mode, 1
    jz gameWonVsWatch
    plai 0
    psai strPlayer
    call OS_PRINT-8
    stl turn
    plai 11
    psai strWins
    call OS_PRINT-8
    jmp showScore
gameWonVsWatch:
    cpi turn, 1
    jnz gameWonWatch
    plai 4
    psai strYou
    call OS_PRINT-2
    plai 10
    psai strYouWin
    call OS_PRINT-9
    jmp showScore
gameWonWatch:
    plai 1
    psai strWatch
    call OS_PRINT-7
    plai 11
    psai strWins
    call OS_PRINT-8
    jmp showScore

gameDraw:
    ldi t0, 15
    call delayT0
    ldi t0, 15
    call delayT0
    stlia clearScreen
    plai 2
    psai strDraw
    call OS_PRINT-6

showScore:
    plai 21
    psai strStand
    call OS_PRINT-6
    stl winsP1
    stli ':'
    stl winsP2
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

;--- erase the disc above the board ---
eraseCursor:
    ldi row, 6
    mov col, cursor
    ldi kind, 3
    call drawCell
    ret

;--- draw a cell into the framebuffer ---
;row 0..5 (6 = row above the board), col 0..6,
;kind 0 = empty (dot), 1 = filled disc, 2 = hollow disc, 3 = nothing
drawCell:
    ijmr kind
    jmp drawCellK0
    jmp drawCellK1
    jmp drawCellK2
    ldi oL, 0
    ldi oH, 0
    ldi mL, 0
    ldi mH, 0
    jmp drawCellPos
drawCellK0:
    ldi oL, 0
    ldi oH, 0
    ldi mL, 4                   ;..#..
    ldi mH, 0
    jmp drawCellPos
drawCellK1:
    ldi oL, 0xE                 ;.###.
    ldi oH, 0
    ldi mL, 0xF                 ;#####
    ldi mH, 1
    jmp drawCellPos
drawCellK2:
    ldi oL, 0xE                 ;.###.
    ldi oH, 0
    ldi mL, 1                   ;#...#
    ldi mH, 1
drawCellPos:
    ijmr row
    jmp drawCellR0
    jmp drawCellR1
    jmp drawCellR2
    jmp drawCellR3
    jmp drawCellR4
    jmp drawCellR5
    ldi f0, FBL0(2)             ;row above the board: lines 2-4
    ldi f1, FBL1(2)
    ldi f2, FBL2(2)
    jmp drawCellTop
drawCellR0:
    ldi f0, FBL0(8)
    ldi f1, FBL1(8)
    ldi f2, FBL2(8)
    jmp drawCellTop
drawCellR1:
    ldi f0, FBL0(12)
    ldi f1, FBL1(12)
    ldi f2, FBL2(12)
    jmp drawCellTop
drawCellR2:
    ldi f0, FBL0(28)
    ldi f1, FBL1(28)
    ldi f2, FBL2(28)
    jmp drawCellBottom
drawCellR3:
    ldi f0, FBL0(24)
    ldi f1, FBL1(24)
    ldi f2, FBL2(24)
    jmp drawCellBottom
drawCellR4:
    ldi f0, FBL0(20)
    ldi f1, FBL1(20)
    ldi f2, FBL2(20)
    jmp drawCellBottom
drawCellR5:
    ldi f0, FBL0(16)
    ldi f1, FBL1(16)
    ldi f2, FBL2(16)
    jmp drawCellBottom
drawCellTop:
    mov t2, col                 ;upper half: byte = col + 1
    inc t2, t2 % 8
    jmp drawCellAdd
drawCellBottom:
    ldi t2, 8                   ;lower half (mirrored): byte = 9 - (col + 1)
    sub t2, col
drawCellAdd:
    add f0, t2
    jnc drawCellLine1
    inc f1, f2 % 8
drawCellLine1:
    psam f0, f2 % 8
    stsm oL, oH % 8
    adi f0, 10
    jnc drawCellLine2
    inc f1, f2 % 8
drawCellLine2:
    psam f0, f2 % 8
    stsm mL, mH % 8
    adi f0, 10
    jnc drawCellLine3
    inc f1, f2 % 8
drawCellLine3:
    psam f0, f2 % 8
    stsm oL, oH % 8
    ret

;--- copy the framebuffer to the LCD (graphic mode), about 0.12 s ---
;(the loop is azya52's graphic mode example: 10 bytes per line,
; then a short switch to text mode lets the scan line move on)
refresh:
    psai FB
    ldi t2, 0xF                 ;31 lines
    ldi t3, 0x1
    stlia 0x77                  ;graphic mode
    plai 0x7F                   ;reset scan line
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
    plai 0x77                   ;text mode
    stli 0x00
    stlia 0x77                  ;graphic mode
    dec t2, t2 % 8
    jnz refreshLoop
    dec t3, t3 % 8
    jnc refreshLoop
    plai 0x77                   ;back to text mode, the picture stays
    stli 0x00
    ret

;--- clear the framebuffer (320 bytes) ---
fbClear:
    psai FB
    ldi v, 0
    ldi vz, 0
    ldi t3, 10
fbClearOuter:
    ldi t2, 0
fbClearInner:
    stsm v, vz % 8
    stsm v, vz % 8
    dec t2, t2 % 8
    jnz fbClearInner
    dec t3, t3 % 8
    jnz fbClearOuter
    ret

;--- board: border = 3, cells = 0 ---
boardInit:
    psai BOARD
    ldi v, 3
    ldi vz, 0
    ldi t2, 0
boardInitBorder:
    stsm v, vz % 8
    stsm v, vz % 8
    stsm v, vz % 8
    stsm v, vz % 8
    dec t2, t2 % 8
    jnz boardInitBorder
    ldi v, 0
    ldi row, 0
boardInitRow:
    ldi col, 0
    call cellAddr
    psam a0, a2 % 8
    stsm v, vz % 8
    stsm v, vz % 8
    stsm v, vz % 8
    stsm v, vz % 8
    stsm v, vz % 8
    stsm v, vz % 8
    stsm v, vz % 8
    inc row, row % 8
    cpi row, 6
    jc boardInitRow
    ret

;--- a0..a2 = BOARD + (row + 1) * 8 + col ---
cellAddr:
    ldi a2, ((BOARD >> 8) & 0x0F)
    ldi a1, ((BOARD >> 4) & 0x0F)
    mov a0, col
    mov t0, row
    inc t0, t0 % 8
cellAddrLoop:
    cpi t0, 2
    jc cellAddrOdd
    sbi t0, 2
    inc a1, a1 % 8
    jmp cellAddrLoop
cellAddrOdd:
    cpi t0, 0
    jz cellAddrDone
    adi a0, 8
cellAddrDone:
    ret

;--- lowest free cell of column col ---
;out: t3 = 1 and row, a0..a2 = free cell; t3 = 0 if the column is full
findDrop:
    ldi a2, ((BOARD >> 8) & 0x0F)
    ldi a1, (((BOARD + 48) >> 4) & 0x0F)
    mov a0, col
    ldi row, 5
findDropLoop:
    psam a0, a2 % 8
    ldsm v, v % 8
    cpi v, 0
    jz findDropFound
    cpi v, 3
    jz findDropFull
    sbi a0, 8
    jnc findDropUp
    dec a1, a1 % 8
findDropUp:
    dec row, row % 8
    jmp findDropLoop
findDropFound:
    ldi t3, 1
    ret
findDropFull:
    ldi t3, 0
    ret

;--- four in a row through the cell a0..a2 for 'player'? -> win ---
checkWin:
    ldi win, 0
    ldi dirD, 1
checkWinDir:
    ldi cnt, 1
    movm b0, a2
checkWinFwd:
    add b0, dirD
    jnc checkWinFwdRead
    inc b1, b1 % 8
checkWinFwdRead:
    psam b0, b2 % 8
    ldsm v, v % 8
    cmp v, player
    jnz checkWinBack
    inc cnt, cnt % 8
    jmp checkWinFwd
checkWinBack:
    movm b0, a2
checkWinBackStep:
    sub b0, dirD
    jnc checkWinBackRead
    dec b1, b1 % 8
checkWinBackRead:
    psam b0, b2 % 8
    ldsm v, v % 8
    cmp v, player
    jnz checkWinDirDone
    inc cnt, cnt % 8
    jmp checkWinBackStep
checkWinDirDone:
    cpi cnt, 4
    jnc checkWinYes
    cpi dirD, 1
    jz checkWinSet8
    cpi dirD, 8
    jz checkWinSet9
    cpi dirD, 9
    jz checkWinSet7
    ret
checkWinSet8:
    ldi dirD, 8
    jmp checkWinDir
checkWinSet9:
    ldi dirD, 9
    jmp checkWinDir
checkWinSet7:
    ldi dirD, 7
    jmp checkWinDir
checkWinYes:
    ldi win, 1
    ret

;--- t3 = 1 if no column has room left ---
boardFull:
    ldi col, 0
boardFullLoop:
    call findDrop
    cpi t3, 0
    jnz boardFullNo
    inc col, col % 8
    cpi col, 7
    jc boardFullLoop
    ldi t3, 1
    ret
boardFullNo:
    ldi t3, 0
    ret

;--- choose the column for the watch -> aiCol ---
aiChoose:
    ldi player, 2               ;can the watch win?
    call aiFindWin
    cpi aiCol, 15
    jnz aiChooseDone
    ldi player, 1               ;must it block?
    call aiFindWin
    cpi aiCol, 15
    jnz aiChooseDone
    ldi mL, 15                  ;fallback: first column with room
    ldi kind, 0
aiChoosePref:
    call prefCol
    call findDrop
    cpi t3, 0
    jz aiChooseNext
    cpi mL, 15
    jnz aiChooseSafety
    mov mL, col
aiChooseSafety:
    cpi row, 0                  ;nothing above: safe
    jz aiChooseTake
    ldi vz, 0                   ;would it let the player win above?
    ldi v, 2
    psam a0, a2 % 8
    stsm v, vz % 8
    sbi a0, 8
    jnc aiChooseAbove
    dec a1, a1 % 8
aiChooseAbove:
    ldi v, 1
    psam a0, a2 % 8
    stsm v, vz % 8
    ldi player, 1
    call checkWin
    ldi v, 0
    psam a0, a2 % 8
    stsm v, vz % 8
    adi a0, 8
    jnc aiChooseBelow
    inc a1, a1 % 8
aiChooseBelow:
    psam a0, a2 % 8
    stsm v, vz % 8
    cpi win, 0
    jz aiChooseTake
aiChooseNext:
    inc kind, kind % 8
    cpi kind, 7
    jc aiChoosePref
    mov aiCol, mL
    ret
aiChooseTake:
    mov aiCol, col
aiChooseDone:
    ret

;--- column where 'player' would win -> aiCol (15 = none) ---
aiFindWin:
    ldi aiCol, 15
    ldi vz, 0
    ldi col, 0
aiFindWinLoop:
    call findDrop
    cpi t3, 0
    jz aiFindWinNext
    mov v, player
    psam a0, a2 % 8
    stsm v, vz % 8
    call checkWin
    ldi v, 0
    psam a0, a2 % 8
    stsm v, vz % 8
    cpi win, 0
    jz aiFindWinNext
    mov aiCol, col
    ret
aiFindWinNext:
    inc col, col % 8
    cpi col, 7
    jc aiFindWinLoop
    ret

;--- col = preferred column number 'kind' (3, 2, 4, 1, 5, 0, 6) ---
prefCol:
    mov t0, kind
    add t0, kind
    ijmr t0
    ldi col, 3
    ret
    ldi col, 2
    ret
    ldi col, 4
    ret
    ldi col, 1
    ret
    ldi col, 5
    ret
    ldi col, 0
    ret
    ldi col, 6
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
strVier:
    ds "VIER"
strGewinnt:
    ds "GEWINNT"
strMenu:
    ds "<UHR  2SP>"
strPlayer:
    ds "SPIELER "
strWins:
    ds "GEWINNT!"
strYou:
    ds "DU"
strYouWin:
    ds "GEWINNST!"
strWatch:
    ds "DIE UHR"
strDraw:
    ds "REMIS!"
strStand:
    ds "STAND "
strStart:
    ds "START"
