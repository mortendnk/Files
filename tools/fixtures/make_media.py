# Generates the media sample files used as fixtures. Self-made content, CC0.
# Needs: pip install pillow fonttools imageio-ffmpeg  (in a throwaway virtualenv)
# Usage: python make_media.py <out-dir>; copy the results into core/testing/fixtures/media
import math, os, struct, subprocess, sys, wave
from PIL import Image, ImageDraw
import imageio_ffmpeg
from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen

out = sys.argv[1]
os.makedirs(out, exist_ok=True)
p = lambda n: os.path.join(out, n)

# Images: a simple drawn scene, saved in the common formats.
img = Image.new('RGB', (320, 200), (135, 190, 235))
d = ImageDraw.Draw(img)
d.rectangle((0, 140, 320, 200), fill=(90, 160, 80))
d.ellipse((240, 20, 290, 70), fill=(250, 210, 60))
d.polygon([(60, 140), (110, 80), (160, 140)], fill=(170, 80, 60))
img.save(p('garden.png'))
img.save(p('garden.jpg'), quality=85)
img.save(p('garden.webp'), quality=80)
frames = [img.rotate(a, fillcolor=(135, 190, 235)) for a in (0, 5, 10)]
frames[0].save(p('garden.gif'), save_all=True, append_images=frames[1:], duration=200, loop=0)

# Audio: two seconds of a 440 Hz tone.
rate = 22050
with wave.open(p('tone.wav'), 'wb') as w:
    w.setnchannels(1); w.setsampwidth(2); w.setframerate(rate)
    w.writeframes(b''.join(struct.pack('<h', int(8000 * math.sin(2 * math.pi * 440 * i / rate))) for i in range(rate * 2)))
ff = imageio_ffmpeg.get_ffmpeg_exe()
run = lambda *a: subprocess.run([ff, '-y', '-loglevel', 'error', *a], check=True)
run('-i', p('tone.wav'), '-c:a', 'aac', '-b:a', '64k', p('tone.m4a'))
run('-i', p('tone.wav'), '-c:a', 'libvorbis', '-q:a', '2', p('tone.ogg'))

# Video: two seconds of a test pattern, H.264 in MP4.
run('-f', 'lavfi', '-i', 'testsrc=size=320x240:rate=15:duration=2', '-pix_fmt', 'yuv420p',
    '-c:v', 'libx264', '-preset', 'veryfast', '-movflags', '+faststart', p('pattern.mp4'))

# PDF: two pages of text with a standard font, written by hand.
def pdf(path, pages):
    objs = ['<< /Type /Catalog /Pages 2 0 R >>', None, '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>']
    kids = []
    for text in pages:
        stream = f'BT /F1 24 Tf 72 720 Td ({text}) Tj ET'.encode()
        objs.append(f'<< /Length {len(stream)} >>\nstream\n{stream.decode()}\nendstream')
        objs.append(f'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 3 0 R >> >> /Contents {len(objs)} 0 R >>')
        kids.append(f'{len(objs)} 0 R')
    objs[1] = f'<< /Type /Pages /Kids [{" ".join(kids)}] /Count {len(kids)} >>'
    body, offsets = b'%PDF-1.4\n', []
    for i, o in enumerate(objs, 1):
        offsets.append(len(body))
        body += f'{i} 0 obj\n{o}\nendobj\n'.encode()
    xref = len(body)
    body += f'xref\n0 {len(objs) + 1}\n0000000000 65535 f \n'.encode()
    body += b''.join(f'{o:010d} 00000 n \n'.encode() for o in offsets)
    body += f'trailer\n<< /Size {len(objs) + 1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n'.encode()
    open(path, 'wb').write(body)
pdf(p('two-pages.pdf'), ['Page one: seeds', 'Page two: harvest'])

# Font: a tiny TrueType font with box-shaped glyphs for A-Z, a-z, digits and space.
chars = [chr(c) for c in range(0x41, 0x5B)] + [chr(c) for c in range(0x61, 0x7B)] + [chr(c) for c in range(0x30, 0x3A)]
names = ['.notdef', 'space'] + [f'g{ord(c):04X}' for c in chars]
fb = FontBuilder(1000, isTTF=True)
fb.setupGlyphOrder(names)
fb.setupCharacterMap({0x20: 'space', **{ord(c): f'g{ord(c):04X}' for c in chars}})
def box(inset):
    pen = TTGlyphPen(None)
    pen.moveTo((inset, 0)); pen.lineTo((inset, 700)); pen.lineTo((600 - inset, 700)); pen.lineTo((600 - inset, 0)); pen.closePath()
    return pen.glyph()
glyphs = {n: box(50 + (i % 5) * 20) for i, n in enumerate(names)}
glyphs['space'] = TTGlyphPen(None).glyph()
fb.setupGlyf(glyphs)
fb.setupHorizontalMetrics({n: (600, 0) for n in names})
fb.setupHorizontalHeader(ascent=800, descent=-200)
fb.setupNameTable({'familyName': 'Fixture Boxes', 'styleName': 'Regular'})
fb.setupOS2(sTypoAscender=800, usWinAscent=800, usWinDescent=200)
fb.setupPost()
fb.save(p('boxes.ttf'))

# Damaged media for the "could not be read" paths.
os.makedirs(os.path.join(out, 'broken'), exist_ok=True)
data = open(p('garden.png'), 'rb').read()
open(os.path.join(out, 'broken', 'truncated.png'), 'wb').write(data[:len(data) // 3])
data = open(p('two-pages.pdf'), 'rb').read()
open(os.path.join(out, 'broken', 'truncated.pdf'), 'wb').write(data[:len(data) // 2])
open(os.path.join(out, 'broken', 'not-an-image.jpg'), 'wb').write(b'ÿØÿà this is not really a jpeg')
open(os.path.join(out, 'broken', 'not-a-font.ttf'), 'wb').write(b'\x00\x01\x00\x00 this is not a font')
open(os.path.join(out, 'broken', 'not-a-video.mp4'), 'wb').write(b'\x00\x00\x00\x18ftypmp42 garbage only')
print('ok')
