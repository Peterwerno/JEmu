; JEMU NES - a program of its own for the Nintendo Entertainment System
; JEmu example (https://jemu.org) - free to use
;
; The classic split screen: a title that stays put while the playfield
; scrolls under it, timed with the sprite 0 hit. A ball moves with the
; joypad, A beeps on the first pulse channel, B changes the ball's colour.
; No CHR ROM: the program writes its tiles - JEmu's own font - into the
; cartridge's CHR RAM.
;
; In JEmu: File > Examples > JEMU NES assembles and starts it; File > Save
; assembled program writes a .nes file (NROM, 16 KB, CHR RAM) for other
; emulators or a flash cartridge. The PPU and APU registers (PPUCTRL,
; OAMDMA, JOY1 ...) are known by name.

OAM     = $0200         ; the sprite table, copied to the PPU every frame
FRAME   = $10           ; set by the NMI once a frame
PAD     = $11           ; the buttons: A B Select Start Up Down Left Right
LAST    = $12           ; the buttons of the frame before
SCROLL  = $13           ; horizontal scroll, low byte
SCROLLH = $14           ; ... and which nametable
COLOUR  = $15           ; the ball's palette
PTR     = $16           ; a pointer (2 bytes)

        * = $C000

RESET   sei
        cld
        ldx #$40
        stx JOY2        ; no frame counter interrupt
        ldx #$FF
        txs
        inx
        stx PPUCTRL     ; no NMI yet
        stx PPUMASK     ; display off
        stx DMC_FREQ
        bit PPUSTATUS
@vbl1   bit PPUSTATUS   ; the PPU needs two frames to wake up
        bpl @vbl1
        lda #0
        tax
@clear  sta $00,x       ; clear the RAM
        sta $0100,x
        sta $0300,x
        sta $0400,x
        sta $0500,x
        sta $0600,x
        sta $0700,x
        lda #$FF
        sta OAM,x       ; all sprites below the screen
        lda #0
        inx
        bne @clear
@vbl2   bit PPUSTATUS
        bpl @vbl2

        ; the 32 colours
        lda #$3F
        sta PPUADDR
        lda #$00
        sta PPUADDR
        ldx #0
@pal    lda PALETTE,x
        sta PPUDATA
        inx
        cpx #32
        bne @pal

        ; tiles 1-5 into CHR RAM from $0010
        lda #$00
        sta PPUADDR
        lda #$10
        sta PPUADDR
        ldx #0
@tiles  lda TILES,x
        sta PPUDATA
        inx
        cpx #5*16
        bne @tiles

        ; the font: tiles 32-95 at $0200, one plane (colour 1)
        lda #$02
        sta PPUADDR
        lda #$00
        sta PPUADDR
        lda #<FONT
        sta PTR
        lda #>FONT
        sta PTR+1
        ldx #64
@char   ldy #0
@plane0 lda (PTR),y
        sta PPUDATA
        iny
        cpy #8
        bne @plane0
        lda #0
        ldy #8
@plane1 sta PPUDATA
        dey
        bne @plane1
        clc
        lda PTR
        adc #8
        sta PTR
        bcc @next
        inc PTR+1
@next   dex
        bne @char

        ; both nametables: three rows of text (or blank), a line, the board
        lda #$20
        jsr SCREEN
        lda #$24
        jsr SCREEN
        ; the text into the first one: the title in row 2, the help in row 4
        ; (rows 0-1 and the last ones are hidden on many TVs)
        lda #$20
        sta PPUADDR
        lda #$40
        sta PPUADDR
        ldx #0
@title  lda TITLE,x
        sta PPUDATA
        inx
        cpx #32
        bne @title
        lda #$20
        sta PPUADDR
        lda #$80
        sta PPUADDR
        ldx #0
@help   lda HELP,x
        sta PPUDATA
        inx
        cpx #32
        bne @help
        ; attributes of the first nametable: rows 2-3 palette 1 (yellow)
        lda #$23
        sta PPUADDR
        lda #$C0
        sta PPUADDR
        lda #%01010000
        ldx #8
@attr   sta PPUDATA
        dex
        bne @attr

        ; sprite 0: on the line under the text, behind it (invisible)
        lda #39
        sta OAM+0
        lda #5
        sta OAM+1
        lda #$20
        sta OAM+2
        lda #248
        sta OAM+3
        ; the ball
        lda #120
        sta OAM+4
        lda #3
        sta OAM+5
        lda #0
        sta OAM+6       ; palette 0, in front
        lda #128
        sta OAM+7

        lda #%00000001  ; pulse 1 on
        sta SND_CHN
        lda #%10000000  ; NMI on, sprites and background from $0000
        sta PPUCTRL
        lda #%00011110  ; background and sprites, also in the left column
        sta PPUMASK

; ------------------------------------------------------------ main loop

LOOP    lda FRAME       ; wait for the NMI
        beq LOOP
        lda #0
        sta FRAME
        sta PPUSCROLL   ; the title is not scrolled
        sta PPUSCROLL
        lda #%10000000
        sta PPUCTRL
@wait0  bit PPUSTATUS   ; wait until the sprite 0 flag of the last frame is gone ...
        bvs @wait0
@wait1  bit PPUSTATUS   ; ... and set again: the beam is at the line
        bvc @wait1
        lda SCROLL      ; from here on the playfield scrolls
        sta PPUSCROLL
        lda #0
        sta PPUSCROLL
        lda SCROLLH
        ora #%10000000
        sta PPUCTRL

        inc SCROLL      ; one pixel a frame, through both nametables
        bne @pad
        lda SCROLLH
        eor #1
        sta SCROLLH

@pad    lda PAD         ; move the ball
        and #%00001000  ; up
        beq @down
        lda OAM+4
        cmp #48
        bcc @down
        dec OAM+4
@down   lda PAD
        and #%00000100
        beq @left
        lda OAM+4
        cmp #214
        bcs @left
        inc OAM+4
@left   lda PAD
        and #%00000010
        beq @right
        lda OAM+7
        cmp #1
        bcc @right
        dec OAM+7
@right  lda PAD
        and #%00000001
        beq @buttons
        lda OAM+7
        cmp #248
        bcs @buttons
        inc OAM+7

@buttons lda LAST       ; newly pressed buttons
        eor #$FF
        and PAD
        tax
        and #%10000000  ; A: a beep that fades out
        beq @b
        lda #%10000011  ; duty 50 %, envelope (decays), period 3
        sta SQ1_VOL
        lda #$08        ; no sweep
        sta SQ1_SWEEP
        lda #$FD        ; 1789773 / 16 / ($FD + 1) = 440 Hz
        sta SQ1_LO
        lda #$08        ; long length, period high 0
        sta SQ1_HI
@b      txa
        and #%01000000  ; B: the next colour
        beq @done
        inc COLOUR
        lda COLOUR
        and #3
        sta OAM+6
@done   lda PAD
        sta LAST
        jmp LOOP

; ------------------------------------------------------------ subroutines

; a nametable (A = $20 or $24): 5 blank rows, the line, 24 rows of board
SCREEN  sta PPUADDR
        lda #0
        sta PPUADDR
        ldx #160
        lda #0
@blank  sta PPUDATA
        dex
        bne @blank
        ldx #32
        lda #4
@line   sta PPUDATA
        dex
        bne @line
        ldy #24
@row    ldx #32
@col    txa
        sta PTR
        tya
        eor PTR
        and #1
        clc
        adc #1          ; tile 1 or 2
        sta PPUDATA
        dex
        bne @col
        dey
        bne @row
        ldx #64         ; attributes: palette 0
        lda #0
@attr   sta PPUDATA
        dex
        bne @attr
        rts

; the NMI: sprites to the PPU, read the joypad
NMI     pha
        txa
        pha
        lda #>OAM
        sta OAMDMA
        lda #1
        sta JOY1
        lda #0
        sta JOY1
        ldx #8
@bit    lda JOY1
        lsr a
        rol PAD
        dex
        bne @bit
        lda #1
        sta FRAME
        pla
        tax
        pla
IRQ     rti

; ------------------------------------------------------------ data

PALETTE .byte $0F,$30,$11,$01, $0F,$28,$11,$01, $0F,$30,$11,$01, $0F,$30,$11,$01
        .byte $0F,$28,$27,$30, $0F,$2A,$1A,$30, $0F,$31,$21,$30, $0F,$25,$15,$30

        ; tile 1: a light diamond on blue, tile 2 the other way round
TILES   .byte $00,$18,$3C,$7E,$7E,$3C,$18,$00, $FF,$FF,$FF,$FF,$FF,$FF,$FF,$FF
        .byte $FF,$E7,$C3,$81,$81,$C3,$E7,$FF, $FF,$FF,$FF,$FF,$FF,$FF,$FF,$FF
        ; tile 3: the ball (colours 1, 2, 3)
        .byte $3C,$66,$DB,$FF,$FF,$FF,$7E,$3C, $00,$18,$3C,$00,$00,$00,$00,$00
        ; tile 4: the line under the text (colour 2)
        .byte $00,$00,$00,$00,$00,$00,$00,$00, $00,$00,$00,$00,$00,$00,$FF,$FF
        ; tile 5: sprite 0 - one solid row that meets the line
        .byte $00,$00,$00,$00,$00,$00,$00,$FF, $00,$00,$00,$00,$00,$00,$00,$00

TITLE   .text "      JEMU  -  NES IN JAVA      "
HELP    .text " PAD MOVES  A BEEPS  B COLOURS  "

FONT
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; space
        .byte $10,$10,$10,$10,$10,$00,$10,$00   ; !
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; "
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; #
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; $
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; %
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; &
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; '
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; (
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; )
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; *
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; +
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; ,
        .byte $00,$00,$00,$7C,$00,$00,$00,$00   ; -
        .byte $00,$00,$00,$00,$00,$00,$10,$00   ; .
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; /
        .byte $38,$44,$4C,$54,$64,$44,$38,$00   ; 0
        .byte $10,$30,$10,$10,$10,$10,$38,$00   ; 1
        .byte $38,$44,$04,$18,$20,$40,$7C,$00   ; 2
        .byte $38,$44,$04,$18,$04,$44,$38,$00   ; 3
        .byte $08,$18,$28,$48,$7C,$08,$08,$00   ; 4
        .byte $7C,$40,$78,$04,$04,$44,$38,$00   ; 5
        .byte $18,$20,$40,$78,$44,$44,$38,$00   ; 6
        .byte $7C,$04,$08,$10,$20,$20,$20,$00   ; 7
        .byte $38,$44,$44,$38,$44,$44,$38,$00   ; 8
        .byte $38,$44,$44,$3C,$04,$08,$30,$00   ; 9
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; :
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; ;
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; <
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; =
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; >
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; ?
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; @
        .byte $38,$44,$44,$7C,$44,$44,$44,$00   ; A
        .byte $78,$44,$44,$78,$44,$44,$78,$00   ; B
        .byte $38,$44,$40,$40,$40,$44,$38,$00   ; C
        .byte $78,$44,$44,$44,$44,$44,$78,$00   ; D
        .byte $7C,$40,$40,$78,$40,$40,$7C,$00   ; E
        .byte $7C,$40,$40,$78,$40,$40,$40,$00   ; F
        .byte $38,$44,$40,$5C,$44,$44,$3C,$00   ; G
        .byte $44,$44,$44,$7C,$44,$44,$44,$00   ; H
        .byte $38,$10,$10,$10,$10,$10,$38,$00   ; I
        .byte $1C,$08,$08,$08,$08,$48,$30,$00   ; J
        .byte $44,$48,$50,$60,$50,$48,$44,$00   ; K
        .byte $40,$40,$40,$40,$40,$40,$7C,$00   ; L
        .byte $44,$6C,$54,$54,$44,$44,$44,$00   ; M
        .byte $44,$64,$54,$4C,$44,$44,$44,$00   ; N
        .byte $38,$44,$44,$44,$44,$44,$38,$00   ; O
        .byte $78,$44,$44,$78,$40,$40,$40,$00   ; P
        .byte $38,$44,$44,$44,$54,$48,$34,$00   ; Q
        .byte $78,$44,$44,$78,$50,$48,$44,$00   ; R
        .byte $3C,$40,$40,$38,$04,$04,$78,$00   ; S
        .byte $7C,$10,$10,$10,$10,$10,$10,$00   ; T
        .byte $44,$44,$44,$44,$44,$44,$38,$00   ; U
        .byte $44,$44,$44,$44,$44,$28,$10,$00   ; V
        .byte $44,$44,$44,$54,$54,$54,$28,$00   ; W
        .byte $44,$44,$28,$10,$28,$44,$44,$00   ; X
        .byte $44,$44,$28,$10,$10,$10,$10,$00   ; Y
        .byte $7C,$04,$08,$10,$20,$40,$7C,$00   ; Z
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; [
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; \
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; ]
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; ^
        .byte $00,$00,$00,$00,$00,$00,$00,$00   ; _

        * = $FFFA       ; the vectors
        .word NMI, RESET, IRQ
