description = "Deterministic KV state machine, revisions, and client deduplication."

dependencies {
    "api"(project(":quorum-core"))
    "testImplementation"("net.jqwik:jqwik:1.9.3")
}

tasks.withType<Test>().configureEach {
    systemProperty("jqwik.database", layout.buildDirectory.file("jqwik-database").get().asFile.absolutePath)
}
