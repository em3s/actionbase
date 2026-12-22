val excluded =
    file("tests.txt")
        .readLines()
        .map { line -> line.split("|").map { it.trim() } }
        .filter { it.size == 3 && it[1] in setOf("removed", "internal") && "#" !in it[0] }
        .map { "**/${it[0]}" }

val core: SourceSet by sourceSets.creating { from("core") }
val corejava: SourceSet by sourceSets.creating { from("core-java", "corejava") }
val codecjava: SourceSet by sourceSets.creating { from("codec-java", "codecjava") }

val serverShims: SourceSet by sourceSets.creating {
    kotlin.setSrcDirs(listOf("src/server/kotlin", "carried/engine/src/main/kotlin/com/kakao/actionbase/engine/queue", "carried/server/src/main/kotlin"))
    resources.setSrcDirs(listOf("src/server/resources"))
}
val testServer: SourceSet by sourceSets.creating {
    kotlin.setSrcDirs(listOf("v3/server/src/test/kotlin", "v3/server/src/testFixtures/kotlin", "v3/core/src/testFixtures/kotlin", "src/test/kotlin"))
    resources.setSrcDirs(listOf("v3/server/src/test/resources", "src/test/resources"))
    listOf(java, kotlin).forEach { it.exclude(excluded) }
}

fun SourceSet.from(
    module: String,
    shims: String = module,
) {
    java.setSrcDirs(listOf("carried/$module/src/main/java", "src/$shims/java"))
    kotlin.setSrcDirs(listOf("carried/$module/src/main", "src/$shims"))
    resources.setSrcDirs(listOf("carried/$module/src/main/resources"))
}

val v3 = listOf("core", "core-java", "codec-java")

sourceSets.test {
    java.setSrcDirs(v3.flatMap { listOf("v3/$it/src/test/java", "v3/$it/src/testFixtures/java") } + "src/test/java")
    kotlin.setSrcDirs(v3.flatMap { listOf("v3/$it/src/test", "v3/$it/src/testFixtures") } + "src/test")
    resources.setSrcDirs(v3.flatMap { listOf("v3/$it/src/test/resources", "v3/$it/src/testFixtures/resources") } + "src/test/resources")
    listOf(java, kotlin).forEach { it.exclude(excluded) }
}

kotlin.compilerOptions {
    allWarningsAsErrors = false
    freeCompilerArgs.addAll("-Xfriend-paths=$rootDir/codec/build/libs/codec-$version.jar,$rootDir/codec/build/classes/kotlin/main", "-Xsuppress-version-warnings")
}

dependencies {
    listOf(core, corejava, codecjava).forEach {
        it.implementationConfigurationName(project(":codec"))
        it.implementationConfigurationName(libs.jackson2.yaml)
        it.implementationConfigurationName(libs.jackson2.kotlin)
    }
    core.runtimeOnlyConfigurationName(project(":engine"))
    corejava.implementationConfigurationName(core.output)
    corejava.implementationConfigurationName(libs.lz4)
    corejava.implementationConfigurationName("org.slf4j:slf4j-api:2.0.17")
    codecjava.implementationConfigurationName(core.output)
    corejava.compileOnlyConfigurationName("org.immutables:value-annotations:2.9.3")
    corejava.annotationProcessorConfigurationName("org.immutables:value:2.9.3")

    implementation(project(":engine"))
    implementation(libs.jackson2.yaml)
    implementation(libs.jackson2.kotlin)

    serverShims.implementationConfigurationName(platform(libs.spring.boot.bom))
    listOf(":codec", ":engine", ":server").forEach { serverShims.implementationConfigurationName(project(it)) }
    listOf(":log-kafka", ":log-s2", ":storage-redis", ":storage-slatedb").forEach { serverShims.runtimeOnlyConfigurationName(project(it)) }
    serverShims.implementationConfigurationName(libs.spring.webflux)
    serverShims.implementationConfigurationName(libs.spring.test)

    listOf(core, corejava, serverShims).forEach { testServer.implementationConfigurationName(it.output) }
    testServer.implementationConfigurationName(libs.jackson2.yaml)
    testServer.implementationConfigurationName(libs.jackson2.kotlin)
    testServer.implementationConfigurationName(libs.junit.launcher)
    testServer.implementationConfigurationName(kotlin("test-junit5"))

    testImplementation(core.output)
    testImplementation(corejava.output)
    testImplementation(codecjava.output)
    testImplementation(platform("org.junit:junit-bom:5.10.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.junit.platform:junit-platform-launcher")
    testImplementation(kotlin("test"))
}

configurations {
    named(testServer.implementationConfigurationName) { extendsFrom(getByName(serverShims.implementationConfigurationName)) }
    named(testServer.runtimeOnlyConfigurationName) { extendsFrom(getByName(serverShims.runtimeOnlyConfigurationName)) }
}

tasks.withType<ProcessResources>().configureEach { if ("Test" in name) from("tests.txt") }

tasks.register<Test>("testServer") {
    testClassesDirs = testServer.output.classesDirs
    classpath = testServer.runtimeClasspath
    environment("AB_TENANT", "legacy")
}

tasks.withType<Test>().configureEach {
    ignoreFailures = true
    useJUnitPlatform()
    systemProperty("junit.jupiter.extensions.autodetection.enabled", true)
    val methods = layout.buildDirectory.file("methods-$name.tsv").get().asFile
    systemProperty("legacy.methods", methods)
    doFirst { methods.delete() }
}
