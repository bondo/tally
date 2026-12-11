plugins {
    alias(libs.plugins.tally.android.library)
}

// M2-50: the Auth and Firestore emulator REST calls shared by the androidTest source sets of :core:data and :app.
// Not shipped: only androidTestImplementation depends on it. A JVM :core:testing cannot hold it (org.json is Android's).
android {
    namespace = "dk.bjarkebjarke.tally.testing.android"
}
