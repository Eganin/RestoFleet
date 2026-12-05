package ru.restofleet.console.feature.rules.domain

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Outcome

class RulesDomainTest {
    private val battery = RuleSpec(
        "R-02", "Низкий заряд",
        listOf(ParamSpec("batteryLowPct", ParamKind.Int, 5.0, 50.0, 20.0)),
        supportsDuration = true, supportsWorkHours = true,
    )
    private val temperature = RuleSpec(
        "R-03", "Перегрев",
        listOf(ParamSpec("tempHighC", ParamKind.Number, 30.0, 90.0, 45.0), ParamSpec("hysteresis", ParamKind.Number, null, null, 2.5)),
        supportsDuration = false, supportsWorkHours = false,
    )
    private val validate = ValidateRule()

    private fun form(vararg params: Pair<String, String>, scope: RuleScope = RuleScope.Global, ref: String = "", duration: String = "0", hours: Boolean = false) =
        RuleForm(scope, ref, true, mapOf(*params), duration, hours)

    private fun errors(spec: RuleSpec, form: RuleForm) = (validate(spec, form) as? Outcome.Failure)?.error.orEmpty()

    @Test
    fun `parameter ranges - table`() {
        val rows = listOf(
            Triple("20", null, "valid"),
            Triple("5", null, "min is inclusive"),
            Triple("50", null, "max is inclusive"),
            Triple("4", RuleErrors.BELOW_MIN, "below min"),
            Triple("51", RuleErrors.ABOVE_MAX, "above max"),
            Triple("20.5", RuleErrors.NOT_AN_INTEGER, "int rejects fractions"),
            Triple("abc", RuleErrors.NOT_A_NUMBER, "not a number"),
            Triple("", RuleErrors.REQUIRED, "empty"),
            Triple("  ", RuleErrors.REQUIRED, "blank"),
            Triple(" 30 ", null, "trimmed"),
        )
        rows.forEach { (text, error, name) ->
            val result = errors(battery, form("batteryLowPct" to text))
            assertThat(result[RuleFields.param("batteryLowPct")]).isEqualTo(error)
            assertThat(name).isNotEmpty()
        }
    }

    @Test
    fun `number parameters accept fractions and unbounded ones have no limits`() {
        assertThat(errors(temperature, form("tempHighC" to "45.5", "hysteresis" to "-100"))).isEmpty()
        assertThat(errors(temperature, form("tempHighC" to "29.9", "hysteresis" to "1000"))).containsExactly(RuleFields.param("tempHighC"), RuleErrors.BELOW_MIN)
    }

    @Test
    fun `duration - table`() {
        fun duration(d: String) = errors(battery, form("batteryLowPct" to "20", duration = d))[RuleFields.DURATION]
        assertThat(duration("0")).isNull()
        assertThat(duration("300")).isNull()
        assertThat(duration("86400")).isNull()
        assertThat(duration("86401")).isEqualTo(RuleErrors.TOO_LONG)
        assertThat(duration("-1")).isEqualTo(RuleErrors.NEGATIVE)
        assertThat(duration("1.5")).isEqualTo(RuleErrors.NOT_A_NUMBER)
        assertThat(duration("x")).isEqualTo(RuleErrors.NOT_A_NUMBER)
        // у правила без длительности поле игнорируется
        assertThat(errors(temperature, form("tempHighC" to "45", "hysteresis" to "1", duration = "garbage"))).isEmpty()
    }

    @Test
    fun `scope reference - table`() {
        fun ref(scope: RuleScope, ref: String) = errors(battery, form("batteryLowPct" to "20", scope = scope, ref = ref))[RuleFields.REF]
        assertThat(ref(RuleScope.Global, "")).isNull()
        assertThat(ref(RuleScope.Global, "anything")).isNull()
        assertThat(ref(RuleScope.Restaurant, "r1")).isNull()
        assertThat(ref(RuleScope.Restaurant, " ")).isEqualTo(RuleErrors.REQUIRED)
        assertThat(ref(RuleScope.Role, "kitchen")).isNull()
        assertThat(ref(RuleScope.Role, "chef")).isEqualTo(RuleErrors.UNKNOWN_ROLE)
        assertThat(ref(RuleScope.Role, "")).isEqualTo(RuleErrors.UNKNOWN_ROLE)
    }

