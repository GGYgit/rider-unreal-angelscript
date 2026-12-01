import com.jetbrains.rd.generator.gradle.RdGenTask

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("com.jetbrains.rdgen") version libs.versions.rdGen
}

dependencies {
    implementation(libs.kotlinStdLib)
    implementation(libs.rdGen)
    implementation(
        project(
            mapOf(
                "path" to ":",
                "configuration" to "riderModel"
            )
        )
    )
}

val dotnetPluginId: String by rootProject
val riderPluginId: String by rootProject

rdgen {
    val csOutput = File(rootDir, "src/dotnet/${dotnetPluginId}/Protocol")
    val ktOutput = File(rootDir, "src/rider/main/kotlin/com/scriptacus/riderunrealangelscript/protocol")

    verbose = true
    packages = "model.rider"

    generator {
        language = "kotlin"
        transform = "asis"
        root = "com.jetbrains.rider.model.nova.ide.IdeRoot"
        namespace = "com.scriptacus.riderunrealangelscript.protocol"
        directory = "$ktOutput"
    }

    generator {
        language = "csharp"
        transform = "reversed"
        root = "com.jetbrains.rider.model.nova.ide.IdeRoot"
        namespace = "Scriptacus.RiderUnrealAngelscript.Protocol"
        directory = "$csOutput"
    }
}

tasks.withType<RdGenTask> {
    val classPath = sourceSets["main"].runtimeClasspath
    dependsOn(classPath)
    classpath(classPath)

    // Keep checked-in generated models stable across platforms and whitespace checks.
    doLast {
        listOf(
            file("${rootDir}/src/dotnet/${dotnetPluginId}/Protocol"),
            file("${rootDir}/src/rider/main/kotlin/com/scriptacus/riderunrealangelscript/protocol")
        ).forEach { directory ->
            fileTree(directory).matching {
                include("**/*.Generated.cs", "**/*.Generated.kt")
            }.forEach { generated ->
                val content = generated.readText()
                val normalized = content.lineSequence().joinToString("\n") { it.trimEnd() }.trimEnd() + "\n"
                if (content != normalized) generated.writeText(normalized)
            }
        }
    }
}
