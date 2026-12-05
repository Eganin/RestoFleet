package ru.restofleet.console.feature.rules.ui.viewmodel

import com.google.common.truth.Truth.assertThat
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.feature.rules.domain.LoadRules
import ru.restofleet.console.feature.rules.domain.RuleScope
import ru.restofleet.console.feature.rules.ui.FakeRulesRepository
import ru.restofleet.console.feature.rules.ui.api.IRulesRouter
import ru.restofleet.console.feature.rules.ui.rule
import ru.restofleet.console.feature.rules.ui.viewmodel.mapper.RulesUiStateMapper
import ru.restofleet.shared.kernel.Outcome

class RulesListTest {
    private fun vm(repo: FakeRulesRepository, router: IRulesRouter = mockk(relaxed = true)) =
        RulesViewModel(LoadRules(repo), router, CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()))

    @Test
    fun `catalog rows show the override counts`() = runTest {
        val vm = vm(FakeRulesRepository(mutableListOf(rule("a", RuleScope.Global, null), rule("b", RuleScope.Role, "hall"))))

        val rows = vm.uiState.value.rows
        assertThat(rows.map { it.ruleId }).containsExactly("R-02", "R-03").inOrder()
        assertThat(rows[0].overrides).isEqualTo("переопределений: 2")
        assertThat(rows[1].overrides).isEqualTo("по умолчанию")
        vm.onDestroy()
    }

    @Test
    fun `opening a rule selects it and goes to its editor`() = runTest {
        val router = mockk<IRulesRouter>(relaxed = true)
        val vm = vm(FakeRulesRepository(), router)

        vm.onIntent(RulesIntent.User.Open("R-03"))

        verify { router.openRule("R-03") }
        assertThat(vm.uiState.value.rows.single { it.selected }.ruleId).isEqualTo("R-03")
        vm.onDestroy()
    }

    @Test
    fun `errors are explained and refresh retries`() = runTest {
        val repo = FakeRulesRepository().apply { catalogResult = Outcome.Failure(ConsoleError.Network) }
        val vm = vm(repo)
        assertThat(vm.uiState.value.errorText).isEqualTo("Нет связи с сервером")
        repo.catalogResult = null
        vm.onIntent(RulesIntent.User.Refresh)
        assertThat(vm.uiState.value.errorText).isNull()
        vm.onDestroy()

        fun text(e: ConsoleError) = RulesUiStateMapper().map(RulesSession(error = e, loading = false)).errorText
        assertThat(text(ConsoleError.Forbidden)).contains("прав")
        assertThat(text(ConsoleError.Server(500, null))).contains("Не удалось")
        assertThat(RulesReducer().reduce(RulesAction.LoadStarted, RulesSession()).loading).isTrue()
    }
}