    @Test
    fun `parsed values - duration and work hours only where the rule supports them`() {
        val ok = (validate(battery, form("batteryLowPct" to "25", duration = "120", hours = true)) as Outcome.Success).value
        assertThat(ok).isEqualTo(RuleParsed(mapOf("batteryLowPct" to 25.0), 120, true))
        val plain = (validate(temperature, form("tempHighC" to "50", "hysteresis" to "1", duration = "120", hours = true)) as Outcome.Success).value
        assertThat(plain.durationSec).isEqualTo(0)
        assertThat(plain.workHoursOnly).isFalse()
    }

    @Test
    fun `form defaults come from the spec and from the stored rule`() {
        val fresh = RuleForm.forSpec(battery)
        assertThat(fresh.params).containsExactly("batteryLowPct", "20")
        assertThat(fresh.scope).isEqualTo(RuleScope.Global)
        assertThat(fresh.durationSec).isEqualTo("0")

        val rule = AlertRule("ar1", "R-02", RuleScope.Restaurant, "r1", false, mapOf("batteryLowPct" to 17.5), 60, true, 3, 1L, "admin")
        val form = RuleForm.from(battery, rule)
        assertThat(form.params).containsExactly("batteryLowPct", "17.5")
        assertThat(form.ref).isEqualTo("r1")
        assertThat(form.enabled).isFalse()
        assertThat(form.durationSec).isEqualTo("60")
        assertThat(RuleForm.from(battery, rule.copy(params = emptyMap())).params).containsExactly("batteryLowPct", "20")
    }

    private val global = AlertRule("g", "R-02", RuleScope.Global, null, true, emptyMap(), 0, false, 1, 1L, "a")
    private val role = AlertRule("r", "R-02", RuleScope.Role, "kitchen", true, emptyMap(), 0, false, 1, 1L, "a")
    private val restaurantB = AlertRule("b", "R-02", RuleScope.Restaurant, "b", true, emptyMap(), 0, false, 1, 1L, "a")
    private val restaurantA = AlertRule("a", "R-02", RuleScope.Restaurant, "a", true, emptyMap(), 0, false, 1, 1L, "a")
    private val other = AlertRule("o", "R-03", RuleScope.Global, null, true, emptyMap(), 0, false, 1, 1L, "a")

    @Test
    fun `overrides are listed per rule, global first, then roles, then restaurants`() {
        val catalog = RulesCatalog(listOf(battery), listOf(restaurantB, other, role, global, restaurantA), emptyList())

        assertThat(catalog.overrides("R-02").map { it.id }).containsExactly("g", "r", "a", "b").inOrder()
        assertThat(catalog.overrides("R-03").map { it.id }).containsExactly("o")
        assertThat(catalog.overrides("R-99")).isEmpty()
    }

    private class Repo : RulesRepository {
        var result: Outcome<AlertRule, ConsoleError>? = null
        val created = mutableListOf<RuleWrite>()
        val updated = mutableListOf<Pair<String, RuleWrite>>()
        val deleted = mutableListOf<String>()
        var catalog: Outcome<RulesCatalog, ConsoleError> = Outcome.Success(RulesCatalog(emptyList(), emptyList(), emptyList()))
        override suspend fun catalog() = catalog
        override suspend fun create(write: RuleWrite): Outcome<AlertRule, ConsoleError> {
            created += write
            return result ?: Outcome.Success(AlertRule("new", write.ruleId, write.scope, write.ref, write.enabled, write.params, write.durationSec, write.workHoursOnly, 1, 1L, "a"))
        }
        override suspend fun update(id: String, write: RuleWrite): Outcome<AlertRule, ConsoleError> {
            updated += id to write
            return result ?: Outcome.Success(AlertRule(id, write.ruleId, write.scope, write.ref, write.enabled, write.params, write.durationSec, write.workHoursOnly, (write.expectedVersion ?: 0) + 1, 2L, "a"))
        }
        override suspend fun delete(id: String): Outcome<Unit, ConsoleError> {
            deleted += id
            return Outcome.Success(Unit)
        }
    }

