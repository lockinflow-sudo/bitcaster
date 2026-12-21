#!/usr/bin/env python3
"""Draws Robot Hop's graphics and works out its notes. Writes the files the two games include to build/."""
import math, os

FONT = {  # 5x7 pixels, one hex digit pair per row
    '0': '0E 11 13 15 19 11 0E', '1': '04 0C 04 04 04 04 0E', '2': '0E 11 01 02 04 08 1F', '3': '1F 02 04 02 01 11 0E',
    '4': '02 06 0A 12 1F 02 02', '5': '1F 10 1E 01 01 11 0E', '6': '06 08 10 1E 11 11 0E', '7': '1F 01 02 04 08 08 08',
    '8': '0E 11 11 0E 11 11 0E', '9': '0E 11 11 0F 01 02 0C', 'A': '0E 11 11 1F 11 11 11', 'B': '1E 11 11 1E 11 11 1E',
    'C': '0E 11 10 10 10 11 0E', 'E': '1F 10 10 1E 10 10 1F', 'G': '0E 11 10 17 11 11 0F', 'H': '11 11 11 1F 11 11 11',
    'L': '10 10 10 10 10 10 1F', 'M': '11 1B 15 15 11 11 11', 'O': '0E 11 11 11 11 11 0E', 'P': '1E 11 11 1E 10 10 10',
    'R': '1E 11 11 1E 14 12 11', 'S': '0F 10 10 0E 01 01 1E', 'T': '1F 04 04 04 04 04 04',
    '<': '02 06 0E 1E 0E 06 02', '>': '08 0C 0E 0F 0E 0C 08', '^': '00 04 0E 1F 1F 00 00', 'v': '00 1F 1F 0E 04 00 00',
}
CHARS = '0123456789ABCEGLMRST<>^v'  # 24 tiles in each of three colours: white, dim, lit

BODY = '''
.......1........
.......1........
..1111111111....
.111111111111...
.122222222221...
.123322223321...
.123322223321...
.122222222221...
.111111111111...
...11111111.....
.11.111111.11...
.11.122221.11...
....111111......
'''.split()
LEGS = [['....11..11......', '....11..11......', '...111..111.....'],
        ['...11....11.....', '..11......11....', '..111.....111...'],
        ['...111..111.....', '................', '................']]
GEM = '...22... ..2112.. .211112. 21111112 .311113. ..3113.. ...33... ........'.split()

TUNE = [262, 330, 392, 440, 392, 330, 294, 196, 262, 330, 392, 523, 440, 392, 330, 294]
JUMP, GEM1, GEM2 = 330, 988, 1319
HUD1 = 'GEMS 000    BEST 000'
HUD2 = '<>^v SELECT START BA'
KEYS = [*'LRUD', None, *['SEL'] * 6, None, *['START'] * 5, None, 'B', 'A']


def rows(art):
    return [[0 if c == '.' else int(c) for c in row] for row in art]


def glyph(char, colour):
    bits = [int(r, 16) for r in FONT[char].split()] + [0]
    return [[colour if 1 <= x <= 5 and row >> (5 - x) & 1 else 0 for x in range(8)] for row in bits]


