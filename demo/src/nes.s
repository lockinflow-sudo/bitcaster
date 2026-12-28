; Robot Hop: Relay Ridge. Shared-screen co-op for up to four on a vertically mirrored NROM board.
; P3 and P4 need a Four Score.
OAM = $0200
SAVE = $6000
dead = $0300             ; 32 slots per kind of object
taken = $0320
used = $0340

STAR = 1                 ; as in course.py
SPRING = 2
BOLT = 3
MAGNET = 4
LASTS = 150              ; ten seconds, counted every fourth frame

.segment "HEADER"
  .byte "NES", $1A, 1, 1, $03, 0
  .res 8, 0

.segment "ZEROPAGE"
frame: .res 1
ready: .res 1
four: .res 1             ; a Four Score is connected
won: .res 1
joined: .res 4
pad: .res 4
fresh: .res 4
last: .res 4
sign: .res 2             ; what the Four Score sends after the pads
px: .res 4
py: .res 4
fraction: .res 4
velocity: .res 4         ; signed quarters of a pixel
grounded: .res 4
facing: .res 4
colour: .res 4
shield: .res 4
power: .res 4
timer: .res 4
scroll: .res 1           ; low 8 bits of camera position
camera: .res 1           ; whole tile position
stream: .res 1           ; pending column, zero if none
ptr: .res 2
chime: .res 1
score: .res 3
best: .res 3
music: .res 1
beat: .res 1
step: .res 1
hud: .res 56
jingle: .res 1
cycle: .res 1            ; where this frame's sprites start
temp: .res 1
tries: .res 1
prev: .res 1
obj: .res 1
sx: .res 1
sy: .res 1
pose: .res 1
attr: .res 1
sprite: .res 1

.segment "CODE"
reset:
  sei
  cld
  ldx #$40
  stx $4017
  ldx #$FF
  txs
  inx
  stx $2000
  stx $2001
  stx $4010
  bit $2002
: bit $2002
  bpl :-
  txa
: sta $00, x
  sta OAM, x
  sta dead, x
  inx
  bne :-
: bit $2002
  bpl :-

  lda #$3F
  sta $2006
  stx $2006
: lda palette, x
  sta $2007
  inx
  cpx #32
  bne :-

  lda #$20
  sta $2006
  lda #0
  sta $2006
  sta ptr
  lda #>map
  sta ptr+1
  ldx #8
  ldy #0
: lda (ptr), y
  sta $2007
  iny
  bne :-
  inc ptr+1
  dex
  bne :-

  ; Load the best score, or start a new save.
  ldx #2
: lda SAVE, x
  cmp magic, x
  bne new_save
  dex
  bpl :-
  ldx #2
: lda SAVE+3, x
  sta best, x
  dex
  bpl :-
  bmi start
new_save:
  jsr write_save
start:
  lda #<columns
  sta ptr
  lda #>columns
  sta ptr+1
  lda #24
  sta px
  lda #176
  sta py
  lda #1
  sta music
  sta beat
  sta joined
  ldx #3
: txa
  sta colour,x
  dex
  bpl :-
  lda #$0F
  sta $4015
  jsr draw
  inc ready
  lda #$88
  sta $2000
main:
: lda ready
  bne :-
  inc frame
  jsr read_pads
  lda won
  beq @play
  lda fresh
  ora fresh+1
  ora fresh+2
  ora fresh+3
  and #$10
  beq @render
  jmp reset
@play:
  ldx #3
@join:
  lda joined,x
  bne @move
  lda fresh,x
  beq @move
  inc joined,x           ; drop in beside P1
  lda px
  clc
  adc spread,x
  cmp #224
  bcc :+
  lda px
  sbc spread,x
: sta px,x
  lda #112
  sta py,x
  lda #60
  sta shield,x
@move:
  jsr move
  dex
  bpl @join
  jsr follow
@render:
  jsr draw
  jsr sound
  inc ready
  jmp main

; VRAM writes fit in vblank. The first sprite marks the bottom of the fixed HUD.
.macro address value
  lda #>value
  sta $2006
  lda #<value
  sta $2006
.endmacro
nmi:
  pha
  txa
  pha
  tya
  pha
  bit $2002
  lda ready
  bne :+
  jmp @scroll
