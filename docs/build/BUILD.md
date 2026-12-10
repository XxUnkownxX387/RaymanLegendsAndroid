# Build et validation

## 1. Prérequis (hôte x86-64 standard)

| Outil | Version |
|---|---|
| JDK | 17 |
| Android SDK | plateforme 36, build-tools 35.0.0 |
| NDK | `30.0.16248370` (r30) |
| CMake | `3.30.4` (paquet SDK) |
| Ninja | fourni avec CMake du SDK (≥ 1.10 recommandé) |
| Python | 3.10+ (pour `rlinspect` et les tests) |

Le wrapper Gradle 8.14.3 est versionné ; aucun Gradle système n'est nécessaire.

## 2. Construction de l'APK

```bash
./gradlew assembleDebug
```

Sortie :

```text
app/build/outputs/apk/debug/app-debug.apk
```

Le build ne télécharge ni ne lit aucune donnée de jeu. L'APK contient uniquement :

- le bytecode de l'activité Kotlin ;
- `lib/arm64-v8a/librl_runtime.so` ;
- `lib/arm64-v8a/libc++_shared.so` (STL du NDK) ;
- les ressources de l'application (nom, manifeste).

### 2.1 Release signé

Le build release exige le keystore permanent et quatre variables d'environnement :

```bash
export ANDROID_KEYSTORE_FILE=/chemin/hors/depot/raylegends-release.jks
export ANDROID_KEYSTORE_PASSWORD='…'
export ANDROID_KEY_ALIAS='raylegends'
export ANDROID_KEY_PASSWORD='…'
./gradlew assembleRelease
```

Sans ces variables, l'APK release n'est **pas signé** : aucune clé debug n'est utilisée
comme repli. Tant que les secrets GitHub ne sont pas configurés, la CI ignore le job
release et ne produit qu'un APK debug explicitement temporaire. Procédure complète,
sauvegarde et vérification de continuité : [`SIGNING.md`](SIGNING.md).

Vérifications statiques utiles :

```bash
# ABI, package, activité, minSdk/targetSdk
aapt2 dump badging app/build/outputs/apk/debug/app-debug.apk

# Signature debug (APK temporaire)
apksigner verify --print-certs app/build/outputs/apk/debug/app-debug.apk

# Signature release permanente
apksigner verify --verbose --print-certs app/build/outputs/apk/release/app-release.apk

# Dépendances natives (extraire d'abord lib/)
unzip -o app/build/outputs/apk/debug/app-debug.apk 'lib/*' -d /tmp/rl-apk
llvm-readelf -d /tmp/rl-apk/lib/arm64-v8a/librl_runtime.so
```

## 3. Tests

```bash
python3 -m unittest discover -s tests -v
```

Les tests utilisent **uniquement des fixtures synthétiques** (en-têtes NSO0/NPDM
fabriqués, fichiers factices). Ils vérifient aussi qu'aucun fichier de jeu n'est suivi
par Git.

## 4. Test sur appareil (à exécuter par l'utilisateur)

Le test d'affichage dépend de l'appareil et **n'a pas été exécuté dans la session de
développement** (celle-ci tourne dans un bac à sable sans droit d'installation). Il doit
être fait sur le Xiaomi 15T ou tout appareil ARM64 Vulkan 1.1+ :

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.raylegends.beta/.MainActivity
sleep 2
adb exec-out screencap -p > screen.png
adb logcat -d -s RLPort
adb shell am force-stop com.raylegends.beta
```

Pour tester un APK release signé, remplacer `app-debug.apk` par
`app/build/outputs/apk/release/app-release.apk`.

Résultat attendu :

- l'écran affiche une **couleur unie orange `#FF7A1A`** ;
- `logcat` contient `RLPort` avec le GPU détecté, `Vulkan ready: <largeur>x<hauteur>`
  et `swapchain: ...` ;
- aucun crash dans `logcat` (`FATAL EXCEPTION`).

Si l'installation est refusée par le système (MIUI/HyperOS), autoriser l'installation
depuis l'explorateur de fichiers ou via les options développeur, puis relancer.

## 5. Hôte aarch64 (cas particulier de la session de développement)

Les paquets officiels du SDK Android et du NDK ne contiennent que des binaires
**x86-64** pour l'hôte (CMake, Ninja, clang, aapt2). Sur un hôte Linux **aarch64**
(comme la session utilisée pour valider ce dépôt, qui s'exécute sur l'appareil), ces
binaires ne peuvent pas s'exécuter. Pour la validation locale, des **shims hors dépôt**
ont été utilisés :

- clang 19 de l'hôte + sysroot du NDK r30 pour la compilation croisée ARM64 ;
- CMake/Ninja natifs de l'hôte à la place de ceux du SDK ;
- `aapt2` natif aarch64 installé hors dépôt, référencé par
  `android.aapt2FromMavenOverride` dans le fichier utilisateur
  (`~/.gradle/gradle.properties`), pas dans le dépôt.

Ces shims ne sont **pas** versionnés et ne font pas partie du build reproductible. La CI
et un poste x86-64 standard utilisent le NDK/CMake officiels, sans shim. Cette section
documente uniquement pourquoi la validation locale a pu être faite sur l'appareil.

## 6. Symboles natifs

AGP produit une version non strippée de la bibliothèque avant empaquetage :

```text
app/build/intermediates/merged_native_libs/debug/mergeDebugNativeLibs/out/lib/arm64-v8a/librl_runtime.so
```

La CI publie ce fichier comme artefact « symboles » à côté de l'APK. Aucun symbole n'est
ajouté au dépôt.

## 7. Nettoyage

```bash
./gradlew clean
```

Les sorties (`app/build/`, `.gradle/`, `.cxx/`, `local.properties`) sont ignorées par
Git. Ne jamais committer un APK, un `.so` ou un rapport d'inspection contenant des
données du jeu : `rlinspect` n'écrit que des métadonnées, mais ces métadonnées doivent
rester locales.
