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
include(":app", ":home")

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

// Surface the exact build failure chain as annotations too: compiler
// errors do not always pass through the log listener above.
gradle.buildFinished(object : org.gradle.api.Action<org.gradle.BuildResult> {
    override fun execute(buildResult: org.gradle.BuildResult) {
    // Name failing unit tests exactly; the HTML report is unreachable.
    try {
        val resultsDir = java.io.File("app/build/test-results/testDebugUnitTest")
        resultsDir.listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
            val text = file.readText()
            Regex("""<testcase name="([^"]+)" classname="([^"]+)"[^>]*>(.*?)</testcase>""", RegexOption.DOT_MATCHES_ALL)
                .findAll(text).forEach { match ->
                    if (match.groupValues[3].contains("<failure") || match.groupValues[3].contains("<error")) {
                        println("::error::FAILING TEST ${match.groupValues[2]}.${match.groupValues[1]}")
                        Regex("""message="([^"]{0,300})"""").find(match.groupValues[3])?.let {
                            println("::error::${it.groupValues[1]}")
                        }
                    }
                }
        }
    } catch (ignored: Exception) {
    }
    var failure: Throwable? = buildResult.failure
    var depth = 0
    while (failure != null && depth < 6) {
        failure.message?.lineSequence()?.take(25)?.forEach { line ->
            if (line.isNotBlank()) println("::error::${line.take(500)}")
        }
        failure = failure.cause
        depth++
    }
    }
})
