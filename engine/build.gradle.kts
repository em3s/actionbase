plugins {
    `java-library`
    `java-test-fixtures`
}

dependencies {
    api(platform(libs.spring.boot.bom))
    api(project(":codec"))
    api(libs.reactor)
    api(libs.jackson.kotlin)
    implementation(libs.slf4j)
    testFixturesApi(platform(libs.spring.boot.bom))
    testFixturesApi(testFixtures(project(":codec")))
    testFixturesApi(libs.junit)
    testRuntimeOnly(libs.junit.launcher)
}