: lda #0
  sta $2003
  lda #>OAM
  sta $4014
  address $2032
  .repeat 3, i
    lda score+i
    clc
    adc #1
    sta $2007
  .endrepeat
  address $203B
  .repeat 3, i
    lda best+i
    clc
    adc #1
    sta $2007
  .endrepeat
  address $2042
  .repeat 28, i
    lda hud+i
    sta $2007
  .endrepeat
  address $2062
  .repeat 28, i
    lda hud+28+i
    sta $2007
  .endrepeat
  lda stream
  bne :+
  jmp @scroll
:
  lda #$8C               ; write one column vertically into the offscreen nametable
  sta $2000
  lda stream
  and #32
  lsr
  lsr
  lsr
  ora #$20
  sta $2006
  lda stream
  and #31
  ora #$C0
  sta $2006
  ldy #0
  .repeat 24
    lda (ptr),y
    sta $2007
    iny
  .endrepeat
  ; Update palette quadrants before the first of four new columns appears.
  lda stream
  and #3
  bne @advance
  lda stream
  and #32
  lsr
  lsr
  lsr
  ora #$23
  sta $2006
  lda stream
  lsr
  lsr
  tax
  and #7
  ora #$E8
  sta $2006
  lda crate_palette,x
  sta $2007
@advance:
  clc
  lda ptr
  adc #24
  sta ptr
  bcc :+
  inc ptr+1
: lda #0
  sta stream
@scroll:
  lda #$88
  sta $2000
  lda #0
  sta $2005
  sta $2005
  lda #$1E
  sta $2001
: bit $2002
  bvs :-
  lda camera
  and #32
  lsr
  lsr
  lsr
  lsr
  lsr
  ora #$88
  ldx scroll
: bit $2002
  bmi @done
  bvc :-
  sta $2000
  stx $2005
  lda #0
  sta $2005
@done:
  lda #0
  sta ready
  pla
  tay
  pla
  tax
  pla
irq:
  rti

read_pads:
  ldx #3
: lda pad,x
  sta last,x
  dex
  bpl :-
  lda #1
  sta $4016
  lsr
  sta $4016
  ; A Four Score sends P1, P3 and its own signature on one port, and P2, P4 and another on the other.
  ldx #1
@port:
  jsr read_byte
  sta pad,x
  jsr read_byte
  sta pad+2,x
  jsr read_byte
  sta sign,x
  dex
  bpl @port
  ldy #0
  lda sign
  cmp #$10
  bne @without
  lda sign+1
  cmp #$20
  bne @without
  iny
  bne @known
@without:
  sty pad+2
  sty pad+3
  sty joined+2
  sty joined+3
@known:
  sty four
  ldx #3
: lda last,x
  eor #$FF
  and pad,x
  sta fresh,x
  dex
  bpl :-
  rts

read_byte:
  lda #1
  sta temp
: lda $4016,x
  and #3
  cmp #1
  rol temp
  bcc :-
  lda temp
  rts

; Look up the height under the robot's centre, including sub-tile camera motion.
floor_at:
  sta temp
  lda scroll
  and #7
  clc
  adc temp
  adc #8
  lsr
  lsr
  lsr
  clc
  adc camera
  tay
  lda floors,y
  rts

move_done:
  rts
move:
  lda joined,x
  beq move_done
  lda power,x
  beq :+
  lda frame
  and #3
  bne :+
  dec timer,x
  bne :+
  lda #0
  sta power,x
: lda shield,x
  beq :+
  dec shield,x
: lda fresh,x
  and #$20
  beq :+
  lda colour,x
  clc
  adc #1
  cmp #4
  bcc @set
  lda #0
@set:
  sta colour,x
: lda fresh,x
  and #$10
  beq :+
  lda music
  eor #1
  sta music
: lda #1
  sta tries
  lda pad,x
  and #$40
  beq :+
  inc tries
: lda power,x
  cmp #BOLT
  bne @walk
  inc tries
@walk:
  lda pad,x
  and #3
  beq @jump
  cmp #1
  bne @left
  lda #0
  sta facing,x
  lda px,x
  cmp #239
  bcs @jump
  adc #1
  jmp @test
@left:
  lda #$40
  sta facing,x
  lda px,x
  beq @jump
  sec
  sbc #1
@test:
  jsr floor_at
  cmp py,x
  bcc @jump
  lda temp
  sta px,x
  dec tries
  bne @walk
@jump:
  lda fresh,x
  bpl @fall
  lda grounded,x
  beq @fall
  lda power,x
  cmp #SPRING
  beq :+
  lda #<-22
  bne :++
