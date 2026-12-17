import com.android.build.gradle.internal.tasks.CompileArtProfileTask

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.android.lint)
}

kotlin {
    jvmToolchain(21)
    // Target declarations - add or remove as needed below. These define
    // which platforms this KMP module supports.
    // See: https://kotlinlang.org/docs/multiplatform-discover-project.html#targets
    android {
        namespace = "com.simohypers.limusic.common"
        compileSdk = 37
        minSdk = 26
        withHostTest {}
    }

    // The iOS side of the port. Everything in commonMain here is already platform-neutral except
    // Connectivity's lock, which moved to atomicfu so it compiles for Native too; the Android-only
    // files (watchConnectivity, DownloadFolder) stay in androidMain and are wired by the Android
    // entry point. The iOS entry point supplies its own connectivity watcher.
    iosArm64()
    (if (providers.gradleProperty("iosIntelSimulator").orNull == "true") iosX64() else iosSimulatorArm64()).apply {
        providers.gradleProperty("iosTestDeviceId").orNull?.let { testRuns["test"].deviceId = it }
    }

    // Source set declarations.
    // Declaring a target automatically creates a source set with the same name. By default, the
    // Kotlin Gradle Plugin creates additional source sets that depend on each other, since it is
    // common to share sources between related targets.
    // See: https://kotlinlang.org/docs/multiplatform-hierarchy.html
    sourceSets {
        commonMain {
            dependencies {
                implementation(libs.kotlin.stdlib)
                // Add KMP dependencies here
                implementation(libs.kermit.logging)
                // RollingFileLogWriter: the on-disk app log (see Logger.enableFileLogging).
                implementation(libs.kermit.io)
                api(libs.kotlinx.datetime)
                api(libs.uri)
                // Connectivity's StateFlow; already on every module's classpath through Ktor.
                api(libs.coroutines.core)
                // Connectivity's lock. `kotlin.synchronized` is JVM-only, and the JVM monitor it
                // compiles to is what Native needs here too; atomicfu's locks package gives both
                // without the compiler plugin (same choice as listenTogether's ServerClock).
                implementation(libs.atomicfu)
            }
        }

        commonTest {
            dependencies {
                implementation(libs.kotlin.test)
            }
        }

        androidMain {
            dependencies {
                // Add Android-specific dependencies here. Note that this source set depends on
                // commonMain by default and will correctly pull the Android artifacts of any KMP
                // dependencies declared in commonMain.
            }
        }

    }
}

tasks.withType<CompileArtProfileTask> {
    enabled = false
}