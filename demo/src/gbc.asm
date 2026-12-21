; Robot Hop for Game Boy Color. Assemble with build.sh.

DEF PAD_RIGHT  EQU $01
DEF PAD_LEFT   EQU $02
DEF PAD_A      EQU $10
DEF PAD_B      EQU $20
DEF PAD_SELECT EQU $40
DEF PAD_START  EQU $80

DEF rP1  EQU $FF00
DEF rIF  EQU $FF0F
DEF rNR10 EQU $FF10
DEF rNR21 EQU $FF16
DEF rNR50 EQU $FF24
DEF rLCDC EQU $FF40
DEF rLY  EQU $FF44
DEF rDMA EQU $FF46
DEF rVBK EQU $FF4F
DEF rBCPS EQU $FF68
DEF rOCPS EQU $FF6A
DEF rIE  EQU $FFFF

DEF SAVE EQU $A000      ; battery memory: "RH1", then the best score's three digits
DEF DIM  EQU 24         ; tiles from a dim button to the same button lit
DEF RIGHT_EDGE EQU 144
DEF JUMP EQU $FBC0      ; -4.25 pixels a frame, in 8.8 fixed point
DEF GRAVITY EQU $0040

MACRO copy ; source, destination, bytes
  ld hl, \1
  ld de, \2
  ld bc, \3
  call copy_bytes
ENDM

MACRO colours ; four 24-bit colours
  REPT 4
    DW (\1 >> 19) | ((\1 >> 11 & 31) << 5) | ((\1 >> 3 & 31) << 10)
    SHIFT
  ENDR
ENDM

SECTION "Header", ROM0[$0100]
  nop
  jp reset
  DS $0134 - @, 0       ; no logo, so a real console won't start it
  DB "ROBOT HOP", 0, 0, 0, 0, 0, 0, $C0
  DB 0, 0, 0, $1B, 0, 2, 1, 0, 0, 0, 0, 0  ; MBC5 with 8K of battery memory

SECTION "Variables", WRAM0[$C000]
sprite_table:      DS 160
pad:      DB
fresh:    DB            ; buttons that went down this frame
frame:    DB
robot_x:  DB
robot_y:  DW            ; low byte is the fraction
speed:    DW
before:   DB            ; robot_y before moving
grounded: DB
facing:   DB            ; $20 flips the sprite
walking:  DB
colour:   DB
gem:      DB
chime:    DB            ; frames until the gem's second note
score:    DS 3
best:     DS 3
music:    DB
beat:     DB
step:     DB
hud:      DS 40
variables_end:

SECTION "Copy sprites", HRAM
copy_sprites: DS 10

SECTION "Game", ROM0[$0150]
reset:
  di
  ld sp, $DFFF
.wait
  ldh a, [rLY]
  cp 144
  jr nz, .wait
  xor a
  ldh [rLCDC], a

  ld hl, sprite_table
  ld b, variables_end - sprite_table
.clear
  ld [hl+], a
  dec b
  jr nz, .clear

  ldh [rVBK], a
  copy tiles, $8000, 4096
  copy map, $9800, 576
  ld a, 1
  ldh [rVBK], a
  copy attributes, $9800, 576
  copy sprites, $8000, 13 * 16
  xor a
  ldh [rVBK], a
  copy hud_text, hud, 40
  copy dma_code, copy_sprites, 10

  ld hl, palettes
  ld a, $80
  ldh [rBCPS], a
  ldh [rOCPS], a
  ld b, 24
.background
  ld a, [hl+]
  ldh [rBCPS + 1], a
  dec b
  jr nz, .background
  ld b, 32
.objects
  ld a, [hl+]
  ldh [rOCPS + 1], a
  dec b
  jr nz, .objects

  ; Load the best score, or start a new save.
  ld a, $0A
  ld [$0000], a
  ld hl, SAVE
  ld de, magic
  ld b, 3
.check
  ld a, [de]
  inc de
  cp [hl]
  inc hl
  jr nz, .new
  dec b
  jr nz, .check
  copy SAVE + 3, best, 3
.new
  call write_save

  ld a, 16
  ld [robot_x], a
  ld a, 96
  ld [robot_y + 1], a
  ld a, 1
  ld [music], a
  ld [beat], a
  ld a, $80
  ldh [$FF26], a
  ld a, $77
  ldh [rNR50], a
  ld a, $FF
  ldh [$FF25], a
  ld a, 1
  ldh [rIE], a
  ld a, $93             ; screen, background and sprites on
  ldh [rLCDC], a

main:
  ld hl, frame
  inc [hl]
  call read_pad
  call options
  call move
  call collect
  call draw
  call sound
  xor a
  ldh [rIF], a
  halt                  ; until the screen has been drawn
  nop
  ld a, HIGH(sprite_table)
  call copy_sprites
  ld hl, hud
  ld de, $9800
  ld b, 20
