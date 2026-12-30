import java.io.RandomAccessFile
import java.util.UUID

plugins {
    application
}

version = "0.8.0"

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
    create("guide") {
        java.setSrcDirs(listOf("guide"))
        compileClasspath += main.get().output
    }
}

repositories {
    mavenCentral()
}

tasks.jar {
    archiveVersion = ""
    manifest {
        attributes("Main-Class" to "Copyfruit", "Enable-Native-Access" to "ALL-UNNAMED",
            "Implementation-Version" to version)
    }
}

/// Every app jpackage builds starts from one program file with one build number, by which macOS tells
/// programs apart when it guards the local network. This gives Copyfruit a number of its own.
fun numberProgram(program: File) = RandomAccessFile(program, "rw").use { file ->
    fun number(at: Long): Int { file.seek(at); return Integer.reverseBytes(file.readInt()) }
    check(number(0) == 0xFEEDFACF.toInt()) { "Not a 64-bit Mac program" }
    var at = 32L
    repeat(number(16)) {
        if (number(at) == 0x1B) {
            val own = UUID.nameUUIDFromBytes("io.github.bradley-t-t.copyfruit".toByteArray())
            file.seek(at + 8)
            file.writeLong(own.mostSignificantBits)
            file.writeLong(own.leastSignificantBits)
        }
        at += number(at + 4)
    }
}

fun runTool(vararg command: String) =
    check(ProcessBuilder(*command).inheritIO().start().waitFor() == 0) { "${command[0]} failed" }

/// Runs from the jar, because the window reads its version there.
val guide by tasks.registering(JavaExec::class) {
    description = "Builds the setup guide in dist from docs and the program itself, and fails when the two disagree."
    group = "documentation"
    val target = layout.projectDirectory.dir("dist").asFile
    doFirst { delete(target) }
    classpath = files(tasks.jar) + sourceSets["guide"].output
    mainClass = "Guide"
    args(target.path)
}

val packageApp by tasks.registering(Exec::class) {
    description = "Builds a self-contained app for this computer in build/app. Pass -Psign=<identity> to sign it on a Mac."
    group = "distribution"
    dependsOn(tasks.jar)
    val home = javaToolchains.launcherFor(java.toolchain).map { it.metadata.installationPath }
    val target = layout.buildDirectory.dir("app")
    val isMac = System.getProperty("os.name").startsWith("Mac")
    val isWindows = System.getProperty("os.name").startsWith("Windows")
    val identity = providers.gradleProperty("sign").orNull ?: "-"
    doFirst { delete(target) }
    executable = home.get().file("bin/jpackage").asFile.path
    args("--type", "app-image", "--name", "Copyfruit", "--app-version", "1" + version.toString().drop(1),
        "--input", tasks.jar.get().destinationDirectory.get().asFile.path, "--main-jar", "copyfruit.jar",
        "--add-modules", if (isWindows) "java.base,java.desktop,jdk.crypto.mscapi" else "java.base,java.desktop", "--java-options", "--enable-native-access=ALL-UNNAMED",
        "--dest", target.get().asFile.path)
    if (isMac) args("--mac-package-identifier", "io.github.bradley-t-t.copyfruit", "--icon", file("design/Copyfruit.icns").path)
    if (isWindows) {
        // Copyfruit.exe opens no window, so it cannot show the pairing code. This second program prints it.
        val launcher = layout.buildDirectory.file("launcher.properties").get().asFile
        doFirst { launcher.writeText("win-console=true\n") }
        args("--add-launcher", "copyfruit-cli=${launcher.path}", "--icon", file("design/Copyfruit.ico").path)
    }
    if (System.getProperty("os.name") == "Linux") {
        doLast { file("docs/icon.svg").copyTo(target.get().file("Copyfruit/lib/copyfruit.svg").asFile) }
    }
    if (isMac) {
        doLast {
            val app = target.get().dir("Copyfruit.app").asFile
            numberProgram(app.resolve("Contents/MacOS/Copyfruit"))
            runTool("plutil", "-replace", "NSLocalNetworkUsageDescription", "-string",
                "Copyfruit finds your devices on this network and shares your clipboard with them.", app.resolve("Contents/Info.plist").path)
            runTool("codesign", "--force", "--deep", "--sign", identity, app.path)
        }
    }
}
