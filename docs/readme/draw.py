"""Draws the README's pictures from the app's own artwork, colours and font.

    pip install fonttools pillow
    python docs/readme/draw.py

Words are drawn as outlines, because GitHub does not load fonts inside pictures.
"""
import base64
import io
import re
import xml.etree.ElementTree as ET
from pathlib import Path

from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont
from PIL import Image

HERE = Path(__file__).parent
RES = HERE.parents[1] / "android/app/src/main/res"
A, AAPT = "{http://schemas.android.com/apk/res/android}", "{http://schemas.android.com/aapt}"
W = 800
ZOOM = W / 390  # the app's scenes are 390 wide

INK, BLUE, DEEP, EDGE, CREAM, DUSK = "#13141c", "#2433e0", "#1822a8", "#6e79ff", "#fff4dc", "#3a1030"
DAY, NIGHT, BUBBLE, GREY, RED, WHITE = "#9ccbff", "#35206b", "#5a2a66", "#5b5e6e", "#e93a22", "#ffffff"
DARK_RED, PLATE = "#8e1d12", "#fff1c9"

# Only position and opacity move, which is cheap to draw. Without motion, everything stays in its final place.
MOTION = """@media(prefers-reduced-motion:reduce){*{animation:none!important}}
.wave{animation:wave 1.6s infinite}@keyframes wave{50%{opacity:.15}}
.star{animation:wave 3.4s infinite}
.dial{transform-origin:132px 372px;animation:dial 6s 1s infinite}@keyframes dial{0%,60%,to{transform:none}22%{transform:rotate(210deg)}}
.shake{transform-origin:132px 300px;animation:shake 1.6s infinite}@keyframes shake{0%,45%,to{transform:none}8%,24%{transform:rotate(-2.5deg)}16%,32%{transform:rotate(2.5deg)}}
.steam{animation:steam 3s infinite}@keyframes steam{0%{opacity:0;transform:translateY(8px)}45%{opacity:1}to{opacity:0;transform:translateY(-12px)}}
.cloud{animation:cloud 14s ease-in-out infinite}@keyframes cloud{50%{transform:translateX(12px)}}
.reel{animation:reel 4s linear infinite}@keyframes reel{to{transform:rotate(360deg)}}
.b1,.b2,.b3{animation:b1 16s infinite}.b2{animation-name:b2}.b3{animation-name:b3}
@keyframes b1{0%,9%{opacity:0;transform:translateY(14px)}12%,to{opacity:1}}
@keyframes b2{0%,20%{opacity:0;transform:translateY(14px)}23%,to{opacity:1}}
@keyframes b3{0%,31%{opacity:0;transform:translateY(14px)}34%,to{opacity:1}}
.paper{animation:paper 16s infinite}@keyframes paper{0%{transform:translateY(600px)}16%,97%{transform:none;opacity:1}to{transform:translateY(-40px);opacity:0}}
.step{opacity:0;animation:step 6s infinite}@keyframes step{0%,20%,to{opacity:0}6%{opacity:1}}"""


class Face:
    def __init__(self, key, weight, width):
        self.key = key
        self.font = instantiateVariableFont(TTFont(RES / "font/anek_latin.ttf"), {"wght": weight, "wdth": width})
        self.map, self.glyphs, self.em = self.font.getBestCmap(), self.font.getGlyphSet(), self.font["head"].unitsPerEm

    def wide(self, text, size):
        return sum(self.glyphs[self.map[ord(c)]].width for c in text) * size / self.em


TITLE, BOLD, TEXT = Face("t", 800, 125), Face("b", 650, 100), Face("r", 480, 100)


