package ru.restofleet.console.feature.reports.component.di

import org.koin.core.qualifier.named
import org.koin.dsl.module
import ru.restofleet.console.core.network.HttpQualifiers
import ru.restofleet.console.feature.reports.component.ReportsComponent
import ru.restofleet.console.feature.reports.component.ReportsComponentFactory
import ru.restofleet.console.feature.reports.data.ReportsApi
import ru.restofleet.console.feature.reports.data.ReportsRepositoryImpl
import ru.restofleet.console.feature.reports.domain.ExportReportCsv
import ru.restofleet.console.feature.reports.domain.LoadAudit
import ru.restofleet.console.feature.reports.domain.LoadReport
import ru.restofleet.console.feature.reports.domain.LoadReportRestaurants
import ru.restofleet.console.feature.reports.domain.ReportsRepository
import ru.restofleet.console.feature.reports.ui.viewmodel.ReportsViewModel

val reportsModule = module {
    single { ReportsApi(get(named(HttpQualifiers.AUTHORIZED))) }
    single<ReportsRepository> { ReportsRepositoryImpl(get()) }
    factory { LoadReportRestaurants(get()) }
    factory { LoadReport(get(), get()) }
    factory { ExportReportCsv(get(), get()) }
    factory { LoadAudit(get(), get()) }
    single<ReportsComponentFactory> {
        ReportsComponentFactory { context, initialTab, output ->
            ReportsComponent(context, { router -> ReportsViewModel(initialTab, get(), get(), get(), get(), get(), router) }, output)
        }
    }
}
