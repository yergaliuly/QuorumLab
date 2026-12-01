plugins { application }
description = "Local showcase controller; never a production-node dependency."
dependencies {
    implementation(testFixtures(project(":quorum-integration")))
    implementation(project(":quorum-simulator"))
    implementation("com.fasterxml.jackson.core:jackson-databind:2.21.9")
}
application {
    mainClass.set("io.github.yergaliuly.quorumlab.lab.LabMain")
    // WSL localhost relay can miss an IPv4-mapped IPv6 listener. This local API binds IPv4 only.
    applicationDefaultJvmArgs = listOf("-Xmx512m", "-Djava.net.preferIPv4Stack=true")
}
tasks.withType<Test>().configureEach {
    systemProperty("quorumlab.regressions", rootProject.file("quorum-simulator/src/test/resources/regressions").absolutePath)
    systemProperty("quorumlab.evidence", rootProject.file("docs/evidence/m8").absolutePath)
}
tasks.named<Test>("test") { useJUnitPlatform { excludeTags("docker") } }
tasks.register<Test>("dockerTest") {
    group = "verification"
    description = "Exercises the showcase HTTP API against actual private Docker nodes."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("docker") }
    val checker = providers.gradleProperty("externalChecker")
    inputs.file(checker).withPropertyName("externalCheckerExecutable")
    outputs.upToDateWhen { false }
    outputs.doNotCacheIf("Actual showcase scenario must execute") { true }
    doFirst {
        check(checker.isPresent) { "Pass -PexternalChecker=/absolute/path/to/quorumlab-porcupine" }
        systemProperty("quorumlab.externalChecker", checker.get())
        systemProperty("quorumlab.networkReports", layout.buildDirectory.dir("reports/showcase-clusters").get().asFile.absolutePath)
    }
}
distributions { main { contents {
    from(rootProject.file("LICENSE"))
    from(rootProject.file("quorum-simulator/src/test/resources/regressions")) { into("regressions") }
    from(rootProject.file("docs/evidence/m8")) {
        include("acceptance-final.json", "benchmarks/aggregate.json", "benchmarks/physical-host.json")
        into("evidence")
    }
} } }
