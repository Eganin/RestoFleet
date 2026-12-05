package ru.restofleet.console.feature.rules.component

import androidx.compose.runtime.Composable
import com.arkivanov.decompose.ComponentContext
import ru.restofleet.console.core.decompose.ContentComponent
import ru.restofleet.console.core.decompose.retainedViewModel
import ru.restofleet.console.feature.rules.ui.RulesContainer
import ru.restofleet.console.feature.rules.ui.api.IRulesRouter
import ru.restofleet.console.feature.rules.ui.details.RuleDetailsContainer
import ru.restofleet.console.feature.rules.ui.details.RuleDetailsViewModel
import ru.restofleet.console.feature.rules.ui.viewmodel.RulesViewModel

sealed interface RulesOutput {
    data class OpenRule(val ruleId: String) : RulesOutput
}

class RulesComponent(
    componentContext: ComponentContext,
    createViewModel: (IRulesRouter) -> RulesViewModel,
    private val output: (RulesOutput) -> Unit,
) : ContentComponent, ComponentContext by componentContext {
    private val router = object : IRulesRouter {
        override fun openRule(ruleId: String) = output(RulesOutput.OpenRule(ruleId))
    }
    private val viewModel = retainedViewModel { createViewModel(router) }

    @Composable
    override fun Content() {
        RulesContainer(viewModel)
    }
}

class RuleDetailsComponent(
    componentContext: ComponentContext,
    createViewModel: () -> RuleDetailsViewModel,
) : ContentComponent, ComponentContext by componentContext {
    private val viewModel = retainedViewModel { createViewModel() }

    @Composable
    override fun Content() {
        RuleDetailsContainer(viewModel)
    }
}

fun interface RulesComponentFactory {
    fun create(componentContext: ComponentContext, output: (RulesOutput) -> Unit): ContentComponent
}

fun interface RuleDetailsComponentFactory {
    fun create(componentContext: ComponentContext, ruleId: String): ContentComponent
}
