; Mastermind for the Busicom 141-PF (JEmu example)
;
; The calculator thinks of a code of 4 digits from 1 to 6 (digits may
; repeat). Type 4 digits and press = (C or CE clears the entry). The
; printer answers with your guess and two numbers:
;
;     1 2 3 4    1 1       first: right digit in the right place
;     1 5 5 6    0 2       then:  right digit in the wrong place
;     2 6 1 5    4 0  =    solved
;          4         T     after 4 tries
;
; After 10 tries without success the code is printed in red. The code is
; taken from a counter that runs while the calculator waits for a key.
; Keys are read between the printed lines; a key typed while the printer
; works counts when the line is done.
;
; Hardware: see zahlenraten.asm (same keyboard, printer and drum routines).
; Registers: P0 = $00, P1 = $10, P2 = $20 (ports); work: R6-R15.
; RAM0 register 0 chars 0-3: the guess; register 1: the line to print
; (char 0 = last column, status 0 = symbol in column 18); register 2 chars
; 0-3: the code; register 3 chars 0-3: counter (digits 1-6), 4: game
; started, 5: digits entered, 6/7: tries (BCD).

        ORG 0
START:  FIM P0, $00
        FIM P1, $10
        FIM P2, $20
        FIM P4, $30             ; counter = 1111
INIT:   SRC P4
        LDM 1
        WRM
        INC R9
        CLC
        LDM 4
        SUB R9
        JCN AN, INIT

NEWGAME:
        FIM P4, $34             ; not started, nothing entered, tries = 0
NG1:    SRC P4
        CLB
        WRM
        INC R9
        CLC
        LDM 8
        SUB R9
        JCN AN, NG1

; after printing: a key typed while the printer was busy is a new key -
; unless it is still the = or + that started the line
AFTERPRINT:
        JMS SCAN
        JCN AZ, WAITKEY
        CLC
        LDM 2
        SUB R10
        JCN AN, AFTER1          ; not column 2
        CLC
        LDM 3
        SUB R11
        JCN AZ, WAITUP          ; = is still held
        JUN KEY
AFTER1: CLC
        LDM 3
        SUB R10
        JCN AN, KEY             ; not column 3
        CLC
        LDM 1
        SUB R11
        JCN AZ, WAITUP          ; + is still held
        JUN KEY

WAITUP: JMS BUMP                ; wait until no key is pressed
        JMS SCAN
        JCN AN, WAITUP
WAITKEY:
        JMS BUMP                ; wait for a key
        JMS SCAN
        JCN AZ, WAITKEY

KEY:    FIM P4, $34             ; first key of a game: the counter is the code
        SRC P4
        RDM
        JCN AN, KEYGO
        LDM 1
        WRM
        FIM P4, $30
KEYCP:  SRC P4                  ; register 3 chars 0-3 -> register 2
        RDM
        XCH R6
        LDM 2
        XCH R8
        SRC P4
        LD R6
        WRM
        LDM 3
        XCH R8
        INC R9
        CLC
        LDM 4
        SUB R9
        JCN AN, KEYCP
KEYGO:  JUN ACTION

; ----------------------------------------------------------------------
; BUMP: the counter in RAM0 register 3 chars 0-3, each digit 1..6
; ----------------------------------------------------------------------
BUMP:   FIM P4, $30
BUMP1:  SRC P4
        RDM
        IAC
        XCH R6
        CLC
        LDM 7
        SUB R6
        JCN AZ, BUMP2           ; 7: back to 1, carry to the next digit
        LD R6
        WRM
        BBL 0
BUMP2:  LDM 1
        WRM
        INC R9
        CLC
        LDM 4
        SUB R9
        JCN AN, BUMP1
        BBL 0

