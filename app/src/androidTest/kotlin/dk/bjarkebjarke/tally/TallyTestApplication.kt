package dk.bjarkebjarke.tally

import android.app.Application
import dagger.hilt.android.testing.CustomTestApplication

/**
 * M2-50.3: the Hilt test application of the flow tests; [FlowHarnessRule] runs the application's start-up work on
 * its graph.
 */
@CustomTestApplication(Application::class)
interface TallyTestApplication
