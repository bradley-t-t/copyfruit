plugins {
    application
}

version = "0.3.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

application {
    mainClass = "Copyfruit"
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}

sourceSets {
    main {
        java.setSrcDirs(listOf("app"))
    }
}

repositories {
    mavenCentral()
}

tasks.jar {
    archiveVersion = ""
    manifest {
        attributes("Main-Class" to "Copyfruit", "Enable-Native-Access" to "ALL-UNNAMED")
    }
}

val packageApp by tasks.registering(Exec::class) {
    description = "Builds a self-contained app for this computer in build/app. Pass -Psign=<identity> to sign it on a Mac."
    group = "distribution"
    dependsOn(tasks.jar)
    val home = javaToolchains.launcherFor(java.toolchain).map { it.metadata.installationPath }
    val target = layout.buildDirectory.dir("app")
    val isMac = System.getProperty("os.name").startsWith("Mac")
    val identity = providers.gradleProperty("sign").orNull
    doFirst { delete(target) }
    executable = home.get().file("bin/jpackage").asFile.path
    args("--type", "app-image", "--name", "Copyfruit", "--app-version", "1" + version.toString().drop(1),
        "--input", tasks.jar.get().destinationDirectory.get().asFile.path, "--main-jar", "copyfruit.jar",
        "--add-modules", "java.base,java.desktop", "--java-options", "--enable-native-access=ALL-UNNAMED",
        "--dest", target.get().asFile.path)
    if (isMac) args("--mac-package-identifier", "io.github.bradley-t-t.copyfruit")
    if (System.getProperty("os.name").startsWith("Windows")) {
        // Copyfruit.exe opens no window, so it cannot show the pairing code. This second program prints it.
        val launcher = layout.buildDirectory.file("launcher.properties").get().asFile
        doFirst { launcher.writeText("win-console=true\n") }
        args("--add-launcher", "copyfruit-cli=${launcher.path}")
    }
    if (isMac && identity != null) {
        doLast {
            val signing = ProcessBuilder("codesign", "--force", "--deep", "--sign", identity,
                target.get().dir("Copyfruit.app").asFile.path).inheritIO().start()
            check(signing.waitFor() == 0) { "Signing failed" }
        }
    }
}
