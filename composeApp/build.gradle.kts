import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.*

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.jetbrainsCompose)
    alias(libs.plugins.kotlinxSerialization)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidxRoom)
}

// Firebase 配置文件不进仓库：正式发版由 CI 从 Secrets 写出 composeApp/google-services.json。
// 文件不存在时（fork 或本地开发）不应用这两个插件，应用照常编译，运行时遥测退回空实现。
if (file("google-services.json").isFile) {
    apply(plugin = libs.plugins.googleServices.get().pluginId)
    apply(plugin = libs.plugins.firebaseCrashlytics.get().pluginId)
}

kotlin {

    jvm("desktop")

    androidTarget {
        @OptIn(ExperimentalKotlinGradlePluginApi::class)
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    listOf(
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
        }
    }

    sourceSets {
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.zxing.embedded)
            implementation(libs.androidx.core)
            implementation(libs.androidx.browser)
            implementation(libs.androidx.exifinterface)
            implementation(libs.androidx.sqlite.framework)
            implementation(libs.awebp)

            implementation(libs.ktor.client.okhttp)

            implementation(project.dependencies.platform(libs.firebase.bom))
            implementation(libs.firebase.analytics)
            implementation(libs.firebase.crashlytics)
        }

        androidUnitTest.dependencies {
            implementation(libs.robolectric)
        }

        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
            implementation(libs.androidx.sqlite.bundled)
        }

        val desktopMain by getting
        desktopMain.dependencies {
            // support Dispatchers.Main
            implementation(libs.kotlinx.coroutines.swing)

            implementation(compose.desktop.currentOs)

            implementation(libs.ktor.client.okhttp)
            implementation(libs.jna.platform)
            implementation(libs.androidx.sqlite.bundled)
        }

        val desktopTest by getting
        desktopTest.dependencies {
            implementation(compose.desktop.currentOs)
            @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
            implementation(compose.uiTest)
            implementation(libs.okio.fakefilesystem)
        }

        commonMain.dependencies {
            implementation(libs.kotlinx.datetime)
            implementation(libs.kotlinx.atomicfu)
            implementation(libs.okio)

            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.ui)
            implementation(libs.navigation3.ui)
            implementation(libs.navigationevent.compose)
            implementation(libs.material3.adaptive.navigation3)
            implementation(compose.components.resources)
            implementation(libs.androidx.lifecycle.runtime.compose)
            implementation(libs.androidx.lifecycle.viewmodel)
            implementation(libs.androidx.lifecycle.viewmodel.navigation3)
//            implementation(compose.components.uiToolingPreview)

            implementation(libs.multiplatform.settings)

            implementation(libs.koin.compose)
            implementation(libs.koin.compose.viewmodel)

            implementation(libs.ktor.client.core)
            implementation(libs.ktor.network)
            implementation(libs.ktor.client.websockets)
            implementation(libs.ktor.client.logging)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.serialization.kotlinx.json)

            implementation(libs.coil.compose.core)
            implementation(libs.coil.network.ktor)

            implementation(libs.chrisbanes.haze)

            implementation(libs.filekit.dialogs.compose)
            implementation(libs.qrose)

            implementation(libs.androidx.room.runtime)

//            implementation(libs.kamel)
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
            implementation(libs.multiplatform.settings.test)
            // commonTest 直接使用 FakeFileSystem，Android 单元测试编译也需要该依赖。
            implementation(libs.okio.fakefilesystem)
        }
    }
}

dependencies {
    add("kspAndroid", libs.androidx.room.compiler)
    add("kspDesktop", libs.androidx.room.compiler)
    add("kspIosArm64", libs.androidx.room.compiler)
    add("kspIosSimulatorArm64", libs.androidx.room.compiler)
}

room {
    schemaDirectory("$projectDir/schemas")
}