; ----------------------------------------------------------------------
; KSHIFT: clock the carry into the keyboard column shifter
; HSHIFT: clock the carry into the hammer shifter
; ----------------------------------------------------------------------
KSHIFT: TCC                     ; ACC = carry
        RAL                     ; data is bit 1
        IAC                     ; + keyboard clock
        SRC P0
        WRR
        LDM 0
        WRR
        BBL 0

HSHIFT: LDM 1
        RAL                     ; 2 + carry
        RAL                     ; 4 + 2 * carry: hammer clock + data
        SRC P0
        WRR
        LDM 0
        WRR
        BBL 0

; ----------------------------------------------------------------------
; SCAN: ACC = 1 and R10 = column (0..7), R11 = row (0..3) if exactly one
; row of a column is pressed, else ACC = 0
; ----------------------------------------------------------------------
SCAN:   FIM P3, $06             ; ten 1s: no column selected
SCAN1:  STC
        JMS KSHIFT
        ISZ R7, SCAN1
        CLC                     ; a 0 selects column 0
        JMS KSHIFT
        CLB
        XCH R10
SCAN2:  SRC P1
        RDR                     ; the rows of this column
        JCN AN, SCAN3
        STC                     ; next column
        JMS KSHIFT
        INC R10
        LD R10
        RAL                     ; column 8: done
        JCN C0, SCAN2
        BBL 0
SCAN3:  KBP                     ; 1 2 4 8 -> 1 2 3 4, more rows -> 15
        IAC                     ; 15 -> 0 with carry: two keys at once
        JCN C1, SCAN4
        DAC
        DAC                     ; row 0..3
        XCH R11
        BBL 1
SCAN4:  BBL 0

        ORG $100
; ----------------------------------------------------------------------
; PRINT one line: RAM0 register 1 chars 0..len-1 = digits (char 0 is the
; last column), R11 = len, R9 = symbol in column 17 (row 0..12, 15 none),
; RAM0 register 1 status 0 = symbol in column 18, R6 = 1 for red.
; Waits for the drum index, then fills the hammer shifter for each of the
; 13 rows while the drum is between rows and fires when the row arrives.
; ----------------------------------------------------------------------
PRINT:
PSYNC:  JCN TZ, PSYNC           ; wait until the row under the hammers has passed
        SRC P2
        RDR
        RAR                     ; carry = index
        JCN C1, PSTART
PNEXT:  JCN TN, PNEXT           ; wait for the next row
        JUN PSYNC
PSTART: CLB
        XCH R8                  ; row 0 comes next

PROW:   CLB
        XCH R10                 ; digit 0 = column 15
PDIGIT: CLC
        LD R10
        SUB R11                 ; carry = 1: no digit there
        JCN C1, PBLANK
        LD R10
        XCH R3
        SRC P1                  ; RAM0 register 1, char R10
        LDM 0
        XCH R3
        RDM
        CLC
        SUB R8                  ; this digit in this row?
        JCN AN, PBLANK
        STC
        JUN PSHIFT
PBLANK: CLC
PSHIFT: JMS HSHIFT
        INC R10
        LD R10
        IAC                     ; carry after the 15th digit
        JCN C0, PDIGIT
        CLC                     ; hammer shifter bit 2: not used
        JMS HSHIFT
        SRC P1                  ; column 18: status 0 of register 1
        RD0
        CLC
        SUB R8
        JCN AN, P18NO
        STC
        JUN P18
P18NO:  CLC
P18:    JMS HSHIFT
        LD R9                   ; column 17
        CLC
        SUB R8
        JCN AN, P17NO
        STC
        JUN P17
P17NO:  CLC
P17:    JMS HSHIFT

PWAIT:  JCN TN, PWAIT           ; wait for the row
        CLC
        LDM 2                   ; fire, bit 0 = red
        ADD R6
        SRC P0
        WMP
PDONE:  JCN TZ, PDONE           ; until the row has passed
        LDM 0
        WMP
        INC R8
        CLC
        LDM 13
        SUB R8
        JCN AN, PROW            ; next row

        LDM 8                   ; advance the paper
        WMP