.top
  ld a, [hl+]
  ld [de], a
  inc e
  dec b
  jr nz, .top
  ld e, $20
  ld b, 20
.bottom
  ld a, [hl+]
  ld [de], a
  inc e
  dec b
  jr nz, .bottom
  jr main

dma_code:
  ldh [rDMA], a
  ld a, 40
.wait
  dec a
  jr nz, .wait
  ret
  DS 2, 0

copy_bytes:
  ld a, [hl+]
  ld [de], a
  inc de
  dec bc
  ld a, b
  or c
  jr nz, copy_bytes
  ret

read_pad:
  ld a, $20
  ldh [rP1], a
  REPT 4
    ldh a, [rP1]
  ENDR
  cpl
  and $0F
  ld b, a
  ld a, $10
  ldh [rP1], a
  REPT 6
    ldh a, [rP1]
  ENDR
  cpl
  and $0F
  swap a
  or b
  ld b, a
  ld a, $30
  ldh [rP1], a
  ld a, [pad]
  cpl
  and b
  ld [fresh], a
  ld a, b
  ld [pad], a
  ret

options:
  ld a, [fresh]
  ld b, a
  and PAD_SELECT
  jr z, .start
  ld a, [colour]
  inc a
  cp 3
  jr nz, .set
  xor a
.set
  ld [colour], a
.start
  bit 7, b
  ret z
  ld a, [music]
  xor 1
  ld [music], a
  ret

move:
  xor a
  ld [walking], a
  ld a, [pad]
  ld b, a
  ld c, 1               ; B runs
  and PAD_B
  jr z, .step
  inc c
.step
  bit 0, b
  jr z, .left
  xor a
  ld [facing], a
  inc a
  ld [walking], a
  ld a, [robot_x]
  cp RIGHT_EDGE
  jr z, .left
  inc a
  ld [robot_x], a
.left
  bit 1, b
  jr z, .stepped
  ld a, $20
  ld [facing], a
  ld [walking], a
  ld a, [robot_x]
  and a
  jr z, .stepped
  dec a
  ld [robot_x], a
.stepped
  dec c
  jr nz, .step

  ld a, [fresh]
  and PAD_A
  jr z, .fall
  ld a, [grounded]
  and a
  jr z, .fall
  ld a, LOW(JUMP)
  ld [speed], a
  ld a, HIGH(JUMP)
  ld [speed + 1], a
  ld a, $15             ; slide the pitch up
  ldh [rNR10], a
  ld a, $80
  ldh [rNR10 + 1], a
  ld a, $A1
  ldh [rNR10 + 2], a
  ld a, [notes + 32]
  ldh [rNR10 + 3], a
  ld a, [notes + 33]
  or $80
  ldh [rNR10 + 4], a
.fall
  ld a, [robot_y + 1]
  ld [before], a
  ld hl, speed
  ld a, [hl+]
  ld h, [hl]
  ld l, a
  ld de, GRAVITY
  add hl, de
  ld a, l
  ld [speed], a
  ld a, h
  ld [speed + 1], a
  ld d, h
  ld e, l
  ld hl, robot_y
  ld a, [hl+]
  ld h, [hl]
  ld l, a
  add hl, de
  ld a, l
  ld [robot_y], a
  ld a, h
  ld [robot_y + 1], a

  xor a
  ld [grounded], a
  bit 7, d
  ret nz
  ld hl, floors         ; land on the first floor crossed on the way down
  ld b, 3
.floor
  ld a, [hl+]
  ld d, a
  ld a, [hl+]
  ld e, a
  ld a, [hl+]
  ld c, a
  ld a, [robot_x]
  cp d
  jr c, .next
  cp e
  jr nc, .next
  ld a, [before]
  cp c
  jr z, .above
  jr nc, .next
.above
  ld a, [robot_y + 1]
  cp c
  jr c, .next
  ld a, c
  ld [robot_y + 1], a
  xor a
  ld [robot_y], a
  ld [speed], a
  ld [speed + 1], a
  inc a
  ld [grounded], a
  ret
.next
  dec b
  jr nz, .floor
  ret

gem_position: ; HL points at the gem's x and y
  ld a, [gem]
  add a
  add LOW(gems)
  ld l, a
  ld h, HIGH(gems)
  ret

collect:
  call gem_position
  ld a, [robot_x]
  add 4
  sub [hl]
  jr nc, .right
  cpl
  inc a
.right
  cp 11
  ret nc
  inc hl
  ld a, [robot_y + 1]
  add 4
  sub [hl]
  jr nc, .below
  cpl
  inc a
.below
  cp 11
  ret nc

  ld a, [gem]
  inc a
  cp 6
  jr nz, .set
  xor a
.set
  ld [gem], a
  ld hl, score + 2      ; add one, a digit at a time
  ld b, 3
.digit
  inc [hl]
  ld a, [hl]
  cp 10
  jr nz, .added
  xor a
  ld [hl-], a
  dec b
  jr nz, .digit