: lda #<-27
: sta velocity,x
  lda #$84
  sta $4000
  lda #$9B
  sta $4001
  lda notes+32
  sta $4002
  lda notes+33
  ora #8
  sta $4003
@fall:
  lda #0
  sta grounded,x
  inc velocity,x
  lda velocity,x
  clc
  adc fraction,x
  tay
  and #3
  sta fraction,x
  tya
  cmp #$80
  ror
  cmp #$80
  ror
  clc
  adc py,x
  sta py,x
  lda px,x
  jsr floor_at
  cmp py,x
  beq @land
  bcs @done
@land:
  sta py,x
  lda #0
  sta fraction,x
  sta velocity,x
  inc grounded,x
@done:
  rts

; The leader scrolls right. Bring a straggler back above the left edge.
follow:
  ldx #4
@leader:
  dex
  bmi @done
  lda joined,x
  beq @leader
  lda camera
  cmp #160
  bcs @finish
  lda px,x
  cmp #145
  bcc @leader
  sbc #144
  sta tries
@shift:
  inc scroll
  lda scroll
  and #7
  bne @carry
  inc camera
  lda camera
  clc
  adc #33
  cmp #64
  bcc @carry
  cmp #192
  bcs @carry
  sta stream
@carry:
  ldx #4
: dex
  lda joined,x
  beq @next
  lda px,x
  beq @warp
  dec px,x
  jmp @next
@warp:
  lda #40
  sta px,x
  lda #112
  sta py,x
  lda #0
  sta velocity,x
  sta grounded,x
  lda #60
  sta shield,x
@next:
  cpx #0
  bne :-
  dec tries
  bne @shift
@done:
  rts
@finish:
  lda px,x
  cmp #192
  bcc @leader
  inc won
  lda #0
  ldx #3
: sta shield,x
  sta power,x
  dex
  bpl :-
  jmp reward

; Convert world tile to screen X. Carry set for a clipped object.
project:
  sec
  sbc camera
  cmp #32
  bcs @out
  asl
  asl
  asl
  sta temp
  lda scroll
  and #7
  sta prev
  lda temp
  sec
  sbc prev
  cmp #240
@out:
  rts

touching:
  lda px,x
  sec
  sbc sx
  clc
  adc #12
  cmp #25
  bcs @miss
  lda py,x
  sec
  sbc sy
  clc
  adc #14
  cmp #27
@miss:
  rts

objects:
  ldx #0
@bot:
  stx obj
  lda dead,x
  beq :+
  jmp @skip
:
  lda bots,x
  jsr project
  bcc :+
  jmp @skip
:
  lda frame
  lsr
  and #31
  cmp #16
  bcc :+
  eor #31
: clc
  adc temp
  sec
  sbc prev
  sec
  sbc #8
  cmp #240
  bcs @skip
  sta sx
  lda #179
  sta sy
  lda #16
  sta pose
  lda #1
  sta attr
  ldx #4
@check:
  dex
  lda joined,x
  beq @next
  lda power,x
  cmp #STAR
  bne :+
  jsr touching
  bcs @next
  bcc @smash
: lda shield,x
  bne @next
  jsr touching
  bcs @next
  lda py,x
  cmp #169
  bcs @hurt
  lda velocity,x
  bmi @next
  lda #<-18
  sta velocity,x
@smash:
  ldy obj
  lda #1
  sta dead,y
  jsr reward
  jmp @skip
@hurt:
  lda #80
  sta shield,x
  lda #<-14
  sta velocity,x
  lda #0
  sta grounded,x
  sta power,x
  lda px,x
  sec
  sbc #18
  bcs :+
  lda #0
: sta px,x
  lda #$88
  sta $400C
  lda #$06
  sta $400E
  lda #$10
  sta $400F
@next:
  cpx #0
  bne @check
  jsr metasprite
@skip:
  ldx obj
  inx
  cpx #bots_end-bots
  beq :+
  jmp @bot
: ldx #0
@gem:
  stx obj
  lda taken,x
  bne @advance
  lda gems,x
  jsr project
  bcs @advance
  sta sx
  lda gem_y,x
  sta sy
  ldx #4
@grab:
  dex
  lda joined,x
  beq @miss
  lda power,x
  cmp #MAGNET
  bne :++
  lda px,x               ; a magnet reaches seven tiles each way, at any height
  sec
  sbc sx
  bcs :+
  eor #$FF
  adc #1
