// Симулятор устройств (КМ4, план 4.1–4.2; арх. разд. 10): N виртуальных устройств в одном процессе (корутина на
// устройство, клиенты HiveMQ на общем event loop), профили kitchen/hall/assembly, режимы MQTT и REST-polling,
// сценарии YAML, результаты CSV, измеритель эксперимента «MQTT vs REST-polling». Пакеты domain/data/app внутри модуля
// (правила Konsist — как у отдельных модулей). Образ для compose (profile `experiment`) — Dockerfile поверх installDist.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kover)
    alias(libs.plugins.detekt)
    application
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
}

application {
    mainClass.set("ru.restofleet.server.simulator.app.MainKt")
    applicationName = "restofleet-simulator"
}

dependencies {
    implementation(projects.shared.kernel)
    implementation(projects.shared.protocol)
    implementation(projects.shared.shadow)
    implementation(projects.shared.probes)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.hivemq.mqtt.client)
    implementation(libs.okhttp)
    implementation(libs.kaml)
    implementation(libs.kotlin.logging)
    implementation(project.dependencies.platform(libs.koin.bom))
    implementation(libs.koin.core)
    runtimeOnly(libs.logback.classic)

    testImplementation(libs.junit4)
    testImplementation(libs.truth)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockk)
    testImplementation(libs.koin.test)
    testImplementation(libs.koin.test.junit4)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.testcontainers)
    testImplementation(libs.logback.classic)
}

kover {
    currentProject {
        createVariant("ci") { add("jvm") }
        // Домен симулятора — отдельный вариант (R-24, план 4.4): в Kover 0.9 фильтры задаются на уровне варианта
        createVariant("domain") { add("jvm") }
    }
    reports {
        verify {
            rule { minBound(80) }
        }
        variant("domain") {
            filters {
                includes { packages("ru.restofleet.server.simulator.domain") }
            }
            verify {
                rule("Домен симулятора: строки ≥ 90 %") { minBound(90) }
            }
        }
    }
}

// R-24: порог домена проверяется вместе с гейтом (`check` и `koverVerifyCi`)
tasks.named("check") { dependsOn("koverVerifyDomain") }
tasks.matching { it.name == "koverVerifyCi" }.configureEach { dependsOn("koverVerifyDomain") }

detekt {
    buildUponDefaultConfig = true
}

tasks.withType<Test>().configureEach {
    // Golden-фикстуры протокола: симулятор шлёт и разбирает те же сообщения, что агент (FR-SM-02)
    val fixtures = rootProject.layout.projectDirectory.dir("docs/protocol/fixtures")
    inputs.dir(fixtures).withPropertyName("protocolFixtures")
    systemProperty("fixturesDir", fixtures.asFile.absolutePath)
    // Сценарии эксперимента: разбор, имя = файл, окно ≥ 2 TTL кэша Basic (R-5)
    val scenarios = rootProject.layout.projectDirectory.dir("tools/experiments/scenarios")
    inputs.dir(scenarios).withPropertyName("experimentScenarios")
    systemProperty("scenariosDir", scenarios.asFile.absolutePath)
    // Сценарии нагрузки 10 000 (ДМ13.2): тот же строгий загрузчик
    val loadScenarios = rootProject.layout.projectDirectory.dir("tools/load/scenarios")
    inputs.dir(loadScenarios).withPropertyName("loadScenarios")
    systemProperty("loadScenariosDir", loadScenarios.asFile.absolutePath)
    val incidentScenarios = rootProject.layout.projectDirectory.dir("tools/incidents/scenarios")
    inputs.dir(incidentScenarios).withPropertyName("incidentScenarios")
    systemProperty("incidentScenariosDir", incidentScenarios.asFile.absolutePath)
}
