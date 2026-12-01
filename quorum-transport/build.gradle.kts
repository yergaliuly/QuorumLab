import com.google.protobuf.gradle.*

plugins { id("com.google.protobuf") version "0.10.1" }

description = "Peer RPC serialization and network transport adapters."

dependencies {
    "api"(project(":quorum-core"))
    "api"("com.google.protobuf:protobuf-java:4.36.2")
    "implementation"("io.grpc:grpc-netty-shaded:1.86.0")
    "implementation"("io.grpc:grpc-protobuf:1.86.0")
    "implementation"("io.grpc:grpc-stub:1.86.0")
}

sourceSets { main { proto { srcDir(rootProject.file("proto")) } } }
protobuf {
    protoc { artifact = "com.google.protobuf:protoc:4.36.2" }
    plugins { id("grpc") { artifact = "io.grpc:protoc-gen-grpc-java:1.86.0" } }
    generateProtoTasks { all().configureEach { plugins { id("grpc") } } }
}
