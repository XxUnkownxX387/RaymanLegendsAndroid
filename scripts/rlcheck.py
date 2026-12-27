#!/usr/bin/env python3
"""Contrôle anti-jeu : dépôt + APK.

Vérifie qu'aucun fichier de jeu (NSO/NCA/XCI/NSP/IPK/RomFS/ExeFS, dump,
hot_functions_*.txt, fichiers C générés, .so de code jeu, tokens BOTW/botw
dans runtime/ et app/, polices Karla/Baloo, artwork BOTW) ne figure dans le
dépôt, et — si un APK est présent — que le ZIP contient les bibliothèques
attendues (libmain.so, librl_runtime.so, libSDL3.so, libshaderc_shared.so) et
le bon package com.raylegends.beta[.debug].

Avec --require-gen, vérifie en plus la présence des outils de génération dans
l'APK (libzig, libpymain, libpython3.14, capstone, unicorn, lz4, assets/gen
complet et absence de hot_functions_*). Utilisé par la CI après build_gen_deps.sh.

Sans APK, la vérification se limite à la configuration Gradle (sourceSets,
packaging) qui produirait ces bibliothèques.

Usage : python3 scripts/rlcheck.py [--require-gen]
"""

from __future__ import annotations

import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path, PurePosixPath

REPO_ROOT = Path(__file__).resolve().parents[1]

# Suffixes de fichiers de jeu / données.
FORBIDDEN_SUFFIX_RE = re.compile(
    r"\.(nso|nro|nca|nsp|xci|xcz|ncz|ipk|bik|binka|pck|bnk|wem|wav|dds|astc)$",
    re.IGNORECASE,
)
HOT_FUNCS_RE = re.compile(r"^hot_functions_.*\.txt$")
GEN_C_RE = re.compile(r"^gen_.*\.c$")
GAME_DIR_SEGMENTS = {"romfs", "exefs"}
BUILD_DIR_SEGMENTS = {"build", ".gradle"}
# Les polices d'exemple de imgui sont autorisées (licence du composant).
FONT_ALLOWLIST = ("third_party/imgui/misc/fonts",)

EXPECTED_APK_LIBS = {
    "libmain.so",
    "librl_runtime.so",
    "libSDL3.so",
    "libshaderc_shared.so",
}

EXPECTED_GEN_LIBS = {
    "libzig.so",
    "libpymain.so",
    "libpython3.14.so",
    "libcapstone.so",
    "libunicorn.so",
    "liblz4.so",
}

EXPECTED_GEN_ASSETS = {
    "assets/gen.id",
    "assets/gen/tools/gen.py",
    "assets/gen/tools/lifter.py",
    "assets/gen/tools/analyze.py",
    "assets/gen/tools/nso.py",
    "assets/gen/tools/passes.py",
    "assets/gen/tools/patches.py",
    "assets/gen/tools/simd_c.py",
    "assets/gen/gamelib-src/cpu.h",
    "assets/gen/gamelib-src/simd.h",
    "assets/gen/gamelib-src/simd_fp.h",
    "assets/gen/gamelib-src/gamelib.h",
    "assets/gen/gamelib-src/gamelib_entry.c",
    "assets/gen/gamelib-src/hle_symbols.txt",
    "assets/gen/python/lib/python3.14/os.py",
    "assets/gen/zig/lib/compiler_rt.zig",
}

EXPECTED_GEN_ASSET_PREFIXES = (
    "assets/gen/site/capstone/",
    "assets/gen/site/unicorn/",
    "assets/gen/site/lz4/",
)

# Répertoires dont le contenu n'est pas versionné (dépendances tierces).
IGNORED_TOP = {"android/deps/src", "android/deps/work", "android/deps/out"}


