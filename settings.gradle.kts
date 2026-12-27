pluginManagement {
    repositories { gradlePluginPortal(); google(); mavenCentral() }
    // This sandbox cannot resolve plugin marker artifacts (portal redirect 404s),
    // so map the Kotlin plugin ids straight to their real modules.
    resolutionStrategy {
        eachPlugin {
            when (requested.id.id) {
                "org.jetbrains.kotlin.jvm" ->
                    useModule("org.jetbrains.kotlin:kotlin-gradle-plugin:${requested.version}")
                "org.jetbrains.kotlin.plugin.serialization" ->
                    useModule("org.jetbrains.kotlin:kotlin-serialization:${requested.version}")
            }
        }
    }
}
dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}
rootProject.name = "dnd-compendium"
include(":rules")
include(":campaign")
include(":seats")
include(":host")

// The app needs the Android SDK. Without one, everything else still builds.
if (System.getenv("ANDROID_HOME") != null || System.getenv("ANDROID_SDK_ROOT") != null || file("local.properties").exists()) include(":app")
