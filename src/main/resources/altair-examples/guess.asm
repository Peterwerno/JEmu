; GUESS - for the Altair 8800 in JEmu
;
; The Altair thinks of a number from 1 to 100 and you guess it on the
; terminal. It tells you whether your guess is too big or too small.

SIOST   EQU  10H
SIODA   EQU  11H

        ORG  0
START:  LXI  SP,STACK
        MVI  A,03H
        OUT  SIOST
        MVI  A,15H
        OUT  SIOST
        LXI  H,TITLE
        CALL PRINT

GAME:   LXI  H,THINK         ; "press a key": the time until the key
        CALL PRINT           ; is the random number
        MVI  B,1
RANDOM: INR  B
        MOV  A,B
        CPI  101
        JC   RAND2
        MVI  B,1
RAND2:  IN   SIOST
        RRC
        JNC  RANDOM
        IN   SIODA
        MOV  A,B
        STA  SECRET
        XRA  A
        STA  TRIES
        LXI  H,ASK
        CALL PRINT

TRY:    LXI  H,PROMPT
        CALL PRINT
        CALL NUMBER          ; A = the number typed (0 if none)
        ORA  A
        JZ   TRY
        MOV  C,A
        LDA  TRIES
        INR  A
        STA  TRIES
        LDA  SECRET
        CMP  C
        JZ   RIGHT
        LXI  H,BIG           ; secret < guess: too big
        JC   SAY
        LXI  H,SMALL
SAY:    CALL PRINT
        JMP  TRY

RIGHT:  LXI  H,YES
        CALL PRINT
        LDA  TRIES
        CALL DECOUT
        LXI  H,TRIES2
        CALL PRINT
        JMP  GAME

; reads digits up to RETURN, returns the value (max. 255) in A
NUMBER: MVI  C,0
NUM1:   CALL GETCH
        CPI  0DH
        JZ   NUMEND
        CPI  08H             ; backspace: start the number again
        JZ   NUMBS
        CPI  7FH
        JZ   NUMBS
        CPI  '0'
        JC   NUM1
        CPI  '9'+1
        JNC  NUM1
        CALL PUTCH
        SUI  '0'
        MOV  B,A
        MOV  A,C             ; C = C * 10 + digit
        ADD  A
        ADD  A
        ADD  C
        ADD  A
        ADD  B
        MOV  C,A
        JMP  NUM1
NUMBS:  MVI  A,'\'           ; show that the number was cleared
        CALL PUTCH
        MVI  C,0
        JMP  NUM1
NUMEND: LXI  H,CRLF
        CALL PRINT
        MOV  A,C
        RET

; prints A (0..255) in decimal, without leading zeros
DECOUT: MVI  E,0             ; E = 1 once a digit has been printed
        MVI  B,100
        CALL DIGIT
        MVI  B,10
        CALL DIGIT
        ADI  '0'
        JMP  PUTCH
DIGIT:  MVI  C,'0'-1         ; C = digit for B, A = the rest
DIG1:   INR  C
        SUB  B
        JNC  DIG1
        ADD  B
        PUSH PSW
        MOV  A,C
        CPI  '0'
        JNZ  DIG2
        MOV  A,E             ; a zero: only after another digit
        ORA  A
        JZ   DIG3
        MOV  A,C
DIG2:   CALL PUTCH
        MVI  E,1
DIG3:   POP  PSW
        RET

GETCH:  IN   SIOST
        RRC
        JNC  GETCH
        IN   SIODA
        ANI  7FH
        RET

PUTCH:  PUSH PSW
WAITTX: IN   SIOST
        ANI  02H
        JZ   WAITTX
        POP  PSW
        OUT  SIODA
        RET

PRINT:  MOV  A,M
        ORA  A
        RZ
        CALL PUTCH
        INX  H
        JMP  PRINT

TITLE:  DB   0DH,0AH,'GUESS MY NUMBER - ALTAIR 8800',0DH,0AH,0
THINK:  DB   0DH,0AH,'PRESS ANY KEY AND I WILL THINK OF A NUMBER.',0DH,0AH,0
ASK:    DB   'GOT ONE! IT IS FROM 1 TO 100.',0DH,0AH,0
PROMPT: DB   'YOUR GUESS? ',0
BIG:    DB   'TOO BIG.',0DH,0AH,0
SMALL:  DB   'TOO SMALL.',0DH,0AH,0
YES:    DB   'RIGHT! YOU NEEDED ',0
TRIES2: DB   ' TRIES.',0DH,0AH,0
CRLF:   DB   0DH,0AH,0
SECRET: DB   0
TRIES:  DB   0
STACK   EQU  400H
        END  START
