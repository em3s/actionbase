plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

dependencyResolutionManagement {
    repositories { mavenCentral() }
}

rootProject.name = "actionbase"

rootDir
    .listFiles { module -> module.resolve("build.gradle.kts").exists() }
    .orEmpty()
    .forEach { include(it.name) }
