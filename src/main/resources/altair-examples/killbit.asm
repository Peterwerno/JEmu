; BIT HUNT - for the Altair 8800 in JEmu
;
; A lit bit runs across the address lamps A15..A8. Flip the sense switch
; under it (switches 15..8, up or down) to put it out. Miss, and you light
; another one. When all lamps are dark, the panel flashes and a new bit
; starts.
;
; The idea is the famous "Kill the Bit" by Dean McDaniel (1975); this is
; a new program for JEmu. The lamps show the pattern because the program
; reads memory at the address in D,E again and again (LDAX D).

        ORG  0
START:  LXI  SP,STACK
        IN   0FFH            ; the sense switches as they are now
        STA  OLD
        LXI  D,8000H         ; D = the pattern on A15..A8
        MVI  C,0

NEXT:   MVI  B,40            ; how long the pattern stays in one place
        CALL SHOW
        IN   0FFH            ; which switches were flipped?
        MOV  C,A
        LXI  H,OLD
        XRA  M
        MOV  M,C             ; remember them for the next time
        MVI  C,0
        XRA  D               ; flipped switches toggle their bit
        RRC                  ; and the pattern moves one lamp to the right
        MOV  D,A
        ORA  A
        JNZ  NEXT

WIN:    MVI  A,8             ; all dark: flash the lamps
FLASH:  PUSH PSW
        MVI  D,0FFH
        MVI  B,20
        CALL SHOW
        MVI  D,0
        MVI  B,20
        CALL SHOW
        POP  PSW
        DCR  A
        JNZ  FLASH
        JMP  START

; shows D,E on the address lamps for B times 256 rounds
SHOW:   LDAX D
        LDAX D
        LDAX D
        LDAX D
        DCR  C
        JNZ  SHOW
        DCR  B
        JNZ  SHOW
        RET

OLD:    DB   0
STACK   EQU  100H
        END  START
