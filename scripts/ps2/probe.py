"""Generate an original PS2 ELF. Send a colored test pattern to the GS via GIF DMA."""
import struct
import sys
from pathlib import Path

entry = 0x100000
packet = entry + 0x400
# Packed GIF A+D register writes. Native 640 x 224 interlaced field.
writes = [(0x4C, 10 << 16), (0x4E, (1 << 32) | 140), (0x18, 0),
          (0x40, (639 << 16) | (223 << 48)), (0x47, 0x30000), (0, 6)]


def rect(x, y, w, h, rgb):
    r, g, b = bytes.fromhex(rgb)
    writes.extend([(1, r | g << 8 | b << 16 | 0x80000000),
                   (5, (x | y << 16) << 4),
                   (5, ((x + w) | (y + h) << 16) << 4)])


rect(0, 0, 640, 224, '0c1727')
rect(80, 44, 480, 3, '4ef7c6')
for x, char in enumerate(['111101111100100', '111100111001111', '111001111100111']):
    for i, bit in enumerate(char):
        if bit == '1':
            rect(136 + x * 136 + i % 3 * 44, 72 + i // 3 * 17, 44, 17, 'ffffff')
rect(80, 180, 480, 4, '4ef7c6')
rect(80, 180, 16, 4, 'ff7248')
gif = struct.pack('<QQ', 0x1000000000008000 | len(writes), 14)
gif += b''.join(struct.pack('<QQ', value, reg) for reg, value in writes)
code = []


def op(inst, rs, rt, imm):
    code.append((inst << 26) | (rs << 21) | (rt << 16) | (imm & 0xffff))


def li(rt, value):
    op(15, 0, rt, value >> 16)
    op(13, rt, rt, value)


li(8, 0x12000000)  # GS
li(9, 0x1000a000)  # DMA channel 2
li(10, packet)
li(11, len(gif) // 16)
li(12, 0x101)
li(13, 8)
li(14, 2)
op(43, 8, 14, 0)  # PMODE
li(14, 10 << 9)
op(43, 8, 14, 0x90)  # DISPFB2
op(43, 8, 0, 0x94)
op(43, 8, 0, 0xa0)  # DISPLAY2, one output pixel per source pixel
li(14, 639 | (447 << 12))
op(43, 8, 14, 0xa4)
li(15, 80 * 16)
li(16, 544 * 16)
loop = len(code)
op(43, 8, 13, 0x1000)  # clear VSINT
op(35, 8, 14, 0x1000)
op(12, 14, 14, 8)
op(4, 14, 0, -3)  # wait for vblank
code.append(0)
op(41, 10, 15, len(gif) - 32)  # moving orange marker
op(9, 15, 15, 256)
op(41, 10, 15, len(gif) - 16)
op(43, 9, 10, 0x10)
op(43, 9, 11, 0x20)
op(43, 9, 12, 0)
op(5, 15, 16, loop - len(code) - 1)
code.append(0)
op(4, 0, 0, loop - len(code) - 1)
op(9, 0, 15, 80 * 16)
body = struct.pack('<%dI' % len(code), *code).ljust(packet - entry, b'\0') + gif
elf = struct.pack('<16sHHIIIIIHHHHHH', b'\x7fELF\1\1\1', 2, 8, 1, entry, 52, 0,
                  0x20924001, 52, 32, 1, 40, 0, 0)
elf += struct.pack('<8I', 1, 4096, entry, entry, len(body), len(body), 7, 4096)
Path(sys.argv[1]).write_bytes(elf.ljust(4096, b'\0') + body)
