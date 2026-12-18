; RASTER BARS - colour bars with the raster interrupt
; JEmu example (https://jemu.org) - free to use
;
; In JEmu: Examples > RASTER BARS assembles and starts it. To change it,
; save the source (Examples > Save its source), edit it in any editor and
; press Cmd/Ctrl+R (File > Assemble again and run).
;
; The program prints a message, installs its own interrupt routine and
; returns to BASIC - the bars keep running while you type.
; RUN/STOP + RESTORE (Esc + Page Up) switches them off.

IRQVEC  = $0314         ; the KERNAL jumps through this vector on an interrupt
BORDER  = $D020
BGCOL   = $D021
RASTER  = $D012         ; the line the VIC is drawing now
TOPLINE = 122           ; first raster line of the bars (the text starts at 51)
LINES   = 100           ; colour changes (a bad line costs the CPU 40 cycles: then one takes two lines)

        * = $0801
        .basic          ; the BASIC line 10 SYS 2061, so RUN starts the program

start   ldx #0
-       lda message,x   ; print the message with the KERNAL (CHROUT = $FFD2)
        beq +
        jsr CHROUT
        inx
        bne -
+       sei             ; no interrupts while we change the vector
        lda #$7F
        sta $DC0D       ; no timer interrupts from CIA 1 ...
        lda $DC0D       ; ... and none waiting
        lda #<irq
        sta IRQVEC
        lda #>irq
        sta IRQVEC+1
        lda #TOPLINE
        sta RASTER      ; interrupt in this line
        lda $D011
        and #$7F        ; bit 8 of the line number = 0
        sta $D011
        lda #1
        sta $D01A       ; raster interrupt on
        cli
        rts             ; back to BASIC

; the interrupt routine: a new colour in every raster line
irq     lda #1
        sta $D019       ; acknowledge the raster interrupt
        lda #LINES
        sta count
        ldy offset
@line   lda RASTER
-       cmp RASTER      ; wait for the next line
        beq -
        tya
        lsr             ; each colour for two lines
        tax
        lda colours,x
        sta BORDER
        sta BGCOL
        iny
        tya
        and #63         ; 32 colours, then from the start
        tay
        dec count
        bne @line
        lda #14         ; the usual light blue border ...
        sta BORDER
        lda #6          ; ... and blue background
        sta BGCOL
        dec speed       ; the bars move every second frame
        bpl @done
        lda #1
        sta speed
        lda offset
        clc
        adc #1
        and #63
        sta offset
@done   jmp $EA31       ; on into the KERNAL's interrupt: cursor, keyboard, clock

offset  .byte 0
speed   .byte 1
count   .byte 0
colours .byte 0, 11, 12, 15, 1, 15, 12, 11      ; grey
        .byte 0, 6, 14, 3, 1, 3, 14, 6          ; blue
        .byte 0, 9, 8, 7, 1, 7, 8, 9            ; brown and yellow
        .byte 0, 2, 10, 13, 1, 13, 10, 2        ; red and green

message .text 147, 13                           ; 147 clears the screen
        .text "     JEMU 6502 ASSEMBLER DEMO", 13, 13
        .text "  RASTER BARS IN THE BORDER AND", 13
        .text "  BEHIND THE TEXT - JUST TYPE AWAY!", 13, 0
