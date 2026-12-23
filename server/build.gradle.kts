plugins {
    alias(libs.plugins.kotlin.spring)
    alias(libs.plugins.spring.boot)
}

dependencies {
    implementation(platform(libs.spring.boot.bom))
    implementation(project(":engine"))
    implementation(libs.spring.webflux)
    implementation(libs.spring.actuator)
    runtimeOnly(libs.prometheus)
    runtimeOnly(project(":log-kafka"))
    runtimeOnly(project(":log-s2"))
    providers
        .gradleProperty("storage")
        .orNull
        ?.split(",")
        ?.forEach { runtimeOnly(project(":storage-$it")) }
    testImplementation(testFixtures(project(":engine")))
    testImplementation(libs.spring.test)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    val scenarios = layout.buildDirectory.file("scenarios.md")
    outputs.file(scenarios)
    doFirst { scenarios.get().asFile.delete() }
    inputs.dir("$rootDir/website/src/content/docs")
    systemProperty("storage", providers.gradleProperty("storage").getOrElse("memory"))
    inputs.file("$rootDir/website/public/AGENTS.md")
    systemProperties(providers.systemPropertiesPrefixedBy("actionbase.").get())
}
