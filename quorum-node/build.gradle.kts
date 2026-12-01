plugins { application }
description = "Node event loop, effect execution, and client API."
dependencies {
    "implementation"(project(":quorum-core"))
    "implementation"(project(":quorum-storage"))
    "implementation"(project(":quorum-kv"))
    "implementation"(project(":quorum-transport"))
    "implementation"(project(":quorum-client"))
    "implementation"("com.fasterxml.jackson.core:jackson-databind:2.21.9")
}
application { mainClass.set("io.github.yergaliuly.quorumlab.node.NodeMain") }
distributions { main { contents { from(rootProject.file("LICENSE")) } } }
tasks.withType<Test>().configureEach {
    val testFiles = layout.buildDirectory.dir("tmp/test-files")
    systemProperty("java.io.tmpdir", testFiles.get().asFile.absolutePath)
    doFirst { check(testFiles.get().asFile.mkdirs() || testFiles.get().asFile.isDirectory) }
}
