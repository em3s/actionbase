dependencies {
    implementation(project(":engine"))
    implementation(libs.hbase) { exclude("org.apache.logging.log4j") }
    implementation(libs.hadoop.api)
    runtimeOnly(libs.hadoop.runtime)
    testImplementation(testFixtures(project(":engine")))
    testRuntimeOnly(libs.junit.launcher)
}
