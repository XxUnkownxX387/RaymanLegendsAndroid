# lifter/

Emplacement réservé au futur lifter **AArch64 → C** (analyse du binaire Switch,
découpage en fonctions, tables de sauts, génération de code).

## État

**Non commencé.** Aucun code de levage, aucun binaire de jeu et aucune sortie générée
ne sont présents à ce stade. La mission 1 ne fournit que le socle Android et l'outil
d'inspection en métadonnées.

## Règles prévues

- Le binaire d'entrée est fourni **localement** par l'utilisateur ; il n'est jamais
  versionné.
- Le code généré reste hors du dépôt (`generated/`, ignoré par Git).
- Les dépendances éventuelles (lifters, runtimes) devront être vérifiées et documentées
  dans `NOTICE.md` avant toute intégration.

Voir [`docs/architecture/OVERVIEW.md`](../docs/architecture/OVERVIEW.md) et
[`docs/plan/ROADMAP.md`](../docs/plan/ROADMAP.md).
