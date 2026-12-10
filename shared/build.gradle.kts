import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    jvmToolchain(17)
    jvm()

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
    }

    androidLibrary {
       namespace = "com.syntona.shared"
       compileSdk = libs.versions.android.compileSdk.get().toInt()
       minSdk = libs.versions.android.minSdk.get().toInt()

       compilerOptions {
           jvmTarget = JvmTarget.JVM_11
       }
       androidResources {
           enable = true
       }
       withHostTest {
           isIncludeAndroidResources = true
       }
    }

    sourceSets {
        androidMain.dependencies {
            implementation(libs.compose.uiToolingPreview)
        }
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.androidx.lifecycle.runtimeCompose)

            implementation("com.softsynth:audio-bridge:0.4.1")
            implementation("com.softsynth:midi-bridge:0.1.1")
            implementation("com.softsynth.ksyn:ksyn:1.3.6")
            implementation("com.softsynth.ksyn.compose:ksyn-compose:1.3.6")
            implementation(libs.kotlinx.coroutinesCore)

        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutinesTest)
        }
    }
}

dependencies {
    androidRuntimeClasspath(libs.compose.uiTooling)
}

abstract class GenerateFilesIndexTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val resourcesDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val rootDir = resourcesDir.get().asFile
        val indexFile = outputDir.file("files/files_index.txt").get().asFile
        indexFile.parentFile.mkdirs()
        if (rootDir.exists()) {
            val allFiles = mutableListOf<File>()
            fun addFilesRecursively(dir: File) {
                dir.listFiles()?.sortedBy { it.name }?.forEach { file ->
                    if (file.name == ".DS_Store" || file.name.startsWith(".")) {
                        return@forEach
                    }
                    if (file.isFile) {
                        if (file.name != "files_index.txt") {
                            allFiles.add(file)
                        }
                    } else if (file.isDirectory) {
                        addFilesRecursively(file)
                    }
                }
            }
            addFilesRecursively(rootDir)
            val relativePaths = allFiles.map { file ->
                file.relativeTo(rootDir).path.replace('\\', '/')
            }.filter { !it.startsWith(".") && it != "files_index.txt" }.sorted()
            indexFile.writeText(relativePaths.joinToString("\n"))
        } else {
            indexFile.writeText("")
        }
    }
}

val generateFilesIndexTask = tasks.register<GenerateFilesIndexTask>("generateFilesIndex") {
    resourcesDir.set(layout.projectDirectory.dir("src/commonMain/composeResources/files"))
    outputDir.set(layout.buildDirectory.dir("generated/composeResources/filesIndex"))
}

val mergeComposeResources = tasks.register<Sync>("mergeComposeResources") {
    from(layout.projectDirectory.dir("src/commonMain/composeResources")) {
        exclude("**/.DS_Store", "files/files_index.txt")
    }
    from(generateFilesIndexTask.flatMap { it.outputDir })
    into(layout.buildDirectory.dir("generated/composeResources/mergedCommonMain"))
}

compose.resources {
    customDirectory(
        sourceSetName = "commonMain",
        directoryProvider = layout.dir(mergeComposeResources.map { it.destinationDir })
    )
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    systemProperty("java.awt.headless", "true")
}
