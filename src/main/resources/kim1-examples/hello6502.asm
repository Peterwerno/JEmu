; HELLO 6502 - a scrolling message on the KIM-1 display
; JEmu example, https://jemu.org - free to use
;
; The KIM-1 has no display controller: the program lights one digit
; at a time and switches through all six fast enough for the eye.
; In JEmu: Examples > HELLO 6502, or open this source with File > Assemble
; and run (the KIM-1 monitor names like SCAND are known). ST (Esc) stops it.
; hello6502.lst has the same program with addresses and bytes, for typing
; it in with AD / DA / +.

SAD     = $1740         ; port A: segments a..g (bits 0..6)
PADD    = $1741         ; port A direction
SBD     = $1742         ; port B: bits 1..4 select the digit (4..9)
PBDD    = $1743         ; port B direction
POS     = $00           ; first character shown
CNT     = $01           ; frames until the text moves on
DLY     = $02           ; delay counter

        * = $0200
START   LDA #$7F
        STA PADD        ; segment lines are outputs
        LDA #$1E
        STA PBDD        ; digit select lines are outputs
        LDA #0
        STA POS
LOOP    LDA #100        ; 100 frames = about 1/4 second
        STA CNT
FRAME   LDX #0          ; digit 0..5, left to right
        LDY POS
DIGIT   TXA
        ASL A
        CLC
        ADC #9          ; 9, 11 .. 19 -> digits 4..9
        STA SBD         ; select the digit first ...
        LDA MSG,Y
        STA SAD         ; ... then light its segments
        LDA #$30
        STA DLY
WAIT    DEC DLY         ; about 0.4 ms
        BNE WAIT
        LDA #0
        STA SAD         ; dark before the next digit
        INY
        INX
        CPX #6
        BNE DIGIT
        DEC CNT
        BNE FRAME
        INC POS
        LDA POS
        CMP #13         ; length of the message
        BNE LOOP
        JMP START

; segments:  bit 0 = a (top), 1 = b, 2 = c, 3 = d (bottom), 4 = e, 5 = f, 6 = g (middle)
;            "H   E   L   L   O       6   5   0   2"
MSG     .byte $76,$79,$38,$38,$3F,$00,$7D,$6D,$3F,$5B,$00,$00,$00
        .byte $76,$79,$38,$38,$3F,$00         ; first 6 again, so the window never wraps
