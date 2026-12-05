package ru.restofleet.console.feature.rules.component.di

import org.koin.core.qualifier.named
import org.koin.dsl.module
import ru.restofleet.console.core.network.HttpQualifiers
import ru.restofleet.console.feature.rules.component.RuleDetailsComponent
import ru.restofleet.console.feature.rules.component.RuleDetailsComponentFactory
import ru.restofleet.console.feature.rules.component.RulesComponent
import ru.restofleet.console.feature.rules.component.RulesComponentFactory
import ru.restofleet.console.feature.rules.data.RulesApi
import ru.restofleet.console.feature.rules.data.RulesRepositoryImpl
import ru.restofleet.console.feature.rules.domain.DeleteRule
import ru.restofleet.console.feature.rules.domain.LoadRules
import ru.restofleet.console.feature.rules.domain.RulesRepository
import ru.restofleet.console.feature.rules.domain.SaveRule
import ru.restofleet.console.feature.rules.domain.ValidateRule
import ru.restofleet.console.feature.rules.ui.details.RuleDetailsViewModel
import ru.restofleet.console.feature.rules.ui.viewmodel.RulesViewModel

val rulesModule = module {
    single { RulesApi(get(named(HttpQualifiers.AUTHORIZED))) }
    single<RulesRepository> { RulesRepositoryImpl(get()) }
    factory { ValidateRule() }
    factory { LoadRules(get()) }
    factory { SaveRule(get(), get()) }
    factory { DeleteRule(get()) }
    single<RulesComponentFactory> {
        RulesComponentFactory { context, output -> RulesComponent(context, { router -> RulesViewModel(get(), router) }, output) }
    }
    single<RuleDetailsComponentFactory> {
        RuleDetailsComponentFactory { context, ruleId ->
            RuleDetailsComponent(context) { RuleDetailsViewModel(ruleId, get(), get(), get(), get()) }
        }
    }
}