    @Test
    fun `save creates without a version and updates with it, global has no ref`() = runTest {
        val repo = Repo()
        val save = SaveRule(repo, validate)

        save(battery, null, form("batteryLowPct" to "25", scope = RuleScope.Global, ref = "junk"))
        val saved = save(battery, role.copy(version = 4), form("batteryLowPct" to "25", scope = RuleScope.Role, ref = " hall "))

        assertThat(repo.created.single().ref).isNull()
        assertThat(repo.created.single().expectedVersion).isNull()
        val (id, write) = repo.updated.single()
        assertThat(id).isEqualTo("r")
        assertThat(write.expectedVersion).isEqualTo(4)
        assertThat(write.ref).isEqualTo("hall")
        assertThat((saved as RuleSaveResult.Saved).rule.version).isEqualTo(5)
    }

    @Test
    fun `invalid form is not sent`() = runTest {
        val repo = Repo()

        val result = SaveRule(repo, validate)(battery, null, form("batteryLowPct" to "99"))

        assertThat(result).isEqualTo(RuleSaveResult.Invalid(mapOf(RuleFields.param("batteryLowPct") to RuleErrors.ABOVE_MAX)))
        assertThat(repo.created).isEmpty()
    }

    @Test
    fun `server answers - conflict, field error, failure`() = runTest {
        val repo = Repo()
        val save = SaveRule(repo, validate)
        val ok = form("batteryLowPct" to "25")

        repo.result = Outcome.Failure(ConsoleError.Conflict("exists"))
        assertThat(save(battery, null, ok)).isEqualTo(RuleSaveResult.Conflict)
        repo.result = Outcome.Failure(ConsoleError.Validation("params.batteryLowPct", "out_of_range"))
        assertThat(save(battery, null, ok)).isEqualTo(RuleSaveResult.Invalid(mapOf("params.batteryLowPct" to "out_of_range")))
        repo.result = Outcome.Failure(ConsoleError.Validation(null, "bad"))
        assertThat(save(battery, null, ok)).isEqualTo(RuleSaveResult.Invalid(mapOf("" to "bad")))
        repo.result = Outcome.Failure(ConsoleError.Forbidden)
        assertThat(save(battery, null, ok)).isEqualTo(RuleSaveResult.Failed(ConsoleError.Forbidden))
    }

    @Test
    fun `load and delete pass through`() = runTest {
        val repo = Repo()
        assertThat(LoadRules(repo)()).isInstanceOf(Outcome.Success::class.java)
        repo.catalog = Outcome.Failure(ConsoleError.Network)
        assertThat(LoadRules(repo)()).isEqualTo(Outcome.Failure(ConsoleError.Network))
        assertThat(DeleteRule(repo)("x")).isEqualTo(Outcome.Success(Unit))
        assertThat(repo.deleted).containsExactly("x")
    }

    @Test
    fun `numbers are shown without a trailing zero`() {
        assertThat(RuleForm.number(20.0)).isEqualTo("20")
        assertThat(RuleForm.number(2.5)).isEqualTo("2.5")
        assertThat(RULE_ROLES).containsExactly("kitchen", "hall", "assembly").inOrder()
        assertThat(RuleScope.entries.map { it.wire }).containsExactly("global", "restaurant", "role").inOrder()
    }
}