def repo_files() -> list[Path]:
    """Fichiers du dépôt : suivis + non ignorés (équivalent à
    ``git ls-files --cached --others --exclude-standard``)."""
    try:
        result = subprocess.run(
            ["git", "ls-files", "--cached", "--others", "--exclude-standard"],
            cwd=REPO_ROOT,
            check=True,
            capture_output=True,
            text=True,
        )
        paths = [line for line in result.stdout.splitlines() if line]
        return [REPO_ROOT / line for line in paths]
    except Exception:
        files: list[Path] = []
        for path in REPO_ROOT.rglob("*"):
            if ".git" in path.parts:
                continue
            rel = path.relative_to(REPO_ROOT)
            top = "/".join(rel.parts[:2])
            if top in IGNORED_TOP:
                continue
            if path.is_file():
                files.append(path)
        return sorted(set(files))


def read_text_safe(path: Path) -> str | None:
    """Lit le fichier en texte, ou None s'il est binaire/illisible."""
    try:
        data = path.read_bytes()
    except OSError:
        return None
    if b"\x00" in data[:1024]:
        return None
    try:
        return data.decode("utf-8")
    except UnicodeDecodeError:
        return None


def check_repo_file(rel: str) -> list[str]:
    """Vérifie un chemin relatif ; retourne la liste des violations."""
    violations: list[str] = []
    pure = PurePosixPath(rel)
    name = pure.name
    parts = pure.parts

    if FORBIDDEN_SUFFIX_RE.search(name):
        violations.append(f"fichier de jeu interdit (suffixe) : {rel}")
    if any(part.lower() in GAME_DIR_SEGMENTS for part in parts):
        violations.append(f"dossier RomFS/ExeFS interdit : {rel}")
    if HOT_FUNCS_RE.match(name):
        violations.append(f"liste hot_functions_*.txt interdite : {rel}")
    if GEN_C_RE.match(name):
        violations.append(f"fichier C généré interdit : {rel}")
    if name.endswith(".c") and any(part in BUILD_DIR_SEGMENTS for part in parts):
        violations.append(f"fichier C dans un build dir interdit : {rel}")
    if name.endswith(".so") and re.search(r"botw|game", name, re.IGNORECASE):
        violations.append(f".so de code jeu interdit : {rel}")
    if "/storage/emulated" in rel or rel.startswith("storage/emulated"):
        violations.append(f"dump /storage/emulated interdit : {rel}")
    if re.search(r"karla|baloo", name, re.IGNORECASE):
        if not rel.startswith(FONT_ALLOWLIST):
            violations.append(f"police de jeu interdit : {rel}")
    if re.search(r"botw", name, re.IGNORECASE):
        violations.append(f"artwork/donnée BOTW interdit : {rel}")

    # Tokens BOTW/botw dans runtime/ et app/ (contenu texte).
    if rel.startswith("runtime/") or rel.startswith("app/"):
        text = read_text_safe(REPO_ROOT / rel)
        if text is not None:
            for token in ("BOTW", "botw"):
                if token in text:
                    violations.append(f"token {token} présent dans {rel}")
                    break
    return violations


def check_repo() -> list[str]:
    violations: list[str] = []
    for path in repo_files():
        rel = path.relative_to(REPO_ROOT).as_posix()
        violations.extend(check_repo_file(rel))
    return violations


def find_apks() -> list[Path]:
    apks: list[Path] = []
    for pattern in (
        "app/build/outputs/apk/*/*.apk",
        "app/build/outputs/apk/*.apk",
        "app/build/outputs/apk/**/*.apk",
    ):
        apks.extend(sorted(REPO_ROOT.glob(pattern)))
    # dédupliquer en conservant l'ordre
    seen: set[Path] = set()
    result: list[Path] = []
    for apk in apks:
        if apk not in seen:
            seen.add(apk)
            result.append(apk)
    return result


def apk_entry_violations(entry: str) -> list[str]:
    violations: list[str] = []
    pure = PurePosixPath(entry)
    name = pure.name
    if FORBIDDEN_SUFFIX_RE.search(name):
        violations.append(f"fichier de jeu interdit dans l'APK : {entry}")
    if any(part.lower() in GAME_DIR_SEGMENTS for part in pure.parts[:-1]):
        violations.append(f"dossier RomFS/ExeFS interdit dans l'APK : {entry}")
    return violations


