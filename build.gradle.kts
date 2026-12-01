import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.wrapper.Wrapper
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.testing.jacoco.plugins.JacocoPluginExtension
import org.gradle.testing.jacoco.tasks.JacocoReport
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification

plugins {
    base
    jacoco
}
extensions.configure<JacocoPluginExtension> { toolVersion = "0.8.16" }

allprojects {
    group = "io.github.yergaliuly.quorumlab"
    version = "0.1.0-SNAPSHOT"
}

subprojects {
    apply(plugin = "java-library")
    apply(plugin = "jacoco")
    extensions.configure<JacocoPluginExtension> { toolVersion = "0.8.16" }

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(21)
    }

    dependencies {
        "testImplementation"(platform("org.junit:junit-bom:5.14.4"))
        "testImplementation"("org.junit.jupiter:junit-jupiter")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        testLogging {
            events("failed", "skipped")
            exceptionFormat = TestExceptionFormat.FULL
        }
    }
}

// Explicit aggregate tasks keep root commands useful as more modules gain code.
tasks.named("clean") {
    dependsOn(subprojects.map { it.tasks.named("clean") })
}

tasks.register("test") {
    group = "verification"
    description = "Runs the tests in every Java module."
    dependsOn(subprojects.map { it.tasks.named("test") })
}

tasks.named("check") {
    dependsOn(subprojects.map { it.tasks.named("check") })
}

tasks.named("build") {
    dependsOn(subprojects.map { it.tasks.named("build") })
}

// Aggregate test JVM observations of the actual core classes, without excluding difficult branches.
// Spawned NodeMain JVMs and Docker processes are not instrumented and are not falsely counted here.
val coreSources = project(":quorum-core").extensions.getByType<SourceSetContainer>()["main"]
val coreCoverageData = files(subprojects.map { it.layout.buildDirectory.file("jacoco/test.exec") })
val coreCoverageReport by tasks.registering(JacocoReport::class) {
    group = "verification"
    description = "Reports core coverage from all module test JVMs; real child JVMs are outside this dataset."
    dependsOn(subprojects.map { it.tasks.named("test") })
    executionData.from(provider { coreCoverageData.filter { it.exists() } })
    sourceDirectories.from(coreSources.allJava.srcDirs)
    classDirectories.from(coreSources.output.classesDirs)
    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(true)
    }
}
tasks.register<JacocoCoverageVerification>("verifyCoreCoverage") {
    group = "verification"
    description = "Requires at least90% line and80% branch coverage of all actual core classes."
    dependsOn(coreCoverageReport)
    executionData.from(provider { coreCoverageData.filter { it.exists() } })
    sourceDirectories.from(coreSources.allJava.srcDirs)
    classDirectories.from(coreSources.output.classesDirs)
    violationRules {
        rule {
            limit { counter = "LINE"; value = "COVEREDRATIO"; minimum = "0.90".toBigDecimal() }
            limit { counter = "BRANCH"; value = "COVEREDRATIO"; minimum = "0.80".toBigDecimal() }
        }
    }
}

tasks.named<Wrapper>("wrapper") {
    gradleVersion = "9.9.0"
    distributionType = Wrapper.DistributionType.BIN
    distributionSha256Sum = "0b00b0ffe07c4d4789c12d4935a44a7057d55774b7540bd4a3f76f336deb177a"
    networkTimeout = 60_000
}
