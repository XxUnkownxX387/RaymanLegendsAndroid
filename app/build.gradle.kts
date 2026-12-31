import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Signature release permanente, alimentée par des variables d'environnement.
// La configuration n'est créée que si le keystore et les trois valeurs sont
// présents : aucune clé debug n'est utilisée comme repli silencieux.
val releaseKeystore = System.getenv("ANDROID_KEYSTORE_FILE")
    ?.takeIf { it.isNotBlank() }
    ?.let { file(it) }
val releaseKeystorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
val releaseKeyAlias = System.getenv("ANDROID_KEY_ALIAS")
val releaseKeyPassword = System.getenv("ANDROID_KEY_PASSWORD")
val hasReleaseSigning = releaseKeystore?.isFile == true &&
    !releaseKeystorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

// Bibliothèques précompilées de SDL / adrenotools (android/deps/out).
val deps = rootProject.file("android/deps/out")

// Le SMAA shader (third_party/smaa/SMAA.hlsl) devient smaa_hlsl.inc, généré pour
// la compilation du runtime (runtime/nvm/smaa_data.c, shaders.c).
val smaaGenDir = layout.buildDirectory.dir("generated/smaa")

// Outils de génération embarqués dans l'APK : bibliothèques natives (libzig, libpymain,
// libpython, capstone, unicorn, lz4) et assets/gen (Python, zig, générateur).
val genDir = layout.buildDirectory.dir("generated/raylegends")

val prepareGen by tasks.registering {
    val gen = rootProject.file("android/deps/out/gen")
    val depsLib = rootProject.file("android/deps/out/lib")
    val sources = listOf(
        "tools/gen.py", "tools/lifter.py", "tools/analyze.py", "tools/nso.py",
        "tools/passes.py", "tools/patches.py", "tools/simd_c.py",
        "tools/gamelib_entry.c", "runtime/cpu.h", "runtime/simd.h",
        "runtime/simd_fp.h", "runtime/gamelib.h", "runtime/hle/hle_symbols.txt",
    ).map { rootProject.file(it) }
    inputs.property("genPresent", gen.resolve("zig/libzig.so").isFile)
    inputs.files(project.fileTree(depsLib) { include("*.so") })
    if (gen.isDirectory) inputs.dir(gen)
    inputs.files(sources)
    outputs.dir(genDir)
    doLast {
        val out = genDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        // AGP attend la structure <srcDir>/<abi>/*.so : toutes les bibliothèques (deps + gen)
        // sont rassemblées dans ce seul dossier source, sans doublon.
        val jni = out.resolve("jniLibs/arm64-v8a")
        jni.mkdirs()
        val seen = HashMap<String, String>()
        fun stageLib(f: File, origin: String) {
            if (!f.isFile) throw GradleException("Bibliothèque absente : ${f.path} ($origin)")
            val previous = seen.put(f.name, origin)
            if (previous != null) throw GradleException("Bibliothèque dupliquée ${f.name} : $previous et $origin")
            f.copyTo(File(jni, f.name), overwrite = true)
        }
        // Bibliothèques précompilées de SDL / shaderc (android/deps/out/lib).
        val depLibs = depsLib.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".so") }
            ?.sortedBy { it.name }
            .orEmpty()
        if (depLibs.isEmpty()) {
            throw GradleException("Bibliothèques de deps absentes : ${depsLib.path} (lancer android/deps/build_deps.sh)")
        }
        for (f in depLibs) stageLib(f, "deps")
        // Sans android/deps/out/gen (build local sans build_gen_deps.sh), l'APK reste
        // constructible mais sans les outils de génération ; la CI vérifie leur présence.
        if (!gen.resolve("zig/libzig.so").isFile) return@doLast
        val genLibs = (
            listOf(
                gen.resolve("zig/libzig.so"),
                gen.resolve("python/libpymain.so"),
                gen.resolve("python/libpython3.14.so"),
            ) + (gen.resolve("lib").listFiles()?.filter { it.isFile && it.name.endsWith(".so") } ?: emptyList())
            ).sortedBy { it.name }
        for (f in genLibs) stageLib(f, "gen")
        val a = out.resolve("assets/gen")
        a.mkdirs()
        gen.resolve("python/lib").copyRecursively(a.resolve("python/lib"), overwrite = true)
        gen.resolve("site").copyRecursively(a.resolve("site"), overwrite = true)
        gen.resolve("zig/lib").copyRecursively(a.resolve("zig/lib"), overwrite = true)
        for (n in listOf("gen.py", "lifter.py", "analyze.py", "nso.py", "passes.py", "patches.py", "simd_c.py"))
            rootProject.file("tools/$n").copyTo(a.resolve("tools/$n"), overwrite = true)
        for (n in listOf("cpu.h", "simd.h", "simd_fp.h", "gamelib.h"))
            rootProject.file("runtime/$n").copyTo(a.resolve("gamelib-src/$n"), overwrite = true)
        rootProject.file("tools/gamelib_entry.c").copyTo(a.resolve("gamelib-src/gamelib_entry.c"), overwrite = true)
        rootProject.file("runtime/hle/hle_symbols.txt").copyTo(a.resolve("gamelib-src/hle_symbols.txt"), overwrite = true)
        // Aucune liste hot_functions_* n'est embarquée : tout le code est compilé à -O1.
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        for (f in a.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(a).invariantSeparatorsPath }) {
            digest.update(f.relativeTo(a).invariantSeparatorsPath.toByteArray(Charsets.UTF_8))
            digest.update(0.toByte())
            digest.update(f.length().toString().toByteArray(Charsets.US_ASCII))
            digest.update(0.toByte())
            f.inputStream().use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
        }
        out.resolve("assets/gen.id").writeText(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) })
    }
}

