import javax.inject.Inject

plugins {
    id("com.android.application") version "9.0.1"
}

/// The version every download of a release carries.
val release = Regex("(?m)^version = \"(.+)\"").find(file("../build.gradle.kts").readText())!!.groupValues[1]

/// The connection is the same code on every device. These files hold nothing only a computer has.
val sharedFiles = listOf(
    "constants/transport/**", "models/**", "utils/encodings/**", "utils/pairings/**",
    "services/clipboards/ClipSyncService.java", "services/clipboards/ClipboardService.java",
    "services/files/**", "services/logs/**", "services/network/**", "services/relays/**", "services/status/**",
    "services/pairings/PairingGuestService.java", "services/pairings/PairingService.java",
    "services/transport/ChannelService.java", "services/transport/ClipTransferService.java",
    "services/transport/SessionService.java", "services/transport/WireService.java",
)

abstract class SharedSourceTask @Inject constructor(private val files: FileSystemOperations) : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val target: DirectoryProperty

    @TaskAction
    fun copy() {
        files.sync {
            from(source.asFileTree)
            into(target)
        }
    }
}

val sharedSource by tasks.registering(SharedSourceTask::class) {
    source.from(fileTree("../app") { include(sharedFiles) })
}

android {
    namespace = "io.github.bradleytt.copyfruit"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.bradleytt.copyfruit"
        minSdk = 33
        targetSdk = 36
        versionName = release
        versionCode = release.split(".").fold(0) { code, part -> code * 1000 + part.toInt() }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets.getByName("main") {
        manifest.srcFile("AndroidManifest.xml")
        java.setSrcDirs(listOf("app"))
        res.setSrcDirs(listOf("res"))
    }

    signingConfigs {
        create("release") {
            // Android installs an update only over a copy with the same signature.
            System.getenv("ANDROID_KEYSTORE")?.let {
                storeFile = file(it)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = "copyfruit"
                keyPassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName(if (System.getenv("ANDROID_KEYSTORE") == null) "debug" else "release")
        }
    }

    lint {
        // The shared code runs on Java 25 elsewhere, so this is what catches a call Android lacks.
        checkGeneratedSources = true
        error += "NewApi"
        abortOnError = true
    }
}

androidComponents.onVariants { variant ->
    variant.sources.java?.addGeneratedSourceDirectory(sharedSource, SharedSourceTask::target)
}
