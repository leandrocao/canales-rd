plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// URL de la lista de canales remota.
// En GitHub Actions se calcula sola a partir del repositorio:
//   https://raw.githubusercontent.com/<usuario>/<repo>/<rama>/channels/channels.json
// Se puede forzar otra con:  gradle assembleRelease -PchannelsUrl=https://...
val ghRepo = System.getenv("GITHUB_REPOSITORY") ?: ""
val ghBranch = System.getenv("GITHUB_REF_NAME") ?: "main"
val channelsUrl: String = (project.findProperty("channelsUrl") as String?)
    ?: if (ghRepo.isNotEmpty()) "https://raw.githubusercontent.com/$ghRepo/$ghBranch/channels/channels.json" else ""

android {
    namespace = "com.leandro.canalesrd"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.leandro.canalesrd"
        minSdk = 21
        targetSdk = 34
        versionCode = 3
        versionName = "0.3.0"
        buildConfigField("String", "CHANNELS_URL", "\"$channelsUrl\"")
    }

    // Clave fija para que cada APK nuevo se instale encima del anterior
    // sin tener que desinstalar.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    sourceSets {
        getByName("main") {
            // channels/channels.json se empaqueta como copia local de respaldo
            assets.srcDirs("$rootDir/channels")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = true
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    val media3 = "1.4.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-ui:$media3")
}