: cmp #56
  bcc @got
: jsr touching
  bcc @got
@miss:
  cpx #0
  bne @grab
  ldy sprite
  lda frame
  lsr
  lsr
  lsr
  lsr
  and #1
  clc
  adc sy
  sta OAM,y
  lda #12
  sta OAM+1,y
  lda #2
  sta OAM+2,y
  lda sx
  clc
  adc #4
  sta OAM+3,y
  jsr next_slot
  jmp @advance
@got:
  ldx obj
  inc taken,x
  jsr reward
@advance:
  ldx obj
  inx
  cpx #gems_end-gems
  beq :+
  jmp @gem
:

  ldx #0
@power:
  stx obj
  lda used,x
  bne @last
  lda powers,x
  jsr project
  bcs @last
  sta sx
  lda frame
  lsr
  lsr
  lsr
  and #3
  cmp #3                 ; float up and down by two pixels
  bne :+
  lda #1
: clc
  adc power_y,x
  sta sy
  ldx #4
@take:
  dex
  lda joined,x
  beq :+
  jsr touching
  bcc @have
: cpx #0
  bne @take
  ldx obj
  ldy power_kind,x
  lda kind_palette-1,y
  sta attr
  tya
  asl
  asl
  clc
  adc #20
  sta pose
  jsr metasprite
  jmp @last
@have:
  ldy obj
  lda #1
  sta used,y
  lda power_kind,y
  sta power,x
  lda #LASTS
  sta timer,x
  lda #16
  sta jingle
@last:
  ldx obj
  inx
  cpx #powers_end-powers
  bne @power
  rts

; Sprite Y was just filled. Zero stays with the scroll split.
next_slot:
  iny
  iny
  iny
  iny
  bne :+
  ldy #4
: sty sprite
  rts

reward:
  ldx #2                ; add one, a digit at a time
: inc score, x
  lda score, x
  cmp #10
  bne :+
  lda #0
  sta score, x
  dex
  bpl :-
: lda #6
  sta chime
  ldx #34
  jsr ding

  ldx #0
: lda score, x
  cmp best, x
  bcc @done
  bne @record
  inx
  cpx #3
  bne :-
@done:
  rts
@record:
  ldx #2
: lda score, x
  sta best, x
  dex
  bpl :-
write_save:
  ldx #2
: lda best, x
  sta SAVE+3, x
  lda magic, x
  sta SAVE, x
  dex
  bpl :-
  rts

ding:                   ; X is the note's offset
  lda #$86
  sta $4000
  lda #$08
  sta $4001
  lda notes, x
  sta $4002
  lda notes+1, x
  ora #$08
  sta $4003
  rts

draw:
  ldx #3
@panel:
  stx obj
  ldy offset,x
  lda #14
  sta tries
  lda joined,x
  bne @playing
  cpx #2
  bcc @open
  lda four
  bne @open
: lda off_text,y         ; no Four Score
  sta hud,y
  iny
  dec tries
  bne :-
  beq @after
@open:
  lda join_text,y
  sta hud,y
  iny
  dec tries
  bne @open
  beq @after
@playing:
  lda panels,y
  sta hud,y
  iny
  dec tries
  bne @playing
  ldy offset,x
  lda pad,x
  sta temp
  ldx #0
@key:
  lda masks,x
  and temp
  beq :+
  lda keys_lit,x
  bne :++
: lda keys_dim,x
: sta hud+3,y
  iny
  inx
  cpx #10
  bne @key
@after:
  ldx obj
  dex
  bpl @panel
  lda won
  beq @sprites
  ldx #27
: lda win_text,x
  sta hud+28,x
  dex
  bpl :-
@sprites:
  lda #$F0
  ldx #0
: sta OAM,x
  inx
  inx
  inx
  inx
  bne :-
  lda #44
  sta OAM
  lda #20
  sta OAM+1
  lda #$20
  sta OAM+2
  lda #12
  sta OAM+3
  ; The NES draws eight sprites on a line. With three or more robots, start somewhere else
  ; each frame so they take turns instead of one always missing.
  lda #4
  ldy joined+1
  beq :+
  ldy joined+2
  bne @turn
  ldy joined+3
  bne @turn
: ldy joined+2
  beq @first
  ldy joined+3
  beq @first
