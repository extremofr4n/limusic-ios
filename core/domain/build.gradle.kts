import com.android.build.gradle.internal.tasks.CompileArtProfileTask

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.android.lint)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(21)
    android {
        namespace = "com.simohypers.limusic.domain"
        compileSdk = 37
        minSdk = 26
        withHostTest {}
    }

    // iOS targets. commonMain here is models, interfaces and Room annotations only: no Android
    // type, no Media3, no expect/actual. Room's runtime and paging-common both publish Apple
    // variants; KSP has nothing to generate until the database module (core/data) is converted.
    iosArm64()
    iosSimulatorArm64 {
        providers.gradleProperty("iosTestDeviceId").orNull?.let { testRuns["test"].deviceId = it }
    }

    sourceSets {
        commonMain {
            dependencies {
                implementation(libs.kotlin.stdlib)
                // Add KMP dependencies here
                implementation(libs.room.runtime)
                implementation(libs.kotlinx.serialization.json)
                implementation(projects.common)
                api(libs.androidx.paging.common)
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