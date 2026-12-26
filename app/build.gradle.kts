import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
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
val deps = file("android/deps/out")

// Le SMAA shader (third_party/smaa/SMAA.hlsl) devient smaa_hlsl.inc, généré pour
// la compilation du runtime (runtime/nvm/smaa_data.c, shaders.c).
val smaaGenDir = layout.buildDirectory.dir("generated/smaa")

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
tasks.matching { it.name.startsWith("configureCMake") || it.name.startsWith("buildCMake") }.configureEach {
    dependsOn(generateSmaaInc)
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
            // Les bibliothèques précompilées de deps (libSDL3.so, libshaderc_shared.so, ...).
            jniLibs.srcDirs(deps.resolve("lib"))
            assets.srcDirs("src/main/assets")
        }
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
