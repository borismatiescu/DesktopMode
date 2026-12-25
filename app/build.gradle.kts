import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Numero di build = 100 + numero di commit, uguale su GitHub Actions (checkout con fetch-depth 0)
// e in locale: le APK di GitHub e quelle compilate qui si installano una sopra l'altra.
// (100 di partenza: le vecchie build di GitHub usavano il numero del run, fino a 29. +6: sei
// commit di prova di Android Auto riuniti in uno, già installati fino alla 176; il numero non deve scendere.)
val gitCommitCount: Int = runCatching {
    providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }
        .standardOutput.asText.get().trim().toInt()
}.getOrDefault(0)
val gitShortSha: String = runCatching {
    providers.exec { commandLine("git", "rev-parse", "--short=7", "HEAD") }
        .standardOutput.asText.get().trim()
}.getOrDefault("?")
val buildNumber = 106 + gitCommitCount
val ciBuildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()

android {
    namespace = "it.brm4t.desktopmode"
    compileSdk {
        // GeckoView 162 richiede le API Android 37.2 per la compilazione.
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "it.brm4t.desktopmode"
        minSdk = 29
        targetSdk = 37
        versionCode = buildNumber
        versionName = "1.0.$buildNumber ($gitShortSha${if (ciBuildNumber == null) " locale" else ""})"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // GeckoView include il motore per ogni architettura (~80 MB l'una): teniamo solo arm64.
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    // Firma dell'app: chiave in /keystore (fuori dalla cartella app). Usata anche per il debug,
    // così debug e release si installano l'una sopra l'altra senza disinstallare.
    val keystoreDir = rootProject.file("keystore")
    val keystoreProps = Properties()
    File(keystoreDir, "keystore.properties").takeIf { it.exists() }?.inputStream()?.use { keystoreProps.load(it) }
    val fdcSigning = if (keystoreProps.isEmpty) null else signingConfigs.create("fdc") {
        storeFile = File(keystoreDir, keystoreProps.getProperty("storeFile"))
        storePassword = keystoreProps.getProperty("storePassword")
        keyAlias = keystoreProps.getProperty("keyAlias")
        keyPassword = keystoreProps.getProperty("keyPassword")
    }

    buildTypes {
        debug {
            fdcSigning?.let { signingConfig = it }
        }
        release {
            fdcSigning?.let { signingConfig = it }
            // Ottimizzazione R8 su tutta l'app. (Limitarla ad alcuni pacchetti con packageScope
            // spostava classi fuori da kotlin.collections rompendo l'accesso: crash all'avvio.)
            optimization {
                enable = true
            }
            // Regole nostre per le librerie che non ne portano (LiteRT-LM dell'Assistente).
            proguardFiles("proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        // Interfaccia del servizio Shizuku (codice eseguito con i permessi della shell).
        aidl = true
    }
}

/**
 * Esempi di mini-app e istruzioni per l'AI dentro l'APK, per l'app interna "Mini-app":
 * - `esempi/` = copia dei file di `miniapp-esempi/` (gli stessi che si scaricano da GitHub);
 * - `ai/<nome>.md` = le sezioni del README tra `<!-- ai:<nome> -->` e `<!-- /ai:<nome> -->`.
 * Così esempi e istruzioni restano scritti in un posto solo.
 */
abstract class MiniAppAssetsTask : DefaultTask() {
    @get:InputDirectory abstract val examples: DirectoryProperty
    @get:InputFile abstract val readme: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val esempi = File(out, "esempi").apply { mkdirs() }
        examples.get().asFile.listFiles { f -> f.isFile && f.extension.equals("html", ignoreCase = true) }
            ?.forEach { it.copyTo(File(esempi, it.name), overwrite = true) }
        val ai = File(out, "ai").apply { mkdirs() }
        val text = readme.get().asFile.readText(Charsets.UTF_8)
        Regex("""<!-- ai:([a-z-]+) -->(.*?)<!-- /ai:\1 -->""", RegexOption.DOT_MATCHES_ALL).findAll(text).forEach { m ->
            File(ai, m.groupValues[1] + ".md").writeText(m.groupValues[2].trim() + "\n", Charsets.UTF_8)
        }
    }
}

val miniAppAssets = tasks.register<MiniAppAssetsTask>("miniAppAssets") {
    examples.set(rootProject.layout.projectDirectory.dir("miniapp-esempi"))
    readme.set(rootProject.layout.projectDirectory.file("README.md"))
    outputDir.set(layout.buildDirectory.dir("generated/miniapp-assets"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(miniAppAssets, MiniAppAssetsTask::outputDir)
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    // FireBrowser: motore di Firefox (GeckoView), con supporto alle estensioni (uBlock Origin)
    implementation(libs.geckoview)
    // Shizuku (opzionale): funzioni avanzate con i permessi della shell adb
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    // Data Layer: riceve i comandi del touchpad dall'orologio Wear OS
    implementation(libs.play.services.wearable)
    // Telefono come puntatore col giroscopio: stesso codice dell'orologio
    implementation(project(":gyro"))
    // La libreria Wear porta con sé un Fragment vecchio (1.1): il lint di release lo segnala come
    // errore fatale su registerForActivityResult. Lo alziamo noi.
    implementation(libs.androidx.fragment)
    // Codice QR dell'indirizzo per la condivisione nel browser (solo la parte che genera il codice)
    implementation(libs.zxing.core)
    // Effetto vetro: sfocatura reale di ciò che sta sotto taskbar e menu (RenderEffect, Android 12+)
    implementation(libs.haze.blur)
    // Assistente: modello di linguaggio sul telefono (Gemma), su GPU o CPU. Il modello (~2,5 GB)
    // si scarica dall'app, non sta nell'APK; la libreria aggiunge ~23 MB di codice nativo arm64.
    implementation(libs.litertlm.android)
    testImplementation(libs.junit)
    // Nei test sul PC (JVM) org.json di Android è solo uno scheletro vuoto: serve quello vero.
    testImplementation(libs.org.json)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}