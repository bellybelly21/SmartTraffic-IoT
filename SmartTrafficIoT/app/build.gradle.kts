import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    id("com.google.gms.google-services")
}

// Carga el token desde local.properties (excluido en .gitignore - ISO/IEC 27400)
val localProps = Properties().apply {
    val propsFile = rootProject.file("local.properties")
    if (propsFile.exists()) {
        propsFile.inputStream().use { load(it) }
    }
}
val apiToken: String = localProps.getProperty("SMARTTRAFFIC_API_TOKEN") ?: "CONFIGURAR_EN_LOCAL_PROPERTIES"

android {
    namespace = "com.example.smarttraffic"
    // Compatible con SDK 35 estándar (si tu Android Studio solo tiene SDK 37, cambia 35 por 37 o instala Platform 35)
    compileSdk {
        version = release(35)
    }

    defaultConfig {
        applicationId = "com.example.smarttraffic"
        minSdk = 24
        targetSdk = 35
        versionCode = 2
        versionName = "2.0"

        buildConfigField("String", "API_TOKEN", "\"$apiToken\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)

    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")

    implementation(platform("com.google.firebase:firebase-bom:33.5.1"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")

    // Dependencias de pruebas unitarias e instrumentadas (Criterio 2.1.3.11)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
