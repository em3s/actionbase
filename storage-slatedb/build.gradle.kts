dependencies {
    implementation(project(":engine"))
    implementation(libs.slatedb)
    implementation(libs.jna)
    testImplementation(testFixtures(project(":engine")))
    testRuntimeOnly(libs.junit.launcher)
}
