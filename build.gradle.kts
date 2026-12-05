import com.xuncorp.spw.workshop.gradle.PluginPermission
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.time.LocalDate
import java.time.format.DateTimeFormatter

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.4.20"
    id("org.jetbrains.kotlin.kapt") version "2.4.20"
    id("com.xuncorp.spw.workshop") version "0.1.0-dev25"
}

group = "com.saltbridge"

/**
 * 版本号 `YY.MM.GitHash`，只在这里生成一次，写进 `version.properties` 后由后续环节读取。
 *
 * `YY.MM` 取构建当天的年月，`GitHash` 取 HEAD 前 7 位：
 * 同一个月内重复构建版本号不变，跨月重建会得到新的年月段。
 */
fun gitValue(vararg args: String): String {
    val process = ProcessBuilder("git", *args).directory(rootDir).redirectErrorStream(true).start()
    val output = process.inputStream.bufferedReader().readText().trim()
    if (process.waitFor() != 0) error("git ${args.joinToString(" ")} failed: $output")
    return output
}

val buildMonth = LocalDate.now().format(DateTimeFormatter.ofPattern("yy.MM"))
val releaseVersion = "$buildMonth.${gitValue("rev-parse", "--short=7", "HEAD").take(7)}"
require(Regex("""[0-9]{2}\.[0-9]{2}\.[0-9a-f]{7}""").matches(releaseVersion)) {
    "Version must look like 26.12.ae483de (YY.MM.GitHash), got $releaseVersion"
}
version = releaseVersion

val versionFile = layout.projectDirectory.file("version.properties")

java {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}

kotlin {
    jvmToolchain(25)

    compilerOptions {
        jvmTarget = JvmTarget.JVM_25
        freeCompilerArgs.add("-Xjvm-default=all")
    }
}

dependencies {
    // 宿主提供，不能打进 .spmod
    compileOnly(kotlin("stdlib"))
    compileOnly("com.github.Moriafly:spw-workshop-api:0.1.0-dev25")
    kapt("com.github.Moriafly:spw-workshop-api:0.1.0-dev25")

    // 需要随插件分发，会进 .spmod 的 lib/
    implementation("com.google.code.gson:gson:2.15.0") {
        // 仅编译期注解，运行时不需要，避免打进包
        exclude(group = "com.google.errorprone", module = "error_prone_annotations")
    }
    // 宿主 JRE 实测缺少 jdk.httpserver，HTTP 只能自带实现
    implementation("org.nanohttpd:nanohttpd:2.3.1")

    // M3 状态核心：纯 Kotlin，不依赖宿主 API
    testImplementation(kotlin("stdlib"))
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    // M4 适配层测试需要构造宿主类型；compileOnly 不会传递给 test classpath
    testImplementation("com.github.Moriafly:spw-workshop-api:0.1.0-dev25")
}

tasks.test {
    useJUnitPlatform()
}

spmod {
    PluginClass = "com.saltbridge.plugin.SaltBridgePlugin"
    PluginId = "com.saltbridge"
    PluginName = "SaltBridge"
    PluginDescription = "SaltBridge 盐桥：向本机应用提供本地曲库列表、播放状态、歌词、封面与播放控制（HTTP API）"
    PluginVersion = project.version.toString()
    PluginProvider = "SaltBridge"
    PluginHasConfig = true
    PluginPermissions = listOf(PluginPermission.LIBRARY_READ)
    PluginOpenSourceUrl = "https://github.com/Luoning77/saltbridge"
}

/**
 * 版本文件由构建生成，不纳入版本控制：它记录的就是 HEAD 的状态，
 * 手改或提交都只会在下一次提交后立刻过期。
 */
val generateVersionFile by tasks.registering {
    group = "build"
    description = "按 YY.MM.GitHash 生成版本文件，供构建与发布流程读取"
    inputs.property("version", releaseVersion)
    outputs.file(versionFile)
    doLast {
        val content = listOf(
            "# 由构建按 YY.MM.GitHash 自动生成，不要手动修改，也不要纳入版本控制。",
            "# YY.MM 取构建当天的年月，GitHash 取提交前 7 位。",
            "# 发布标签必须等于 v 加本文件的版本号，例如 v$releaseVersion。",
            "version=$releaseVersion",
            "",
        ).joinToString("\n")
        versionFile.asFile.writeText(content)
    }
}

tasks.named("jar") { dependsOn(generateVersionFile) }

/** 文档里写死版本号会在下一次提交后立刻过期，发布前在这里拦住。 */
val verifyVersionConsistency by tasks.registering {
    group = "verification"
    description = "校验文档没有写死版本号，且版本文件与本次构建一致"
    dependsOn(generateVersionFile)

    val docs = listOf("README.md", "README_en.md", "docs/PROTOCOL.md")
    inputs.files(docs.map { layout.projectDirectory.file(it) })

    doLast {
        val problems = mutableListOf<String>()

        val written = versionFile.asFile.readLines()
            .firstOrNull { it.startsWith("version=") }
            ?.removePrefix("version=")
        if (written != releaseVersion) {
            problems += "version.properties 记录 $written，本次构建是 $releaseVersion"
        }

        val yearPrefix = releaseVersion.substring(0, 2)
        val patterns = listOf(
            Regex("""\b$yearPrefix\.\d{1,2}\.[0-9a-z]{1,7}\b""") to "不要写死项目版本号",
            Regex("""plugin-com\.saltbridge-\d[^`"\s]*\.spmod""") to "产物名改用 plugin-com.saltbridge-<version>.spmod",
            Regex("""badge/version-\d[^)]*""") to "版本徽章改用 shields 的动态 release 徽章",
        )
        docs.forEach { path ->
            val text = layout.projectDirectory.file(path).asFile.readText()
            patterns.forEach { (pattern, reason) ->
                pattern.findAll(text).forEach { problems += "$path: $reason（命中 ${it.value}）" }
            }
        }

        if (problems.isNotEmpty()) {
            throw GradleException("版本一致性检查未通过：\n" + problems.joinToString("\n") { " - $it" })
        }
    }
}
