"""Interface en ligne de commande de rlinspect."""

from __future__ import annotations

import argparse
import datetime as _dt
import json
import sys
from pathlib import Path

from . import __version__
from .npdm import NpdmError, parse_npdm_file
from .nso import NsoError, parse_nso_file, scan_nvn_symbols
from .romfs import ENCRYPTED_EXTENSIONS, inventory_romfs

EXEFS_CONTAINER_SUFFIXES = {".nca", ".nsp", ".xci", ".xcz", ".ncz"}

LIMITATIONS = [
    "Aucun déchiffrement, aucune clé, aucun firmware : rlinspect ne lit que des fichiers déjà accessibles.",
    "Les segments NSO compressés (LZ4/ZBIC) ne sont pas décompressés ; seuls leurs en-têtes sont lus.",
    "L'inventaire NVN est une recherche best-effort de chaînes contenant « nvn » dans les segments "
    "non compressés ; un NSO comprimé ou dépouillé peut ne rien fournir.",
    "Les services Horizon inventoriés proviennent du NPDM (déclarations), pas des appels observés.",
    "Aucun contenu de fichier (texture, audio, vidéo, code) n'est écrit dans le rapport.",
]


def _read_magic(path: Path, length: int = 4) -> bytes:
    try:
        with path.open("rb") as handle:
            return handle.read(length)
    except OSError:
        return b""


def inspect_exefs(exefs: Path) -> dict:
    if not exefs.is_dir():
        raise ValueError(f"{exefs}: dossier ExeFS introuvable")

    files: list[dict] = []
    nsos: list[dict] = []
    npdms: list[dict] = []
    warnings: list[str] = []

    for path in sorted(exefs.iterdir()):
        if not path.is_file() or path.is_symlink():
            continue

        try:
            size = path.stat().st_size
        except OSError:
            continue

        suffix = path.suffix.lower()
        if suffix in EXEFS_CONTAINER_SUFFIXES:
            warnings.append(
                f"{path.name}: conteneur possiblement chiffré, non pris en charge (aucun déchiffrement)."
            )
            files.append({"name": path.name, "size": size, "kind": "container-non-supporte"})
            continue

        magic = _read_magic(path)
        kind = "autre"

        if magic == b"NSO0":
            try:
                info = parse_nso_file(path)
                info["nvn_scan"] = scan_nvn_symbols(path, info)
                nsos.append(info)
                kind = "nso"
            except NsoError as exc:
                warnings.append(str(exc))
                kind = "nso-invalide"
        elif magic == b"META":
            try:
                info = parse_npdm_file(path)
                npdms.append(info)
                kind = "npdm"
            except NpdmError as exc:
                warnings.append(str(exc))
                kind = "npdm-invalide"
        elif magic == b"ASET":
            warnings.append(f"{path.name}: format ASET (thème/asset) ignoré.")
            kind = "aset"
        elif suffix in {".nca", ".nsp", ".xci", ".xcz", ".ncz"}:
            warnings.append(
                f"{path.name}: conteneur possiblement chiffré, non pris en charge (aucun déchiffrement)."
            )
            kind = "container-non-supporte"

        files.append({"name": path.name, "size": size, "kind": kind})

    return {
        "name": exefs.name,
        "file_count": len(files),
        "files": files,
        "nso": nsos,
        "npdm": npdms,
        "warnings": warnings,
    }


def build_report(exefs: Path | None = None, romfs: Path | None = None) -> dict:
    report: dict = {
        "schema": "rlinspect/1",
        "tool": {"name": "rlinspect", "version": __version__},
        "generated_at": _dt.datetime.now(_dt.timezone.utc).isoformat(),
        "exefs": None,
        "romfs": None,
        "warnings": [],
        "limitations": list(LIMITATIONS),
    }

    if exefs is not None:
        try:
            report["exefs"] = inspect_exefs(exefs)
            report["warnings"].extend(report["exefs"]["warnings"])
        except ValueError as exc:
            report["warnings"].append(str(exc))

    if romfs is not None:
        try:
            report["romfs"] = inventory_romfs(romfs)
            for item in report["romfs"]["encrypted_containers"]:
                report["warnings"].append(
                    f"{item['path']}: conteneur possiblement chiffré, non pris en charge."
                )
        except ValueError as exc:
            report["warnings"].append(str(exc))

    if not report["exefs"] and not report["romfs"]:
        report["warnings"].append("Aucune source fournie (--exefs / --romfs).")

    return report


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="rlinspect",
        description=(
            "Inspecte localement un ExeFS/RomFS Switch extrait et écrit un rapport JSON "
            "de métadonnées. Aucun déchiffrement, aucune donnée de jeu copiée."
        ),
    )
    parser.add_argument("--exefs", type=Path, help="dossier ExeFS extrait (ex. ./exefs)")
    parser.add_argument("--romfs", type=Path, help="dossier RomFS extrait (ex. ./romfs)")
    parser.add_argument("--out", type=Path, help="fichier JSON de sortie (défaut : stdout)")
    parser.add_argument(
        "--pretty",
        action="store_true",
        help="indenter le JSON (utile pour lecture humaine)",
    )
    parser.add_argument("--version", action="version", version=f"rlinspect {__version__}")
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = _build_parser()
    args = parser.parse_args(argv)

    if not args.exefs and not args.romfs:
        parser.error("fournir au moins --exefs ou --romfs")

    report = build_report(args.exefs, args.romfs)
    payload = json.dumps(
        report,
        ensure_ascii=False,
        indent=2 if args.pretty else None,
        sort_keys=False,
    )

    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(payload + "\n", encoding="utf-8")
        print(f"rlinspect: rapport écrit dans {args.out}", file=sys.stderr)
    else:
        print(payload)

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
