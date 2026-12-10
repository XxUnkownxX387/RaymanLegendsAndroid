# RaymanLegendsAndroid

Projet de port **Android natif ARM64** de *Rayman Legends: Definitive Edition* (Nintendo Switch),
à partir des fichiers du jeu fournis par l'utilisateur.

> **Statut : Mission 0 terminée — audit technique.**
> Aucun exécutable jouable, aucun APK, aucun code de jeu dans ce dépôt.
> Les conclusions, la faisabilité et la feuille de route sont dans
> [`docs/audit/MISSION-0.md`](docs/audit/MISSION-0.md).

## Cible

| Élément | Valeur |
|---|---|
| Appareil de test | Xiaomi 15T |
| Système | Android 16 (ARM64) |
| SoC | MediaTek Dimensity 8400 Ultra |
| GPU | ARM Mali-G720 MC7 (Vulkan 1.3) |
| Jeu de référence | Rayman Legends: Definitive Edition (Switch), base 1.0 + mise à jour 1.2 |

## Principe

Le projet ne contient **aucun fichier de jeu, aucune clé, aucun firmware**.
Le code du jeu est traité localement, à partir d'une copie légalement possédée par
l'utilisateur ; les données dérivées (code recompilé, shaders traduits, archives)
restent sur sa machine ou son téléphone et ne sont jamais publiées.

## Documentation

- [`docs/audit/MISSION-0.md`](docs/audit/MISSION-0.md) — audit technique complet,
  état de l'art vérifié, comparatif d'architectures, plan de développement,
  structure cible et prompt de la mission 1.

## Avertissement

Projet de recherche et d'ingénierie indépendant, non affilié à Ubisoft ni à Nintendo.
*Rayman Legends* et ses contenus sont la propriété de leurs détenteurs respectifs.
