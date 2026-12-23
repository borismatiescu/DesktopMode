// Puntatore col giroscopio ("air mouse") condiviso fra l'orologio (:wear) e il telefono (:app):
// un solo codice per puntamento e click ruotando, così una correzione vale per entrambi.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "it.brm4t.desktopmode.gyro"
    compileSdk {
        version = release(36)
    }

    defaultConfig {
        minSdk = 29
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    testImplementation(libs.junit)
}
