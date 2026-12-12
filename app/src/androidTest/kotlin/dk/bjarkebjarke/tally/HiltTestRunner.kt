package dk.bjarkebjarke.tally

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner

/**
 * M2-50.3: starts the instrumented app on the generated [TallyTestApplication] instead of the shipped application
 * class.
 */
class HiltTestRunner : AndroidJUnitRunner() {
    override fun newApplication(
        cl: ClassLoader?,
        className: String?,
        context: Context?,
    ): Application = super.newApplication(cl, TallyTestApplication_Application::class.java.name, context)
}
