; HELLO 6502 - a scrolling message on the KIM-1 display
; JEmu example, https://jemu.org - free to use
;
; The KIM-1 has no display controller: the program lights one digit
; at a time and switches through all six fast enough for the eye.
; Load hello6502.ptp in JEmu (File > Load program) and press GO,
; or type the bytes in with AD / DA / +. ST stops it.

SAD     = $1740         ; port A: segments a..g (bits 0..6)
PADD    = $1741         ; port A direction
SBD     = $1742         ; port B: bits 1..4 select the digit (4..9)
PBDD    = $1743         ; port B direction
POS     = $00           ; first character shown
CNT     = $01           ; frames until the text moves on
DLY     = $02           ; delay counter

        * = $0200
0200 A9 7F    START   LDA #$7F
0202 8D 41 17         STA PADD        ; segment lines are outputs
0205 A9 1E            LDA #$1E
0207 8D 43 17         STA PBDD        ; digit select lines are outputs
020A A9 00            LDA #0
020C 85 00            STA POS
020E A9 64    LOOP    LDA #100        ; 100 frames = about 1/4 second
0210 85 01            STA CNT
0212 A2 00    FRAME   LDX #0          ; digit 0..5, left to right
0214 A4 00            LDY POS
0216 8A       DIGIT   TXA
0217 0A               ASL A
0218 18               CLC
0219 69 09            ADC #9          ; 9, 11 .. 19 -> digits 4..9
021B 8D 42 17         STA SBD         ; select the digit first ...
021E B9 46 02         LDA MSG,Y
0221 8D 40 17         STA SAD         ; ... then light its segments
0224 A9 30            LDA #$30
0226 85 02            STA DLY
0228 C6 02    WAIT    DEC DLY         ; about 0.4 ms
022A D0 FC            BNE WAIT
022C A9 00            LDA #0
022E 8D 40 17         STA SAD         ; dark before the next digit
0231 C8               INY
0232 E8               INX
0233 E0 06            CPX #6
0235 D0 DF            BNE DIGIT
0237 C6 01            DEC CNT
0239 D0 D7            BNE FRAME
023B E6 00            INC POS
023D A5 00            LDA POS
023F C9 0D            CMP #13         ; length of the message
0241 D0 CB            BNE LOOP
0243 4C 00 02         JMP START

; segments:  bit 0 = a (top), 1 = b, 2 = c, 3 = d (bottom), 4 = e, 5 = f, 6 = g (middle)
;            "H   E   L   L   O       6   5   0   2"
0246 76 79 38 38 3F 00 7D 6D 3F 5B 00 00 00   MSG
0253 76 79 38 38 3F 00                        ; first 6 again, so the window never wraps