val generateSmaaInc by tasks.registering {
    val smaa = rootProject.file("third_party/smaa/SMAA.hlsl")
    val out = smaaGenDir.get().asFile.resolve("inc/smaa_hlsl.inc")
    inputs.file(smaa)
    outputs.file(out)
    doLast {
        // CR dropped, non-ASCII bytes as '?', backslashes and quotes escaped, every line a "...\n" literal
        val bytes = smaa.readBytes().filter { it != '\r'.code.toByte() }.map { if (it < 0) '?'.code.toByte() else it }
        val lines = String(bytes.toByteArray(), Charsets.US_ASCII).split('\n').let { if (it.last().isEmpty()) it.dropLast(1) else it }
        val inc = lines.joinToString("") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\\n\"\n" }
        out.parentFile.mkdirs()
        out.writeText(inc)
    }
}
tasks.matching {
    it.name.startsWith("configureCMake") || it.name.startsWith("buildCMake") ||
        (it.name.startsWith("merge") && (it.name.contains("JniLibFolders") || it.name.contains("NativeLibs")))
}.configureEach {
    dependsOn(generateSmaaInc)
    dependsOn(prepareGen)
}

android {
    namespace = "com.raylegends.beta"
    compileSdk = 36
    buildToolsVersion = "35.0.0"
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "com.raylegends.beta"
        // 28: le runtime natif utilise posix_spawn (runtime/platform/android.c), fourni par bionic
        // à partir de l'API 28.
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-m1"

        ndk {
            // Cible unique : ARM64 Android (Xiaomi 15T / Mali-G720).
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++20", "-Wall", "-Wextra")
                arguments += listOf("-DANDROID_STL=c++_shared",
                        "-DRLG1_GEN_DIR=${smaaGenDir.get().asFile.resolve("inc").absolutePath}")
            }
        }
    }

    sourceSets {
        getByName("main") {
            // Les sources Java de SDL (org.libsdl.app.*) vivent dans android/deps/out/java (racine du dépôt).
            java.srcDirs("src/main/java", rootProject.file("android/deps/out/java"))
            // Bibliothèques précompilées de deps et outils gen, rassemblés par prepareGen
            // dans jniLibs/arm64-v8a/*.so (structure ABI attendue par AGP).
            jniLibs.srcDirs(genDir.get().asFile.resolve("jniLibs"))
            assets.srcDirs("src/main/assets", genDir.get().asFile.resolve("assets"))
        }
    }

    // aapt omet par défaut les dossiers commençant par "_" : le Python embarqué en utilise
    // (zipfile/_path, ...), il faut donc conserver ces entrées.
    androidResources {
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~"
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.30.4"
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            // Si le debug porte le suffixe ".debug" : la release garde
            // l'applicationId "com.raylegends.beta".
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = false
        compose = true
    }

    packaging {
        jniLibs {
            // adrenotools charge ses hooks depuis nativeLibraryDir : packaging "legacy" (APK, pas split).
            useLegacyPackaging = true
            pickFirsts += listOf("**/libSDL3.so", "**/libshaderc_shared.so")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

tasks.named("preBuild") {
    dependsOn(prepareGen)
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
}
