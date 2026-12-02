#!/usr/bin/env python3
"""Makes the app's art as Android vector drawables (and an HTML preview).

- 12 zodiac friends: app/src/main/res/drawable/kid_animal_<name>.xml (server/CONTRACT.md §20).
- Launcher icon (adaptive): ic_launcher_foreground / _background / _monochrome + mipmap-anydpi-v26.
- Splash icon: splash_owl.xml and the animated splash_owl_animated.xml (Android 12+ splash screen).
- Preview: docs/design/art-preview.html.

Run from the repo root: python3 -I tools/art/make_art.py
Every shape is drawn on a 100 x 100 canvas. Only flat colors, so the same data works in SVG and in
VectorDrawable. Edit the shapes here, never the generated XML.
"""

from __future__ import annotations

import os
from dataclasses import dataclass, field

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
RES = os.path.join(ROOT, "app", "src", "main", "res")
DOCS = os.path.join(ROOT, "docs", "design")

INK = "#2B1F18"


# ---------------------------------------------------------------------------------------------
# Shapes
# ---------------------------------------------------------------------------------------------


@dataclass
class Shape:
    d: str
    fill: str | None = None
    stroke: str | None = None
    width: float = 0.0
    alpha: float = 1.0
    rot: float = 0.0  # degrees, around (px, py)
    px: float = 0.0
    py: float = 0.0
    even_odd: bool = False


def f(n: float) -> str:
    s = f"{n:.2f}".rstrip("0").rstrip(".")
    return s if s != "-0" else "0"


def ellipse_d(cx: float, cy: float, rx: float, ry: float) -> str:
    return (
        f"M{f(cx - rx)},{f(cy)} a{f(rx)},{f(ry)} 0 1,0 {f(2 * rx)},0 "
        f"a{f(rx)},{f(ry)} 0 1,0 {f(-2 * rx)},0 Z"
    )


def C(cx, cy, r, fill, alpha=1.0) -> Shape:
    return Shape(ellipse_d(cx, cy, r, r), fill=fill, alpha=alpha)


def E(cx, cy, rx, ry, fill, rot=0.0, alpha=1.0) -> Shape:
    return Shape(ellipse_d(cx, cy, rx, ry), fill=fill, rot=rot, px=cx, py=cy, alpha=alpha)


def P(d, fill=None, stroke=None, width=0.0, alpha=1.0) -> Shape:
    return Shape(d, fill=fill, stroke=stroke, width=width, alpha=alpha)


def mirror(d: str) -> str:
    """Mirrors absolute path data around x = 50. Supports M L Q Z with absolute numbers only."""
    out, tokens = [], d.replace(",", " ").split()
    i = 0
    while i < len(tokens):
        t = tokens[i]
        if t[0].isalpha():
            cmd, rest = t[0], t[1:]
            out.append(cmd)
            if rest:
                tokens.insert(i + 1, rest)
            i += 1
            is_x = True
            continue
        n = float(t)
        out.append(f(100 - n) if is_x else f(n))
        is_x = not is_x
        i += 1
    return " ".join(out)


def pair(d: str, **kw) -> list[Shape]:
    return [P(d, **kw), P(mirror(d), **kw)]


def eyes(lx, rx, y, r=5.5) -> list[Shape]:
    shapes = []
    for x in (lx, rx):
        shapes += [C(x, y, r, INK), C(x + r * 0.33, y - r * 0.33, r * 0.38, "#FFFFFF"),
                   C(x - r * 0.25, y + r * 0.35, r * 0.17, "#FFFFFF")]
    return shapes


def blush(lx, rx, y, color="#FF8FA3", alpha=0.6) -> list[Shape]:
    return [E(lx, y, 4.6, 2.7, color, alpha=alpha), E(rx, y, 4.6, 2.7, color, alpha=alpha)]


def line(d, color, w=1.8) -> Shape:
    return P(d, stroke=color, width=w)


# ---------------------------------------------------------------------------------------------
# The 12 zodiac friends (Vietnamese zodiac: the cat, not the rabbit)
# ---------------------------------------------------------------------------------------------