.added
  ld a, 6
  ld [chime], a
  ld hl, notes + 34
  call ding

  ld hl, best
  ld de, score
  ld b, 3
.compare
  ld a, [de]
  inc de
  cp [hl]
  inc hl
  ret c
  jr nz, .record
  dec b
  jr nz, .compare
  ret
.record
  copy score, best, 3
write_save:
  ld a, $0A
  ld [$0000], a
  copy magic, SAVE, 3
  copy best, SAVE + 3, 3
  xor a
  ld [$0000], a
  ret

ding: ; HL points at the note
  xor a
  ldh [rNR10], a
  ld a, $80
  ldh [rNR10 + 1], a
  ld a, $A2
  ldh [rNR10 + 2], a
  ld a, [hl+]
  ldh [rNR10 + 3], a
  ld a, [hl]
  or $80
  ldh [rNR10 + 4], a
  ret

draw:
  ld hl, score
  ld de, hud + 5
  call digits
  ld hl, best
  ld de, hud + 17
  call digits
  ld hl, hud_text + 20  ; light up the buttons being held
  ld de, hud + 20
  ld bc, keys
.button
  ld a, [bc]
  push hl
  ld hl, pad
  and [hl]
  pop hl
  ld a, [hl+]
  jr z, .dim
  add DIM
.dim
  ld [de], a
  inc de
  inc bc
  ld a, e
  cp LOW(hud + 40)
  jr nz, .button

  ld c, 8               ; pick the pose: jump, step or stand
  ld a, [grounded]
  and a
  jr z, .pose
  ld c, 0
  ld a, [walking]
  and a
  jr z, .pose
  ld a, [robot_x]
  and 8
  rrca
  ld c, a
.pose
  ld a, [facing]
  and a
  jr z, .place
  inc c                 ; flipped, so the right half goes first
.place
  ld hl, sprite_table
  ld de, $1008          ; sprite positions start 16 down and 8 across
  ld b, 0
.tile
  ld a, [robot_y + 1]
  add d
  ld [hl+], a
  ld a, [robot_x]
  add e
  ld [hl+], a
  ld a, c
  xor b
  ld [hl+], a
  ld a, [facing]
  push hl
  ld hl, colour
  or [hl]
  pop hl
  or 8                  ; tiles from the second bank
  ld [hl+], a
  ld a, e
  xor $18
  ld e, a
  inc b
  ld a, b
  cp 2
  jr nz, .same
  ld d, $18
.same
  cp 4
  jr nz, .tile

  call gem_position
  ld a, [hl+]
  add 8
  ld [sprite_table + 17], a
  ld a, [frame]         ; bob up and down
  swap a
  and 1
  add [hl]
  add 16
  ld [sprite_table + 16], a
  ld a, 12
  ld [sprite_table + 18], a
  ld a, 8 | 3
  ld [sprite_table + 19], a
  ret

digits:
  ld b, 3
.digit
  ld a, [hl+]
  inc a
  ld [de], a
  inc de
  dec b
  jr nz, .digit
  ret

sound:
  ld hl, chime
  ld a, [hl]
  and a
  jr z, .music
  dec [hl]
  ld hl, notes + 36
  call z, ding
.music
  ld a, [music]
  and a
  ret z
  ld hl, beat
  dec [hl]
  ret nz
  ld [hl], 12
  ld a, $80
  ldh [rNR21], a
  ld a, $62
  ldh [rNR21 + 1], a
  ld a, [step]
  add a
  add LOW(notes)
  ld l, a
  ld h, HIGH(notes)
  ld a, [hl+]
  ldh [rNR21 + 2], a
  ld a, [hl]
  or $80
  ldh [rNR21 + 3], a
  ld a, [step]
  inc a
  and 15
  ld [step], a
  ret

SECTION "Tables", ROM0, ALIGN[8]
notes: INCBIN "build/gbc_notes.bin"
gems:
  DB 40,62, 108,38, 144,100, 76,64, 8,100, 124,100
floors:                 ; left and right limits for robot_x, then robot_y when standing there
  DB 12,60,64, 76,132,40, 0,255,96
magic: DB "RH1"
palettes:
  colours $48B8F8, $FFFFFF, $1868D8, $FFE030
  colours $48B8F8, $58E050, $10A030, $08705A
  colours $48B8F8, $A0F060, $F08828, $A04010
  colours 0, $7030F0, $FFFFFF, $101020
  colours 0, $F08020, $FFFFFF, $101020
  colours 0, $088898, $FFFFFF, $101020
  colours 0, $F060E0, $FFFFFF, $800880
hud_text: INCBIN "build/gbc_hud.bin"
keys: INCBIN "build/gbc_keys.bin"

SECTION "Graphics", ROM0
tiles: INCBIN "build/gbc_tiles.bin"
sprites: INCBIN "build/gbc_sprites.bin"
map: INCBIN "build/gbc_map.bin"
attributes: INCBIN "build/gbc_attributes.bin"
