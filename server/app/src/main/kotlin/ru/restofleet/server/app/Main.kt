package ru.restofleet.server.app

import ru.restofleet.server.domain.provisioning.usecase.SyncBrokerAccounts
import ru.restofleet.server.domain.device.BrokerAccounts
import ru.restofleet.server.data.mqtt.HiveMqClient
import ru.restofleet.server.data.mqtt.DynSecBrokerAccounts
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.runBlocking
import org.koin.dsl.koinApplication
import ru.restofleet.server.app.config.AppConfig
import ru.restofleet.server.app.config.AppConfigLoader
import ru.restofleet.server.app.config.RuntimeConfig
import ru.restofleet.server.app.config.SecretFiles
import ru.restofleet.server.app.di.databaseModules
import ru.restofleet.server.app.seed.SeedFiles
import ru.restofleet.server.domain.access.Role
import ru.restofleet.server.domain.auth.usecase.DisableUser
import ru.restofleet.server.domain.auth.usecase.UpsertUser
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.app.seed.Seeder
import ru.restofleet.server.app.serve.serve
import ru.restofleet.server.data.db.Migrations
import ru.restofleet.shared.kernel.Outcome
import java.io.File
import javax.sql.DataSource
import kotlin.system.exitProcess

private val log = KotlinLogging.logger("ru.restofleet.server.app.Main")

/**
 * Процесс всегда завершается явно (ДМ18, реш. 765): у одноразовых команд (`dynsec-sync`) потоки клиента MQTT (Netty)
 * не демоны — без `exitProcess` контейнер висел после успешной сверки.
 */
fun main(args: Array<String>) {
    exitProcess(run(args.toList(), System.getenv()))
}

/** Точка входа без `exitProcess` (тестируется): код возврата процесса. */
fun run(args: List<String>, env: Map<String, String>): Int {
    val command = when (val parsed = Cli.parse(args)) {
        is Outcome.Success -> parsed.value
        is Outcome.Failure -> {
            System.err.println(parsed.error)
            return EXIT_USAGE
        }
    }
    val config = AppConfigLoader.load(env)
    return when (command) {
        Command.Serve -> {
            serve(config)
            0
        }
        Command.Migrate -> migrate(config)
        is Command.Seed -> seed(config, command)
        is Command.User -> user(config, command)
        is Command.DisableUser -> disableUser(config, command.login)
        Command.DynsecSync -> dynsecSync(config)
    }
}

/** `migrate`: Flyway `classpath:db/migration`, число применённых — в лог. */
fun migrate(config: AppConfig): Int = withDatabase(config) { koin ->
    val applied = Migrations.migrate(koin.get<DataSource>())
    log.info { "migrations applied: $applied" }
    0
}

/** `seed`: рестораны и пользователи из YAML через use cases (upsert по `code`), пароли — из каталога секретов. */
fun seed(config: AppConfig, command: Command.Seed): Int = withDatabase(config) { koin ->
    val restaurants = SeedFiles.restaurants(File(command.restaurants).readText())
    val users = SeedFiles.users(File(command.users).readText())
    val secretsDir = command.secretsDir ?: config.secretsDir
    val report = runBlocking {
        Seeder(koin.get(), koin.get()).run(restaurants, users) { SecretFiles.readNamed(secretsDir, it.passwordSecret) }
    }
    log.info { "seed: restaurants created ${report.created}, updated ${report.updated}; users ${report.users}" }
    report.errors.forEach { log.error { "seed: $it" } }
    if (report.ok) 0 else EXIT_SEED_FAILED
}

/** `user`: создать или обновить пользователя (VPS, реш. 601); пароль — из файла, в лог не пишется. */
fun user(config: AppConfig, command: Command.User): Int = withDatabase(config) { koin ->
    val role = Role.fromCode(command.role)
    if (role == null) {
        log.error { "user: unknown role ${command.role}" }
        return@withDatabase EXIT_USAGE
    }
    val password = SecretFiles.read(command.passwordFile)
    val result = runBlocking { koin.get<UpsertUser>()(command.login, password, role, command.restaurants) }
    when (result) {
        is Outcome.Success -> {
            log.info { "user: ${result.value.login} saved with role ${role.code}" }
            0
        }
        is Outcome.Failure -> {
            log.error { "user: ${result.error.code} ${(result.error as? ServerError.Validation)?.field.orEmpty()}" }
            EXIT_SEED_FAILED
        }
    }
}

/** `user-disable` (RV-2, реш. 767): блокировка, отзыв сессий, аудит. */
fun disableUser(config: AppConfig, login: String): Int = withDatabase(config) { koin ->
    when (val result = runBlocking { koin.get<DisableUser>()(login) }) {
        is Outcome.Success -> {
            log.info { "user-disable: $login disabled" }
            0
        }
        is Outcome.Failure -> {
            log.error { "user-disable: ${result.error.code}" }
            EXIT_SEED_FAILED
        }
    }
}

/**
 * `dynsec-sync` (реш. 650): отдельный клиент `<clientId>-sync` без сессии (не вытесняет работающий backend), сверка
 * и выход; ненулевой код — брокер отклонил часть операций (повторить).
 */
fun dynsecSync(config: AppConfig): Int {
    val runtime = RuntimeConfig.forBrokerSync(config)
    val app = koinApplication { modules(databaseModules(runtime)) }
    return try {
        runBlocking {
            val client = app.koin.get<HiveMqClient>()
            app.koin.get<BrokerAccounts>()
            client.connect()
            client.subscribe(listOf(DynSecBrokerAccounts.RESPONSE_TOPIC))
            val report = try {
                app.koin.get<SyncBrokerAccounts>()()
            } finally {
                client.disconnect()
            }
            log.info {
                "dynsec-sync: restaurants ${report.restaurants}, active ${report.active}, " +
                    "disabled ${report.disabled}, failures ${report.failures}"
            }
            if (report.failures == 0) 0 else EXIT_SEED_FAILED
        }
    } finally {
        app.close()
    }
}

private fun withDatabase(config: AppConfig, block: (org.koin.core.Koin) -> Int): Int {
    val app = koinApplication { modules(databaseModules(RuntimeConfig.forDatabaseOnly(config))) }
    return try {
        block(app.koin)
    } finally {
        app.close()
    }
}

private const val EXIT_USAGE = 2
private const val EXIT_SEED_FAILED = 1
