dependencies {
    implementation(project(":engine"))
    testImplementation(testFixtures(project(":engine")))
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    System.getProperty("s2")?.let { systemProperty("s2", it) }
}
