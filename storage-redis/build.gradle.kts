dependencies {
    implementation(project(":engine"))
    implementation(libs.lettuce)
    testImplementation(testFixtures(project(":engine")))
    testImplementation(libs.testcontainers)
    testRuntimeOnly(libs.junit.launcher)
}