def rat():
    return [
        C(24, 30, 15, "#B8AA9C"), C(76, 30, 15, "#B8AA9C"),
        C(24, 30, 9, "#FFC2D4"), C(76, 30, 9, "#FFC2D4"),
        E(50, 58, 32, 29, "#C9BDB0"),
        E(50, 70, 14, 10, "#EEE5DC"),
        *eyes(38, 62, 54),
        P("M46 73 h8 v5 q-4 2.5 -8 0 Z", fill="#FFFFFF", stroke="#B8AA9C", width=1),
        E(50, 64, 4, 3, "#F27A93"),
        line("M44 69 q3 3 6 0 q3 3 6 0", "#5A4A3E"),
        line("M30 64 L16 61 M30 68 L16 70 M70 64 L84 61 M70 68 L84 70", "#8E8073", 1.6),
        *blush(30, 70, 60),
    ]


def ox():
    return [
        *pair("M26 40 Q8 36 10 18 Q20 30 34 31 Z", fill="#EFE2C4"),
        E(20, 50, 10, 6, "#5F6475", rot=-20), E(80, 50, 10, 6, "#5F6475", rot=20),
        E(20, 50, 6, 3, "#FFB8CB", rot=-20), E(80, 50, 6, 3, "#FFB8CB", rot=20),
        E(50, 57, 30, 30, "#7A8092"),
        P("M42 31 Q50 22 58 31 Q50 28 42 31 Z", fill="#5F6475"),
        E(50, 73, 20, 13, "#C9CCD6"),
        E(43, 73, 2.6, 3.4, "#4A4E5C"), E(57, 73, 2.6, 3.4, "#4A4E5C"),
        *eyes(39, 61, 52),
        line("M45 80 q5 3 10 0", "#4A4E5C"),
        *blush(28, 72, 63),
    ]


def tiger():
    return [
        C(24, 32, 11, "#F59A2A"), C(76, 32, 11, "#F59A2A"),
        C(24, 32, 6, "#FFE8CC"), C(76, 32, 6, "#FFE8CC"),
        E(50, 58, 33, 30, "#F7A531"),
        line("M44 31 Q50 35 56 31", INK, 3), line("M42 37 Q50 42 58 37", INK, 3),
        line("M18 54 L28 56 M18 62 L27 62 M82 54 L72 56 M82 62 L73 62", INK, 3),
        E(50, 70, 16, 11, "#FFF3E0"),
        *eyes(38, 62, 53),
        P("M46 64 h8 l-4 4 Z", fill=INK),
        line("M44 71 q3 3 6 0 q3 3 6 0", INK),
        *blush(29, 71, 64),
    ]


def cat():
    return [
        *pair("M20 44 L24 14 L44 30 Z", fill="#93A6BC"),
        *pair("M25 36 L27 22 L37 31 Z", fill="#FFC2D4"),
        E(50, 58, 33, 30, "#A9BBD0"),
        E(50, 69, 14, 10, "#F1F4F8"),
        *eyes(37, 63, 55),
        P("M47 64 h6 l-3 3.5 Z", fill="#F27A93"),
        line("M44 70 q3 3 6 0 q3 3 6 0", "#3A3F4A"),
        line("M31 64 L17 61 M31 68 L17 70 M69 64 L83 61 M69 68 L83 70", "#6F7F92", 1.6),
        *blush(28, 72, 61),
    ]


def dragon():
    return [
        *pair("M35 31 Q29 14 38 7 Q38 19 43 28 Z", fill="#FFC23D"),
        P("M44 29 L50 18 L56 29 Z", fill="#FF7A45"),
        E(50, 58, 33, 30, "#3FC79A"),
        E(50, 71, 20, 12, "#B6F0DA"),
        C(44, 69, 2.2, "#1F6B52"), C(56, 69, 2.2, "#1F6B52"),
        *eyes(37, 63, 51, 6),
        line("M43 76 q7 5 14 0", "#1F6B52", 2),
        line("M18 62 q-8 -2 -8 6", "#FFC23D", 2.6), line("M82 62 q8 -2 8 6", "#FFC23D", 2.6),
        *blush(27, 73, 62),
    ]


def snake():
    return [
        E(50, 85, 36, 11, "#5DAE3A"), E(50, 83, 29, 7, "#8BD15A"),
        E(50, 52, 30, 27, "#8BD15A"),
        C(38, 33, 3.5, "#6DBE45"), C(60, 31, 4, "#6DBE45"), C(70, 41, 3, "#6DBE45"),
        *eyes(39, 61, 50),
        line("M42 61 q8 6 16 0", "#2F5C1E", 2),
        line("M50 65 v8 l-3 4 M50 73 l3 4", "#F0484A", 2),
        *blush(28, 72, 58),
    ]