@turn:
  lda cycle
  clc
  adc #68
  sta cycle
  bne @first
  lda #4
@first:
  sta sprite
  ldx #0
@robot:
  stx obj
  lda joined,x
  beq @next
  jsr badge
  ldx obj
  lda shield,x
  and #4
  bne @next
  lda px,x
  sta sx
  lda py,x
  sta sy
  ldy colour,x
  lda power,x
  cmp #STAR
  bne :+
  lda frame
  lsr
  lsr
  and #3
  tay
: tya
  ora facing,x
  sta attr
  lda #8
  ldy grounded,x
  beq @render
  lda pad,x
  and #3
  beq @render
  lda frame
  and #8
  lsr
@render:
  sta pose
  lda facing,x
  beq :+
  inc pose
: jsr metasprite
@next:
  ldx obj
  inx
  cpx #4
  bne @robot
  lda won
  bne :+
  jmp objects
: rts

metasprite:
  ldy sprite
  ldx #0
: lda sy
  clc
  adc tile_y,x
  sec
  sbc #1
  sta OAM,y
  lda pose
  eor tile_order,x
  sta OAM+1,y
  lda attr
  sta OAM+2,y
  lda sx
  clc
  adc tile_x,x
  sta OAM+3,y
  jsr next_slot
  inx
  cpx #4
  bne :-
  rts

; The power-up a robot has, over its head. It blinks when it's about to run out.
badge:
  ldy power,x
  beq @done
  lda timer,x
  cmp #30
  bcs :+
  lda frame
  and #8
  bne @done
: lda kind_palette-1,y
  sta attr
  tya
  clc
  adc #39
  sta temp
  ldy sprite
  lda py,x
  sec
  sbc #11
  sta OAM,y
  lda temp
  sta OAM+1,y
  lda attr
  sta OAM+2,y
  lda px,x
  clc
  adc #4
  sta OAM+3,y
  jmp next_slot
@done:
  rts

sound:
  lda jingle
  beq :+
  dec jingle
  lda jingle
  and #3
  cmp #3
  bne :+
  lda jingle
  lsr
  lsr
  tay
  ldx fanfare,y
  jsr ding
: lda chime
  beq :+
  dec chime
  bne :+
  ldx #36
  jsr ding
: lda music
  bne :+
  lda #$80
  sta $4008
  rts
: dec beat
  bne :+
  lda #12
  sta beat
  lda step
  asl a
  tax
  lda #$14
  sta $4008
  lda notes, x
  sta $400A
  lda notes+1, x
  ora #$08
  sta $400B
  inc step
  lda step
  and #15
  sta step
: rts

magic: .byte "RH1"
palette:
  .byte $21,$30,$01,$28, $21,$2A,$1A,$0C, $21,$3A,$27,$17, $21,$38,$16,$06
  .byte $21,$2B,$30,$0F, $21,$26,$30,$0F, $21,$28,$30,$0F, $21,$13,$30,$0F
tile_x: .byte 0,8,0,8
tile_y: .byte 0,0,8,8
tile_order: .byte 0,1,2,3
offset: .byte 0,14,28,42
spread: .byte 0,22,44,66
masks: .byte 2,1,8,4,32,32,16,16,64,128
kind_palette: .byte 2,0,1,3
fanfare: .byte 22,4,2,0  ; played from the end
panels: .incbin "build/nes_panels.bin"
keys_dim: .incbin "build/nes_keys_dim.bin"
keys_lit: .incbin "build/nes_keys_lit.bin"
join_text: .incbin "build/nes_join.bin"
off_text: .incbin "build/nes_off.bin"
win_text: .incbin "build/nes_win.bin"
crate_palette: .incbin "build/nes_palette_row.bin"
floors: .incbin "build/nes_floor.bin"
bots: .incbin "build/nes_bots.bin"
bots_end:
gems: .incbin "build/nes_gems.bin"
gems_end:
gem_y: .incbin "build/nes_gem_y.bin"
powers: .incbin "build/nes_powers.bin"
powers_end:
power_kind: .incbin "build/nes_power_kind.bin"
power_y: .incbin "build/nes_power_y.bin"
notes: .incbin "build/nes_notes.bin"
.align 256
map: .incbin "build/nes_map.bin"
columns: .incbin "build/nes_columns.bin", 64*24

.segment "VECTORS"
  .word nmi, reset, irq
.segment "CHARS"
  .incbin "build/nes_tiles.bin"