class Picture:
    def __init__(self, height, sky):
        self.height, self.used, self.body = height, {}, [f'<rect width="{W}" height="{height}" fill="{sky}"/>']

    def add(self, *parts):
        self.body += parts

    def line(self, x, y, text, size, colour, face=TEXT, middle=False):
        if middle:
            x -= face.wide(text, size) / 2
        scale, at, out = size / face.em, 0, []
        for c in text:
            name = face.map[ord(c)]
            if c != " ":
                self.used[f"{face.key}{ord(c)}"] = (face, name)
                out.append(f'<use href="#{face.key}{ord(c)}" x="{at:.0f}"/>')
            at += face.glyphs[name].width
        self.add(f'<g fill="{colour}" transform="translate({x:.1f} {y:.1f})scale({scale:.4f} {-scale:.4f})">{"".join(out)}</g>')

    def words(self, x, y, text, size, colour, face=TEXT, width=W - 96, gap=1.28, middle=False):
        """Wrapped text. Returns where the next line would go."""
        for row in wrap(text, size, face, width):
            self.line(x, y, row, size, colour, face, middle)
            y += size * gap
        return y

    def save(self, name, label):
        defs = []
        for key, (face, glyph) in self.used.items():
            pen = SVGPathPen(face.glyphs, ntos=lambda v: str(round(v)))
            face.glyphs[glyph].draw(pen)
            defs.append(f'<path id="{key}" d="{pen.getCommands()}"/>')
        (HERE / f"{name}.svg").write_text(
            f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {self.height}" width="{W}" height="{self.height}" role="img" aria-label="{label}">'
            f'<style>{MOTION}</style><defs>{"".join(defs)}</defs>{"".join(self.body)}</svg>\n', "utf-8")


def wrap(text, size, face, width):
    rows = [""]
    for word in text.split():
        longer = f"{rows[-1]} {word}".strip()
        if rows[-1] and face.wide(longer, size) > width:
            rows.append(word)
        else:
            rows[-1] = longer
    return rows


def colour(value):
    value = value.lstrip("#")
    return f"#{value[-6:]}", int(value[:2], 16) / 255 if len(value) == 8 else 1


def drawing(name, tint=None):
    """One of the app's vector drawings, as SVG."""
    defs = []

    def new(body, tag, rest=""):
        key = f"{name}{len(defs)}"
        defs.append(f'<{tag} id="{key}"{rest}>{body}</{tag}>')
        return f"url(#{key})"

    def read(node):
        out, clip = "", ""
        for c in node:
            def get(k, other=None, c=c):
                return c.get(A + k, other)
            if c.tag == "clip-path":
                clip = new(f'<path d="{get("pathData")}"/>', "clipPath")
            elif c.tag == "group":
                px, py = get("pivotX", "0"), get("pivotY", "0")
                move = (f'translate({get("translateX", "0")} {get("translateY", "0")})rotate({get("rotation", "0")} {px} {py})'
                        f'translate({px} {py})scale({get("scaleX", "1")} {get("scaleY", "1")})translate(-{px} -{py})')
                out += f'<g transform="{move}">{read(c)}</g>'
            elif c.tag == "path":
                fill, more = "none", ""
                shade = c.find(f"{AAPT}attr/gradient")
                if shade is not None:
                    x1, y1, x2, y2, a, b = (shade.get(A + k) for k in ("startX", "startY", "endX", "endY", "startColor", "endColor"))
                    fill = new(f'<stop stop-color="{colour(a)[0]}"/><stop offset="1" stop-color="{colour(b)[0]}"/>', "linearGradient",
                               f' gradientUnits="userSpaceOnUse" x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}"')
                elif get("fillColor"):
                    paint, alpha = colour(get("fillColor"))
                    alpha *= float(get("fillAlpha", "1"))
                    if alpha:
                        fill, more = tint or paint, f' fill-opacity="{alpha:.2f}"' if alpha < 1 else ""
                if get("strokeColor"):
                    more += f' stroke="{tint or colour(get("strokeColor"))[0]}" stroke-width="{get("strokeWidth")}"'
                    more += f' stroke-linecap="{get("strokeLineCap", "butt")}" stroke-linejoin="{get("strokeLineJoin", "miter")}"'
                out += f'<path d="{get("pathData")}" fill="{fill}"{more}/>'
        return f'<g clip-path="{clip}">{out}</g>' if clip else out

    root = ET.parse(RES / f"drawable/{name}.xml").getroot()
    body = read(root)
    return float(root.get(A + "viewportHeight")), f'<defs>{"".join(defs)}</defs>{body}'


