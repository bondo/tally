plugins {
    alias(libs.plugins.tally.android.test)
}

// M2-64 (M2.md section 7, F13): a self-instrumenting test module. An :app androidTest runs in the app's process and cannot
// outlive its death; this module's tests run in their own process, drive the benchmark build (R8 as shipped, emulator suite,
// test tags as resource ids) with UiAutomator, and kill the app's process for real. Never shipped.
android {
    namespace = "dk.bjarkebjarke.tally.processdeath"
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

    buildTypes {
        create("benchmark") {
            // The app's benchmark build is the target; its debug-signed variant needs the same signing here.
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
}

dependencies {
    implementation(libs.androidx.test.junit)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.uiautomator)
    implementation(libs.junit4)
    // The module's own process seeds and reads the Auth emulator through M2-50's helper.
    implementation(project(":core:testing-android"))
}
