plugins { `java-test-fixtures` }

description = "Real-process cluster and fault-injection tests."

dependencies {
    testFixturesApi(project(":quorum-client"))
    testFixturesApi(project(":quorum-checker"))
    testFixturesApi("com.fasterxml.jackson.core:jackson-databind:2.21.9")
    testFixturesImplementation("org.testcontainers:testcontainers:2.0.5")
    "testImplementation"(project(":quorum-core"))
    "testImplementation"(project(":quorum-storage"))
    "testImplementation"(project(":quorum-kv"))
    "testImplementation"(project(":quorum-client"))
    "testImplementation"(project(":quorum-checker"))
    "testImplementation"(project(":quorum-simulator"))
    "testImplementation"("com.fasterxml.jackson.core:jackson-databind:2.21.9")
    "testImplementation"("org.testcontainers:testcontainers:2.0.5")
}

// Keep real WAL integration files on the same filesystem as the verified Linux snapshot.
tasks.withType<Test>().configureEach {
    dependsOn(":quorum-node:installDist")
    systemProperty("quorumlab.nodeHome", rootProject.layout.projectDirectory.dir("quorum-node/build/install/quorum-node").asFile.absolutePath)
    val testFiles = layout.buildDirectory.dir("tmp/test-files")
    systemProperty("java.io.tmpdir", testFiles.get().asFile.absolutePath)
    doFirst { check(testFiles.get().asFile.mkdirs() || testFiles.get().asFile.isDirectory) }
}

tasks.named<Test>("test") { useJUnitPlatform { excludeTags("docker", "external") } }
tasks.register<Test>("externalTest") {
    description = "Runs the required external Porcupine gate; missing executable fails."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("external") }
    val checker = providers.gradleProperty("externalChecker")
    inputs.file(checker).withPropertyName("externalCheckerExecutable")
    outputs.upToDateWhen { false }
    outputs.doNotCacheIf("Required external checker gate executes its actual binary") { true }
    systemProperty("quorumlab.externalReports", layout.buildDirectory.dir("reports/external").get().asFile.absolutePath)
    doFirst {
        check(checker.isPresent) { "Pass -PexternalChecker=/absolute/path/to/quorumlab-porcupine" }
        systemProperty("quorumlab.externalChecker", checker.get())
    }
}
tasks.register<Test>("dockerTest") {
    description = "Runs the required isolated Docker cluster gate (fails if Docker is unavailable)."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("docker") }
    systemProperty("quorumlab.dockerImage", providers.gradleProperty("dockerImage").getOrElse("quorumlab:local"))
    systemProperty("quorumlab.networkReports", layout.buildDirectory.dir("reports/network").get().asFile.absolutePath)
    val checker = providers.gradleProperty("externalChecker")
    inputs.file(checker).withPropertyName("externalCheckerExecutable")
    outputs.upToDateWhen { false }
    outputs.doNotCacheIf("Required Docker gate observes live containers and image content") { true }
    doFirst {
        check(checker.isPresent) { "Docker fault histories require -PexternalChecker=/absolute/path/to/quorumlab-porcupine" }
        systemProperty("quorumlab.externalChecker", checker.get())
    }
}
