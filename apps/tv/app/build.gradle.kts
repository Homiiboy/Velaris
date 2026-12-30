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
        versionCode = 26
        versionName = "5.1.0-alpha.4"
    }

    sourceSets {
        // Share the central brand.json directly with the Expo application.
        getByName("main") {
            assets.srcDir(file("../../../packages/velaris-design"))
        }
    }

    buildTypes {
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
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.media3:media3-database:1.8.0")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.8.0")
    implementation("androidx.media3:media3-ui:1.8.0")
}
