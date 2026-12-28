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
.step{opacity:0;animation:step 6s infinite}@keyframes step{0%,20%,to{opacity:0}6%{opacity:1}}
.b4{animation:b4 16s infinite}@keyframes b4{0%,42%{opacity:0;transform:translateY(14px)}45%,to{opacity:1}}
.right,.left,.down{animation:right 2.4s infinite}.left{animation-name:left}.down{animation-name:down}
@keyframes right{0%{opacity:0;transform:translateX(-24px)}40%{opacity:1}80%,to{opacity:0;transform:none}}
@keyframes left{0%{opacity:0;transform:translateX(24px)}40%{opacity:1}80%,to{opacity:0;transform:none}}
@keyframes down{0%{opacity:0;transform:translateY(-24px)}40%{opacity:1}80%,to{opacity:0;transform:none}}
.turn{animation:turn 14s 1s infinite}@keyframes turn{0%,60%,to{transform:none}30%{transform:rotate(210deg)}}"""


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


def scene(name, top, *over):
    """A scene across the whole width, starting at [top], with any drawings laid [over] it."""
    art = "".join(drawing(n)[1] for n in ("scene_" + name, *over))
    return f'<g transform="translate(0 {top:.1f})scale({ZOOM:.4f})">{art}</g>'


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


def logo(name, x, y, size):
    high, art = drawing("app_" + name)
    return f'<g transform="translate({x} {y})scale({size / high:.4f})">{art}</g>'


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
    art = move(move(scene("ringing", height - 648 * ZOOM, "receiver_ringing", "ring_waves"), HANDSET, "shake"), "M44 436c", "wave")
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


def cowork():
    height = 956
    p = Picture(height, "#ff9466")
    p.add('<circle cx="630" cy="712" r="130" fill="#fff1c9"/>', box(0, height - 262, W, 12, EDGE), box(0, height - 250, W, 250, BLUE))
    y = p.words(48, 92, "A promise becomes a plan", 47, DUSK, TITLE, 710, 1.1)
    p.line(48, y - 6, "Talk to Cowork, out loud, in your own language", 27, DUSK, BOLD)
    y += 30
    for i, (mine, said, more) in enumerate([
        (False, "You told Amma you’d check the bus.", "Shall I plan it? Which day?"),
        (True, "Friday evening, in my calendar.", ""),
        (False, "Friday at 7, “Check the bus”.", "Shall I add it?"),
        (True, "Yes, add it.", ""),
    ]):
        w = max(BOLD.wide(said, 29), BOLD.wide(more, 29)) + 52
        tall, x = 104 if more else 68, W - 48 - w if mine else 48
        p.add(f'<g class="b{i}">', box(x, y, w, tall, BLUE if mine else WHITE, 24))
        for n, text in enumerate(filter(None, (said, more))):
            p.line(x + 26, y + 43 + n * 38, text, 29, WHITE if mine else INK, BOLD)
        p.add("</g>")
        y += tall + 16
    p.add('<g class="b4">', box(48, y + 6, 420, 84, "#17935a", 20), icon("check", 70, y + 26, 44, WHITE))
    p.line(130, y + 41, "In your calendar", 28, WHITE, BOLD)
    p.line(130, y + 73, "Friday, 7 pm", 24, "#d9f5e6")
    p.add("</g>")
    for i, (name, text) in enumerate([("googlecalendar", "Calendar"), ("gmail", "Gmail"), ("googletasks", "Tasks"), ("googledrive", "Drive")]):
        x = 48 + i * 180
        p.add(box(x, height - 212, 164, 122, WHITE, 20), logo(name, x + 57, height - 196, 50))
        p.line(x + 82, height - 110, text, 25, INK, BOLD, True)
    p.line(W / 2, height - 38, "Nothing is added until you say yes", 28, WHITE, BOLD, True)
    p.save("9-cowork", "Cowork, by voice: Maya brings up what you promised, asks which day, and adds it to your calendar when you say yes")


def flow():
    bands = [
        (DAY, DUSK, "Once: she learns you", WHITE, INK, GREY, [
            ("Ten questions", "You answer out loud, the way you’d talk"),
            ("Words, voice", "Gemma learns one, voice cloning the other"),
            ("Try her out", "Choose her tone by ear, or take a practice call"),
        ]),
        (BLUE, WHITE, "On a call: she joins and replies", PLATE, INK, GREY, [
            ("You call", "Dial or answer as you always do"),
            ("Maya rings you", "Her Cloudflare Worker asks Twilio to call"),
            ("App merges", "Now all three of you are on one call"),
            ("Saaras listens", "Turns their words into text"),
            ("DeepSeek", "Writes a reply in your style, for this person"),
            ("Your voice", "Says it into the call, then she listens again"),
        ]),
        (CREAM, INK, "After you hang up: she gets better", WHITE, INK, GREY, [
            ("Receipt", "What was said, their mood, what you promised"),
            ("105B marks her", "Would a friend have put it that way?"),
            ("Better wording", "Your own corrections count from the next call"),
            ("Blind test", "New wording against old, judged unseen"),
            ("You decide", "Winners wait for your yes"),
            ("Learned", "She uses it from the next call"),
        ]),
        (NIGHT, WHITE, "Between calls: you’re ready", BUBBLE, WHITE, "#e3d3f2", [
            ("Your week", "Who to call and why, read aloud by Bulbul"),
            ("Cowork", "Plans your promises in your Google apps"),
            ("Paper photo", "Document AI turns it into things to say"),
        ]),
    ]
    wide, tall, gap = 214, 168, 35
    p = Picture(sum(104 + len(b[-1]) // 3 * (tall + 44) + 8 for b in bands) + 84, NIGHT)
    y, count = 0, 0

    def arrow(kind, x, y, tint):
        head = {"right": "M-7 -9L7 0L-7 9", "left": "M7 -9L-7 0L7 9", "down": "M-9 -7L0 7L9 -7"}[kind]
        p.add(f'<g transform="translate({x} {y})"><path d="{head}" fill="none" stroke="{tint}" stroke-width="5" stroke-linecap="round" stroke-linejoin="round"/>'
              f'<circle class="{kind}" r="6" fill="{RED}" opacity="0"/></g>')

    for sky, title, name, card, ink, soft, steps in bands:
        high = 104 + len(steps) // 3 * (tall + 44) + 8
        p.add(box(0, y, W, high, sky))
        p.line(44, y + 66, name, 35, title, TITLE)
        for i, (head, text) in enumerate(steps):
            row, col = divmod(i, 3)
            back = row % 2  # every second row runs right to left, so the path never jumps
            x, top = 44 + (2 - col if back else col) * (wide + gap), y + 96 + row * (tall + 44)
            p.add(box(x, top, wide, tall, card, 20),
                  f'<rect class="step" style="animation-delay:{count * .6:.1f}s;animation-duration:{18 * .6:.1f}s" x="{x}" y="{top}" width="{wide}" height="{tall}" rx="20" fill="none" stroke="{RED}" stroke-width="6"/>')
            p.line(x + 18, top + 42, head, 27, ink, BOLD)
            p.words(x + 18, top + 76, text, 23, soft, width=wide - 34, gap=1.2)
            count += 1
            if sky == NIGHT:
                continue  # these come in any order
            if col < 2:
                arrow("left" if back else "right", x - gap / 2 if back else x + wide + gap / 2, top + tall / 2, title)
            elif i + 1 < len(steps):
                arrow("down", x + wide / 2, top + tall + 22, title)
        y += high
    p.add(box(0, y, W, 84, RED))
    p.line(W / 2, y + 53, "And on the next call, she remembers", 33, WHITE, BOLD, True)
    p.save("../maya-flow", "The whole flow: she learns you once, joins a call and answers in your voice, gets better after it, and keeps you ready for the next one")


def stacks():
    groups = [
        ("On the call", RED, [
            ("mic", "Saaras", "Hears them live, in mixed languages"),
            ("speaker", "Voice cloning", "Speaks the replies in your voice"),
            ("edit", "Token Factory", "DeepSeek writes each reply, Gemma the receipt"),
        ]),
        ("After you hang up", BLUE, [
            ("loop", "Sarvam 105B", "Marks how natural each line was"),
            ("check", "Prism", "Makes the quick yes-or-no checks"),
            ("keyboard", "Dictate", "Turns your spoken note into clean text"),
            ("info", "Mayura", "Shows any line in English"),
        ]),
        ("Between calls", "#5b1f4e", [
            ("calendar", "Cowork", "Plans promises in your Google apps, by voice"),
            ("people", "Managed Agents", "Writes “Your week”: who to call and why"),
            ("play", "Bulbul", "Reads your week aloud, and speaks for Cowork"),
            ("mail", "Document AI", "Reads a photo of an invitation or notice"),
            ("call", "Voice Agents", "Rings you as someone you know, to practise"),
        ]),
    ]
    row, head = 118, 84
    p = Picture(250 + sum(head + (len(g[2]) + 1) // 2 * row + 14 for g in groups) + 20, WHITE)
    p.line(48, 104, "Sarvam Stacks", 56, INK, TITLE)
    p.words(48, 156, "Twelve Sarvam products, and the one job each of them does for Maya.", 28, GREY, width=480)
    # the dial has one hole for each product
    holes = "".join(f'<g transform="rotate({i * 30})"><circle cx="0" cy="-58" r="11" fill="{shade}"/></g>'
                    for i, shade in enumerate(g[1] for g in groups for _ in g[2]))
    p.add(f'<g transform="translate(664 126)"><circle r="86" fill="{DARK_RED}"/><circle r="80" fill="{PLATE}"/><g class="turn">{holes}</g><circle r="30" fill="{RED}"/></g>',
          icon("call", 646, 108, 36, WHITE))
    y, count = 250, 0
    for name, shade, items in groups:
        p.add(box(48, y, 704, 3, "#ecebf2"))
        p.line(48, y + 52, name, 32, shade, TITLE)
        y += head
        for i, (art, product, job) in enumerate(items):
            x, top = 48 + i % 2 * 360, y + i // 2 * row
            p.add(f'<circle cx="{x + 34}" cy="{top + 36}" r="34" fill="{shade}"/>', icon(art, x + 17, top + 19, 34, WHITE),
                  f'<circle class="step" style="animation-delay:{count * .9:.1f}s;animation-duration:10.8s" cx="{x + 34}" cy="{top + 36}" r="38" fill="none" stroke="#ffb84d" stroke-width="5"/>')
            p.line(x + 84, top + 25, product, 29, INK, BOLD)
            p.words(x + 84, top + 54, job, 22, GREY, width=256, gap=1.2)
            count += 1
        y += (len(items) + 1) // 2 * row + 14
    p.save("10-stacks", "Sarvam Stacks: the twelve Sarvam products Maya uses, and what each one does")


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
    for i, (shot, text) in enumerate([("../readme/home", "Lift to use Maya"), ("2-teach-her", "Tell her what you’d say"), ("1-pauses", "Tap where you’d pause")]):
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


for draw in (hero, tiles, call, receipt, cowork, learn, phones, works, flow, stacks, end):
    draw()
