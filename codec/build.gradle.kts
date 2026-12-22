import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { `java-test-fixtures` }

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_1_8
        freeCompilerArgs.add("-Xjdk-release=1.8")
    }
}

tasks.withType<JavaCompile>().configureEach { options.release = 8 }

tasks.test {
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(8) }
}

dependencies {
    implementation(libs.lz4)
    compileOnly(libs.jackson.annotations)

    testFixturesApi(libs.jackson2.yaml)
    testFixturesApi(libs.jackson2.kotlin)
    testFixturesApi(libs.junit5)
    testRuntimeOnly(libs.junit5.launcher)
}
