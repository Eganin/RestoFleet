package ru.restofleet.console.feature.profiles.component.di

import org.koin.core.qualifier.named
import org.koin.dsl.module
import ru.restofleet.console.core.network.HttpQualifiers
import ru.restofleet.console.feature.profiles.component.ProfileEditorComponent
import ru.restofleet.console.feature.profiles.component.ProfileEditorComponentFactory
import ru.restofleet.console.feature.profiles.component.ProfilesComponent
import ru.restofleet.console.feature.profiles.component.ProfilesComponentFactory
import ru.restofleet.console.feature.profiles.data.JsonProfileCodec
import ru.restofleet.console.feature.profiles.data.ProfilesApi
import ru.restofleet.console.feature.profiles.data.ProfilesRepositoryImpl
import ru.restofleet.console.feature.profiles.domain.LoadApplied
import ru.restofleet.console.feature.profiles.domain.LoadProfileEditor
import ru.restofleet.console.feature.profiles.domain.LoadProfileTree
import ru.restofleet.console.feature.profiles.domain.ProfileCodec
import ru.restofleet.console.feature.profiles.domain.ProfileEditor
import ru.restofleet.console.feature.profiles.domain.ProfileRef
import ru.restofleet.console.feature.profiles.domain.ProfileScope
import ru.restofleet.console.feature.profiles.domain.ProfilesRepository
import ru.restofleet.console.feature.profiles.domain.SaveProfile
import ru.restofleet.console.feature.profiles.ui.editor.ProfileEditorViewModel
import ru.restofleet.console.feature.profiles.ui.viewmodel.ProfilesViewModel

val profilesModule = module {
    single { ProfilesApi(get(named(HttpQualifiers.AUTHORIZED))) }
    single<ProfilesRepository> { ProfilesRepositoryImpl(get()) }
    single<ProfileCodec> { JsonProfileCodec() }
    factory { ProfileEditor(get()) }
    factory { LoadProfileTree(get()) }
    factory { LoadProfileEditor(get()) }
    factory { LoadApplied(get()) }
    factory { SaveProfile(get(), get()) }
    single<ProfilesComponentFactory> {
        ProfilesComponentFactory { context, output -> ProfilesComponent(context, { router -> ProfilesViewModel(get(), router) }, output) }
    }
    single<ProfileEditorComponentFactory> {
        ProfileEditorComponentFactory { context, scope, ref, title ->
            val layerRef = ProfileRef(ProfileScope.entries.first { it.wire == scope }, ref)
            ProfileEditorComponent(context) { ProfileEditorViewModel(layerRef, title, get(), get(), get(), get(), get()) }
        }
    }
}
