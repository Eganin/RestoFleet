package ru.restofleet.console.feature.rules.ui.details

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.common.ObservePermissions
import ru.restofleet.console.core.common.Rights
import ru.restofleet.console.core.common.UserPermissions
import ru.restofleet.console.feature.rules.domain.DeleteRule
import ru.restofleet.console.feature.rules.domain.LoadRules
import ru.restofleet.console.feature.rules.domain.RuleScope
import ru.restofleet.console.feature.rules.domain.SaveRule
import ru.restofleet.console.feature.rules.domain.ValidateRule
import ru.restofleet.console.feature.rules.ui.FakeRulesRepository
import ru.restofleet.console.feature.rules.ui.rule
import ru.restofleet.shared.kernel.Outcome

class RuleDetailsTest {
    private val permissions = UserPermissions()

    private fun vm(repo: FakeRulesRepository, ruleId: String = "R-02", write: Boolean = true): RuleDetailsViewModel {
        permissions.set(if (write) listOf(Rights.RULE_WRITE) else emptyList())
        return RuleDetailsViewModel(
            ruleId, LoadRules(repo), SaveRule(repo, ValidateRule()), DeleteRule(repo), ObservePermissions(permissions),
            CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
        )
    }

    private fun repo() = FakeRulesRepository(
        mutableListOf(rule("g", RuleScope.Global, null), rule("rs", RuleScope.Restaurant, "r1", version = 3), rule("rl", RuleScope.Role, "kitchen")),
    )

    @Test
    fun `overrides are listed with a readable scope and values`() = runTest {
        val vm = vm(repo())

        val ui = vm.uiState.value
        assertThat(ui.title).isEqualTo("R-02 · Низкий заряд")
        assertThat(ui.defaultsText).isEqualTo("По умолчанию: batteryLowPct = 20")
        assertThat(ui.overrides.map { it.title }).containsExactly("Глобально", "Роль · Кухня", "Ресторан · Сокол").inOrder()
        assertThat(ui.overrides.first().text).isEqualTo("batteryLowPct = 25 · держится 60 с · только в рабочие часы")
        vm.onDestroy()
    }

    @Test
    fun `adding a restaurant override validates by the spec and creates it`() = runTest {
        val repo = FakeRulesRepository()
        val vm = vm(repo)

        vm.onIntent(DetailsIntent.User.Add)
        val form = vm.uiState.value.form!!
        assertThat(form.title).isEqualTo("Новое переопределение")
        assertThat(form.params.single().value).isEqualTo("20")
        assertThat(form.params.single().hint).isEqualTo("целое, от 5 до 50, по умолчанию 20")
        assertThat(form.showDuration).isTrue()
        assertThat(form.showWorkHours).isTrue()

        vm.onIntent(DetailsIntent.User.ScopeChanged(RuleScope.Restaurant))
        assertThat(vm.uiState.value.form!!.refChoices.single().title).isEqualTo("Сокол · MSK-01")
        vm.onIntent(DetailsIntent.User.ParamChanged("batteryLowPct", "99"))
        vm.onIntent(DetailsIntent.User.Save)
        assertThat(vm.uiState.value.form!!.params.single().errorText).isEqualTo("Больше допустимого")
        assertThat(vm.uiState.value.form!!.refError).isEqualTo("Обязательное поле")
        assertThat(repo.created).isEmpty()

        vm.onIntent(DetailsIntent.User.ParamChanged("batteryLowPct", "30"))
        vm.onIntent(DetailsIntent.User.RefChanged("r1"))
        vm.onIntent(DetailsIntent.User.DurationChanged("120"))
        vm.onIntent(DetailsIntent.User.WorkHoursChanged(true))
        vm.onIntent(DetailsIntent.User.EnabledChanged(true))
        vm.onIntent(DetailsIntent.User.Save)

        val write = repo.created.single()
        assertThat(write.scope).isEqualTo(RuleScope.Restaurant)
        assertThat(write.ref).isEqualTo("r1")
        assertThat(write.params).containsExactly("batteryLowPct", 30.0)
        assertThat(write.durationSec).isEqualTo(120)
        assertThat(write.expectedVersion).isNull()
        assertThat(vm.uiState.value.form).isNull()
        assertThat(vm.uiState.value.noticeText).startsWith("Сохранено")
        assertThat(vm.uiState.value.overrides).hasSize(1)
        vm.onDestroy()
    }

