import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kover)
    alias(libs.plugins.detekt)
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())

    android {
        namespace = "ru.restofleet.console.core.ui"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.fromTarget(libs.versions.jvmTarget.get())) }
    }
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.fromTarget(libs.versions.jvmTarget.get())) }
    }

    sourceSets {
        commonMain.dependencies {
            api(projects.console.core.designsystem)
            api(projects.console.core.common)
            api(libs.kotlinx.coroutines.core)
            implementation(libs.compose.mp.material3)
        }
        jvmMain.dependencies {
            implementation(libs.zxing.core)
        }
        androidMain.dependencies {
            implementation(libs.zxing.core)
        }
        jvmTest.dependencies {
            // QR провижининга сверяется с разбором протокола (RV-13: протокол не экспортируется через core.common)
            implementation(projects.shared.protocol)
            implementation(libs.junit4)
            implementation(libs.truth)
            implementation(libs.compose.mp.ui.test)
            implementation(libs.compose.mp.desktop.macos.arm64)
        }
    }
}

kover {
    currentProject {
        createVariant("ci") { add("jvm") }
    }
    reports {
        filters {
            excludes {
                annotatedBy("androidx.compose.runtime.Composable", "androidx.compose.ui.tooling.preview.Preview")
                classes("*ComposableSingletons*")
            }
        }
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"), rootProject.file("console/config/detekt.yml"))
}

// В KMP анализ идёт по source set'ам; `detekt` собирает их все (CI вызывает именно его)
tasks.named("detekt") {
    dependsOn(tasks.matching { it.name.startsWith("detekt") && it.name.endsWith("SourceSet") && !it.name.startsWith("detektBaseline") })
}
