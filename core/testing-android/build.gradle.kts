plugins {
    alias(libs.plugins.tally.android.library)
}

// M2-50: the Auth and Firestore emulator REST calls shared by the androidTest source sets of :core:data and :app.
// Not shipped: only androidTestImplementation depends on it. A JVM :core:testing cannot hold it (org.json is Android's).
android {
    namespace = "dk.bjarkebjarke.tally.testing.android"
}

dependencies {
    api(libs.kotlinx.coroutines.core) // SlowLink's answers
    // #1009 R1-01: the REST helper's timeout, on the JVM with a fake connection (the test JVM blocks every socket).
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
