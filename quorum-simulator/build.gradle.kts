plugins { application }
description = "Virtual time, network, disk, and reproducible fault traces."

dependencies {
    "api"(project(":quorum-core"))
    "api"(project(":quorum-client"))
    "api"(project(":quorum-checker"))
    "implementation"(project(":quorum-storage")) // Pure snapshot codec; simulated storage performs no filesystem I/O.
    "implementation"("com.fasterxml.jackson.core:jackson-databind:2.21.9")
    "testImplementation"("net.jqwik:jqwik:1.9.3")
}
application {
    mainClass.set("io.github.yergaliuly.quorumlab.simulator.ChaosMain")
    applicationDefaultJvmArgs = listOf("-Xmx512m")
}
distributions { main { contents { from(rootProject.file("LICENSE")) } } }
tasks.withType<Test>().configureEach {
    systemProperty("jqwik.database", layout.buildDirectory.file("jqwik-database").get().asFile.absolutePath)
    systemProperty("quorumlab.commit", providers.environmentVariable("GITHUB_SHA").orElse("0".repeat(40)).get())
}
