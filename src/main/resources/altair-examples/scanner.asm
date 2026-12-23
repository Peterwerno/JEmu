; SCANNER - for the Altair 8800 in JEmu
;
; A light runs back and forth over the address lamps A15..A8.
; The sense switches 15..8 set the speed: all down is fast, more
; switches up make it slower.

        ORG  0
START:  LXI  SP,STACK
        LXI  D,0100H         ; D = the lamp, starting at A8
        MVI  C,0

LEFT:   CALL WAIT
        MOV  A,D
        RLC
        MOV  D,A
        CPI  80H
        JNZ  LEFT
RIGHT:  CALL WAIT
        MOV  A,D
        RRC
        MOV  D,A
        CPI  01H
        JNZ  RIGHT
        JMP  LEFT

; shows D on the lamps; the sense switches make it longer
WAIT:   IN   0FFH
        RRC                  ; at least 1, at most 128 + 8 rounds
        RRC
        ANI  3FH
        ADI  8
        MOV  B,A
SHOW:   LDAX D
        LDAX D
        LDAX D
        LDAX D
        DCR  C
        JNZ  SHOW
        DCR  B
        JNZ  SHOW
        RET

STACK   EQU  100H
        END  START