def scene(w, h, ground, hills, platforms, title_y, layers):
    """Colour 0 is sky. Palette 0 is for sky and text, 1 for hills and platforms, 2 for the ground."""
    px = [[0] * w for _ in range(h)]
    pal = [[2 if y * 8 >= ground else 1 if y * 8 >= hills else 0 for _ in range(w // 8)] for y in range(h // 8)]

    def disc(cx, cy, r, colour, floor=999):
        for y in range(-r, r + 1):
            for x in range(-r, r + 1):
                if x * x + y * y <= r * r and cy + y <= floor:
                    px[cy + y][cx + x] = colour(cy + y) if callable(colour) else colour

    disc(w * 8 // 9, title_y + 8, 9, 3)
    cloud_y = title_y + 34
    if cloud_y + 12 < hills:
        for cx in (30, w - 60):
            for dx, dy, r in ((-9, 3, 5), (9, 3, 5), (0, 0, 8)):
                disc(cx + dx, cloud_y + dy, r, lambda y: 2 if y > cloud_y + 4 else 1, cloud_y + 6)
    title = 'ROBOT HOP'
    left = (w - len(title) * 12) // 2 - 12
    for shift, colour in ((1, 2), (0, 1)):
        for i, char in enumerate(title):
            if char == ' ':
                continue
            for y, row in enumerate(glyph(char, 1)):
                for x, on in enumerate(row):
                    if on:
                        for a in range(4):
                            px[title_y + y * 2 + a // 2 + shift][left + i * 12 + x * 2 + a % 2 + shift] = colour
    for x in range(w):
        for n, (amp, period, lift, colour) in enumerate(layers):
            top = ground - lift - int(amp * (math.sin((x + 19) * 2 * math.pi / period + n * 2) + 1))
            for y in range(max(top, hills), ground):
                px[y][x] = colour
        for y in range(ground, h):
            d = y - ground
            brick = 3 if (x + 8 * (d // 8 % 2)) % 16 == 0 or d % 8 == 0 else 2
            px[y][x] = 1 if d < 4 or d < 6 and x % 4 == 1 else brick
    for x0, x1, top in platforms:
        for x in range(x0, x1):
            for y in range(top, top + 8):
                px[y][x] = 3 if y >= top + 6 or x in (x0, x1 - 1) else 1 if y < top + 3 else 2
                pal[y // 8][x // 8] = 1
    return px, pal


def planes(tile, nes):
    low = [sum((v & 1) << 7 - x for x, v in enumerate(r)) for r in tile]
    high = [sum((v >> 1) << 7 - x for x, v in enumerate(r)) for r in tile]
    return bytes(low + high) if nes else bytes(b for pair in zip(low, high) for b in pair)


def build(name, nes, w=None, h=None, keys=None, **layout):
    sprites = b''
    for legs in LEGS:
        art = rows(BODY + legs)
        for y in (0, 8):
            for x in (0, 8):
                sprites += planes([r[x:x + 8] for r in art[y:y + 8]], nes)
    sprites += planes(rows(GEM), nes)

    def out(kind, data):
        with open(f'build/{name}_{kind}.bin', 'wb') as f:
            f.write(bytes(data))

    def text(s, base):
        return [0 if c == ' ' else base + CHARS.index(c) for c in s]

    if nes:
        import course
        course.draw(FONT, glyph, planes, rows, sprites, out, CHARS)
        period = lambda hz, step: round(1789773 / (step * hz)) - 1
        notes = [period(f, 32) for f in TUNE] + [period(f, 16) for f in (JUMP, GEM1, GEM2)]
    else:
        tiles = [planes([[0] * 8] * 8, nes)] + [planes(glyph(c, colour), nes) for colour in (1, 2, 3) for c in CHARS]
        px, pal = scene(w, h, **layout)
        board = []
        for ty in range(h // 8):
            for tx in range(w // 8):
                tile = planes([px[ty * 8 + y][tx * 8:tx * 8 + 8] for y in range(8)], nes)
                if tile not in tiles:
                    tiles.append(tile)
                board.append(tiles.index(tile))
        assert len(tiles) <= 256, len(tiles)
        pad = lambda cells: [c for y in range(h // 8) for c in cells[y * 20:y * 20 + 20] + [0] * 12]
        out('map', pad(board))
        out('attributes', pad([p for row in pal for p in row]))
        out('tiles', b''.join(tiles).ljust(4096, b'\0'))
        out('sprites', sprites)
        notes = [2048 - round(131072 / f) for f in [*TUNE, JUMP, GEM1, GEM2]]
    out('notes', b''.join(n.to_bytes(2, 'little') for n in notes))
    if not nes:
        out('hud', text(HUD1, 1) + text(HUD2, 25))
        out('keys', [keys.get(k, 0) for k in KEYS])
        print(f'{name}: {len(tiles)} background tiles')


os.makedirs('build', exist_ok=True)
build('nes', True)
build('gbc', False, 160, 144, dict(R=1, L=2, U=4, D=8, A=16, B=32, SEL=64, START=128), ground=112, hills=64, title_y=20,
      platforms=[(24, 64, 80), (88, 136, 56)], layers=((6, 80, 34, 3), (4, 64, 24, 2), (2, 48, 14, 1)))