def horse():
    return [
        *pair("M30 31 L32 10 L44 24 Z", fill="#A86B40"),
        *pair("M33 26 L34 16 L40 23 Z", fill="#FFC2D4"),
        E(50, 56, 28, 32, "#B97A4C"),
        P("M37 27 Q50 13 63 27 Q56 22 50 31 Q44 22 37 27 Z", fill="#5A3A24"),
        E(50, 76, 18, 12, "#E8C6A2"),
        E(44, 76, 2.4, 3, "#7A4A2A"), E(56, 76, 2.4, 3, "#7A4A2A"),
        *eyes(38, 62, 52),
        line("M45 83 q5 3 10 0", "#7A4A2A"),
        *blush(27, 73, 63),
    ]


def goat():
    return [
        *pair("M36 30 Q30 12 42 9 Q38 18 42 28 Z", fill="#B9A98E"),
        E(18, 48, 12, 5, "#EDE7DA", rot=15), E(82, 48, 12, 5, "#EDE7DA", rot=-15),
        E(18, 48, 7, 2.6, "#FFC2D4", rot=15), E(82, 48, 7, 2.6, "#FFC2D4", rot=-15),
        P("M43 80 Q50 99 57 80 Z", fill="#E2DACB"),
        E(50, 56, 30, 30, "#F7F3EA"),
        E(50, 72, 13, 9, "#ECE4D6"),
        P("M47 68 h6 l-3 3 Z", fill="#C98B9A"),
        *eyes(38, 62, 53, 5),
        line("M45 76 q2.5 2 5 0 q2.5 2 5 0", "#6B6258", 1.6),
        *blush(28, 72, 62),
    ]


def monkey():
    return [
        C(18, 55, 11, "#9A6440"), C(82, 55, 11, "#9A6440"),
        C(18, 55, 6, "#F3D2AE"), C(82, 55, 6, "#F3D2AE"),
        E(50, 56, 32, 30, "#A86E46"),
        P("M42 30 Q50 18 58 30 Q50 26 42 30 Z", fill="#8A5530"),
        P("M50 44 Q58 34 66 42 Q74 52 66 66 Q60 84 50 84 Q40 84 34 66 Q26 52 34 42 Q42 34 50 44 Z",
          fill="#F3D2AE"),
        *eyes(41, 59, 52, 5),
        C(47, 64, 1.4, "#6B4226"), C(53, 64, 1.4, "#6B4226"),
        line("M42 71 q8 7 16 0", "#6B4226", 2),
        *blush(35, 65, 64),
    ]


def rooster():
    return [
        C(40, 23, 7, "#F0484A"), C(50, 18, 8, "#F0484A"), C(60, 23, 7, "#F0484A"),
        E(50, 58, 30, 32, "#FFE9A8"),
        E(50, 79, 5, 7, "#F0484A"),
        P("M42 62 Q50 56 58 62 L50 72 Z", fill="#FFA62B"),
        *eyes(38, 62, 52),
        *blush(28, 72, 64),
    ]


def dog():
    return [
        *pair("M22 34 Q8 40 12 66 Q20 70 28 56 Z", fill="#8E5A33"),
        E(50, 56, 30, 30, "#E3B07A"),
        E(62, 50, 9, 8, "#C88E58"),
        E(50, 70, 16, 12, "#FFF3E3"),
        P("M47 74 h6 v4 q-3 4 -6 0 Z", fill="#F27A93"),
        E(50, 64, 5, 3.6, INK),
        line("M43 71 q3.5 3 7 0 q3.5 3 7 0", INK),
        *eyes(38, 62, 52),
        *blush(27, 73, 64),
    ]


def pig():
    return [
        *pair("M22 40 L24 18 L42 30 Z", fill="#FF9DB8"),
        E(50, 58, 33, 30, "#FFB8CB"),
        E(50, 68, 12, 9, "#FF8FB0"),
        E(46, 68, 2, 3, "#C24E72"), E(54, 68, 2, 3, "#C24E72"),
        *eyes(37, 63, 53, 5),
        line("M44 79 q6 4 12 0", "#C24E72"),
        *blush(26, 74, 64, "#FF6F96", 0.5),
    ]


