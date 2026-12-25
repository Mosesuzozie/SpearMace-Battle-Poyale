plugins {
    java
}

group = "com.kings"
version = "1.0.0"

// IMPORTANT: build with JDK 25. The FancyNpcs 2.12.1 jar in libs/ is Java 25 bytecode (class version 69), which a JDK 21
// javac cannot read. The plugin itself is emitted as Java 21 bytecode and runs on any Java 21+ server.
java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    // Paper 1.21.11 (includes Adventure, MiniMessage and the native Dialog API).
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    // Verified-against jars shipped in libs/ (copied from the files you uploaded). Both are runtime soft-dependencies.
    compileOnly(files("libs/FancyNpcs-2_12_1.jar"))
    compileOnly(files("libs/PracticeBotPlus-2_1_0.jar"))
}

tasks {
    withType<JavaCompile> { options.encoding = "UTF-8" }
    processResources {
        filteringCharset = "UTF-8"
        filesMatching("plugin.yml") { expand("version" to project.version) }
    }
    jar { archiveFileName.set("KingsSpearMaceBR-${project.version}.jar") }

    // Dependency-free logic tests (queue locking, parties, kits, rewards, security). No Paper needed.
    val logicTest by registering(JavaExec::class) {
        group = "verification"
        classpath = sourceSets["main"].output + sourceSets["test"].output
        mainClass.set("com.kings.battleroyale.TestMain")
        dependsOn("testClasses")
    }
}
