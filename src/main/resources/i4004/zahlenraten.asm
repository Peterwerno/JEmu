; Zahlenraten - a guessing game for the Busicom 141-PF (JEmu example)
;
; The calculator thinks of a number from 0 to 99. Type a guess (one or two
; digits) and press = or +. The printer answers on the paper:
;     37  +      the number is bigger
;     62  -      the number is smaller (in red)
;     50  =      found it - then the number of tries with T
; C or CE clears the guess. The number is taken from a counter that runs
; while the calculator waits for a key, so it depends on your timing.
;
; Hardware of the 141-PF (see Busicom141PF.java):
;   ROM0 port: bit 0 keyboard shifter clock, bit 1 data, bit 2 hammer shifter clock
;   ROM1 port: keyboard rows of the selected column (column = shifter output 0)
;   ROM2 port: bit 0 drum index (the gap before row 0)
;   TEST pin:  0 while a drum row is under the hammers (13 rows of 28 ms)
;   RAM0 port: bit 0 red ribbon, bit 1 fire the hammers, bit 3 paper advance
;
; Registers: P0 = $00 (ROM0 / RAM0 port, also FIN table pointer), P1 = $10
; (ROM1 port, RAM0 register 1 = the number to print), P2 = $20 (ROM2 port),
; R12 R13 guess (units, tens), R14 R15 the number, R6 R7 R8 R9 R10 R11 work.
; Keys are read only between the printed lines; a key typed while the
; printer works counts when the line is done.
; RAM0 register 3: char 0/1 counter, 2/3 tries, 4 game started.

KEYCLK  EQU 1           ; ROM0 port bits
HAMCLK  EQU 4

        ORG 0
START:  FIM P0, $00
        FIM P1, $10
        FIM P2, $20

NEWGAME:
        FIM P4, $32             ; tries = 0, not started
        SRC P4
        CLB
        WRM
        INC R9
        SRC P4
        WRM
        INC R9
        SRC P4
        WRM
        CLB
        XCH R12                 ; guess = 0
        CLB
        XCH R13

; after printing: a key typed while the printer was busy is a new key -
; unless it is still the = or + of the guess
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

KEY:    FIM P4, $34             ; first key of a game: the counter is the number
        SRC P4
        RDM
        JCN AN, KEYGO           ; game already started
        LDM 1
        WRM
        FIM P4, $30
        SRC P4
        RDM
        XCH R14
        INC R9
        SRC P4
        RDM
        XCH R15
KEYGO:  JUN ACTION

; ----------------------------------------------------------------------
; BUMP: counter in RAM0 register 3, chars 0 (units) and 1 (tens), 00..99
; ----------------------------------------------------------------------
BUMP:   FIM P4, $30
        SRC P4
        RDM
        IAC
        DAA                     ; 10 -> 0, carry
        WRM
        INC R9
        SRC P4
        RDM
        XCH R6
        LDM 0
        ADD R6                  ; tens + carry
        DAA
        WRM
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
        LD R12                  ; a digit: shift it in
        XCH R13
        LD R9
        XCH R12
        JUN WAITUP
NODIGIT:
        CLC
        LDM 10
        SUB R9
        JCN AZ, GUESS
        CLC
        LDM 11
        SUB R9
        JCN AN, BACK            ; other keys do nothing
        CLB                     ; C, CE: clear the guess
        XCH R12
        CLB
        XCH R13
BACK:   JUN WAITUP

GUESS:  FIM P4, $32             ; tries + 1 (BCD)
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

        LD R12                  ; the guess into RAM0 register 1
        SRC P1
        WRM
        INC R3
        SRC P1
        LD R13
        WRM
        LDM 0
        XCH R3
        SRC P1
        LDM 15                  ; no symbol in column 18
        WR0
        LDM 1
        XCH R11
        LD R13
        JCN AZ, COMPARE
        LDM 2
        XCH R11

COMPARE:
        CLC
        LD R13
        SUB R15
        JCN C0, BIGGER          ; guess < number
        JCN AN, SMALLER
        CLC
        LD R12
        SUB R14
        JCN C0, BIGGER
        JCN AN, SMALLER

        LDM 8                   ; found: =
        XCH R9
        LDM 0
        XCH R6
        JMS PRINT
        FIM P4, $32             ; then the tries with T
        SRC P4
        RDM
        SRC P1
        WRM
        INC R9
        SRC P4
        RDM
        XCH R6
        INC R3
        SRC P1
        LD R6
        WRM
        LDM 0
        XCH R3
        SRC P1
        LDM 7                   ; T
        WR0
        LDM 1
        XCH R11
        LD R6
        JCN AZ, TRIES
        LDM 2
        XCH R11
TRIES:  LDM 15
        XCH R9
        LDM 0
        XCH R6
        JMS PRINT
        JUN NEWGAME

BIGGER: LDM 1                   ; +
        XCH R9
        LDM 0
        XCH R6
        JMS PRINT
        JUN AGAIN
SMALLER:
        LDM 2                   ; - in red
        XCH R9
        LDM 1
        XCH R6
        JMS PRINT
AGAIN:  CLB
        XCH R12
        CLB
        XCH R13
        JUN AFTERPRINT

; what the keys mean: 0..9 digit, 10 guess (= +), 11 clear (C CE), 15 nothing
        ORG $2E0
KEYS:   DB 15, 15, 15, 15,  9,  8,  7, 15      ; row 0: CM sqrt diamond -  9 8 7 sign
        DB 15, 15, 15, 10,  6,  5,  4, 15      ; row 1: RM % / +  6 5 4 EX
        DB 15, 15, 15, 15,  3,  2,  1, 11      ; row 2: M- M=- * diamond  3 2 1 CE
        DB 15, 15, 10, 15, 15, 15,  0, 11      ; row 3: M+ M=+ = 000 . 00 0 C
