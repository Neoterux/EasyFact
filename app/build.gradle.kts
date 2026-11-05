plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.room3)
    id("easyfact.app-gates")
}

android {
    namespace = "com.neoterux.easyfact"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.neoterux.easyfact"
        minSdk = 31
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "com.neoterux.easyfact.HiltTestRunner"
    }

    buildTypes {
        release {
            // Recorded answer (D-05): the optimization-scoping entry (packageScope) that the
            // project skeleton shipped is deliberately absent. Measured on the unmodified
            // skeleton, it left the app's own code and every library outside the listed packages
            // unshrunk and un-inlined (an unused probe class survived into the release dex and
            // mapping.txt listed no app class): release APK 3,776,803 bytes with it versus
            // 883,902 without, App Bundle 2,536,417 versus 737,208. The official guidance is not
            // to use it for apps that already run R8, so R8 full mode covers the whole app.
            // Measurements: 01-RESEARCH.md, Pitfall 1.
            // `enable = true` turns on both code minification and resource shrinking in AGP 9.3+;
            // easyfact.app-gates fails the build if either is ever off.
            optimization {
                enable = true
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        managedDevices {
            // The device matrix behind NFR-07 (D-22): the golden-byte test runs on API 31 (the minSdk),
            // API 34 and the latest the project targets, and must produce the JVM's bytes on each. It is
            // run with `./gradlew :app:verifyDeviceMatrix`, which is deliberately not attached to `check`
            // (see docs/build-invariants.md).
            //
            // Image source: `aosp` first, `google` as the recorded fallback. `aosp` is the plain
            // "default" arm64 image; `google` is the Google APIs image, larger and slower to provision.
            // Select it with `-Peasyfact.deviceImageSource=google` when an `aosp` image cannot be
            // provisioned on the host, and record the substitution; it applies to every device at once
            // so a run never mixes sources silently.
            //
            // The ATD ("automated test device") images are not an option for this matrix: they exist
            // only for API 30 and below for plain use, and no level here is served by them, so do not
            // "optimise" the matrix onto them.
            //
            // A host without hardware GPU acceleration (a CI runner) must pass
            // `-Pandroid.testoptions.manageddevices.emulator.gpu=swiftshader_indirect`; it is not set
            // here because it slows an accelerated host down.
            val imageSource = providers.gradleProperty("easyfact.deviceImageSource").getOrElse("aosp")
            require(imageSource == "aosp" || imageSource == "google") {
                "easyfact.deviceImageSource must be 'aosp' or 'google', not '$imageSource'"
            }
            val matrixApiLevels = listOf(31, 34, 37)
            localDevices {
                for (api in matrixApiLevels) {
                    create("api$api") {
                        device = "Pixel 6"
                        apiLevel = api
                        systemImageSource = imageSource
                    }
                }
            }
            groups {
                create("matrix") {
                    for (api in matrixApiLevels) targetDevices.add(localDevices["api$api"])
                }
            }
        }
    }
}

room3 {
    schemaDirectory("$projectDir/schemas")
}

// The bundled SQLite loader used by the host-JVM Room tests calls a restricted method; on JDK 25 that
// prints a warning that would become an error in a later JDK (research Pitfall 6).
tasks.withType<Test>().configureEach {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.room3.runtime)
    implementation(libs.androidx.sqlite.framework)
    implementation(libs.hilt.android)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.core.ktx)
    implementation(project(":core:invoicing"))
    ksp(libs.androidx.room3.compiler)
    ksp(libs.hilt.compiler)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.sqlite.bundled.jvm)
    testImplementation(project(":core:testing"))
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.hilt.android.testing)
    kspAndroidTest(libs.hilt.compiler)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
