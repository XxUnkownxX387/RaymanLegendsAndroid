"""Lecture de l'en-tête NPDM (META / ACID / ACI0).

Référence : https://switchbrew.org/wiki/NPDM
Seules les métadonnées sont lues : nom, identifiant de programme, services
autorisés, tailles. Aucune signature n'est vérifiée ni contournée.
"""

from __future__ import annotations

import struct
from pathlib import Path

META_MAGIC = b"META"
ACI_MAGIC = b"ACI0"
ACID_MAGIC = b"ACID"

META_SIZE = 0x80
MAX_NPDM_READ = 1 << 20  # 1 Mio : un NPDM est toujours bien plus petit.


class NpdmError(ValueError):
    """NPDM invalide ou tronqué."""


def _decode_name(raw: bytes) -> str:
    return raw.split(b"\x00", 1)[0].decode("ascii", errors="replace")


def _parse_service_access_control(data: bytes, base: int, size: int) -> tuple[list[dict], int]:
    """Liste best-effort des services autorisés.

    Chaque entrée fait 8 octets : 1 octet de longueur (bits 0-2 = longueur-1,
    bit 7 = serveur), suivi du nom. Les entrées nulles terminent la liste.
    """
    services: list[dict] = []
    skipped = 0
    end = min(base + size, len(data))
    index = base

    while index + 1 <= end:
        control = data[index]
        if control == 0:
            break

        name_length = (control & 0x07) + 1
        is_server = bool(control & 0x80)
        raw_name = data[index + 1:index + 1 + name_length]

        if len(raw_name) != name_length:
            break

        try:
            name = raw_name.decode("ascii")
        except UnicodeDecodeError:
            skipped += 1
            index += 8
            continue

        if not name or any(ord(char) < 0x20 or ord(char) > 0x7E for char in name):
            skipped += 1
            index += 8
            continue

        services.append({"name": name, "server": is_server})
        index += 8

    return services, skipped


def parse_npdm_file(path: Path, display_name: str | None = None) -> dict:
    path = Path(path)
    try:
        with path.open("rb") as handle:
            data = handle.read(MAX_NPDM_READ)
        size = path.stat().st_size
    except OSError as exc:
        raise NpdmError(f"{path}: {exc}") from exc

    return parse_npdm(data, size=size, display_name=display_name or path.name)


def parse_npdm(data: bytes, size: int | None = None, display_name: str = "main.npdm") -> dict:
    if len(data) < META_SIZE:
        raise NpdmError(f"{display_name}: META tronqué ({len(data)} octets)")
    if data[0:4] != META_MAGIC:
        raise NpdmError(f"{display_name}: signature META absente")

    key_generation = struct.unpack_from("<I", data, 0x04)[0]
    flags0 = data[0x0C]
    flags1 = data[0x0D]
    main_thread_priority = data[0x0E]
    main_thread_core = data[0x0F]
    system_resource_size = struct.unpack_from("<I", data, 0x14)[0]
    version = struct.unpack_from("<I", data, 0x18)[0]
    main_thread_stack_size = struct.unpack_from("<I", data, 0x1C)[0]
    name = _decode_name(data[0x20:0x30])
    product_code = _decode_name(data[0x30:0x40])

    aci_offset, aci_size = struct.unpack_from("<II", data, 0x70)
    acid_offset, acid_size = struct.unpack_from("<II", data, 0x78)

    result: dict = {
        "file": display_name,
        "container": "NPDM",
        "size": size,
        "name": name,
        "product_code": product_code,
        "key_generation": key_generation,
        "flags0": flags0,
        "flags1": flags1,
        "is_64_bit": bool(flags0 & 0x01),
        "address_space": (flags0 >> 1) & 0x07,
        "main_thread_priority": main_thread_priority,
        "main_thread_core": main_thread_core,
        "system_resource_size": system_resource_size,
        "version": version,
        "main_thread_stack_size": main_thread_stack_size,
        "aci": {"offset": aci_offset, "size": aci_size},
        "acid": {"offset": acid_offset, "size": acid_size},
        "program_id": None,
        "services": [],
        "services_skipped": 0,
        "kernel_capability_size": None,
        "notes": [],
    }

    if aci_offset + aci_size > len(data) or aci_size < 0x38:
        result["notes"].append("ACI0 hors limites ou trop petit — services non lus")
        return result

    aci = data[aci_offset:aci_offset + aci_size]
    if aci[0:4] != ACI_MAGIC:
        result["notes"].append("signature ACI0 absente — services non lus")
        return result

    program_id = struct.unpack_from("<Q", aci, 0x10)[0]
    result["program_id"] = f"{program_id:016x}"

    sac_offset, sac_size = struct.unpack_from("<II", aci, 0x28)
    kc_offset, kc_size = struct.unpack_from("<II", aci, 0x30)
    result["kernel_capability_size"] = kc_size

    if sac_size and sac_offset + sac_size <= len(aci):
        services, skipped = _parse_service_access_control(aci, sac_offset, sac_size)
        result["services"] = services
        result["services_skipped"] = skipped
        if skipped:
            result["notes"].append(
                f"{skipped} entrée(s) de service non interprétée(s) (format inattendu)"
            )
    else:
        result["notes"].append("liste de services absente ou hors limites")

    if acid_offset + acid_size <= len(data) and acid_size >= 0x100:
        if data[acid_offset + 0x100:acid_offset + 0x104] == ACID_MAGIC:
            result["notes"].append("ACID présent (signature non vérifiée, non contournée)")

    return result