PADV1:  JCN TN, PADV1
PADV2:  JCN TZ, PADV2
        LDM 0
        WMP
        BBL 0

; ----------------------------------------------------------------------

; ----------------------------------------------------------------------
; ACTION: what the key means, from the table KEYS (index row * 8 + column)
; ----------------------------------------------------------------------
        ORG $200
ACTION: CLC
        LD R11
        RAR                     ; ACC = row / 2, carry = row & 1
        XCH R6
        TCC
        RAR
        RAR                     ; ACC = (row & 1) * 8
        ADD R10                 ; + column
        XCH R1
        LDM 14                  ; KEYS is at $2E0
        ADD R6
        XCH R0
        FIN P4                  ; R8 R9 = the table byte
        FIM P0, $00
        LDM 6
        ADD R9                  ; carry: 10 or more
        JCN C1, NODIGIT
        LD R9                   ; a digit: only 1..6
        JCN AZ, BACK
        CLC
        LDM 6
        SUB R9
        JCN C0, BACK
        LD R9
        XCH R11                 ; the digit
        FIM P4, $35             ; how many are entered?
        SRC P4
        RDM
        XCH R10
        CLC
        LDM 4
        SUB R10
        JCN AZ, BACK            ; already 4
        LD R10                  ; guess char n = digit
        XCH R9
        LDM 0
        XCH R8
        SRC P4
        LD R11
        WRM
        INC R10
        FIM P4, $35
        SRC P4
        LD R10
        WRM
        JUN WAITUP

NODIGIT:
        CLC
        LDM 10
        SUB R9
        JCN AZ, SUBMIT
        CLC
        LDM 11
        SUB R9
        JCN AN, BACK            ; other keys do nothing
        FIM P4, $35             ; C, CE: clear the entry
        SRC P4
        CLB
        WRM
BACK:   JUN WAITUP

SUBMIT: FIM P4, $35             ; only with 4 digits
        SRC P4
        RDM
        XCH R10
        CLC
        LDM 4
        SUB R10
        JCN AN, BACK
        JUN GUESS

; what the keys mean: 0..9 digit, 10 guess (= +), 11 clear (C CE), 15 nothing
        ORG $2E0
KEYS:   DB 15, 15, 15, 15,  9,  8,  7, 15      ; row 0: CM sqrt diamond -  9 8 7 sign
        DB 15, 15, 15, 10,  6,  5,  4, 15      ; row 1: RM % / +  6 5 4 EX
        DB 15, 15, 15, 15,  3,  2,  1, 11      ; row 2: M- M=- * diamond  3 2 1 CE
        DB 15, 15, 10, 15, 15, 15,  0, 11      ; row 3: M+ M=+ = 000 . 00 0 C

; ----------------------------------------------------------------------
; GUESS: count the try, score it, print it
; ----------------------------------------------------------------------
        ORG $300
GUESS:  FIM P4, $36             ; tries + 1 (BCD)
        SRC P4
        RDM
        IAC
        DAA
        WRM
        INC R9
        SRC P4
        RDM
        XCH R6
        LDM 0
        ADD R6
        DAA
        WRM

        JMS SCORE               ; R12 right place, R13 wrong place
        JMS FILL
        FIM P4, $10             ; char 0: wrong place
        SRC P4
        LD R13
        WRM
        FIM P4, $12             ; char 2: right place
        SRC P4
        LD R12
        WRM
        FIM P4, $00             ; the guess
        JMS COPY4
        LDM 13
        XCH R11
        LDM 0
        XCH R6
        LDM 15                  ; = if solved
        XCH R9
        CLC
        LDM 4
        SUB R12
        JCN AN, GUESS1
        LDM 8
        XCH R9
