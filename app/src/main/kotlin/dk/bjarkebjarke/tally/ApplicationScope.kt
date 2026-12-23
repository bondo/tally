package dk.bjarkebjarke.tally

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Qualifier
import javax.inject.Singleton

/**
 * The application-wide [CoroutineScope], for work that must outlive the screen that started it (checklist section 5),
 * such as sign-out's steps 2 to 5 (M1-14). Its `SupervisorJob` keeps one failed child from ending the others.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

/**
 * The dispatchers the app's modules run work on, injected rather than named where they are used (M1-202, detekt
 * InjectDispatcher), so a test can give its own: [io] for files, [default] for the application scope
 * and the open list's reading and sorting.
 */
class AppDispatchers(
    val io: CoroutineDispatcher = Dispatchers.IO,
    val default: CoroutineDispatcher = Dispatchers.Default,
)

/** Its own module, so a test that replaces the session (SignInAndSignOutWiringTest) keeps it (M1-88). */
@Module
@InstallIn(SingletonComponent::class)
object ApplicationScopeModule {
    @Provides
    fun appDispatchers(): AppDispatchers = AppDispatchers()

    @Provides
    @Singleton
    @ApplicationScope
    fun applicationScope(dispatchers: AppDispatchers): CoroutineScope =
        CoroutineScope(SupervisorJob() + dispatchers.default)
}
