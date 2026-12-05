package ru.restofleet.console.feature.profiles.component

import androidx.compose.runtime.Composable
import com.arkivanov.decompose.ComponentContext
import ru.restofleet.console.core.decompose.ContentComponent
import ru.restofleet.console.core.decompose.retainedViewModel
import ru.restofleet.console.feature.profiles.domain.ProfileRef
import ru.restofleet.console.feature.profiles.ui.ProfilesContainer
import ru.restofleet.console.feature.profiles.ui.api.IProfilesRouter
import ru.restofleet.console.feature.profiles.ui.editor.ProfileEditorContainer
import ru.restofleet.console.feature.profiles.ui.editor.ProfileEditorViewModel
import ru.restofleet.console.feature.profiles.ui.viewmodel.ProfilesViewModel

/** Выбран слой: [scope] — `global`, `restaurant` или `role`, [ref] — id ресторана или роль (у глобального `null`). */
sealed interface ProfilesOutput {
    data class OpenEditor(val scope: String, val ref: String?, val title: String) : ProfilesOutput
}

class ProfilesComponent(
    componentContext: ComponentContext,
    createViewModel: (IProfilesRouter) -> ProfilesViewModel,
    private val output: (ProfilesOutput) -> Unit,
) : ContentComponent, ComponentContext by componentContext {
    private val router = object : IProfilesRouter {
        override fun openEditor(ref: ProfileRef, title: String) = output(ProfilesOutput.OpenEditor(ref.scope.wire, ref.ref, title))
    }
    private val viewModel = retainedViewModel { createViewModel(router) }

    @Composable
    override fun Content() {
        ProfilesContainer(viewModel)
    }
}

class ProfileEditorComponent(
    componentContext: ComponentContext,
    createViewModel: () -> ProfileEditorViewModel,
) : ContentComponent, ComponentContext by componentContext {
    private val viewModel = retainedViewModel { createViewModel() }

    @Composable
    override fun Content() {
        ProfileEditorContainer(viewModel)
    }
}

fun interface ProfilesComponentFactory {
    fun create(componentContext: ComponentContext, output: (ProfilesOutput) -> Unit): ContentComponent
}

fun interface ProfileEditorComponentFactory {
    fun create(componentContext: ComponentContext, scope: String, ref: String?, title: String): ContentComponent
}
