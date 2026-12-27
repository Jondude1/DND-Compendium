import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
}

dependencies {
    api(project(":rules"))
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    // Works on the JVM and on Android, so the host can run on the DM's phone or a home server.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation(kotlin("test"))
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17; allWarningsAsErrors = true } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

tasks.test {
    useJUnitPlatform()
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.SHORT }
    addTestListener(object : TestListener {
        override fun beforeSuite(s: TestDescriptor) {}
        override fun beforeTest(t: TestDescriptor) {}
        override fun afterTest(t: TestDescriptor, r: TestResult) {}
        override fun afterSuite(s: TestDescriptor, r: TestResult) {
            if (s.parent == null) println("${r.testCount} tests, ${r.successfulTestCount} passed, ${r.failedTestCount} failed, ${r.skippedTestCount} skipped")
        }
    })
}