GUESS1: JMS PRINT
        CLC
        LDM 4
        SUB R12
        JCN AZ, SOLVED
        FIM P4, $37             ; 10 tries?
        SRC P4
        RDM
        JCN AN, LOST
        FIM P4, $35             ; next guess
        SRC P4
        CLB
        WRM
        JUN AFTERPRINT

SOLVED: JMS FILL                ; the number of tries with T
        FIM P4, $36
        SRC P4
        RDM
        XCH R6
        INC R9
        SRC P4
        RDM
        XCH R7
        FIM P4, $10
        SRC P4
        LD R6
        WRM
        INC R9
        SRC P4
        LD R7
        WRM
        SRC P1
        LDM 7                   ; T
        WR0
        LDM 1
        XCH R11
        LD R7
        JCN AZ, SOLVED1
        LDM 2
        XCH R11
SOLVED1:
        LDM 15
        XCH R9
        LDM 0
        XCH R6
        JMS PRINT
        JUN NEWGAME

LOST:   JMS FILL                ; the code in red
        FIM P4, $20
        JMS COPY4
        LDM 13
        XCH R11
        LDM 15
        XCH R9
        LDM 1
        XCH R6
        JMS PRINT
        JUN NEWGAME

; ----------------------------------------------------------------------
; SCORE: R12 = digits in the right place, R13 = right digits in the wrong
; place (guess: register 0 chars 0-3, code: register 2 chars 0-3)
; ----------------------------------------------------------------------
SCORE:  CLB
        XCH R12
        FIM P4, $00
SCORE1: SRC P4                  ; guess digit i
        RDM
        XCH R6
        LDM 2
        XCH R8
        SRC P4                  ; code digit i
        RDM
        CLC
        SUB R6
        JCN AN, SCORE2
        INC R12
SCORE2: LDM 0
        XCH R8
        INC R9
        CLC
        LDM 4
        SUB R9
        JCN AN, SCORE1

        CLB                     ; R13 = sum over d = 1..6 of min(count in guess, count in code)
        XCH R13
        LDM 1
        XCH R14
SCORE3: CLB
        XCH R10                 ; in the guess
        CLB
        XCH R11                 ; in the code
        FIM P4, $00
SCORE4: SRC P4
        RDM
        CLC
        SUB R14
        JCN AN, SCORE5
        INC R10
SCORE5: LDM 2
        XCH R8
        SRC P4
        RDM
        CLC
        SUB R14
        JCN AN, SCORE6
        INC R11
SCORE6: LDM 0
        XCH R8
        INC R9
        CLC
        LDM 4
        SUB R9
        JCN AN, SCORE4
        CLC
        LD R10
        SUB R11                 ; carry: guess >= code
        LD R11
        JCN C1, SCORE7
        LD R10
SCORE7: CLC
        ADD R13
        XCH R13
        INC R14
        CLC
        LDM 7
        SUB R14
        JCN AN, SCORE3
        CLC                     ; wrong place = common - right place
        LD R13
        SUB R12
        XCH R13
        BBL 0

; ----------------------------------------------------------------------
; FILL: the print line empty (15 = no digit), no symbol in column 18
; COPY4: the 4 digits at R8 R9 (chars 0-3) to the columns of the guess
; (print chars 12, 10, 8, 6)
; ----------------------------------------------------------------------
FILL:   FIM P4, $10
FILL1:  SRC P4
        LDM 15
        WRM
        INC R9
        CLC
        LDM 13
        SUB R9
        JCN AN, FILL1
        SRC P1
        LDM 15
        WR0
        BBL 0

COPY4:  LDM 12
        XCH R14
COPY1:  SRC P4
        RDM
        XCH R6
        LD R14
        XCH R3
        SRC P1                  ; print char R14
        LDM 0
        XCH R3
        LD R6
        WRM
        INC R9
        LD R14
        DAC
        DAC
        XCH R14
        CLC
        LDM 4
        SUB R9
        JCN AN, COPY1
        BBL 0
