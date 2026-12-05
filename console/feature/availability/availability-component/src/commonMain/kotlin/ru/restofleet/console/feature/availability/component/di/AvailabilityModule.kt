package ru.restofleet.console.feature.availability.component.di

import org.koin.core.qualifier.named
import org.koin.dsl.module
import ru.restofleet.console.core.network.HttpQualifiers
import ru.restofleet.console.feature.availability.component.AvailabilityComponent
import ru.restofleet.console.feature.availability.component.AvailabilityComponentFactory
import ru.restofleet.console.feature.availability.data.AvailabilityApi
import ru.restofleet.console.feature.availability.data.AvailabilityRepositoryImpl
import ru.restofleet.console.feature.availability.domain.AvailabilityRepository
import ru.restofleet.console.feature.availability.domain.LoadAvailability
import ru.restofleet.console.feature.availability.ui.viewmodel.AvailabilityViewModel

val availabilityModule = module {
    single { AvailabilityApi(get(named(HttpQualifiers.AUTHORIZED))) }
    single<AvailabilityRepository> { AvailabilityRepositoryImpl(get()) }
    factory { LoadAvailability(get(), get()) }
    single<AvailabilityComponentFactory> {
        AvailabilityComponentFactory { context, output ->
            AvailabilityComponent(context, { router -> AvailabilityViewModel(get(), router) }, output)
        }
    }
}
