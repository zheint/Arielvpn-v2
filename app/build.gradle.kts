import java.awt.geom.AffineTransform
import java.awt.image.AffineTransformOp
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.util.Base64
import javax.imageio.ImageIO

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val abis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")

abstract class LicenseAssetsTask : Sync() {
    @get:OutputDirectory
    abstract val assetsDirectory: DirectoryProperty
}

val licenseAssets = layout.buildDirectory.dir("generated/licenseAssets")
val prepareLicenses = tasks.register<LicenseAssetsTask>("prepareLicenses") {
    from(rootProject.layout.projectDirectory.dir("licenses")) { into("licenses") }
    from(rootProject.layout.projectDirectory.file("LICENSE")) {
        into("licenses")
        rename { "Zarp-GPL-3.0.txt" }
    }
    assetsDirectory.set(licenseAssets)
    into(assetsDirectory)
}

// Release signing comes from the environment (GitHub Actions secrets), never from the repo.
val keystoreFile = providers.environmentVariable("ZARP_KEYSTORE_FILE").orNull

android {
    namespace = "io.github.feg55.zarp"
    compileSdk = 37
    buildToolsVersion = "36.1.0"
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "top.cloudgateapp.arielvpn"
        minSdk = 26
        targetSdk = 36
        // CI passes -Pzarp.versionCode / -Pzarp.versionName from the release tag
        versionCode = providers.gradleProperty("zarp.versionCode").orNull?.toInt() ?: 102
        versionName = providers.gradleProperty("zarp.versionName").orNull ?: "1.0.2"

        ndk { abiFilters += abis }
        externalNativeBuild {
            ndkBuild {
                // JNI class for hev-socks5-tunnel: io.github.feg55.zarp.vpn.TProxyService
                cFlags += "-DPKGNAME=io/github/feg55/zarp/vpn"
                targets += "hev-socks5-tunnel"
            }
        }
    }

    externalNativeBuild {
        ndkBuild { path = file("src/main/jni/Android.mk") }
    }

    // arm64-only APK for smaller downloads, universal APK kept as fallback
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    signingConfigs {
        if (keystoreFile != null) {
            create("release") {
                storeFile = file(keystoreFile)
                storePassword = providers.environmentVariable("ZARP_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("ZARP_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("ZARP_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        debug {
            // installs next to the release build instead of replacing it
            resValue("string", "app_name", "Arielvpn-v2")
        }
        if (providers.gradleProperty("zarp.audit").orNull == "true") {
            create("audit") {
                initWith(getByName("debug"))
                applicationIdSuffix = ".audit"
                matchingFallbacks += "debug"
            }
        }
        release {
            resValue("string", "app_name", "Arielvpn-v2")
            // without the variables the release APK stays unsigned
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        // the Go core and hev are native; lint cannot see their JNI entry points
        disable += "UnsafeDynamicallyLoadedCode"
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    packaging { jniLibs { useLegacyPackaging = true } }
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(prepareLicenses, LicenseAssetsTask::assetsDirectory)
}

// Baby launcher icon: source PNG is stored base64 (text) in icon/ and decoded
// at build time into legacy mipmap PNGs (all densities, so file managers and
// older launchers show the baby instead of a generic Android icon) plus a
// padded adaptive-icon foreground.
abstract class LauncherIconTask : DefaultTask() {
    @get:InputFile abstract val iconBase64: RegularFileProperty
    @get:OutputDirectory abstract val resDirectory: DirectoryProperty
    @TaskAction fun generate() {
        val bytes = Base64.getMimeDecoder().decode(iconBase64.get().asFile.readText())
        val src = ImageIO.read(ByteArrayInputStream(bytes))
        fun scaled(size: Int, padFraction: Double = 0.0): BufferedImage {
            val inner = (size * (1.0 - padFraction)).toInt()
            val off = (size - inner) / 2
            val op = AffineTransformOp(
                AffineTransform.getScaleInstance(inner.toDouble() / src.width, inner.toDouble() / src.height),
                AffineTransformOp.TYPE_BICUBIC)
            val scaledImg = op.filter(src, null)
            val out = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
            val raster = out.raster
            val data = scaledImg.getRGB(0, 0, inner, inner, null, 0, inner)
            out.setRGB(off, off, inner, inner, data, 0, inner)
            return out
        }
        fun write(img: BufferedImage, rel: String) {
            val f = resDirectory.get().asFile.resolve(rel); f.parentFile.mkdirs()
            ImageIO.write(img, "png", f)
        }
        val densities = mapOf("mdpi" to 48, "hdpi" to 72, "xhdpi" to 96, "xxhdpi" to 144, "xxxhdpi" to 192)
        for ((density, size) in densities) {
            val img = scaled(size)
            write(img, "mipmap-$density/ic_launcher.png")
            write(img, "mipmap-$density/ic_launcher_round.png")
        }
        // Adaptive foreground: baby inside the safe zone over the navy background.
        write(scaled(432, 0.28), "drawable-xxxhdpi/ic_launcher_baby_foreground.png")
    }
}
val launcherIconRes = layout.buildDirectory.dir("generated/launcherIconRes")
val prepareLauncherIcon = tasks.register<LauncherIconTask>("prepareLauncherIcon") {
    iconBase64.set(layout.projectDirectory.file("icon/baby-logo.png.b64"))
    resDirectory.set(launcherIconRes)
}
androidComponents.onVariants { variant ->
    variant.sources.res?.addGeneratedSourceDirectory(prepareLauncherIcon, LauncherIconTask::resDirectory)
}


// ---------------------------------------------------------------- Go core (MASQUE)

val goCoreDir = rootProject.layout.projectDirectory.dir("core")
val goCoreAar = layout.projectDirectory.file("libs/zarpcore.aar")

val sdkDir = androidComponents.sdkComponents.sdkDirectory
val ndkDir = androidComponents.sdkComponents.ndkDirectory

val buildGoCore = tasks.register<Exec>("buildGoCore") {
    group = "build"
    description = "Builds core/ (usque MASQUE + Zarp tunnel) into libs/zarpcore.aar with gomobile."
    inputs.files(fileTree(goCoreDir) { include("**/*.go", "go.mod", "go.sum") })
        .withPropertyName("goSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(rootProject.layout.projectDirectory.dir("scripts").asFileTree)
        .withPropertyName("buildScripts")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.property("abis", abis)
    outputs.file(goCoreAar)

    val isWindows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
    val goTargets = abis.joinToString(",") {
        when (it) {
            "arm64-v8a" -> "android/arm64"
            "armeabi-v7a" -> "android/arm"
            "x86_64" -> "android/amd64"
            else -> error("unsupported ABI $it")
        }
    }
    val script = rootProject.layout.projectDirectory.file(
        if (isWindows) "scripts/build-core.cmd" else "scripts/build-core.sh"
    ).asFile

    workingDir = goCoreDir.asFile
    // locals, so the configuration cache does not capture the build script
    val sdk = sdkDir
    val ndk = ndkDir
    doFirst {
        environment("ANDROID_HOME", sdk.get().asFile.absolutePath)
        environment("ANDROID_NDK_HOME", ndk.get().asFile.absolutePath)
    }
    environment("ZARP_GO_TARGETS", goTargets)
    environment("ZARP_CORE_OUT", goCoreAar.asFile.absolutePath)
    if (isWindows) commandLine("cmd", "/c", script.absolutePath) else commandLine("sh", script.absolutePath)
}

tasks.named("preBuild") { dependsOn(buildGoCore, prepareLicenses) }

dependencies {
    implementation(files(goCoreAar))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.datastore.preferences)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

