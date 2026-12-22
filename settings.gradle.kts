// Maven Central's own host answers a share of requests from shared cloud IPs with HTTP 429, and Gradle
// disables a repository for the whole build once one request runs out of retries. So artifacts come from
// Google's mirror of Maven Central first, and google() is asked only for the groups it hosts.
// mavenCentral() is used only for artifacts the mirror does not have (a 404 there). If the mirror itself
// keeps failing until its retries run out, the build fails; it does not fall through to mavenCentral().
// In pluginManagement the Gradle Plugin Portal comes before mavenCentral() as well, so there Central is asked last (issue 870).
// Checked by scripts/check_gradle_repos.py.
pluginManagement {
    // M1-46: convention plugins (tally.*), so no build script configures other projects.
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        maven("https://maven-central.storage-download.googleapis.com/maven2") { name = "MavenCentralMirror" }
        // Before mavenCentral(): plugin markers are on the portal only, and a 429 from Central ends the search (issue 870).
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        maven("https://maven-central.storage-download.googleapis.com/maven2") { name = "MavenCentralMirror" }
        mavenCentral()
    }
}

rootProject.name = "tally"

include(":app", ":core:data", ":core:domain", ":core:testing", ":core:testing-android", ":processdeath")
