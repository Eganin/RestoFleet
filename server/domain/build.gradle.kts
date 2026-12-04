// Домен бэкенда (КМ2, план 2.1): сущности, порты, use cases. Чистый JVM-модуль без фреймворков —
// зависит только от shared:kernel, shared:shadow, shared:probes и корутин (правило Konsist).
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kover)
    alias(libs.plugins.detekt)
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
}

dependencies {
    api(projects.shared.kernel)
    api(projects.shared.shadow)
    api(projects.shared.probes)
    api(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit4)
    testImplementation(libs.truth)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    // Общая фикстура валидации ресторана (реш. 620, 636): разбор JsonElement без плагина сериализации
    testImplementation(libs.kotlinx.serialization.json)
}

tasks.withType<Test>().configureEach {
    val fixtures = rootProject.layout.projectDirectory.dir("docs/protocol/fixtures")
    inputs.dir(fixtures).withPropertyName("protocolFixtures")
    systemProperty("fixturesDir", fixtures.asFile.absolutePath)
}

kover {
    currentProject {
        // Вариант для агрегированного CI-гейта (корневой build.gradle.kts)
        createVariant("ci") { add("jvm") }
    }
    reports {
        verify {
            rule { minBound(90) }
        }
    }
}

detekt {
    buildUponDefaultConfig = true
}
