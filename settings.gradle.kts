pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

rootProject.name = "Manul"
include(":app")

// CI diagnostics: surface compiler/test error lines as GitHub Actions
// annotations, because the job log is not readable through the
// connector. Only error-looking lines are echoed; normal output is
// untouched.
try {
    val loggingManager = (gradle as org.gradle.api.internal.GradleInternal)
        .services.get(org.gradle.internal.logging.LoggingManagerInternal::class.java)
    loggingManager.addOutputEventListener { event ->
        val message = (event as? org.gradle.internal.logging.events.LogEvent)?.message
        if (message != null && (
                message.startsWith("e: ") ||
                    message.contains("FAILED") ||
                    message.contains("error:") ||
                    message.contains("What went wrong")
                )
        ) {
            message.lineSequence().take(5).forEach { line ->
                println("::error::$line")
            }
        }
    }
} catch (ignored: Exception) {
    // Diagnostics must never break the build itself.
}
