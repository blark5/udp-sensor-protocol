plugins {
    id("java")
    application
    id("com.gradleup.shadow") version "9.2.2"
}

group = "io.github.blark5"
version = "1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

dependencies {
    implementation(project(":shared"))
    implementation("com.fasterxml.jackson.core:jackson-databind:2.22.3")
    implementation("org.slf4j:slf4j-api:2.0.20")
    implementation("ch.qos.logback:logback-classic:1.6.5")
    testImplementation(platform("org.junit:junit-bom:5.10.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.shadowJar {
    archiveFileName.set("server.jar")

    mergeServiceFiles()
    filesMatching("META-INF/services/**") {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
    }
}
application {
    mainClass.set("pks.server.ServerMain")
}

tasks.named<JavaExec>("run") {
    standardInput = System.`in`
}

// Subproject test tasks do not inherit the root project configuration.
tasks.test {
    useJUnitPlatform()
    systemProperty("LOG_FILE", layout.buildDirectory.file("test-logs/server.log").get().asFile.absolutePath)
}
