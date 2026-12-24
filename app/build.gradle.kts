plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.circuitlab"
    // 36: compose/activity 1.11 требуют в AAR-метаданных compileSdk ≥ 36.
    compileSdk = 36

    defaultConfig {
        applicationId = "com.circuitlab"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    // Jetpack Compose + Material 3.  Versions are the ones published in the
    // offline Maven mirror used by the verification sandbox; on a normal
    // machine the same coordinates resolve from google()/mavenCentral().
    implementation("androidx.compose.ui:ui:1.11.4")
    implementation("androidx.compose.foundation:foundation:1.11.4")
    implementation("androidx.compose.animation:animation:1.11.4")
    implementation("androidx.compose.runtime:runtime:1.11.4")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    testImplementation("junit:junit:4.13.2")

    // Pin transitive modules to the versions that are present in the offline
    // mirror so dependency conflict resolution never selects an unavailable one.
    constraints {
        implementation("androidx.annotation:annotation:1.9.1")
        implementation("androidx.dynamicanimation:dynamicanimation:1.1.0")
        implementation("androidx.collection:collection:1.5.0")
        implementation("androidx.compose.foundation:foundation-layout:1.11.4")
        implementation("androidx.compose.material:material-ripple:1.11.4")
        implementation("androidx.compose.runtime:runtime-saveable:1.11.4")
        implementation("androidx.compose.ui:ui-geometry:1.11.4")
        implementation("androidx.concurrent:concurrent-futures:1.1.0")
        implementation("androidx.lifecycle:lifecycle-common:2.9.4")
        implementation("androidx.lifecycle:lifecycle-runtime:2.9.4")
        implementation("androidx.lifecycle:lifecycle-viewmodel:2.9.4")
        implementation("androidx.lifecycle:lifecycle-viewmodel-savedstate:2.9.4")
        implementation("androidx.savedstate:savedstate:1.3.2")
        implementation("androidx.savedstate:savedstate-compose:1.3.2")
        implementation("org.jetbrains.kotlin:kotlin-stdlib:2.3.21")
        implementation("org.jetbrains.kotlin:kotlin-stdlib-common:2.3.21")
        implementation("org.jetbrains.kotlinx:atomicfu:0.22.0")
        implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
        implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
        implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.9.0")
    }
}