def apk_manifest_package(apk: Path) -> str | None:
    """Renvoie le package du manifest de l'APK (aapt2 si dispo, sinon
    décodage du XML binaire AndroidManifest.xml)."""
    aapt2 = shutil.which("aapt2")
    if aapt2:
        try:
            result = subprocess.run(
                [aapt2, "dump", "badging", str(apk)],
                capture_output=True,
                text=True,
                check=False,
            )
            match = re.search(r"package: name='([^']+)'", result.stdout)
            if match:
                return match.group(1)
        except OSError:
            pass
    try:
        with zipfile.ZipFile(apk) as z:
            data = z.read("AndroidManifest.xml")
    except Exception:
        return None
    # Chaîne du package dans le string pool UTF-16 du XML binaire.
    for candidate in ("com.raylegends.beta.debug", "com.raylegends.beta"):
        needle = candidate.encode("utf-16-le")
        if needle in data:
            return candidate
    return None


def check_apk(apk: Path, require_gen: bool = False) -> list[str]:
    violations: list[str] = []
    try:
        with zipfile.ZipFile(apk) as z:
            names = z.namelist()
            for entry in names:
                violations.extend(apk_entry_violations(entry))
                if HOT_FUNCS_RE.match(PurePosixPath(entry).name):
                    violations.append(f"hot_functions_* interdit dans l'APK : {entry}")
            basenames = {PurePosixPath(n).name for n in names}
            missing = sorted(set(EXPECTED_APK_LIBS) - basenames)
            if missing:
                violations.append(
                    f"bibliothèque attendue absente de l'APK : {', '.join(missing)}"
                )
            if require_gen:
                missing_gen = sorted(EXPECTED_GEN_LIBS - basenames)
                if missing_gen:
                    violations.append(
                        "bibliothèque gen attendue absente de l'APK : "
                        + ", ".join(missing_gen)
                    )
                name_set = set(names)
                missing_assets = sorted(EXPECTED_GEN_ASSETS - name_set)
                if missing_assets:
                    violations.append(
                        "asset gen attendu absent de l'APK : "
                        + ", ".join(missing_assets)
                    )
                for prefix in EXPECTED_GEN_ASSET_PREFIXES:
                    if not any(n.startswith(prefix) for n in names):
                        violations.append(
                            f"asset gen attendu absent de l'APK : {prefix}*"
                        )
    except zipfile.BadZipFile:
        violations.append(f"APK non ZIP : {apk}")
        return violations

    expected_package = "com.raylegends.beta"
    if "debug" in apk.name:
        expected_package = "com.raylegends.beta.debug"
    package = apk_manifest_package(apk)
    if package != expected_package:
        violations.append(
            f"package du manifest incorrect : attendu {expected_package}, "
            f"trouvé {package}"
        )
    return violations


def check_gradle_config() -> list[str]:
    """Vérifie la config Gradle (sourceSets, packaging) sans APK."""
    gradle = REPO_ROOT / "app" / "build.gradle.kts"
    if not gradle.is_file():
        return ["app/build.gradle.kts absent"]
    text = read_text_safe(gradle)
    if text is None:
        return [f"app/build.gradle.kts illisible : {gradle}"]
    violations: list[str] = []
    if "sourceSets" not in text:
        violations.append("sourceSets absent de app/build.gradle.kts")
    if "android/deps/out" not in text:
        violations.append(
            "sourceSets jniLibs srcDirs pour android/deps/out absent de app/build.gradle.kts"
        )
    if "useLegacyPackaging = true" not in text:
        violations.append(
            "packaging jniLibs useLegacyPackaging = true absent de app/build.gradle.kts"
        )
    return violations


def main() -> int:
    require_gen = "--require-gen" in sys.argv[1:]
    violations: list[str] = []
    violations.extend(check_repo())
    apks = find_apks()
    if apks:
        for apk in apks:
            violations.extend(check_apk(apk, require_gen=require_gen))
    else:
        violations.extend(check_gradle_config())
        if require_gen:
            violations.append("aucun APK trouvé pour vérifier les outils gen")
    if violations:
        for item in violations:
            print(f"VIOLATION : {item}")
        print(f"{len(violations)} violation(s)")
        return 1
    print("anti-jeu : OK (dépôt et APK conformes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
