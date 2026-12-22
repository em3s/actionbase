dependencies {
    implementation(project(":engine"))
    implementation(libs.kafka)
    testImplementation(testFixtures(project(":engine")))
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    System.getProperty("kafka")?.let { systemProperty("kafka", it) }
}
