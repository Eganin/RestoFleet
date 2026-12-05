package ru.restofleet.console.feature.commands.ui.group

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
import ru.restofleet.console.feature.commands.domain.CommandType
import ru.restofleet.console.feature.commands.domain.Confirmation
import ru.restofleet.console.feature.commands.domain.Dispatch
import ru.restofleet.console.feature.commands.domain.GroupCommand
import ru.restofleet.console.feature.commands.domain.GroupCommandRequest
import ru.restofleet.console.feature.commands.domain.GroupCommandsRepository
import ru.restofleet.console.feature.commands.domain.GroupRole
import ru.restofleet.console.feature.commands.domain.SendGroupCommand
import ru.restofleet.console.feature.commands.domain.TrackGroupCommand
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome

class GroupTest {
    private class Repo : GroupCommandsRepository {
        var result: Outcome<Dispatch<GroupCommand>, ConsoleError>? = null
        val sent = mutableListOf<Pair<GroupCommandRequest, String?>>()
        val progress = ArrayDeque<GroupCommand>()
        override suspend fun send(request: GroupCommandRequest, confirmToken: String?): Outcome<Dispatch<GroupCommand>, ConsoleError> {
            sent += request to confirmToken
            return result ?: Outcome.Success(Dispatch.Accepted(group(6, mapOf("queued" to 6))))
        }
        override suspend fun progress(id: String): Outcome<GroupCommand, ConsoleError> =
            progress.removeFirstOrNull()?.let { Outcome.Success(it) } ?: Outcome.Failure(ConsoleError.Network)
    }

    private companion object {
        fun group(total: Int, counts: Map<String, Int>) = GroupCommand("g1", "r1", "ping", emptyList(), 0L, total, counts)
        val confirmation = Confirmation("tk-9f2", "Перезагрузить устройства «Сокол»", 1L)
    }

    private val permissions = UserPermissions()
    private val mapper = GroupUiStateMapper()

    private fun vm(repo: Repo, rights: List<String> = listOf(Rights.COMMAND_GROUP, Rights.COMMAND_SEND_DANGEROUS)): GroupCommandsViewModel {
        permissions.set(rights)
        return GroupCommandsViewModel(
            "r1", "Сокол", SendGroupCommand(repo), TrackGroupCommand(repo, Clock { 0L }), ObservePermissions(permissions),
            CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
        )
    }

    @Test
    fun `sending a command shows progress that follows the server counts`() = runTest {
        val repo = Repo().apply {
            progress += group(6, mapOf("succeeded" to 4, "unsupported" to 1, "expired" to 1))
        }
        val vm = vm(repo)

        vm.onIntent(GroupIntent.User.ToggleRole(GroupRole.Hall))
        vm.onIntent(GroupIntent.User.Send)

        assertThat(repo.sent.single().first).isEqualTo(GroupCommandRequest("r1", CommandType.Ping, emptyMap(), setOf(GroupRole.Hall)))
        val progress = vm.uiState.value.progress!!
        assertThat(progress.finished).isTrue()
        assertThat(progress.text).isEqualTo("выполнено 4 из 6 · не поддерживают 1 · не дошло 1")
        assertThat(progress.fraction).isEqualTo(1f)
        assertThat(vm.uiState.value.sending).isFalse()
        vm.onDestroy()
    }

    @Test
    fun `progress texts`() {
        fun text(g: GroupCommand) = mapper.map(GroupSession("r1", "Сокол", group = g)).progress!!
        val running = text(group(6, mapOf("succeeded" to 2, "failed" to 1, "queued" to 2, "delivered" to 1)))
        assertThat(running.text).isEqualTo("выполнено 2 из 6 · ошибок 1 · в пути 3")
        assertThat(running.finished).isFalse()
        assertThat(running.fraction).isEqualTo(0.5f)
        assertThat(text(group(0, emptyMap())).text).isEqualTo("Подходящих устройств нет")
    }

    @Test
    fun `parameters and roles are edited and the target is explained`() = runTest {
        val vm = vm(Repo())

        vm.onIntent(GroupIntent.User.SelectType(CommandType.ShowMessage))
        vm.onIntent(GroupIntent.User.ParamChanged("text", "Привет"))
        assertThat(vm.uiState.value.fields.single().value).isEqualTo("Привет")
        assertThat(vm.uiState.value.targetText).isEqualTo("Всем устройствам «Сокол»")

        vm.onIntent(GroupIntent.User.ToggleRole(GroupRole.Kitchen))
        vm.onIntent(GroupIntent.User.ToggleRole(GroupRole.Hall))
        assertThat(vm.uiState.value.targetText).isEqualTo("Устройствам «Сокол»: кухня, зал")
        vm.onIntent(GroupIntent.User.ToggleRole(GroupRole.Hall))
        assertThat(vm.uiState.value.roles.filter { it.selected }.map { it.role }).containsExactly(GroupRole.Kitchen)

        vm.onIntent(GroupIntent.User.SelectType(CommandType.Ping))
        assertThat(vm.uiState.value.fields).isEmpty()
        vm.onDestroy()
    }