def scene(name, top):
    """A scene across the whole width, starting at [top]."""
    return f'<g transform="translate(0 {top:.1f})scale({ZOOM:.4f})">{drawing("scene_" + name)[1]}</g>'


def move(art, pattern, kind, delay=0.0):
    """Sets the paths that match [pattern] moving. Neighbours move as one, or one after another with a [delay]."""
    one = rf'<path d="{pattern}[^>]*/>'
    count = iter(range(99))
    made, found = re.subn(one if delay else f"(?:{one})+", lambda m: (
        f'<g class="{kind}"' + (f' style="animation-delay:{-delay * next(count):.1f}s"' if delay else "") + f">{m[0]}</g>"), art)
    assert found, f"nothing to move for {kind}"
    return made


HOLES, STARS, HANDSET = r'[^"]*a4\.6,4\.6 ', r'[^"]*a1\.\d,1\.\d ', "M(?:34 326c|46 302c|33 318c)"
STEAM = "M306 340c"


def icon(name, x, y, size, tint):
    return f'<g transform="translate({x} {y})scale({size / 24})">{drawing("ic_" + name, tint)[1]}</g>'


def box(x, y, w, h, fill, r=0):
    return f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{r}" fill="{fill}"/>'


def hero():
    p = Picture(800, "#ff9466")
    art = move(scene("home", 800 - 450 * ZOOM), HOLES, "dial")
    p.add(move(move(art, "M214 214h78", "cloud"), STEAM, "steam"))
    p.line(44, 122, "Sarvam Maya", 88, DUSK, TITLE)
    p.words(48, 180, "She keeps the talk going on your calls, in your own voice.", 34, DUSK, BOLD, 640)
    p.save("1-hello", "Sarvam Maya. She keeps the talk going on your calls, in your own voice.")


def tiles():
    p = Picture(420, BLUE)
    p.add(box(W / 2 - 1, 0, 2, 420, "#4a57ec"), box(0, 209, W, 2, "#4a57ec"))
    for i, (art, name, text) in enumerate([
        ("people", "People", "Knows who they are to you and what you last said"),
        ("call", "Calls", "Joins by herself when you dial or answer"),
        ("mic", "My voice", "Speaks in your cloned voice, in your mix of languages"),
        ("loop", "Feedback loop", "Learns from what you would really have said"),
    ]):
        x, y = 44 + i % 2 * 400, 26 + i // 2 * 210
        p.add(icon(art, x, y, 40, WHITE))
        p.line(x, y + 82, name, 34, WHITE, BOLD)
        p.words(x, y + 116, text, 25, "#dfe2ff", width=320, gap=1.2)
    p.save("2-table", "People, calls, my voice and the feedback loop")


def call():
    height = 1290
    p = Picture(height, NIGHT)
    art = move(move(scene("ringing", height - 648 * ZOOM), HANDSET, "shake"), "M44 436c", "wave")
    p.add(move(art, STARS, "star", 0.7))
    y = p.words(48, 92, "When the talk runs dry, she carries on", 54, WHITE, TITLE, 700, 1.1)
    p.line(48, y - 6, "An example call with Amma, in Tanglish", 26, "#e3d3f2")
    y += 30
    for i, (mine, said, means) in enumerate([
        (False, "Saptiya? Work romba busy ah?", "Did you eat? Is work very busy?"),
        (True, "Saptachu ma. Unga knee epdi iruku?", "I ate, Ma. How is your knee?"),
        (False, "Ippo paravala. Nee eppo varuva?", "Better now. When are you coming?"),
        (True, "Innum fix aagala ma, paathutu solren.", "Not fixed yet, Ma. I’ll check and tell you."),
    ]):
        w = max(BOLD.wide(said, 29), TEXT.wide(means, 24)) + 52
        x = W - 48 - w if mine else 48
        p.add(f'<g class="b{i}">', box(x, y, w, 100, BLUE if mine else WHITE, 24))
        p.line(x + 26, y + 43, said, 29, WHITE if mine else INK, BOLD)
        p.line(x + 26, y + 77, means, 24, "#dfe2ff" if mine else GREY)
        p.add("</g>")
        y += 116
    p.save("3-call", "An example call. Amma asks if you ate and when you are coming. Maya answers in your words.")


