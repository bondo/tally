package dk.bjarkebjarke.tally.data

import androidx.test.runner.AndroidJUnitRunner
import dk.bjarkebjarke.tally.testing.android.keepNoHttpConnections

/** M2-190: the runner of this module's instrumented tests; it keeps no HTTP connection ([keepNoHttpConnections]). */
class DataTestRunner : AndroidJUnitRunner() {
    init {
        keepNoHttpConnections()
    }
}
