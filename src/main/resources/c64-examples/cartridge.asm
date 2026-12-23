; JEMU CARTRIDGE - your own 8 KB module for the expansion port
; JEmu example (https://jemu.org) - free to use
;
; In JEmu: Examples > JEMU CARTRIDGE assembles it, plugs it in and switches
; the C64 on. A source that starts at $8000 with the "CBM80" signature is
; always treated as a cartridge: edit it, press Cmd/Ctrl+R, and File > Save
; assembled program writes a .crt file that other emulators understand too.
;
; At power on the KERNAL looks for "CBM80" at $8004. If it is there, it
; jumps through the vector at $8000 - before anything else is set up, so
; the cartridge initialises the machine itself. This one then starts BASIC
; as usual and adds a few coloured lines; BASIC has 30719 bytes, because
; the cartridge sits at $8000.

BASVEC  = $E453         ; BASIC: copy its vectors to $0300
BASINIT = $E3BF         ; BASIC: initialise the zero page
BANNER  = $E422         ; BASIC: clear the screen, print the start message
READY   = $E386         ; BASIC: "READY." and the input loop

        * = $8000
        .word cold      ; cold start (power on, reset)
        .word warm      ; warm start (RUN/STOP + RESTORE)
        .byte $C3, $C2, $CD, $38, $30   ; "CBM80" with the top bit set on CBM

cold    sei
        jsr IOINIT      ; CIAs, timers, keyboard
        jsr RAMTAS      ; tests the RAM (stops at the cartridge), sets the screen
        jsr RESTOR      ; KERNAL vectors
        jsr CINT        ; VIC, screen editor
        cli
        jsr BASVEC
        jsr BASINIT
        jsr BANNER      ; **** COMMODORE 64 BASIC V2 **** ...
        ldx #0
-       lda lines,x     ; our lines, with colour codes in the text
        beq +
        jsr CHROUT
        inx
        bne -
+       ldx #$FB
        txs
        jmp READY

warm    jmp ($A002)     ; BASIC's own warm start

lines   .byte $0D
        .byte $05       ; white
        .text " JEMU CARTRIDGE IN THE EXPANSION PORT"
        .byte $0D, $9E  ; yellow
        .text " 8 KB AT $8000, STARTED BY THE KERNAL"
        .byte $0D, $99  ; light green
        .text " WRITTEN WITH THE JEMU ASSEMBLER"
        .byte $0D, $9A  ; light blue (the normal text colour)
        .byte 0
