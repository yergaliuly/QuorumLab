plugins { application }
description = "Reproducible workloads and benchmark result processing."
dependencies {
    implementation(project(":quorum-client"))
    implementation(project(":quorum-checker"))
    implementation(testFixtures(project(":quorum-integration")))
    implementation("com.fasterxml.jackson.core:jackson-databind:2.21.9")
}
application {
    mainClass.set("io.github.yergaliuly.quorumlab.bench.BenchMain")
    applicationDefaultJvmArgs = listOf("-Xmx1g")
}
distributions { main { contents { from(rootProject.file("LICENSE")) } } }
