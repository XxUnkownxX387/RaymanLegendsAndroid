"""Inventaire d'un dossier RomFS extrait.

Seuls les noms, tailles et extensions sont collectés : aucun contenu n'est lu
ni copié dans le rapport.
"""

from __future__ import annotations

import os
from pathlib import Path

DEFAULT_MAX_ENTRIES = 500_000

INTERESTING_EXTENSIONS = {
    "ipk": "bundles UbiArt",
    "bik": "vidéos Bink",
    "loc8": "localisation UbiArt",
    "loc": "localisation",
    "ckd": "données cuites UbiArt",
    "isg": "objets génériques UbiArt",
    "isc": "scènes UbiArt",
    "tsc": "scènes modèles UbiArt",
    "act": "acteurs UbiArt",
    "frz": "frises UbiArt",
    "anm": "animations UbiArt",
    "skl": "squelettes UbiArt",
    "pbk": "banques de patches UbiArt",
    "dds": "textures",
    "tga": "textures cuites",
    "png": "textures cuites",
    "wav": "sons (bruts ou cuits)",
    "spv": "shaders SPIR-V",
    "spirv": "shaders SPIR-V",
}

ENCRYPTED_EXTENSIONS = {".nca", ".nsp", ".xci", ".xcz", ".ncz"}


def inventory_romfs(root: Path, max_entries: int = DEFAULT_MAX_ENTRIES) -> dict:
    root = Path(root)
    if not root.is_dir():
        raise ValueError(f"{root}: dossier RomFS introuvable")

    files: list[dict] = []
    extension_counts: dict[str, int] = {}
    total_bytes = 0
    truncated = False

    for current_root, dir_names, file_names in os.walk(root, followlinks=False):
        dir_names.sort()
        for file_name in sorted(file_names):
            if len(files) >= max_entries:
                truncated = True
                break

            path = Path(current_root) / file_name
            if path.is_symlink():
                continue
            try:
                size = path.stat().st_size
            except OSError:
                continue

            relative = path.relative_to(root).as_posix()
            extension = path.suffix.lower().lstrip(".")
            total_bytes += size
            extension_counts[extension] = extension_counts.get(extension, 0) + 1
            files.append({"path": relative, "size": size, "extension": extension})

        if truncated:
            break

    bundles = [
        {"path": item["path"], "size": item["size"]}
        for item in files
        if item["extension"] == "ipk"
    ]
    movies = [
        {"path": item["path"], "size": item["size"]}
        for item in files
        if item["extension"] == "bik"
    ]
    localisation = [
        {"path": item["path"], "size": item["size"]}
        for item in files
        if item["extension"] in {"loc8", "loc"}
    ]
    shader_candidates = [
        {"path": item["path"], "size": item["size"]}
        for item in files
        if item["extension"] in {"spv", "spirv"}
    ]
    encrypted = [
        {"path": item["path"], "size": item["size"]}
        for item in files
        if path_suffix(item["path"]) in ENCRYPTED_EXTENSIONS
    ]

    known = {key: extension_counts.get(key, 0) for key in INTERESTING_EXTENSIONS}

    return {
        "name": root.name,
        "file_count": len(files),
        "total_bytes": total_bytes,
        "truncated": truncated,
        "max_entries": max_entries,
        "extensions": dict(sorted(extension_counts.items())),
        "known_extensions": known,
        "bundles_ipk": bundles,
        "movies_bik": movies,
        "localisation": localisation,
        "shader_candidates": shader_candidates,
        "encrypted_containers": encrypted,
        "files": files,
    }


def path_suffix(relative: str) -> str:
    return Path(relative).suffix.lower()
