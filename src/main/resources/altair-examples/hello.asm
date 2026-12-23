; HELLO - for the Altair 8800 in JEmu
;
; Greets you on the terminal (88-2SIO serial board, ports 10H/11H) and
; then echoes what you type, in capitals - as an old Teletype would.

SIOST   EQU  10H             ; status: bit 0 = key received, bit 1 = ready to send
SIODA   EQU  11H             ; data

        ORG  0
START:  LXI  SP,STACK
        MVI  A,03H           ; reset the 2SIO
        OUT  SIOST
        MVI  A,15H           ; 8 bits, no parity, 1 stop bit
        OUT  SIOST
        LXI  H,MSG
        CALL PRINT

ECHO:   CALL GETCH
        CPI  'a'             ; small letters become capitals
        JC   SEND
        CPI  'z'+1
        JNC  SEND
        SUI  20H
SEND:   CALL PUTCH
        CPI  0DH             ; after RETURN also a line feed
        JNZ  ECHO
        MVI  A,0AH
        CALL PUTCH
        JMP  ECHO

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

PRINT:  MOV  A,M             ; text at HL up to a 0
        ORA  A
        RZ
        CALL PUTCH
        INX  H
        JMP  PRINT

MSG:    DB   0DH,0AH,'HELLO FROM THE ALTAIR 8800!',0DH,0AH
        DB   'TYPE SOMETHING, I WILL ECHO IT.',0DH,0AH,0AH,0
STACK   EQU  200H
        END  START
