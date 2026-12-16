import com.android.build.gradle.internal.tasks.CompileArtProfileTask

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.android.lint)
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }
    // Target declarations - add or remove as needed below. These define
    // which platforms this KMP module supports.
    // See: https://kotlinlang.org/docs/multiplatform-discover-project.html#targets
    android {
        namespace = "com.simohypers.limusic.ktorext"
        compileSdk = 37
        minSdk = 26
    }

    // iOS targets. The engine actual is Darwin (NSURLSession) rather than OkHttp; everything else
    // in this module is common code.
    iosArm64()
    if (providers.gradleProperty("iosIntelSimulator").orNull == "true") iosX64() else iosSimulatorArm64()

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
                api(libs.ktor.client.core)
                implementation(libs.ktor.client.encoding)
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
                implementation(libs.ktor.client.okhttp)
                // Only composeApp's own tint/updater clients ask for CIO, and they declare it
                // themselves; keeping it out of commonMain means the iOS targets never have to
                // resolve a JVM-oriented engine.
                api(libs.ktor.client.cio)
                implementation(libs.brotli.dec)
            }
        }

        iosMain {
            dependencies {
                // NSURLSession-backed engine, the Apple counterpart of OkHttp above.
                api(libs.ktor.client.darwin)
            }
        }

    }
}

tasks.withType<CompileArtProfileTask> {
    enabled = false
}