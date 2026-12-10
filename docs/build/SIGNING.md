# Signature permanente et identité Android

Ce document décrit la clé de signature **permanente** du projet et la migration vers
l'identité Android officielle `com.raylegends.beta`.

> **Aucune clé permanente n'a été générée par l'assistant.** La procédure ci-dessous est
> à exécuter par le propriétaire du projet, après validation, puis le keystore doit être
> sauvegardé hors du dépôt **avant** toute configuration GitHub.

## 1. Principes

- Un seul keystore permanent signe tous les APK release destinés à être conservés.
- Le keystore, ses mots de passe et sa version Base64 ne sont **jamais** commités, poussés
  ni affichés dans les logs.
- La CI ne génère jamais de clé : elle décode le keystore fourni par les secrets, signe,
  vérifie la signature, puis supprime le fichier temporaire.
- En l'absence des secrets, le job release est **ignoré avec un avertissement** et la CI
  reste verte. Seul un APK debug explicitement temporaire est alors produit.
- Une clé debug ne doit jamais servir à un APK release conservé : Android refuserait les
  mises à jour signées avec une autre clé.

## 2. Générer la clé permanente (une seule fois)

Choisir un mot de passe long et unique, puis générer le keystore **hors du dépôt** :

```bash
mkdir -p ~/raylegends-signing
keytool -genkeypair -v \
  -keystore ~/raylegends-signing/raylegends-release.jks \
  -storetype PKCS12 \
  -alias raylegends \
  -keyalg RSA \
  -keysize 4096 \
  -validity 10000 \
  -dname "CN=RaymanLegendsAndroid Beta, OU=Independent, O=RaymanLegendsAndroid, L=Unknown, ST=Unknown, C=FR"
```

- `-validity 10000` couvre environ 27 ans. Une échéance trop courte rendrait l'application
  non installable après expiration.
- L'alias `raylegends` est un exemple : il doit rester **stable** et correspondre au secret
  `ANDROID_KEY_ALIAS`.
- Ne pas utiliser `-storepass`/`-keypass` en ligne de commande sur un poste partagé : les
  mots de passe apparaîtraient dans l'historique du shell.

Contrôler immédiatement le keystore et noter l'empreinte SHA-256 :

```bash
keytool -list -v \
  -keystore ~/raylegends-signing/raylegends-release.jks \
  -alias raylegends
```

La sortie contient une ligne `SHA256:` (empreinte avec séparateurs `:`). C'est la valeur
attendue pour la variable de dépôt `ANDROID_CERT_SHA256` (les séparateurs et la casse sont
normalisés par la CI).

## 3. Sauvegarder le keystore

Avant toute configuration GitHub :

1. conserver **au moins deux copies hors ligne** du fichier `.jks` (support chiffré ou
   coffre-fort) ;
2. conserver le mot de passe du keystore et celui de la clé dans un gestionnaire de mots
   de passe, **séparément** du fichier ;
3. vérifier qu'une copie est restaurable :
   ```bash
   keytool -list -keystore /chemin/vers/copie/raylegends-release.jks -alias raylegends
   ```
4. ne jamais placer le keystore dans le dépôt, dans un cloud non chiffré ou dans un
   artefact CI.

**La perte du keystore et de ses mots de passe est définitive** : il devient impossible de
mettre à jour l'application installée (voir §8).

## 4. Encoder le keystore en Base64

Depuis un poste de confiance, en dehors du dépôt :

```bash
base64 < ~/raylegends-signing/raylegends-release.jks | tr -d '\n' \
  > ~/raylegends-signing/raylegends-release.jks.b64
```

Vérifier l'aller-retour avant de configurer GitHub :

```bash
base64 -d < ~/raylegends-signing/raylegends-release.jks.b64 \
  | cmp - ~/raylegends-signing/raylegends-release.jks \
  && echo "Base64 identique au keystore"
```

Le fichier `.b64` contient la clé privée encodée : il doit être protégé comme le `.jks`,
puis supprimé après l'ajout du secret.

## 5. Configurer les secrets et la variable GitHub

Les quatre secrets attendus par le workflow sont :

| Secret | Contenu |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | keystore encodé en Base64 (une seule ligne, sans espaces) |
| `ANDROID_KEYSTORE_PASSWORD` | mot de passe du keystore |
| `ANDROID_KEY_ALIAS` | alias de la clé, par exemple `raylegends` |
| `ANDROID_KEY_PASSWORD` | mot de passe de la clé |

Avec GitHub CLI (le mot de passe est lu sans écho et n'apparaît pas dans l'historique) :

```bash
gh secret set ANDROID_KEYSTORE_BASE64 < ~/raylegends-signing/raylegends-release.jks.b64
gh secret set ANDROID_KEY_ALIAS --body raylegends

read -rsp 'Mot de passe du keystore : ' KS_PASS; echo
printf '%s' "$KS_PASS" | gh secret set ANDROID_KEYSTORE_PASSWORD
unset KS_PASS

read -rsp 'Mot de passe de la clé : ' KEY_PASS; echo
printf '%s' "$KEY_PASS" | gh secret set ANDROID_KEY_PASSWORD
unset KEY_PASS
```