android {

    applicationVariants.all {
        outputs.all {
            val variantName = rootProject.name
            val versionName = versionName
            val newApkName = "$variantName-v$versionName.apk"
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName = newApkName
        }
    }
    namespace = "io.github.vrcmteam.vrcm"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    sourceSets["main"].manifest.srcFile("src/androidMain/AndroidManifest.xml")
    // Keep literal shortcut components: some OEM launchers do not resolve targetPackage resources.
    sourceSets["debug"].res.srcDir("src/androidDebug/res")

    defaultConfig {
        applicationId = libs.versions.app.packageName.get()
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = libs.versions.app.code.get().toInt()
        versionName = libs.versions.app.version.get()
    }

    // 分发渠道：github 是 GitHub Release 的 APK，应用内检查并下载安装新版本；
    // play 是上架 Google Play 的 AAB，按 Play 政策只能由 Play 更新，不带自更新代码和安装权限。
    flavorDimensions += "distribution"
    productFlavors {
        create("github") {
            dimension = "distribution"
            isDefault = true
        }
        create("play") {
            dimension = "distribution"
        }
    }
    sourceSets["github"].manifest.srcFile("src/androidGithub/AndroidManifest.xml")
//    buildFeatures {
//        compose = true
//    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    // 防止没有local.properties文件没有配置签名报错导致没办法构建项目
    var storeFile: File? = null
    var storePass: String? = null
    var keyAlias: String? = null
    var keyPass: String? = null
    project.rootProject.file("local.properties").also {
        if (!it.isFile) return@also
        val properties = Properties()
        properties.load(it.inputStream())
        val storeFilePath = properties.getProperty("store_file")
         storeFile = if (storeFilePath.isNullOrEmpty()) null else rootProject.file(storeFilePath)
         storePass = properties.getProperty("store_pass")
         keyAlias = properties.getProperty("key_alias")
         keyPass = properties.getProperty("key_pass")
    }

    if (storeFile != null) {
        signingConfigs {
            create("release") {
                this.storeFile = storeFile
                this.storePassword = storePass
                this.keyAlias = keyAlias
                this.keyPassword = keyPass
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            if (storeFile != null) {
                this.signingConfig = signingConfigs.getByName("release")
            }
        }
        getByName("debug") {
            this.applicationIdSuffix = ".debug"
            this.isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

}

// 渠道专属依赖要等上面的 productFlavors 建好对应配置后再添加
dependencies {
    add("playImplementation", libs.play.app.update.ktx)
}


compose.desktop {
    application {
        mainClass = "io.github.vrcmteam.vrcm.MainKt"
        buildTypes.release.proguard {
            isEnabled.set(false)
        }

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            // The Windows DSL has no packageName override, so the global name produces VRCM.exe.
            // Keep the existing package identifier explicit for macOS and Linux below.
            packageName = libs.versions.app.name.get()
            packageVersion = libs.versions.app.version.get()

            macOS {
                packageName = libs.versions.app.name.get()
                bundleID = libs.versions.app.packageName.get()
                iconFile.set(project.file("src/desktopMain/resources/icon.icns"))
            }
            linux {
                packageName = libs.versions.app.packageName.get()
            }
            description = "VRChat friend and content manager"
            vendor = "VRCM Team"
            windows {
                iconFile.set(project.file("src/desktopMain/resources/VRCM.ico"))
                menuGroup = "VRCM"
                upgradeUuid = "aebfb803-0655-4c7e-8c79-f29e14618397"
            }
        }
    }
}

val hostOs = providers.systemProperty("os.name").get()
val hostArch = providers.systemProperty("os.arch").get()
if (hostOs.startsWith("Mac", ignoreCase = true)) {
    val appName = libs.versions.app.name.get()
    val appVersion = libs.versions.app.version.get()
    val appImage = layout.buildDirectory.dir("compose/binaries/main-release/app/$appName.app")
    val dmgResources = layout.buildDirectory.dir("compose/vrcm-dmg-resources")
    val dmgDestination = layout.buildDirectory.dir("compose/vrcm-release-dmg")
    val jpackage = providers.systemProperty("java.home").map { file("$it/bin/jpackage") }
    val packageDmgScript = rootProject.layout.projectDirectory.file("scripts/package-macos-dmg.sh")

    val prepareDmgResources = tasks.register<Sync>("prepareVrcmDmgResources") {
        from("src/desktopMain/resources/icon.icns") {
            rename { "$appName-volume.icns" }
        }
        into(dmgResources)
    }

    tasks.register<Exec>("packageVrcmReleaseDmg") {
        group = "distribution"
        description = "Packages the release app with the VRCM macOS disk image icon"
        dependsOn("createReleaseDistributable", prepareDmgResources)
        inputs.dir(appImage)
        inputs.dir(dmgResources)
        inputs.file(jpackage)
        inputs.file(packageDmgScript)
        inputs.file(rootProject.layout.projectDirectory.file("scripts/macos-launcher.m"))
        inputs.property("macosSdk", providers.exec {
            commandLine("xcrun", "--sdk", "macosx", "--show-sdk-version")
        }.standardOutput.asText.map { it.trim() })
        inputs.property("appVersion", appVersion)
        outputs.file(dmgDestination.map { it.file("$appName-$appVersion.dmg") })
        commandLine(
            "bash", packageDmgScript.asFile,
            jpackage.get(), appImage.get().asFile, appName, appVersion,
            dmgResources.get().asFile, dmgDestination.get().asFile,
        )
    }
}

if (hostOs.startsWith("Windows", ignoreCase = true) && hostArch in listOf("amd64", "x86_64")) {
    val prepareWindowsStartup = rootProject.layout.projectDirectory.file("scripts/prepare-windows-startup.ps1")
    val appName = libs.versions.app.name.get()
    val appImage = layout.buildDirectory.dir("compose/binaries/main-release/app/$appName")
    val execProvider = providers
    tasks.matching { it.name == "createReleaseDistributable" }.configureEach {
        inputs.file(prepareWindowsStartup)
        doLast {
            val preparation = execProvider.exec {
                isIgnoreExitValue = true
                commandLine(
                    "powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
                    "-File", prepareWindowsStartup.asFile.absolutePath,
                    "-AppImage", appImage.get().asFile.absolutePath,
                )
            }
            if (preparation.result.get().exitValue != 0) {
                throw GradleException("Could not prepare the Windows startup archive.\n" +
                    preparation.standardError.asText.get() + preparation.standardOutput.asText.get())
            }
            logger.lifecycle(preparation.standardOutput.asText.get().trim())
        }
    }
}