    @Test
    fun `a missing parameter is reported at the field name`() = runTest {
        val vm = vm(Repo())
        vm.onIntent(GroupIntent.User.SelectType(CommandType.ShowMessage))

        vm.onIntent(GroupIntent.User.Send)

        assertThat(vm.uiState.value.errorText).isEqualTo("Заполните поле «Текст сообщения»")
        vm.onDestroy()
    }

    @Test
    fun `a dangerous group command is confirmed by the restaurant name`() = runTest {
        val repo = Repo().apply { result = Outcome.Success(Dispatch.NeedsConfirmation(confirmation)) }
        val vm = vm(repo)
        vm.onIntent(GroupIntent.User.SelectType(CommandType.Reboot))

        vm.onIntent(GroupIntent.User.Send)
        val dialog = vm.uiState.value.confirm!!
        assertThat(dialog.expectedName).isEqualTo("Сокол")
        assertThat(dialog.canConfirm).isFalse()
        assertThat(vm.uiState.value.canSend).isFalse()

        vm.onIntent(GroupIntent.User.ConfirmSend)
        assertThat(repo.sent).hasSize(1)
        repo.result = null
        vm.onIntent(GroupIntent.User.ConfirmInputChanged(" сокол "))
        vm.onIntent(GroupIntent.User.ConfirmSend)

        assertThat(repo.sent.map { it.second }).containsExactly(null, "tk-9f2").inOrder()
        assertThat(vm.uiState.value.confirm).isNull()
        assertThat(vm.uiState.value.toString()).doesNotContain("tk-9f2")
        vm.onDestroy()
    }

    @Test
    fun `cancel and failure drop the token`() = runTest {
        val repo = Repo().apply { result = Outcome.Success(Dispatch.NeedsConfirmation(confirmation)) }
        val vm = vm(repo)
        vm.onIntent(GroupIntent.User.SelectType(CommandType.Reboot))
        vm.onIntent(GroupIntent.User.Send)
        vm.onIntent(GroupIntent.User.CancelConfirm)
        assertThat(vm.uiState.value.confirm).isNull()

        vm.onIntent(GroupIntent.User.Send)
        vm.onIntent(GroupIntent.User.ConfirmInputChanged("Сокол"))
        repo.result = Outcome.Failure(ConsoleError.Conflict("confirmation_expired"))
        vm.onIntent(GroupIntent.User.ConfirmSend)

        assertThat(vm.uiState.value.confirm).isNull()
        assertThat(vm.uiState.value.errorText).contains("confirmation_expired")
        vm.onDestroy()
    }

    @Test
    fun `rights - hidden without the group right, dangerous types need the dangerous right`() = runTest {
        val hidden = vm(Repo(), rights = listOf(Rights.COMMAND_SEND))
        assertThat(hidden.uiState.value.visible).isFalse()
        hidden.onDestroy()

        val repo = Repo()
        val support = vm(repo, rights = listOf(Rights.COMMAND_GROUP))
        assertThat(support.uiState.value.visible).isTrue()
        val reboot = support.uiState.value.types.first { it.type == CommandType.Reboot }
        assertThat(reboot.enabled).isFalse()
        assertThat(reboot.reason).isEqualTo("Опасная команда: только администратор")
        support.onIntent(GroupIntent.User.SelectType(CommandType.Reboot))
        assertThat(support.uiState.value.types.first { it.selected }.type).isEqualTo(CommandType.Ping)
        assertThat(repo.sent).isEmpty()
        support.onDestroy()
    }

    @Test
    fun `server errors are explained`() {
        fun text(e: ConsoleError) = mapper.map(GroupSession("r1", "Сокол", error = e)).errorText
        assertThat(text(ConsoleError.Network)).isEqualTo("Нет связи с сервером")
        assertThat(text(ConsoleError.Forbidden)).contains("Недостаточно прав")
        assertThat(text(ConsoleError.NotFound)).isEqualTo("Ресторан не найден")
        assertThat(text(ConsoleError.Conflict(null))).contains("конфликт")
        assertThat(text(ConsoleError.Conflict("confirmation_invalid"))).contains("Подтверждение недействительно")
        assertThat(text(ConsoleError.Validation("p", "bad"))).contains("bad")
        assertThat(text(ConsoleError.Server(500, null))).isEqualTo("Не удалось отправить команду")
    }
}
