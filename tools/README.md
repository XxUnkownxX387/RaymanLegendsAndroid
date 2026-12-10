# tools/

Outils locaux du projet. Aucun outil ne reçoit de données de jeu en CI.

## `rlinspect`

Inspecteur en **métadonnées** d'un ExeFS/RomFS extrait. Python 3, bibliothèque standard
uniquement.

```bash
python3 -m tools.rlinspect --exefs /chemin/exefs --romfs /chemin/romfs --pretty --out report.json
```

Ou depuis `tools/` :

```bash
python3 -m rlinspect --exefs ../exefs --romfs ../romfs --pretty
```

### Ce que l'outil lit

- **NSO0** : Build ID (module ID), tailles, offsets et tailles des segments
  `.text`/`.rodata`/`.data`, BSS, indicateurs de compression, tailles des tables
  dynsym/dynstr, notes.
- **NSO0 (NVN)** : recherche best-effort des chaînes contenant `nvn` dans les segments
  **non compressés** (noms de symboles candidats, compteur d'octets lus, indicateur de
  troncature). Aucune décompression.
- **NPDM** : nom, code produit, identifiant de programme, version, priorité/stack du
  thread principal, services autorisés déclarés (meilleur effort), présence d'ACID.
- **RomFS** : inventaire (chemin, taille, extension), compteurs par extension, liste des
  `.ipk`, `.bik`, fichiers de localisation, candidats SPIR-V, conteneurs chiffrés
  détectés.

### Ce que l'outil ne fait pas

- Aucun déchiffrement, aucune clé, aucun firmware.
- Aucune décompression de segment NSO (LZ4/ZBIC) : seuls les en-têtes sont lus.
- Aucune extraction de texture, d'audio, de vidéo ou de code.
- Aucun contournement de protection : les conteneurs chiffrés sont signalés et ignorés.

### Sortie

JSON `rlinspect/1` contenant uniquement des métadonnées. Les noms de fichiers du RomFS
sont inclus dans l'inventaire ; le contenu ne l'est jamais.

## Ajouter un outil

- Une responsabilité par outil, dans un sous-dossier dédié.
- Tests sur fixtures synthétiques dans `tests/`.
- Aucun binaire ni donnée propriétaire versionné.
