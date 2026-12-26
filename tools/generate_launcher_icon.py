#!/usr/bin/env python3
"""Génère les couches de l'icône adaptative depuis le médaillon fourni.

Aucune illustration n'est redessinée : le PNG source est recadré sur son
contenu visible, réduit avec LANCZOS puis centré sur un canevas transparent.
La couche monochrome réutilise exactement le même canal alpha, ce qui permet
à Android 13+ de teinter l'icône sans perdre la silhouette du médaillon.

Usage (depuis la racine du dépôt) :
    python3 tools/generate_launcher_icon.py
"""

from __future__ import annotations

from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "app" / "src" / "main" / "res" / "drawable-nodpi" / "emblem_medallion.png"
OUT_DIR = ROOT / "app" / "src" / "main" / "res" / "mipmap-xxxhdpi"
CANVAS = 432
CONTENT_HEIGHT = 330
ALPHA_THRESHOLD = 8


def main() -> None:
    source = Image.open(SOURCE).convert("RGBA")
    alpha = source.getchannel("A")
    visible = alpha.point(lambda value: 255 if value > ALPHA_THRESHOLD else 0)
    bounds = visible.getbbox()
    if bounds is None:
        raise SystemExit(f"Aucun contenu visible dans {SOURCE}")

    content = source.crop(bounds)
    scale = CONTENT_HEIGHT / content.height
    size = (max(1, round(content.width * scale)), CONTENT_HEIGHT)
    content = content.resize(size, Image.LANCZOS)

    foreground = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
    foreground.paste(
        content,
        ((CANVAS - size[0]) // 2, (CANVAS - size[1]) // 2),
        content,
    )
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    foreground.save(OUT_DIR / "ic_launcher_foreground.png", optimize=True)

    monochrome = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
    monochrome.putalpha(foreground.getchannel("A"))
    monochrome.save(OUT_DIR / "ic_launcher_monochrome.png", optimize=True)

    print(f"source        : {SOURCE.relative_to(ROOT)}")
    print(f"contenu utile : {bounds}")
    print(f"couche couleur: {size[0]}×{size[1]} dans {CANVAS}×{CANVAS}")
    print(f"sorties       : {OUT_DIR.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
