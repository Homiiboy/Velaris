plugins {
    id("com.android.application")
}

android {
    namespace = "com.novarion.velaristv"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.novarion.velaristv"
        minSdk = 26
        targetSdk = 34
        versionCode = 35
        versionName = "6.2.6"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    sourceSets {
        // Share the central brand.json directly with the Expo application.
        getByName("main") {
            assets.srcDir(file("../../../packages/velaris-design"))
        }
    }

    // Fester Schlüssel aus der Umgebung (CI-Secrets). Ohne ihn gilt der lokale Debug-Schlüssel.
    val velarisKeystore = System.getenv("VELARIS_TV_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
    if (velarisKeystore != null) {
        signingConfigs {
            create("velaris") {
                storeFile = file(velarisKeystore)
                storeType = "PKCS12"
                storePassword = System.getenv("VELARIS_TV_KEYSTORE_PASSWORD")
                keyAlias = "velaris-tv"
                keyPassword = System.getenv("VELARIS_TV_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        if (velarisKeystore != null) {
            configureEach { signingConfig = signingConfigs.getByName("velaris") }
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.media3:media3-database:1.8.0")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.8.0")
    implementation("androidx.media3:media3-ui:1.8.0")
}
