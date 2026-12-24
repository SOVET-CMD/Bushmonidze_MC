// Root build script: declares the Android Gradle Plugin, the Kotlin plugin and
// the Compose compiler plugin on the buildscript classpath.  Plugin versions are
// kept in sync with each other (AGP 8.13.2 + Kotlin 2.3.21 + Compose compiler
// 2.3.21): the Compose compiler tracks the Kotlin version exactly.
buildscript {
    repositories {
        val offlineMaven = System.getenv("CIRCUITLAB_OFFLINE_MAVEN")
        if (!offlineMaven.isNullOrBlank()) {
            maven { url = uri(offlineMaven) }
        } else {
            google()
            mavenCentral()
        }
    }
    dependencies {
        classpath("com.android.tools.build:gradle:8.13.2")
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.3.21")
        classpath("org.jetbrains.kotlin:compose-compiler-gradle-plugin:2.3.21")
    }
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}
