"""Lecture de l'en-tête NSO0 (ExeFS).

Référence de structure : https://switchbrew.org/wiki/NSO
Aucun segment n'est décompressé ni interprété ici.
"""

from __future__ import annotations

import struct
import re
from pathlib import Path

NSO_MAGIC = b"NSO0"
HEADER_SIZE = 0x100

# Balayage best-effort des symboles NVN (aucune décompression).
DEFAULT_SCAN_LIMIT = 32 * 1024 * 1024
MAX_TOKEN_LENGTH = 128
MAX_NVN_MATCHES = 256
_PRINTABLE_TOKEN = re.compile(rb"[\x20-\x7e]{4,%d}" % MAX_TOKEN_LENGTH)
# Un symbole ressemble à un identifiant : évite de recopier une phrase du jeu.
_SYMBOL_LIKE = re.compile(r"^[A-Za-z_][A-Za-z0-9_:.<>~$@-]*$")

# Bits du champ Flags (NSO0 + 0xC).
FLAG_TEXT_COMPRESSED = 1 << 0
FLAG_RO_COMPRESSED = 1 << 1
FLAG_DATA_COMPRESSED = 1 << 2
FLAG_TEXT_HASH = 1 << 3
FLAG_RO_HASH = 1 << 4
FLAG_DATA_HASH = 1 << 5
FLAG_EXECUTE_ONLY = 1 << 6
FLAG_ZBIC = 1 << 7


class NsoError(ValueError):
    """En-tête NSO invalide ou tronqué."""


def parse_nso_file(path: Path, display_name: str | None = None) -> dict:
    path = Path(path)
    try:
        size = path.stat().st_size
    except OSError as exc:
        raise NsoError(f"{path}: {exc}") from exc

    with path.open("rb") as handle:
        header = handle.read(HEADER_SIZE)

    return parse_nso_header(header, size=size, display_name=display_name or path.name)


def parse_nso_header(data: bytes, size: int | None = None, display_name: str = "nso") -> dict:
    if len(data) < HEADER_SIZE:
        raise NsoError(f"{display_name}: en-tête tronqué ({len(data)} octets)")
    if data[0:4] != NSO_MAGIC:
        raise NsoError(f"{display_name}: signature NSO0 absente")

    (version, reserved, flags) = struct.unpack_from("<III", data, 0x04)

    text_file_offset, text_memory_offset, text_size = struct.unpack_from("<III", data, 0x10)
    module_name_offset = struct.unpack_from("<I", data, 0x1C)[0]
    ro_file_offset, ro_memory_offset, ro_size = struct.unpack_from("<III", data, 0x20)
    module_name_size = struct.unpack_from("<I", data, 0x2C)[0]
    data_file_offset, data_memory_offset, data_size = struct.unpack_from("<III", data, 0x30)
    bss_size = struct.unpack_from("<I", data, 0x3C)[0]

    module_id = data[0x40:0x60].hex()

    text_file_size, ro_file_size, data_file_size = struct.unpack_from("<III", data, 0x60)

    embedded_offset, embedded_size = struct.unpack_from("<II", data, 0x88)
    dynstr_offset, dynstr_size = struct.unpack_from("<II", data, 0x90)
    dynsym_offset, dynsym_size = struct.unpack_from("<II", data, 0x98)

    notes: list[str] = []
    if flags & FLAG_TEXT_COMPRESSED:
        notes.append("segment .text compressé (LZ4) — non décompressé")
    if flags & FLAG_RO_COMPRESSED:
        notes.append("segment .rodata compressé (LZ4) — non décompressé")
    if flags & FLAG_DATA_COMPRESSED:
        notes.append("segment .data compressé (LZ4) — non décompressé")
    if flags & FLAG_ZBIC:
        notes.append("compression ZBIC (zstd) détectée — non décompressée")

    total_file_size = size if size is not None else None
    if total_file_size is not None and total_file_size < HEADER_SIZE:
        notes.append("fichier plus petit que l'en-tête déclaré")

    return {
        "file": display_name,
        "container": "NSO0",
        "size": total_file_size,
        "version": version,
        "reserved": reserved,
        "flags": flags,
        "compressed": {
            "text": bool(flags & FLAG_TEXT_COMPRESSED),
            "rodata": bool(flags & FLAG_RO_COMPRESSED),
            "data": bool(flags & FLAG_DATA_COMPRESSED),
            "zbic": bool(flags & FLAG_ZBIC),
        },
        "segments": {
            "text": {
                "file_offset": text_file_offset,
                "memory_offset": text_memory_offset,
                "size": text_size,
                "file_size": text_file_size,
            },
            "rodata": {
                "file_offset": ro_file_offset,
                "memory_offset": ro_memory_offset,
                "size": ro_size,
                "file_size": ro_file_size,
            },
            "data": {
                "file_offset": data_file_offset,
                "memory_offset": data_memory_offset,
                "size": data_size,
                "file_size": data_file_size,
            },
            "bss_size": bss_size,
        },
        "module_id": module_id,
        "module_name": {"offset": module_name_offset, "size": module_name_size},
        "embedded": {"offset": embedded_offset, "size": embedded_size},
        "dynsym": {"offset": dynsym_offset, "size": dynsym_size},
        "dynstr": {"offset": dynstr_offset, "size": dynstr_size},
        "notes": notes,
    }


def scan_nvn_symbols(
    path: Path,
    info: dict,
    max_scan_bytes: int = DEFAULT_SCAN_LIMIT,
    max_matches: int = MAX_NVN_MATCHES,
) -> dict:
    """Recherche best-effort de symboles NVN dans les segments non compressés.

    Aucune décompression : si un segment est compressé, la recherche est ignorée.
    Seuls les noms de symboles ressemblant à NVN sont renvoyés (jamais les données
    brutes). Le résultat est donc une indication, pas une preuve d'import.
    """
    result: dict = {
        "candidates": [],
        "scanned_bytes": 0,
        "truncated": False,
        "skipped_reason": None,
    }

    compressed = info.get("compressed", {})
    if any(compressed.get(key, False) for key in ("text", "rodata", "data", "zbic")):
        result["skipped_reason"] = (
            "segment(s) compressé(s) : contenu non décompressé, scan NVN ignoré"
        )
        return result

    remaining = max_scan_bytes
    matches: set[str] = set()
    path = Path(path)

    try:
        with path.open("rb") as handle:
            for segment_name in ("text", "rodata", "data"):
                segment = info["segments"].get(segment_name, {})
                offset = int(segment.get("file_offset", 0) or 0)
                length = int(segment.get("file_size", 0) or 0)
                if length == 0:
                    length = int(segment.get("size", 0) or 0)

                if length <= 0:
                    continue
                if length > remaining:
                    length = remaining
                    result["truncated"] = True

                handle.seek(offset)
                data = handle.read(length)
                result["scanned_bytes"] += len(data)
                remaining -= len(data)

                for token in _PRINTABLE_TOKEN.findall(data):
                    if b"nvn" not in token.lower():
                        continue
                    try:
                        name = token.decode("ascii").strip()
                    except UnicodeDecodeError:
                        continue
                    if not name:
                        continue
                    if not _SYMBOL_LIKE.match(name):
                        continue
                    matches.add(name)
                    if len(matches) >= max_matches:
                        result["truncated"] = True
                        break

                if remaining <= 0 or len(matches) >= max_matches:
                    result["truncated"] = True
                    break
    except OSError as exc:
        result["skipped_reason"] = f"lecture impossible : {exc}"
        return result

    result["candidates"] = sorted(matches)
    return result
