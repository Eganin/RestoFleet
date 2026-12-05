package ru.restofleet.console.feature.profiles.ui.viewmodel

import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.feature.profiles.domain.LoadProfileTree
import ru.restofleet.console.feature.profiles.domain.ProfileRef
import ru.restofleet.console.feature.profiles.domain.ProfileScope
import ru.restofleet.console.feature.profiles.domain.ProfileTree
import ru.restofleet.console.feature.profiles.domain.RestaurantChoice
import ru.restofleet.console.feature.profiles.ui.api.IProfilesRouter
import ru.restofleet.console.feature.profiles.ui.viewmodel.mapper.ProfilesUiStateMapper
import ru.restofleet.shared.kernel.Outcome

class ProfilesTreeTest {
    private val sokol = RestaurantChoice("r1", "Сокол", "MSK-01")
    private val arbat = RestaurantChoice("r2", "Арбат", "MSK-02")
    private val tree = ProfileTree(listOf(arbat, sokol), setOf(ProfileRef.GLOBAL, ProfileRef(ProfileScope.Restaurant, "r1")))
    private val mapper = ProfilesUiStateMapper()
    private val reducer = ProfilesReducer()

    @Test
    fun `mapper builds the tree with markers for existing layers`() {
        val ui = mapper.map(ProfilesSession(tree = tree, loading = false, selected = ProfileRef.GLOBAL))

        assertThat(ui.global.hasLayer).isTrue()
        assertThat(ui.global.selected).isTrue()
        assertThat(ui.roles.map { it.title }).containsExactly("Роль · Кухня", "Роль · Зал", "Роль · Сборка").inOrder()
        assertThat(ui.roles.none { it.hasLayer }).isTrue()
        assertThat(ui.restaurants.map { it.title }).containsExactly("Арбат", "Сокол").inOrder()
        assertThat(ui.restaurants.single { it.title == "Сокол" }.hasLayer).isTrue()
        assertThat(ui.restaurants.first().subtitle).isEqualTo("MSK-02")
    }

    @Test
    fun `restaurant search matches name and code`() {
        fun names(q: String) = mapper.map(ProfilesSession(tree = tree, query = q, loading = false)).restaurants.map { it.title }
        assertThat(names("сок")).containsExactly("Сокол")
        assertThat(names("msk-02")).containsExactly("Арбат")
        assertThat(names("zzz")).isEmpty()
        assertThat(names("  ")).hasSize(2)
    }

    @Test
    fun `titles of layers`() {
        assertThat(ProfilesUiStateMapper.title(ProfileRef.GLOBAL, null)).isEqualTo("Глобальный профиль")
        assertThat(ProfilesUiStateMapper.title(ProfileRef(ProfileScope.Role, "hall"), null)).isEqualTo("Роль · Зал")
        assertThat(ProfilesUiStateMapper.title(ProfileRef(ProfileScope.Role, "x"), null)).isEqualTo("Роль · x")
        assertThat(ProfilesUiStateMapper.title(ProfileRef(ProfileScope.Restaurant, "r1"), tree)).isEqualTo("Ресторан · Сокол")
        assertThat(ProfilesUiStateMapper.title(ProfileRef(ProfileScope.Restaurant, "r9"), tree)).isEqualTo("Ресторан · r9")
        assertThat(ProfilesUiStateMapper.title(ProfileRef(ProfileScope.Device, "d1"), null)).isEqualTo("Устройство · d1")
    }

    @Test
    fun `reducer table and error texts`() {
        assertThat(reducer.reduce(ProfilesAction.Loaded(tree), ProfilesSession()).loading).isFalse()
        assertThat(reducer.reduce(ProfilesAction.LoadStarted, ProfilesSession(tree = tree)).loading).isFalse()
        assertThat(reducer.reduce(ProfilesAction.LoadStarted, ProfilesSession()).loading).isTrue()
        assertThat(reducer.reduce(ProfilesAction.LoadFailed(ConsoleError.Network), ProfilesSession()).error).isEqualTo(ConsoleError.Network)
        assertThat(reducer.reduce(ProfilesAction.QueryChanged("x"), ProfilesSession()).query).isEqualTo("x")
        assertThat(reducer.reduce(ProfilesAction.Selected(ProfileRef.GLOBAL), ProfilesSession()).selected).isEqualTo(ProfileRef.GLOBAL)
        assertThat(mapper.map(ProfilesSession(error = ConsoleError.Network)).errorText).isEqualTo("Нет связи с сервером")
        assertThat(mapper.map(ProfilesSession(error = ConsoleError.Forbidden)).errorText).contains("Не удалось")
        assertThat(mapper.map(ProfilesSession()).restaurants).isEmpty()
    }

    private fun vm(router: IProfilesRouter, result: Outcome<ProfileTree, ConsoleError> = Outcome.Success(tree)): ProfilesViewModel {
        val load = mockk<LoadProfileTree>()
        coEvery { load() } returns result
        return ProfilesViewModel(load, router, CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()))
    }

    @Test
    fun `opening a layer selects it and goes to the editor with a title`() = runTest {
        val router = mockk<IProfilesRouter>(relaxed = true)
        val vm = vm(router)

        vm.onIntent(ProfilesIntent.User.Open(ProfileRef(ProfileScope.Restaurant, "r1")))

        verify { router.openEditor(ProfileRef(ProfileScope.Restaurant, "r1"), "Ресторан · Сокол") }
        assertThat(vm.uiState.value.restaurants.single { it.title == "Сокол" }.selected).isTrue()
        vm.onIntent(ProfilesIntent.User.SearchChanged("арб"))
        assertThat(vm.uiState.value.restaurants).hasSize(1)
        vm.onDestroy()
    }

    @Test
    fun `failure is shown and refresh retries`() = runTest {
        val vm = vm(mockk(relaxed = true), Outcome.Failure(ConsoleError.Network))
        assertThat(vm.uiState.value.errorText).isEqualTo("Нет связи с сервером")
        vm.onIntent(ProfilesIntent.User.Refresh)
        assertThat(vm.uiState.value.errorText).isEqualTo("Нет связи с сервером")
        vm.onDestroy()
    }
}