# Kotlin enum name -> shapes. The order is the zodiac order (KidAnimal).
ANIMALS = {
    "RAT": rat, "OX": ox, "TIGER": tiger, "CAT": cat, "DRAGON": dragon, "SNAKE": snake,
    "HORSE": horse, "GOAT": goat, "MONKEY": monkey, "ROOSTER": rooster, "DOG": dog, "PIG": pig,
}


# ---------------------------------------------------------------------------------------------
# The owl (colors from OwlDrawing.kt)
# ---------------------------------------------------------------------------------------------


def owl_head():
    return [
        E(50, 62, 34, 30, "#C68D55"),
        C(36, 60, 15, "#F7E4C3"), C(64, 60, 15, "#F7E4C3"),
        C(36, 60, 11.5, "#FFFFFF"), C(64, 60, 11.5, "#FFFFFF"),
        C(38, 61, 7.5, INK), C(62, 61, 7.5, INK),
        C(40.6, 58.3, 2.8, "#FFFFFF"), C(64.6, 58.3, 2.8, "#FFFFFF"),
        P("M45 71 Q50 69 55 71 L50 79 Z", fill="#F7A532"),
        E(24, 74, 5, 3, "#F59A8F", alpha=0.8), E(76, 74, 5, 3, "#F59A8F", alpha=0.8),
        P("M26 40 Q50 30 74 40 L74 46 Q50 38 26 46 Z", fill="#2E3550"),
        P("M50 16 L88 30 L50 43 L12 30 Z", fill="#3B4466", stroke="#232940", width=1.5),
        C(50, 29, 2.6, "#F6B92B"),
        line("M50 29 Q74 31 79 44", "#F6B92B", 2.4),
        P("M76 44 L83 44 L82 52 L77 52 Z", fill="#F6B92B"),
    ]


def owl_mono():
    """One color: the head with eye holes (even-odd), the pupils, and the cap."""
    head = ellipse_d(50, 62, 34, 30) + " " + ellipse_d(36, 60, 11.5, 11.5) + " " + ellipse_d(64, 60, 11.5, 11.5)
    return [
        Shape(head, fill="#000000", even_odd=True),
        C(38, 61, 6.5, "#000000"), C(62, 61, 6.5, "#000000"),
        P("M50 16 L88 30 L50 43 L12 30 Z", fill="#000000"),
        line("M50 29 Q74 31 79 44", "#000000", 2.4),
        P("M76 44 L83 44 L82 52 L77 52 Z", fill="#000000"),
    ]


CLOUD = "M20 50 Q4 50 6 37 Q8 25 22 27 Q24 10 44 12 Q56 0 72 10 Q90 4 96 22 Q116 22 114 38 Q112 50 98 50 Z"


# ---------------------------------------------------------------------------------------------
# Writers
# ---------------------------------------------------------------------------------------------


def vd_path(s: Shape, indent: str) -> str:
    attrs = [f'android:pathData="{s.d}"']
    if s.fill:
        attrs.append(f'android:fillColor="{s.fill}"')
        if s.alpha != 1:
            attrs.append(f'android:fillAlpha="{f(s.alpha)}"')
    if s.stroke:
        attrs += [f'android:strokeColor="{s.stroke}"', f'android:strokeWidth="{f(s.width)}"',
                  'android:strokeLineCap="round"', 'android:strokeLineJoin="round"']
        if s.alpha != 1:
            attrs.append(f'android:strokeAlpha="{f(s.alpha)}"')
    if s.even_odd:
        attrs.append('android:fillType="evenOdd"')
    sep = "\n" + indent + "    "
    body = f"{indent}<path{sep}" + sep.join(attrs) + " />"
    if s.rot:
        return (f'{indent}<group android:rotation="{f(s.rot)}" android:pivotX="{f(s.px)}" '
                f'android:pivotY="{f(s.py)}">\n' + vd_path(Shape(s.d, s.fill, s.stroke, s.width, s.alpha,
                                                                  even_odd=s.even_odd), indent + "    ")
                + f"\n{indent}</group>")
    return body


