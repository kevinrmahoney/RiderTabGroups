import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask.FailureLevel

plugins {
    kotlin("jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "dev.tabgroups"
version = "0.5.0"

val riderPath: String by project

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    // The plugin only uses the shared platform, so it is compiled and tested
    // against IntelliJ, then verified against and run in the installed Rider.
    intellijPlatform {
        intellijIdea("2026.3.2")
        testFramework(TestFrameworkType.Platform)
        pluginVerifier()
    }
    testImplementation("junit:junit:4.13.2")
}

kotlin { jvmToolchain(25) }

intellijPlatform {
    buildSearchableOptions = false
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "263"
            // Relies on platform internals, so do not claim future versions.
            untilBuild = "263.*"
        }
    }
    pluginVerification {
        ides { local(file(riderPath)) }
        // INTERNAL_API_USAGES is left out: hiding tabs needs JBTabsImpl. Those uses are still reported.
        failureLevel = listOf(
            FailureLevel.COMPATIBILITY_PROBLEMS,
            FailureLevel.INVALID_PLUGIN,
            FailureLevel.MISSING_DEPENDENCIES,
            FailureLevel.OVERRIDE_ONLY_API_USAGES,
            FailureLevel.NON_EXTENDABLE_API_USAGES,
        )
    }
}

val runRider by intellijPlatformTesting.runIde.registering {
    localPath = file(riderPath)
}

tasks.test {
    // Rider's current UI, which decides when tab buttons are drawn. Tests default to the old one.
    systemProperty("ide.experimental.ui", "true")
}
