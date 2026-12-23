package dk.bjarkebjarke.tally

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner
import dk.bjarkebjarke.tally.testing.android.keepNoHttpConnections

/**
 * M2-50.3: starts the instrumented app on the generated [TallyTestApplication] instead of the shipped application
 * class. It keeps no HTTP connection (M2-190, [keepNoHttpConnections]).
 */
class HiltTestRunner : AndroidJUnitRunner() {
    init {
        keepNoHttpConnections()
    }

    override fun newApplication(
        cl: ClassLoader?,
        className: String?,
        context: Context?,
    ): Application = super.newApplication(cl, TallyTestApplication_Application::class.java.name, context)
}
