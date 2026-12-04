package ru.restofleet.console.feature.auth.component.di

import org.koin.core.qualifier.named
import org.koin.dsl.module
import ru.restofleet.console.core.network.HttpQualifiers
import ru.restofleet.console.core.network.ServerEndpoint
import ru.restofleet.console.feature.auth.component.LoginComponent
import ru.restofleet.console.feature.auth.component.LoginComponentFactory
import ru.restofleet.console.feature.auth.data.AuthApi
import ru.restofleet.console.feature.auth.data.AuthRepositoryImpl
import ru.restofleet.console.feature.auth.data.CurrentUserRepositoryImpl
import ru.restofleet.console.feature.auth.data.MeApi
import ru.restofleet.console.feature.auth.domain.AuthRepository
import ru.restofleet.console.feature.auth.domain.CurrentUserRepository
import ru.restofleet.console.feature.auth.domain.Login
import ru.restofleet.console.feature.auth.domain.Logout
import ru.restofleet.console.feature.auth.domain.ObserveCurrentUser
import ru.restofleet.console.feature.auth.domain.ObserveSession
import ru.restofleet.console.feature.auth.domain.RestoreSession
import ru.restofleet.console.feature.auth.domain.SyncCurrentUser
import ru.restofleet.console.feature.auth.ui.viewmodel.LoginViewModel

val authModule = module {
    single { AuthApi(get(named(HttpQualifiers.BARE))) }
    single<AuthRepository> { AuthRepositoryImpl(get(), get(), get()) }
    single { MeApi(get(named(HttpQualifiers.AUTHORIZED))) }
    single<CurrentUserRepository> { CurrentUserRepositoryImpl(get(), get()) }
    factory { ObserveCurrentUser(get()) }
    factory { SyncCurrentUser(get()) }
    factory { Login(get()) }
    factory { Logout(get()) }
    factory { RestoreSession(get()) }
    factory { ObserveSession(get()) }
    single<LoginComponentFactory> {
        LoginComponentFactory { context, onLoggedIn ->
            val suggested = get<ServerEndpoint>().suggested
            LoginComponent(context, { router -> LoginViewModel(get(), router, suggestedServer = suggested) }, onLoggedIn)
        }
    }
}
