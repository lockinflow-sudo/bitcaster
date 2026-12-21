"""NES Relay Ridge. The collision profile and artwork come from the same tile heights."""
from math import sin

WIDTH = 192
BLOCKS = [(14, 4, 2), (28, 4, 4), (40, 2, 2), (42, 4, 4), (56, 4, 2),
          (68, 4, 2), (74, 4, 4), (88, 4, 4), (100, 2, 2), (104, 4, 4),
          (118, 4, 4), (132, 4, 2), (136, 4, 4), (148, 4, 4), (160, 4, 2), (168, 4, 4)]
BOTS = [22, 36, 51, 64, 82, 96, 113, 126, 144, 156, 176]
GEMS = [9, 15, 25, 30, 42, 44, 49, 58, 69, 75, 85, 90, 101, 106, 114, 120,
        133, 137, 150, 158, 162, 169, 181]
DRONE = """
...33......33...
....33....33....
..333333333333..
.31111111111113.
3111111111111113
3133333333333313
3132233333322313
3133223333223313
3113333333333113
.31111111111113.
..333333333333..
.33223322332233.
.33333333333333.
................
................
................
""".split()


def draw(font, glyph, planes, rows, sprites, out, chars):
    font.update({'Z':'1F 01 02 04 08 10 1F', 'D':'1E 11 11 11 11 11 1E', 'I':'0E 04 04 04 04 04 0E',
                 'N':'11 19 19 15 13 13 11', 'Y':'11 11 0A 04 04 04 04',
                 'F':'1F 10 10 1E 10 10 10', 'J':'07 02 02 02 02 12 0C',
                 'U':'11 11 11 11 11 11 0E', 'W':'11 11 11 15 15 15 0A'})
    tiles = [bytes(16)] + [planes(glyph(c, ink), True) for ink in (1, 2, 3) for c in chars]

    def tile(pixels):
        data = planes(pixels, True)
        if data not in tiles:
            tiles.append(data)
        return tiles.index(data)

    def text(s, ink=1):
        return [0 if c == ' ' else tile(glyph(c, ink)) for c in s]

    heights = [24] * WIDTH
    for start, length, height in BLOCKS:
        heights[start:start+length] = [24-height] * length
    out('floor', [(h-2)*8 for h in heights])
    out('bots', BOTS)
    out('gems', GEMS)
    out('gem_y', [(heights[x]-3)*8 for x in GEMS])
    out('join', text('P2 PRESS A TO JOIN'))
    out('win', text('CLEAR  START AGAIN'))
    out('p1', text('P1 ' + ' '*15))
    out('p2', text('P2 ' + ' '*15))
    out('keys_row', text('<>^v SEL STA BA', 2))

    board = [[0]*WIDTH for _ in range(30)]
    for col in range(WIDTH):
        for row in range(6, 30):
            pixels = []
            for y in range(8):
                line = []
                for x in range(8):
                    u, v = col*8+x, row*8+y
                    ink = 0
                    # A repeating sky above three overlapping ridges.
                    if row < 14:
                        dx = u % 128 - 58
                        dy = v - (92 if col // 16 % 2 else 80)
                        if any((dx-a)**2 + (dy-b)**2 < r*r for a,b,r in
                               ((0,0,11),(-12,4,7),(12,4,8))) and dy <= 9:
                            ink = 2 if dy > 6 else 1
                        if (u % 256-217)**2 + (v-73)**2 < 12**2:
                            ink = 3
                    elif row < 24:
                        for i, (base, amp, period) in enumerate(((145,25,192),(163,16,128),(180,9,64))):
                            top = base + int(amp*sin((u % period)*6.283185/period))
                            if v >= top:
                                ink = 3-i
                        if row >= heights[col]:
                            # Bolted steel crates with diagonal braces.
                            a, b = u % 16, v % 16
                            ink = 3 if a in (0,15) or b in (0,15) else 2
                            if 1 <= a <= 14 and 1 <= b <= 14 and (a == b or a+b == 15 or b == 1 or a == 1):
                                ink = 1
                    else:
                        ink = 3 if y == 0 or (u + 8*(row%2)) % 16 == 0 else 2
                        if row == 24 and (y < 4 or y == 4 and x%4 == 1):
                            ink = 1
                    line.append(ink)
                pixels.append(line)
            board[row][col] = tile(pixels)

    for start, label in [(3, 'RELAY RIDGE'), (66, 'ZONE 2'), (130, 'ZONE 3'), (181, 'FINISH')]:
        board[13][start:start+len(label)] = text(label)
    for row in range(14, 24):
        board[row][185] = tile([[3,3,1,1,2,3,0,0]]*8)
    for row in range(14,17):
        for col in range(186,190):
            board[row][col] = tile([[1 if (x//4+y//4)%2 else 3 for x in range(8)] for y in range(8)])
    # The fixed status area ends in a solid line for the sprite-zero scroll split.
    board[1][2:30] = text('ROBOT HOP SCORE 000 BEST 000')
    board[2][2:4] = text('P1')
    board[5] = [tile([[0]*8]*5+[[2]*8,[1]*8,[2]*8])] * WIDTH
    # One palette selector per 16x16 block. Only the crate row varies by screen.
    attrs = [[0]*64 for _ in range(WIDTH//32)]
    for y in range(0,30,2):
        for x in range(0,WIDTH,2):
            pal = 2 if y >= 24 else 1 if y >= 14 else 0
            if heights[x] <= y < 24:
                pal = 3
            attrs[x//32][y//4*8+(x%32)//4] |= pal << ((y%4)*2+x%4)
    out('palette_row', [a for page in attrs for a in page[40:48]])
    out('map', [t for start in (0,32) for t in
                ([c for row in board for c in row[start:start+32]] + attrs[start//32])])
    out('columns', [board[y][x] for x in range(WIDTH) for y in range(6,30)])
    sprites += bytes(48)  # Align the drone to a four-tile boundary.
    for y in (0,8):
        for x in (0,8):
            sprites += planes([r[x:x+8] for r in rows(DRONE)[y:y+8]], True)
    sprites += bytes([128])+bytes(15)
    assert len(tiles) <= 256, len(tiles)
    out('tiles', b''.join(tiles).ljust(4096,b'\0') + sprites.ljust(4096,b'\0'))
    print(f'NES course: {len(tiles)} tiles')
