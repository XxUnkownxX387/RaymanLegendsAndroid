"""Garde-fou : identité Android stable et package officiel ``com.raylegends.beta``.

L'ancien identifiant reste autorisé uniquement dans la documentation de migration
(``docs/build/SIGNING.md``), jamais dans le code, la configuration ou les scripts.
"""

from __future__ import annotations

import re
import subprocess
import unittest
from pathlib import Path, PurePosixPath

REPO_ROOT = Path(__file__).resolve().parents[1]

PACKAGE = "com.raylegends.beta"
GRADLE_FILE = REPO_ROOT / "app" / "build.gradle.kts"
KOTLIN_FILE = REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "MainActivity.kt"
JNI_FILE = REPO_ROOT / "runtime" / "jni" / "android_bridge.cpp"
MANIFEST_FILE = REPO_ROOT / "app" / "src" / "main" / "AndroidManifest.xml"

# Construits par morceaux pour que ce fichier ne se dénonce pas lui-même.
OLD_PACKAGE = "io." + "github." + "xxunkownxx387" + ".raylegends"
OLD_JNI_PREFIX = "Java_io_" + "github_xxunkownxx387_raylegends_"
FORBIDDEN_TOKENS = (OLD_PACKAGE, "io_" + "github_xxunkownxx387_raylegends")
JNI_PREFIX = "Java_" + PACKAGE.replace(".", "_") + "_"

# Seule la documentation de migration peut citer l'ancien identifiant.
DOC_ALLOWLIST = {PurePosixPath("docs/build/SIGNING.md")}

SIGNING_ENV_VARS = (
    "ANDROID_KEYSTORE_FILE",
    "ANDROID_KEYSTORE_PASSWORD",
    "ANDROID_KEY_ALIAS",
    "ANDROID_KEY_PASSWORD",
)


def tracked_files() -> list[PurePosixPath]:
    result = subprocess.run(
        ["git", "ls-files"],
        cwd=REPO_ROOT,
        check=True,
        capture_output=True,
        text=True,
    )
    return [PurePosixPath(line) for line in result.stdout.splitlines() if line]


class IdentityTests(unittest.TestCase):
    def test_gradle_namespace_and_application_id(self) -> None:
        text = GRADLE_FILE.read_text(encoding="utf-8")
        namespaces = re.findall(r'^\s*namespace\s*=\s*"([^"]+)"', text, re.MULTILINE)
        application_ids = re.findall(r'^\s*applicationId\s*=\s*"([^"]+)"', text, re.MULTILINE)
        self.assertTrue(namespaces, "namespace absent de app/build.gradle.kts")
        self.assertTrue(application_ids, "applicationId absent de app/build.gradle.kts")
        self.assertEqual(set(namespaces), {PACKAGE})
        self.assertEqual(set(application_ids), {PACKAGE})

    def test_kotlin_package_matches_official_identity(self) -> None:
        self.assertTrue(KOTLIN_FILE.is_file(), f"activité absente : {KOTLIN_FILE}")
        text = KOTLIN_FILE.read_text(encoding="utf-8")
        package = re.search(r"^package\s+(\S+)", text, re.MULTILINE)
        self.assertIsNotNone(package, "déclaration package absente de MainActivity.kt")
        self.assertEqual(package.group(1), PACKAGE)

    def test_jni_symbols_match_package(self) -> None:
        text = JNI_FILE.read_text(encoding="utf-8")
        self.assertIn(f"{JNI_PREFIX}MainActivity_nativeStart", text)
        self.assertIn(f"{JNI_PREFIX}MainActivity_nativeStop", text)
        self.assertNotIn(OLD_JNI_PREFIX, text)

    def test_manifest_does_not_hardcode_package(self) -> None:
        text = MANIFEST_FILE.read_text(encoding="utf-8")
        self.assertIsNone(
            re.search(r"\bpackage\s*=", text),
            "AndroidManifest.xml ne doit pas déclarer d'attribut package= (namespace Gradle).",
        )

    def test_no_old_identity_in_active_files(self) -> None:
        offenders: list[str] = []
        for relative in tracked_files():
            if relative in DOC_ALLOWLIST:
                continue
            try:
                text = (REPO_ROOT / relative).read_text(encoding="utf-8")
            except (UnicodeDecodeError, OSError):
                continue
            for token in FORBIDDEN_TOKENS:
                if token in text:
                    offenders.append(f"{relative} : {token}")
        self.assertEqual(offenders, [], f"ancien identifiant encore présent : {offenders}")

    def test_release_signing_uses_environment_secrets(self) -> None:
        text = GRADLE_FILE.read_text(encoding="utf-8")
        for name in SIGNING_ENV_VARS:
            self.assertIn(name, text, f"variable de signature absente : {name}")
        self.assertIn("signingConfigs", text)
        self.assertIn('create("release")', text)


if __name__ == "__main__":
    unittest.main()
