import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.4.20"
    kotlin("plugin.serialization") version "2.4.20"
    id("org.jetbrains.compose") version "1.12.2"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20"
}

group = "com.ftpmgr"
version = "1.0.0"

kotlin {
    jvmToolchain(27)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

tasks.withType<JavaCompile>().configureEach {
    sourceCompatibility = "21"
    targetCompatibility = "21"
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.materialIconsExtended)
    implementation("io.github.moriafly:salt-ui:3.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.10.0")
    implementation("net.java.dev.jna:jna:5.18.1")
    implementation("net.java.dev.jna:jna-platform:5.18.1")
    testImplementation(kotlin("test"))
}

tasks.register<Jar>("fatJar") {
    group = "build"
    archiveBaseName.set("ftp-manager-fat")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest { attributes["Main-Class"] = "com.ftpmgr.MainKt" }
    from(sourceSets["main"].output)
    from({
        configurations.runtimeClasspath.get().filter { it.name.endsWith("jar") }.map { zipTree(it) }
    })
}

tasks.register("printClasspath") {
    doLast { println("CLASSPATH=" + sourceSets["main"].runtimeClasspath.asPath) }
}

tasks.register<JavaExec>("selftest") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.ftpmgr.HeadlessCheck")
    jvmArgs("-Dfile.encoding=UTF-8")
}

compose.desktop {
    application {
        mainClass = "com.ftpmgr.MainKt"
        jvmArgs += listOf("-Dfile.encoding=UTF-8", "-Dsun.java2d.uiScale.enabled=true")
        nativeDistributions {
            targetFormats(TargetFormat.AppImage)
            packageName = "FTP管理器"
            packageVersion = "1.0.0"
            description = "FTP Server Manager powered by SaltUI"
            vendor = "FTP管理器"
            modules("java.net.http", "java.management", "jdk.unsupported")
            windows {
                menu = false
                shortcut = false
                dirChooser = false
                perUserInstall = true
            }
        }
    }
}
