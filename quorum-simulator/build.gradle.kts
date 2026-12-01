description = "Virtual time, network, disk, and reproducible fault traces."

dependencies {
    "api"(project(":quorum-core"))
    "api"(project(":quorum-client"))
    "api"(project(":quorum-checker"))
    "implementation"(project(":quorum-storage")) // Pure snapshot codec; simulated storage performs no filesystem I/O.
}
