plugins {
    application
}

version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

application {
    mainClass = "Copyfruit"
}

sourceSets {
    main {
        java.setSrcDirs(listOf("app"))
    }
}

repositories {
    mavenCentral()
}
