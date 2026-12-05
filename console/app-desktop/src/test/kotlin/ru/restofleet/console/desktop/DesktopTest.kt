package ru.restofleet.console.desktop

import com.arkivanov.decompose.DecomposeSettings
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.resume
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import okhttp3.tls.HeldCertificate
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koin.dsl.koinApplication
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import ru.restofleet.console.core.testing.Fixtures
import ru.restofleet.console.core.common.UserPermissions
import ru.restofleet.console.feature.auth.domain.Logout
import ru.restofleet.console.root.di.consoleModules
import ru.restofleet.console.root.di.createRootComponent
import java.io.File
import java.security.cert.CertificateException

class DesktopTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun pem(cert: HeldCertificate, name: String): File =
        tmp.newFile(name).also { it.writeText(cert.certificatePem()) }

    @Test
    fun `stand CA is trusted and others are not`() {
        val stand = HeldCertificate.Builder().commonName("stand").certificateAuthority(0).build()
        val other = HeldCertificate.Builder().commonName("other").certificateAuthority(0).build()
        val trust = StandTrust.trustManager(pem(stand, "ca.pem"))

        trust.checkServerTrusted(arrayOf(stand.certificate), "RSA")
        val rejected = runCatching { trust.checkServerTrusted(arrayOf(other.certificate), "RSA") }

        assertThat(rejected.exceptionOrNull()).isInstanceOf(CertificateException::class.java)
        assertThat(trust.acceptedIssuers.map { it.subjectX500Principal.name }).contains("CN=stand")
        assertThat(StandTrust.sslContext(trust).protocol).isEqualTo("TLS")
    }

    @Test
    fun `without a stand CA only the system store is used and client checks reject unknown chains`() {
        val trust = StandTrust.trustManager(null)
        val any = HeldCertificate.Builder().commonName("x").build()

        assertThat(trust.acceptedIssuers).isNotEmpty()
        val client = runCatching { trust.checkClientTrusted(arrayOf(any.certificate), "RSA") }
        assertThat(client.isFailure).isTrue()
    }

    @Test
    fun `private keys are refused`() {
        val cert = HeldCertificate.Builder().commonName("k").build()
        val file = tmp.newFile("key.pem").also { it.writeText(cert.certificatePem() + cert.privateKeyPkcs8Pem()) }

        val result = runCatching { StandTrust.trustManager(file) }

        assertThat(result.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `screenshot of the login screen is a png`() {
        System.setProperty("java.awt.headless", "true")
        DecomposeSettings.update { it.copy(mainThreadCheckEnabled = false) }
        val koin = koinApplication { modules(consoleModules(desktopPlatform(null))) }.koin
        val lifecycle = LifecycleRegistry()
        val root = koin.createRootComponent(DefaultComponentContext(lifecycle), Dispatchers.Unconfined)
        lifecycle.resume()
        val target = File(tmp.root, "shots/login.png")

        renderScreenshot(root, target, 420, 860)

        val bytes = target.readBytes()
        assertThat(bytes.size).isGreaterThan(5_000)
        assertThat(bytes.take(4)).containsExactly(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
            .inOrder()
    }

    private fun env(vararg pairs: Pair<String, String>) = mapOf(*pairs)

    private fun passwordFile(text: String): String = tmp.newFile().also { it.writeText(text) }.absolutePath

    @Test
    fun `tour arguments table`() {
        val dir = tmp.root.absolutePath
        val ok = env(ENV_LOGIN to "support", ENV_PASSWORD_FILE to passwordFile("s3cret\n"))
        val rows = listOf(
            Triple("no flag", TourArgs.parse(arrayOf(), true, ok), TourParse.NotRequested),
            Triple("no dir", TourArgs.parse(arrayOf(TOUR_FLAG), true, ok), TourParse.Rejected("snapshot-tour needs an output directory")),
            Triple("flag instead of dir", TourArgs.parse(arrayOf(TOUR_FLAG, "--x"), true, ok), TourParse.Rejected("snapshot-tour needs an output directory")),
            Triple("devTools off", TourArgs.parse(arrayOf(TOUR_FLAG, dir), false, ok), TourParse.Rejected("snapshot-tour requires -Drf.devTools=true")),
            Triple("no login", TourArgs.parse(arrayOf(TOUR_FLAG, dir), true, env(ENV_PASSWORD_FILE to "x")), TourParse.Rejected("$ENV_LOGIN is not set")),
            Triple("no password file var", TourArgs.parse(arrayOf(TOUR_FLAG, dir), true, env(ENV_LOGIN to "u")), TourParse.Rejected("$ENV_PASSWORD_FILE is not set")),
            Triple("missing file", TourArgs.parse(arrayOf(TOUR_FLAG, dir), true, env(ENV_LOGIN to "u", ENV_PASSWORD_FILE to "/nope/none")), TourParse.Rejected("password file not found")),
            Triple("empty file", TourArgs.parse(arrayOf(TOUR_FLAG, dir), true, env(ENV_LOGIN to "u", ENV_PASSWORD_FILE to passwordFile("\n"))), TourParse.Rejected("password file is empty")),
        )
        rows.forEach { (name, actual, expected) -> assertThat(actual).isEqualTo(expected).also { println(name) } }
    }

    @Test
    fun `tour config reads the password from the file and never prints it`() {
        val ready = TourArgs.parse(
            arrayOf(TOUR_FLAG, tmp.root.absolutePath), true,
            env(ENV_LOGIN to "support", ENV_PASSWORD_FILE to passwordFile("s3cret\r\n"), ENV_SETTLE_MS to "5"),
        ) as TourParse.Ready

        assertThat(ready.config.password()).isEqualTo("s3cret")
        assertThat(ready.config.settleMs).isEqualTo(5)
        assertThat(ready.config.toString()).doesNotContain("s3cret")
        assertThat(ready.toString()).doesNotContain("s3cret")
    }

    @Test
    fun `tour file names are numbered per section`() {
        assertThat(TourArgs.fileName(0, ru.restofleet.console.root.Section.Overview, false)).isEqualTo("01-overview.png")
        assertThat(TourArgs.fileName(9, ru.restofleet.console.root.Section.Audit, true)).isEqualTo("10-audit-card.png")
    }

    /**
     * Один Koin на оба теста обхода: модули-`val` консоли (`authModule` и др.) хранят singleton'ы в самом модуле,
     * второй Koin в том же процессе увидел бы клиентов первого. Сервер-заглушка различает пароли.
     */
    private var loggedIn = "support"

    private val roles = mapOf(
        "support" to listOf(
            "summary.read", "incident.read", "availability.read", "restaurant.read", "device.read", "alert.read", "report.read",
        ),
        "admin" to ru.restofleet.shared.protocol.rest.console.PermissionCodes.ALL,
    )

    private val tourKoin by lazy {
        val token = Fixtures.text("rest-console-token-response")
        val engine = {
            io.ktor.client.engine.mock.MockEngine { request ->
                val body = request.body.toByteArray().decodeToString()
                val (status, text) = when {
                    request.url.encodedPath == "/api/v1/auth/login" && "\"bad\"" in body ->
                        io.ktor.http.HttpStatusCode.Unauthorized to ""
                    request.url.encodedPath == "/api/v1/auth/login" -> {
                        loggedIn = if ("\"admin\"" in body) "admin" else "support"
                        io.ktor.http.HttpStatusCode.OK to token
                    }
                    request.url.encodedPath == "/api/v1/me" -> {
                        val perms = roles.getValue(loggedIn).joinToString("\",\"", "\"", "\"")
                        io.ktor.http.HttpStatusCode.OK to """{"userId":"u1","login":"$loggedIn","role":"$loggedIn","permissions":[$perms]}"""
                    }
                    else -> io.ktor.http.HttpStatusCode.OK to """{"items":[]}"""
                }
                respond(text, status, io.ktor.http.headersOf(io.ktor.http.HttpHeaders.ContentType, "application/json"))
            }
        }
        val base = desktopPlatform(null)
        koinApplication {
            modules(consoleModules(ru.restofleet.console.root.di.PlatformDependencies(engine, base.tokenStore, base.dispatchers)))
        }.koin
    }

    @Test
    fun `tour shoots every section the role may see - support sees seven, admin all ten`() {
        System.setProperty("java.awt.headless", "true")
        val support = File(tmp.root, "tour-support")

        assertThat(runSnapshotTour(tourKoin, TourConfig(support, "support", "pw", settleMs = 50), "https://rf.test", 1440, 900)).isEqualTo(0)

        val supportNames = support.list().orEmpty().sorted()
        assertThat(supportNames).contains("01-overview.png")
        assertThat(supportNames.filter { !it.contains("card") }).hasSize(7)
        assertThat(supportNames.none { it.contains("profiles") || it.contains("rules") || it.contains("audit") }).isTrue()

        // тот же процесс, другой пользователь: выход и права предыдущего стираются (корень первого обхода уже закрыт)
        runBlocking { tourKoin.get<Logout>()() }
        tourKoin.get<UserPermissions>().clear()
        val admin = File(tmp.root, "tour-admin")

        assertThat(runSnapshotTour(tourKoin, TourConfig(admin, "admin", "pw", settleMs = 50), "https://rf.test", 1440, 900)).isEqualTo(0)

        val adminNames = admin.list().orEmpty().filter { !it.contains("card") }.sorted()
        assertThat(adminNames).containsExactly(
            "01-overview.png", "02-incidents.png", "03-availability.png", "04-restaurants.png", "05-devices.png",
            "06-alerts.png", "07-profiles.png", "08-rules.png", "09-reports.png", "10-audit.png",
        ).inOrder()
        assertThat(adminNames.all { File(admin, it).length() > 3_000 }).isTrue()
        // Для просмотра снимков глазами: RF_TOUR_KEEP=<каталог> ./gradlew :console:app-desktop:test
        System.getenv("RF_TOUR_KEEP")?.let { admin.copyRecursively(File(it), overwrite = true) }
    }

    @Test
    fun `tour fails fast when the login is rejected`() {
        System.setProperty("java.awt.headless", "true")

        val code = runSnapshotTour(tourKoin, TourConfig(File(tmp.root, "x"), "u", "bad", 10), "https://rf.test", 1440, 900)

        assertThat(code).isEqualTo(2)
        assertThat(File(tmp.root, "x").exists()).isFalse()
    }
}
