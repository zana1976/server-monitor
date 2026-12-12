plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.example.zanaservermonitor"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.example.zanaservermonitor"
        minSdk = 24
        targetSdk = 37
        versionCode = 6
        versionName = "4.2"

        testInstrumentationRunner =
            "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        // Aus Android Studio installierte Version = eigene App „… (Test)“.
        // Sie kollidiert so nicht mit der signierten Release-APK auf dem Handy.
        debug {
            applicationIdSuffix = ".test"
            versionNameSuffix = "-test"
        }
        release {
            isMinifyEnabled = false

            proguardFiles(
                getDefaultProguardFile(
                    "proguard-android-optimize.txt"
                ),
                "proguard-rules.pro"
            )
        }
    }

    lint {
        // Release-Build nicht an Lint-Hinweisen scheitern lassen; CI baut zusätzlich Debug.
        checkReleaseBuilds = false
        abortOnError = false
    }

    compileOptions {
        sourceCompatibility =
            JavaVersion.VERSION_11

        targetCompatibility =
            JavaVersion.VERSION_11
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt"
            )
        }
    }
}

dependencies {

    implementation(
        libs.androidx.activity.ktx
    )

    implementation(
        libs.androidx.appcompat
    )

    implementation(
        libs.androidx.constraintlayout
    )

    implementation(
        libs.androidx.core.ktx
    )

    implementation(
        libs.material
    )

    implementation(
        "androidx.work:work-runtime-ktx:2.12.0"
    )

    /*
     * Server-Wiederherstellung Phase 2:
     * SSH-Verbindung mit Host-Key-Pruefung.
     */
    implementation(
        "com.hierynomus:sshj:0.41.2"
    )

    /*
     * Bouncy Castle wird bewusst direkt eingebunden.
     *
     * ServerRecoveryActivity verwendet:
     *
     * org.bouncycastle.jce.provider.BouncyCastleProvider
     *
     * Deshalb verlassen wir uns hier nicht nur auf
     * die transitive Abhaengigkeit von SSHJ.
     */
    implementation(
        "org.bouncycastle:bcprov-jdk18on:1.84"
    )

    implementation(
        "org.bouncycastle:bcpkix-jdk18on:1.84"
    )

    testImplementation(
        libs.junit
    )

    androidTestImplementation(
        libs.androidx.espresso.core
    )

    androidTestImplementation(
        libs.androidx.junit
    )
}