Les mêmes valeurs peuvent être saisies dans **Settings → Secrets and variables → Actions**
du dépôt. Ne jamais utiliser `--body` avec un mot de passe en clair sur un poste partagé.

Variable facultative mais recommandée, qui fige l'empreinte du certificat attendu :

```bash
gh variable set ANDROID_CERT_SHA256 --body "<empreinte_sha256_sans_separateurs>"
```

Si elle est définie, la CI échoue dès que l'APK release n'est pas signé par ce certificat.
Si elle est absente, l'empreinte est seulement affichée dans les logs.

Contrôler les noms configurés (les valeurs ne sont jamais réaffichées) :

```bash
gh secret list
gh variable list
```

Supprimer ensuite le fichier Base64 local :

```bash
rm -f ~/raylegends-signing/raylegends-release.jks.b64
```

## 6. Comportement de la CI

Sur un push vers `main` ou un lancement manuel :

1. `release-status` vérifie la présence des quatre secrets ;
2. si un secret manque : avertissement explicite, job `build-release` ignoré, CI verte,
   seul l'artefact `rayman-legends-android-debug` (temporaire) est publié ;
3. si les quatre secrets sont présents :
   - décodage du keystore dans `$RUNNER_TEMP/release.keystore` (permissions `600`) ;
   - contrôle de l'alias avec `keytool -list` sans afficher les mots de passe ;
   - `./gradlew assembleRelease` ;
   - `apksigner verify --verbose --print-certs` ;
   - comparaison à `ANDROID_CERT_SHA256` si la variable est définie ;
   - publication de `rayman-legends-android-release` (APK + symboles uniquement) ;
   - suppression du keystore temporaire dans un step `if: always()`.

Les pull requests ne déclenchent pas le job release (les secrets ne sont pas exposés aux
forks). Aucun keystore ni mot de passe n'est inclus dans les artefacts.

## 7. Vérifier la continuité entre deux APK

Télécharger deux APK release successifs, puis comparer leurs certificats :

```bash
apksigner verify --print-certs app-release-1.apk \
  | sed -n 's/^Signer #1 certificate SHA-256 digest: //p'
apksigner verify --print-certs app-release-2.apk \
  | sed -n 's/^Signer #1 certificate SHA-256 digest: //p'
```

Les deux empreintes doivent être **identiques** et correspondre à celle du keystore :

```bash
keytool -list -v -keystore ~/raylegends-signing/raylegends-release.jks \
  -alias raylegends | sed -n 's/.*SHA256: //p'
```

`keytool` affiche des `:` ; `apksigner` n'en affiche pas. Comparer les chaînes après
suppression des séparateurs et passage en minuscules. Vérifier aussi l'identité :

```bash
aapt2 dump badging app-release.apk | grep '^package:'
```

La mise à jour d'une installation existante exige **le même `applicationId` et le même
certificat**. Un certificat différent provoque `INSTALL_FAILED_UPDATE_INCOMPATIBLE` ; il
faut alors désinstaller l'application, ce qui efface ses données.

## 8. Migration d'identité

L'ancien APK utilisait `io.github.xxunkownxx387.raylegends`. Le nouvel identifiant
officiel est `com.raylegends.beta`.

- Android considère ces deux identifiants comme **deux applications distinctes** : le
  nouvel APK ne met pas à jour l'ancien et ne reprend pas ses données.
- L'ancien APK peut rester installé en parallèle, mais son icône et son nom peuvent prêter
  à confusion. Pour repartir proprement :
  ```bash
  adb uninstall io.github.xxunkownxx387.raylegends
  adb install -r app/build/outputs/apk/release/app-release.apk
  ```
- La désinstallation efface les données locales de l'ancienne application. Aucune
  migration de données n'est fournie à ce stade.
- L'identité `com.raylegends.beta` ne doit plus changer : tout futur APK conservé doit
  garder ce `applicationId`, le même keystore et un `versionCode` strictement croissant.

La première release signée avec la clé permanente marque le début de la continuité de
signature. Les APK debug antérieurs (signés avec une clé debug) ne peuvent de toute façon
pas être mis à jour par une release.

## 9. Perte de clé, rotation et règles de sécurité

- **Perte de la clé ou des mots de passe** : plus aucune mise à jour de l'application
  installée n'est possible. Les seules issues sont une désinstallation/réinstallation avec
  une nouvelle clé (perte des données) ou un nouvel `applicationId`. Il n'existe pas de
  récupération côté Google pour une distribution hors Play Store.
- **Rotation** : changer de clé casse les mises à jour. Elle n'est acceptable que lors d'un
  changement d'identité explicite, jamais pour « nettoyer » une configuration.
- Ne jamais réutiliser une clé debug pour un APK release.
- Ne jamais afficher un mot de passe, un contenu Base64 ou un keystore dans les logs, les
  rapports de test ou les artefacts.
- `.gitignore` bloque déjà `*.jks`, `*.keystore`, `*.p12`, leurs variantes `.b64` et
  `local.properties`. `tests/test_repo_hygiene.py` vérifie qu'aucun keystore ni encodage
  Base64 n'est suivi par Git. `tests/test_identity.py` vérifie l'identité et l'absence de
  l'ancien package dans les fichiers actifs ; la documentation de migration ci-dessus est
  la seule exception.