def vd_group(shapes: list[Shape], indent: str, scale=1.0, tx=0.0, ty=0.0, name: str | None = None,
             pivot=(0.0, 0.0)) -> str:
    attrs = []
    if name:
        attrs.append(f'android:name="{name}"')
    if pivot != (0.0, 0.0):
        attrs += [f'android:pivotX="{f(pivot[0])}"', f'android:pivotY="{f(pivot[1])}"']
    if scale != 1:
        attrs += [f'android:scaleX="{f(scale)}"', f'android:scaleY="{f(scale)}"']
    if tx or ty:
        attrs += [f'android:translateX="{f(tx)}"', f'android:translateY="{f(ty)}"']
    inner = "\n".join(vd_path(s, indent + "    ") for s in shapes)
    return f"{indent}<group {' '.join(attrs)}>\n{inner}\n{indent}</group>"


HEADER = "<!-- Made by tools/art/make_art.py. Do not edit by hand. -->\n"


def vector(body: str, size_dp: int, viewport: int, extra_ns: str = "") -> str:
    return (
        HEADER
        + f'<vector xmlns:android="http://schemas.android.com/apk/res/android"{extra_ns}\n'
        + f'    android:width="{size_dp}dp"\n    android:height="{size_dp}dp"\n'
        + f'    android:viewportWidth="{viewport}"\n    android:viewportHeight="{viewport}">\n'
        + body + "\n</vector>\n"
    )


def write(path: str, text: str) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        fh.write(text)


def svg(shapes: list[Shape], size=100) -> str:
    return f'<svg viewBox="0 0 {size} {size}" xmlns="http://www.w3.org/2000/svg">' + svg_inner(shapes) + "</svg>"


def svg_inner(shapes: list[Shape]) -> str:
    parts = []
    for s in shapes:
        a = [f'd="{s.d}"', f'fill="{s.fill or "none"}"']
        if s.stroke:
            a += [f'stroke="{s.stroke}"', f'stroke-width="{f(s.width)}"', 'stroke-linecap="round"',
                  'stroke-linejoin="round"']
        if s.alpha != 1:
            a.append(f'opacity="{f(s.alpha)}"')
        if s.even_odd:
            a.append('fill-rule="evenodd"')
        if s.rot:
            a.append(f'transform="rotate({f(s.rot)} {f(s.px)} {f(s.py)})"')
        parts.append(f"<path {' '.join(a)}/>")
    return "".join(parts)


# Launcher icon: 108 x 108 viewport, the owl fits the 66 dp safe circle.
ICON_SCALE, ICON_TX, ICON_TY = 0.68, 20.0, 15.5
SKY_TOP, SKY_BOTTOM, SPLASH_SKY, SPLASH_RING = "#5BB8FF", "#A9DBFF", "#6CC1FF", "#A9DBFF"


