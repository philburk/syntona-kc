import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(projects.shared)

    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutinesSwing)

    implementation(libs.compose.uiToolingPreview)
}

val syntonaVersion = run {
    val versionFile = project(":shared").file("src/commonMain/kotlin/com/syntona/SyntonaVersion.kt")
    val text = versionFile.readText()
    val major = Regex("""val major\s*=\s*(\d+)""").find(text)?.groupValues?.get(1) ?: "0"
    val minor = Regex("""val minor\s*=\s*(\d+)""").find(text)?.groupValues?.get(1) ?: "0"
    val revision = Regex("""val revision\s*=\s*(\d+)""").find(text)?.groupValues?.get(1) ?: "0"
    "$major.$minor.$revision"
}

compose.desktop {
    application {
        mainClass = "com.syntona.MainKt"
        jvmArgs += listOf("--enable-native-access=ALL-UNNAMED")

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "Syntona"
            packageVersion = if (syntonaVersion.startsWith("0.")) "1.0.0" else syntonaVersion

            macOS {
                bundleID = "com.syntona.app"
                iconFile.set(project.file("syntona.icns"))
                entitlementsFile.set(project.file("entitlements.plist"))
                signing {
                    sign.set(true)
                    identity.set("Developer ID Application: Philip Burk (9D2MR4L34E)")
                    keychain.set("${System.getProperty("user.home")}/Library/Keychains/login.keychain-db")
                }
                infoPlist {
                    extraKeysRawXml = """
                        <key>CFBundleShortVersionString</key>
                        <string>$syntonaVersion</string>
                        <key>NSMicrophoneUsageDescription</key>
                        <string>This app requires access to the microphone for audio recording.</string>
                        <key>NSHumanReadableCopyright</key>
                        <string>Copyright (C) 2026 Phil Burk</string>
                    """
                }
            }
        }
    }
}

abstract class FinalizeDmgTask : DefaultTask() {
    @get:Internal
    abstract val dmgDir: DirectoryProperty

    @get:Input
    abstract val version: Property<String>

    @get:Input
    @get:org.gradle.api.tasks.Optional
    abstract val keychainProfile: Property<String>

    @get:Input
    abstract val skipNotarization: Property<Boolean>

    private fun runCommand(vararg command: String, failureMessage: String): String {
        val process = ProcessBuilder(*command)
            .redirectErrorStream(true)
            .start()
        val output = StringBuilder()
        process.inputStream.bufferedReader().use { reader ->
            reader.forEachLine { line ->
                println(line)
                output.appendLine(line)
            }
        }
        val exitCode = process.waitFor()
        val outputText = output.toString().trim()
        if (exitCode != 0) {
            val detail = if (outputText.isNotEmpty()) "\n$outputText" else ""
            throw GradleException("$failureMessage (exit code $exitCode)$detail")
        }
        return outputText
    }

    @TaskAction
    fun finalizeDmg() {
        val dir = dmgDir.get().asFile
        val oldDmg = File(dir, "Syntona-1.0.0.dmg")
        val targetDmg = File(dir, "Syntona-${version.get()}.dmg")
        if (oldDmg.exists() && oldDmg != targetDmg) {
            targetDmg.delete()
            oldDmg.renameTo(targetDmg)
        }
        if (targetDmg.exists()) {
            runCommand(
                "codesign", "--force", "--sign",
                "Developer ID Application: Philip Burk (9D2MR4L34E)",
                targetDmg.absolutePath,
                failureMessage = "codesign failed"
            )
            println("Created and signed DMG: ${targetDmg.absolutePath}")

            if (!skipNotarization.get()) {
                val profile = keychainProfile.getOrElse("NOTARY_PROFILE")
                println("Submitting ${targetDmg.name} to Apple notary service (keychain profile: $profile)...")
                val notaryOutput = runCommand(
                    "xcrun", "notarytool", "submit",
                    targetDmg.absolutePath,
                    "--keychain-profile", profile,
                    "--wait",
                    failureMessage = "Apple notarization failed"
                )

                val status = Regex("""(?im)^\s*status:\s*(\S+)""")
                    .findAll(notaryOutput)
                    .lastOrNull()
                    ?.groupValues
                    ?.get(1)
                if (status != null && !status.equals("Accepted", ignoreCase = true)) {
                    val submissionId = Regex("""(?im)^\s*id:\s*([0-9a-f-]+)""")
                        .findAll(notaryOutput)
                        .lastOrNull()
                        ?.groupValues
                        ?.get(1)
                    if (submissionId != null) {
                        val logProcess = ProcessBuilder(
                            "xcrun", "notarytool", "log",
                            submissionId,
                            "--keychain-profile", profile
                        ).redirectErrorStream(true).start()
                        val logOutput = logProcess.inputStream.bufferedReader().use { it.readText() }.trim()
                        logProcess.waitFor()
                        if (logOutput.isNotEmpty()) {
                            println(logOutput)
                        }
                    }
                    val idSuffix = submissionId?.let { " (submission id: $it)" } ?: ""
                    throw GradleException("Apple notarization failed with status '$status'$idSuffix")
                }

                println("Stapling notarization ticket to ${targetDmg.name}...")
                runCommand(
                    "xcrun", "stapler", "staple",
                    targetDmg.absolutePath,
                    failureMessage = "xcrun stapler failed"
                )

                println("Successfully notarized and stapled DMG: ${targetDmg.absolutePath}")
            }
        }
    }
}

val finalizeDmg = tasks.register<FinalizeDmgTask>("finalizeDmg") {
    dmgDir.set(layout.buildDirectory.dir("compose/binaries/main/dmg"))
    version.set(syntonaVersion)
    keychainProfile.set(
        providers.gradleProperty("notaryProfile")
            .orElse(providers.environmentVariable("NOTARY_PROFILE"))
            .orElse("NOTARY_PROFILE")
    )
    skipNotarization.set(
        providers.gradleProperty("skipNotarization")
            .map { it.toBoolean() }
            .orElse(providers.environmentVariable("SKIP_NOTARIZATION").map { it.toBoolean() })
            .orElse(false)
    )
}

tasks.matching { it.name == "packageDmg" }.configureEach {
    finalizedBy(finalizeDmg)
}