    @Test
    fun `editing keeps scope and reference, sends the stored version`() = runTest {
        val repo = repo()
        val vm = vm(repo)

        vm.onIntent(DetailsIntent.User.Edit("rs"))
        val form = vm.uiState.value.form!!
        assertThat(form.scopeEditable).isFalse()
        assertThat(form.title).isEqualTo("Переопределение: Ресторан · Сокол")
        vm.onIntent(DetailsIntent.User.ScopeChanged(RuleScope.Global))
        assertThat(vm.uiState.value.form!!.scopes.single { it.selected }.value).isEqualTo("restaurant")

        vm.onIntent(DetailsIntent.User.ParamChanged("batteryLowPct", "40"))
        vm.onIntent(DetailsIntent.User.Save)

        val (id, write) = repo.updated.single()
        assertThat(id).isEqualTo("rs")
        assertThat(write.expectedVersion).isEqualTo(3)
        assertThat(write.ref).isEqualTo("r1")
        vm.onDestroy()
    }

    @Test
    fun `a rule without duration and work hours hides those fields`() = runTest {
        val vm = vm(repo(), ruleId = "R-03")
        vm.onIntent(DetailsIntent.User.Add)

        val form = vm.uiState.value.form!!
        assertThat(form.showDuration).isFalse()
        assertThat(form.showWorkHours).isFalse()
        assertThat(form.params.single().hint).isEqualTo("не меньше 30, по умолчанию 45")
        vm.onDestroy()
    }

    @Test
    fun `delete asks twice and removes the override`() = runTest {
        val repo = repo()
        val vm = vm(repo)

        vm.onIntent(DetailsIntent.User.RequestDelete("g"))
        assertThat(vm.uiState.value.overrides.first { it.id == "g" }.deleting).isTrue()
        vm.onIntent(DetailsIntent.User.CancelDelete)
        assertThat(repo.deleted).isEmpty()

        vm.onIntent(DetailsIntent.User.RequestDelete("g"))
        vm.onIntent(DetailsIntent.User.ConfirmDelete)

        assertThat(repo.deleted).containsExactly("g")
        assertThat(vm.uiState.value.overrides.map { it.id }).doesNotContain("g")
        assertThat(vm.uiState.value.noticeText).contains("удалено")
        vm.onIntent(DetailsIntent.User.ConfirmDelete)
        assertThat(repo.deleted).hasSize(1)
        vm.onDestroy()
    }

    @Test
    fun `a conflict reloads the catalog with a warning, other failures are explained`() = runTest {
        val repo = repo()
        val vm = vm(repo)
        vm.onIntent(DetailsIntent.User.Add)
        repo.writeResult = Outcome.Failure(ConsoleError.Conflict("exists"))

        vm.onIntent(DetailsIntent.User.Save)

        assertThat(vm.uiState.value.noticeText).contains("данные обновлены")
        assertThat(vm.uiState.value.form).isNull()

        vm.onIntent(DetailsIntent.User.Add)
        repo.writeResult = Outcome.Failure(ConsoleError.Forbidden)
        vm.onIntent(DetailsIntent.User.Save)
        assertThat(vm.uiState.value.saveErrorText).contains("администратор")

        repo.deleteResult = Outcome.Failure(ConsoleError.NotFound)
        vm.onIntent(DetailsIntent.User.RequestDelete("g"))
        vm.onIntent(DetailsIntent.User.ConfirmDelete)
        assertThat(vm.uiState.value.saveErrorText).isEqualTo("Переопределение уже удалено")
        vm.onDestroy()
    }

    @Test
    fun `without the write right the rule is read only and nothing can be changed`() = runTest {
        val repo = repo()
        val vm = vm(repo, write = false)

        vm.onIntent(DetailsIntent.User.Add)
        vm.onIntent(DetailsIntent.User.Edit("g"))
        vm.onIntent(DetailsIntent.User.RequestDelete("g"))
        vm.onIntent(DetailsIntent.User.ConfirmDelete)
        vm.onIntent(DetailsIntent.User.Save)

        assertThat(vm.uiState.value.readOnly).isTrue()
        assertThat(vm.uiState.value.form).isNull()
        assertThat(repo.deleted).isEmpty()
        assertThat(repo.created).isEmpty()
        vm.onDestroy()
    }

    @Test
    fun `load failure and cancel`() = runTest {
        val repo = repo().apply { catalogResult = Outcome.Failure(ConsoleError.Network) }
        val vm = vm(repo)
        assertThat(vm.uiState.value.loadErrorText).isEqualTo("Нет связи с сервером")

        repo.catalogResult = null
        vm.onIntent(DetailsIntent.User.Refresh)
        vm.onIntent(DetailsIntent.User.Add)
        vm.onIntent(DetailsIntent.User.Cancel)
        assertThat(vm.uiState.value.form).isNull()
        vm.onDestroy()
        assertThat(DetailsReducer().reduce(DetailsAction.LoadFailed(ConsoleError.Server(1, null)), DetailsSession("x")).loadError).isNotNull()
    }
}
