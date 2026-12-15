plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "pt.lffleal.garagemlivre"
    compileSdk = 35

    defaultConfig {
        applicationId = "pt.lffleal.garagemlivre"
        minSdk = 26
        targetSdk = 35
        versionCode = 27
        versionName = "1.11.0"
    }

    signingConfigs {
        // A chave de assinatura nunca está no repositório: o GitHub Actions escreve-a a partir dos
        // Secrets (KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD) e passa o caminho em
        // KEYSTORE_PATH. Sempre a mesma chave, por isso cada versão instala por cima da anterior.
        create("garagem") {
            val storePath = providers.environmentVariable("KEYSTORE_PATH").orNull
            if (storePath != null) {
                storeFile = file(storePath)
                storePassword = providers.environmentVariable("KEYSTORE_PASSWORD").orNull
                keyAlias = providers.environmentVariable("KEY_ALIAS").orNull
                keyPassword = providers.environmentVariable("KEY_PASSWORD").orNull
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (providers.environmentVariable("KEYSTORE_PATH").orNull != null) {
                signingConfig = signingConfigs.getByName("garagem")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    lint {
        // Erros do lint param a compilação (os avisos não). Corre no GitHub antes de cada versão.
        abortOnError = true
        checkReleaseBuilds = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation(platform("androidx.compose:compose-bom:2024.11.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // Leitura de texto dos prints pelo serviço do próprio Android (Google Play Services).
    // Não mete o motor de OCR dentro da APK (o modelo incluído fazia o Play Protect bloquear a app).
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")

    // Testes automáticos (correm no computador, sem telemóvel): ./gradlew testDebugUnitTest
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