def main() -> None:
    drawable = os.path.join(RES, "drawable")
    for name, make in ANIMALS.items():
        write(os.path.join(drawable, f"kid_animal_{name.lower()}.xml"),
              vector(vd_group(make(), "    "), 100, 100))

    # Adaptive icon layers.
    write(os.path.join(drawable, "ic_launcher_foreground.xml"),
          vector(vd_group(owl_head(), "    ", ICON_SCALE, ICON_TX, ICON_TY), 108, 108))
    write(os.path.join(drawable, "ic_launcher_monochrome.xml"),
          vector(vd_group(owl_mono(), "    ", ICON_SCALE, ICON_TX, ICON_TY), 108, 108))
    sky = (
        '    <path android:pathData="M0,0 h108 v108 h-108 Z">\n'
        '        <aapt:attr name="android:fillColor">\n'
        '            <gradient android:type="linear" android:startX="54" android:startY="0"\n'
        '                android:endX="54" android:endY="108">\n'
        f'                <item android:offset="0" android:color="{SKY_TOP}" />\n'
        f'                <item android:offset="1" android:color="{SKY_BOTTOM}" />\n'
        "            </gradient>\n        </aapt:attr>\n    </path>\n"
        + vd_group([P(CLOUD, fill="#FFFFFF")], "    ", 0.5, 2, 68) + "\n"
        + vd_group([P(CLOUD, fill="#FFFFFF")], "    ", 0.46, 54, 71)
    )
    write(os.path.join(drawable, "ic_launcher_background.xml"),
          vector(sky, 108, 108, '\n    xmlns:aapt="http://schemas.android.com/aapt"'))
    adaptive = (
        HEADER + '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        '    <background android:drawable="@drawable/ic_launcher_background" />\n'
        '    <foreground android:drawable="@drawable/ic_launcher_foreground" />\n'
        '    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n'
        "</adaptive-icon>\n"
    )
    write(os.path.join(RES, "mipmap-anydpi-v26", "ic_launcher.xml"), adaptive)
    write(os.path.join(RES, "mipmap-anydpi-v26", "ic_launcher_round.xml"), adaptive)

    # Splash icon (no icon background): 288 dp, the content must fit a 192 dp circle (r = 36 of 108).
    splash_body = (
        vd_group([C(54, 54, 36, SPLASH_RING)] + [], "    ", name="ring", pivot=(54, 54)) + "\n"
        + "    <group android:name=\"owl\" android:pivotX=\"54\" android:pivotY=\"54\">\n"
        + vd_group(owl_head(), "        ", 0.6, 24, 20) + "\n    </group>"
    )
    write(os.path.join(drawable, "splash_owl.xml"), vector(splash_body, 288, 108))
    animated = (
        HEADER
        + '<animated-vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    xmlns:aapt="http://schemas.android.com/aapt"\n'
        '    android:drawable="@drawable/splash_owl">\n'
        + "".join(
            f'    <target android:name="{target}">\n'
            '        <aapt:attr name="android:animation">\n'
            '            <set android:ordering="sequentially">\n'
            f'                <set>\n'
            f'                    <objectAnimator android:propertyName="scaleX" android:valueFrom="{start}" android:valueTo="1.08"\n'
            '                        android:duration="380" android:interpolator="@android:interpolator/decelerate_cubic" />\n'
            f'                    <objectAnimator android:propertyName="scaleY" android:valueFrom="{start}" android:valueTo="1.08"\n'
            '                        android:duration="380" android:interpolator="@android:interpolator/decelerate_cubic" />\n'
            "                </set>\n"
            "                <set>\n"
            '                    <objectAnimator android:propertyName="scaleX" android:valueFrom="1.08" android:valueTo="1"\n'
            '                        android:duration="220" android:interpolator="@android:interpolator/accelerate_decelerate" />\n'
            '                    <objectAnimator android:propertyName="scaleY" android:valueFrom="1.08" android:valueTo="1"\n'
            '                        android:duration="220" android:interpolator="@android:interpolator/accelerate_decelerate" />\n'
            "                </set>\n"
            "            </set>\n        </aapt:attr>\n    </target>\n"
            for target, start in (("ring", "0.7"), ("owl", "0.5"))
        )
        + "</animated-vector>\n"
    )
    write(os.path.join(drawable, "splash_owl_animated.xml"), animated)

    # Preview page (local only).
    cells = "".join(
        f'<figure><div class="a">{svg(make())}</div><figcaption>{name}</figcaption></figure>'
        for name, make in ANIMALS.items()
    )
    icon = (
        '<svg viewBox="0 0 108 108"><defs><linearGradient id="s" x1="0" y1="0" x2="0" y2="1">'
        f'<stop offset="0" stop-color="{SKY_TOP}"/><stop offset="1" stop-color="{SKY_BOTTOM}"/></linearGradient>'
        '<clipPath id="c"><circle cx="54" cy="54" r="36"/></clipPath></defs><g clip-path="url(#c)">'
        '<rect width="108" height="108" fill="url(#s)"/>'
        f'<g transform="translate(2 68) scale(.5)"><path d="{CLOUD}" fill="#fff"/></g>'
        f'<g transform="translate(54 71) scale(.46)"><path d="{CLOUD}" fill="#fff"/></g>'
        f'<g transform="translate({ICON_TX} {ICON_TY}) scale({ICON_SCALE})">{svg_inner(owl_head())}</g></g></svg>'
    )
    page = (
        "<!doctype html><html lang='vi'><meta charset='utf-8'><title>Art preview</title><style>"
        "body{font-family:system-ui;background:#F3F1ED;margin:24px}figure{display:inline-block;margin:10px;"
        "text-align:center}.a{width:120px;height:120px;border-radius:50%;background:#fff;display:grid;"
        "place-items:center}.a svg{width:88%}.i{width:180px}</style>"
        f"<h2>Launcher icon</h2><div class='i'>{icon}</div><h2>12 con giáp</h2>{cells}</html>"
    )
    write(os.path.join(DOCS, "art-preview.html"), page)
    print("ok:", len(ANIMALS), "animals, icon, splash, preview")


if __name__ == "__main__":
    main()
