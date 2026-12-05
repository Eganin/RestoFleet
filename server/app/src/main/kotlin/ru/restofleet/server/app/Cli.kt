package ru.restofleet.server.app

import ru.restofleet.shared.kernel.Outcome

/** Команда CLI бэкенда (план 2.4). */
sealed interface Command {
    /** HTTP API + ingest + фоновые задачи (по умолчанию). Миграции не применяет — это отдельная команда `migrate`. */
    data object Serve : Command

    /** Миграции Flyway и выход (одноразовый сервис `migrate` в compose). */
    data object Migrate : Command

    /** Dev-seed стенда: рестораны (upsert по `code`) и пользователи через use cases. */
    data class Seed(val restaurants: String, val users: String, val secretsDir: String?) : Command

    /**
     * Пользователь VPS (реш. 601, 612): `user --login <l> --role <r> --password-file <f> [--restaurants <code,…>]`.
     * Пароль — только из файла.
     */
    /** Сверка DynSec с БД (реш. 650): роли ресторанов, роли активных устройств, отключение выведенных. */
    data object DynsecSync : Command

    data class User(
        val login: String,
        val role: String,
        val passwordFile: String,
        val restaurants: List<String>,
    ) : Command

    /** Блокировка пользователя (RV-2, реш. 767): `user-disable --login <l>`; снимает её повторный `user`. */
    data class DisableUser(val login: String) : Command
}

/**
 * Разбор аргументов: `serve` | `migrate` | `seed --restaurants <yaml> --users <yaml> [--secrets-dir <dir>]`. Пароли
 * аргументами не принимаются (реш. 252): у `seed` — только имя секрета в `users.yaml`.
 */
object Cli {
    const val USAGE = "usage: restofleet-backend [serve | migrate | " +
        "seed --restaurants <file> --users <file> [--secrets-dir <dir>] | " +
        "user --login <login> --role <admin|support|observer> --password-file <file> [--restaurants <code,...>] | " +
        "user-disable --login <login> | dynsec-sync]"

    private val SEED_OPTIONS = setOf("--restaurants", "--users", "--secrets-dir")
    private val USER_OPTIONS = setOf("--login", "--role", "--password-file", "--restaurants")

    fun parse(args: List<String>): Outcome<Command, String> = when (args.firstOrNull()) {
        null, "serve" -> if (args.size <= 1) Outcome.Success(Command.Serve) else Outcome.Failure(USAGE)
        "migrate" -> if (args.size == 1) Outcome.Success(Command.Migrate) else Outcome.Failure(USAGE)
        "seed" -> seed(args.drop(1))
        "user" -> user(args.drop(1))
        "dynsec-sync" -> if (args.size == 1) Outcome.Success(Command.DynsecSync) else Outcome.Failure(USAGE)
        "user-disable" -> options(args.drop(1), setOf("--login"))?.get("--login")
            ?.let { Outcome.Success(Command.DisableUser(it)) } ?: Outcome.Failure(USAGE)
        else -> Outcome.Failure(USAGE)
    }

    private fun user(args: List<String>): Outcome<Command, String> {
        val options = options(args, USER_OPTIONS) ?: return Outcome.Failure(USAGE)
        val login = options["--login"]
        val role = options["--role"]
        val file = options["--password-file"]
        val restaurants = options["--restaurants"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        return if (login != null && role != null && file != null) {
            Outcome.Success(Command.User(login, role, file, restaurants))
        } else {
            Outcome.Failure(USAGE)
        }
    }

    /** Пары `--ключ значение`; нечётное число, повтор или неизвестный ключ — `null`. */
    private fun options(args: List<String>, allowed: Set<String>): Map<String, String>? {
        val pairs = args.chunked(2).filter { it.size == 2 }.map { (key, value) -> key to value }
        val options = pairs.toMap()
        val wellFormed = pairs.size * 2 == args.size && options.size == pairs.size && allowed.containsAll(options.keys)
        return options.takeIf { wellFormed }
    }

    private fun seed(args: List<String>): Outcome<Command, String> {
        val pairs = args.chunked(2).filter { it.size == 2 }.map { (key, value) -> key to value }
        val options = pairs.toMap()
        // Нечётное число, повтор или неизвестный ключ — ошибка, а не молчаливый пропуск
        val wellFormed =
            pairs.size * 2 == args.size && options.size == pairs.size && SEED_OPTIONS.containsAll(options.keys)
        val restaurants = options["--restaurants"].takeIf { wellFormed }
        val users = options["--users"].takeIf { wellFormed }
        return if (restaurants != null && users != null) {
            Outcome.Success(Command.Seed(restaurants, users, options["--secrets-dir"]))
        } else {
            Outcome.Failure(USAGE)
        }
    }
}