def receipt():
    height, left, width = 1010, 160, 480
    p = Picture(height, DAY)
    p.add(scene("maya", height - 250 * ZOOM - 130).replace('stroke="#2433E0"', ""))  # its phone is behind the receipt
    p.add(box(0, height - 190, W, 12, EDGE), box(0, height - 178, W, 178, BLUE))
    p.words(48, 92, "Hang up, and it prints a receipt", 54, DUSK, TITLE, 700, 1.1)
    top, bottom = 212, height - 200
    teeth = "".join("l10 -12l10 12" for _ in range(width // 20))
    p.add(f'<clipPath id="slot">{box(0, 0, W, bottom, WHITE)}</clipPath><g clip-path="url(#slot)"><g class="paper">',
          f'<path d="M{left} {bottom}V{top}{teeth}V{bottom}z" fill="#fff"/>')
    x, y, middle = left + 32, top + 48, W / 2

    def dashes(at):
        p.add(f'<path d="M{x} {at}H{left + width - 32}" stroke="{GREY}" stroke-width="2" stroke-dasharray="8 7"/>')

    p.line(middle, y, "Sarvam Maya", 24, GREY, middle=True)
    p.line(middle, y + 50, "Amma", 46, INK, TITLE, True)
    dashes(y + 78)
    y = p.words(x, y + 120, "Her knee is better. She asked when you are coming home.", 29, INK, width=width - 64)
    p.add(f'<circle cx="{x + 9}" cy="{y - 4}" r="9" fill="#f5a300"/>')
    p.line(x + 30, y + 5, "Seemed happy", 27, INK, BOLD)
    dashes(y + 32)
    y += 80
    p.line(x, y, "To do", 32, INK, TITLE)
    for text in ("Check the weekend bus", "Tell Amma the date"):
        y += 48
        p.add(f'<rect x="{x + 2}" y="{y - 22}" width="24" height="24" rx="3" fill="none" stroke="{BLUE}" stroke-width="3"/>')
        p.line(x + 42, y, text, 28, INK)
    dashes(y + 30)
    p.line(x, y + 76, "Ask next time", 32, INK, TITLE)
    p.words(x, y + 116, "“How was the temple visit?”", 28, INK, width=width - 64)
    p.add("</g></g>", box(110, height - 206, 580, 24, "#ff7a5c", 12), box(110, height - 196, 580, 104, RED, 14),
          box(146, height - 206, 508, 12, DARK_RED, 6), box(110, height - 118, 580, 26, "#bf2a16", 12),
          *(f'<circle cx="{146 + i * 18}" cy="{height - 150}" r="5" fill="{DARK_RED}"/>' for i in range(3)),
          f'<circle cx="654" cy="{height - 150}" r="7" fill="#7de0a0"/>')
    p.line(middle, height - 34, "What matters is ready for the next call", 28, WHITE, BOLD, True)
    p.save("4-receipt", "An example receipt after a call: a summary, their mood, what to do and what to ask next time")


def learn():
    height = 600
    p = Picture(height, DAY)
    art = move(scene("voice", height - 236 * ZOOM), "M250 44h60", "cloud")
    reels = "".join(f'<g class="reel" style="transform-origin:{x}px 163px"><path d="M{x} 155v16M{x - 7} 159l14 8M{x - 7} 167l14 -8" stroke="{DUSK}" stroke-width="2"/></g>' for x in (114, 152))
    p.add(art.removesuffix("</g>") + reels + "</g>")
    p.words(48, 92, "She learns to talk like you", 48, DUSK, TITLE)
    p.words(48, 146, "Answer ten everyday questions out loud. She picks up your words, your mix and your sound.", 28, DUSK, BOLD, 600)
    p.save("5-learn", "She learns to talk like you, from ten everyday questions answered out loud")


def phones():
    p = Picture(760, CREAM)
    p.line(48, 88, "On your phone", 54, INK, TITLE)
    for i, (shot, text) in enumerate([("5a-dialer", "A dial that turns"), ("2-teach-her", "Tell her what you’d say"), ("1-pauses", "Tap where you’d pause")]):
        x, wide = 48 + i * 242, 220
        im = Image.open(HERE.parent / f"x-posts/{shot}.png").convert("RGB")
        im = im.crop((0, 0, im.width, int(im.width * 2.16))).resize((440, 950), Image.LANCZOS)
        out = io.BytesIO()
        im.save(out, "JPEG", quality=82, optimize=True)
        p.add(box(x - 6, 124, wide + 12, 487, INK, 30), f'<clipPath id="s{i}">{box(x, 130, wide, 475, INK, 24)}</clipPath>',
              f'<image clip-path="url(#s{i})" x="{x}" y="130" width="{wide}" height="475" href="data:image/jpeg;base64,{base64.b64encode(out.getvalue()).decode()}"/>')
        p.words(x + wide / 2, 652, text, 27, INK, BOLD, wide, 1.2, True)
    p.save("6-phones", "The app: a rotary dial, a call to correct, and choosing where to pause")


def works():
    steps = [
        ("You dial or answer", "Maya rings your phone through Twilio, and the app merges the two calls."),
        ("Saaras hears them", "Live speech to text that keeps Tamil, Hindi and English in one line."),
        ("DeepSeek writes a reply", "Short and in your words, on Sarvam’s Token Factory."),
        ("Your cloned voice says it", "Sarvam voice cloning, paced to match their mood."),
        ("Sarvam 105B marks it later", "A second model scores her lines, so she never marks her own work."),
    ]
    p = Picture(960, BLUE)
    p.line(48, 100, "What happens on a call", 50, WHITE, TITLE)
    cord = "M92 190" + "".join("c54 0 54 46 0 46s-44 -16 0 -16" for _ in range(21))
    p.add(f'<path d="{cord}" fill="none" stroke="{DARK_RED}" stroke-width="9"/><path d="{cord}" fill="none" stroke="{RED}" stroke-width="5"/>')
    for i, (name, text) in enumerate(steps):
        y = 186 + i * 154
        p.add(f'<circle cx="92" cy="{y}" r="42" fill="{DARK_RED}"/><circle cx="92" cy="{y}" r="38" fill="{PLATE}"/>',
              f'<circle class="step" style="animation-delay:{i * 1.2:.1f}s" cx="92" cy="{y}" r="46" fill="none" stroke="#ffd98a" stroke-width="8"/>')
        p.line(92, y + 14, str(i + 1), 42, "#5b1f4e", BOLD, True)
        p.line(164, y - 8, name, 36, WHITE, BOLD)
        p.words(164, y + 28, text, 27, "#dfe2ff", width=580, gap=1.22)
    p.save("7-works", "Five steps on a call: dial, hear, write, speak, and mark it afterwards")


def end():
    height = 480
    p = Picture(height, NIGHT)
    p.add(move(move(scene("talk", height - 206 * ZOOM), HOLES, "dial"), STARS, "star", 0.9))
    p.words(W / 2, 96, "Who hasn’t heard from you in a while?", 46, WHITE, TITLE, 640, 1.12, True)
    p.save("8-goodnight", "Who hasn’t heard from you in a while?")


for draw in (hero, tiles, call, receipt, learn, phones, works, end):
    draw()
