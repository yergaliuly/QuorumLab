description = "Real-process cluster and fault-injection tests."

dependencies {
    "testImplementation"(project(":quorum-core"))
    "testImplementation"(project(":quorum-storage"))
    "testImplementation"(project(":quorum-kv"))
    "testImplementation"(project(":quorum-client"))
    "testImplementation"(project(":quorum-checker"))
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

tasks.named<Test>("test") { useJUnitPlatform { excludeTags("docker") } }
tasks.register<Test>("dockerTest") {
    description = "Runs the required isolated Docker cluster gate (fails if Docker is unavailable)."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("docker") }
    systemProperty("quorumlab.dockerImage", providers.gradleProperty("dockerImage").getOrElse("quorumlab:local"))
}
