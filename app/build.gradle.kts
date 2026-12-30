plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.daylens.ai"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.daylens.ai"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

// Workaround for Windows JVM @argfile Cp1252 encoding bug when the project lives under a
// non-ASCII directory (e.g. Cyrillic "Рабочий стол"): stage non-ASCII classpath entries to an
// ASCII temp folder for the forked JUnit worker JVM while keeping all Gradle outputs in app/build/.
tasks.withType<Test>().configureEach {
    if (System.getProperty("os.name").lowercase().contains("win") &&
        !projectDir.absolutePath.all { it.code < 128 }
    ) {
        val asciiStageRoot = File(System.getProperty("java.io.tmpdir"), "daylens_test_cp_${project.name}")
        workingDir = asciiStageRoot
        doFirst {
            asciiStageRoot.deleteRecursively()
            asciiStageRoot.mkdirs()
            var idx = 0
            val remapped = classpath.files.map { entry ->
                if (!entry.exists() || entry.absolutePath.all { it.code < 128 }) {
                    entry
                } else {
                    val target = File(asciiStageRoot, "cp_${idx++}_${entry.name}")
                    entry.copyRecursively(target, overwrite = true)
                    target
                }
            }
            classpath = files(remapped)
        }
    }
}

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.health.connect.client)
    implementation(libs.androidx.biometric)
    implementation(libs.play.services.auth)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
