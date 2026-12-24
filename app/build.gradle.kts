import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.Properties
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.moneylens.app"

    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.moneylens.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        buildConfigField("boolean", "BUDDY_ASSISTANT_LIVE", "false")
        buildConfigField("boolean", "SMARTSNAP_LIVE_APPROVED", "false")
        buildConfigField("boolean", "BUDDY_RELEASE_ENABLED", "false")
        buildConfigField("boolean", "BUDDY_FREE_MOTION", "false")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        val localProps = Properties().apply {
            val f = rootProject.file("local.properties")
            if (f.exists()) f.inputStream().use { load(it) }
        }

        debug {
            buildConfigField("boolean", "SMARTSNAP_LIVE_APPROVED", "true")
            buildConfigField("boolean", "BUDDY_FREE_MOTION", "true")
            val buddyLive = providers.gradleProperty("moneylens.buddyAssistantLive").orNull == "true"
            buildConfigField("boolean", "BUDDY_ASSISTANT_LIVE", buddyLive.toString())
            val requestedUrl = providers.gradleProperty("moneylens.debugApiBaseUrl")
            val isolatedQa = providers.gradleProperty("moneylens.isolatedQa").orNull == "true"
            val visionProductQa = providers.gradleProperty("moneylens.visionProductQa").orNull == "true"
            require(!visionProductQa || isolatedQa) { "Vision Product QA requires the isolated QA endpoint." }
            buildConfigField("boolean", "VISION_PRODUCT_QA", visionProductQa.toString())
            val qaUrl = "http://127.0.0.1:8082/"
            require(!isolatedQa || !requestedUrl.isPresent || requestedUrl.get() == qaUrl) {
                "Isolated QA accepts only the loopback QA endpoint on port 8082."
            }
            val apiUrl = if (isolatedQa) qaUrl else requestedUrl
                .orElse(providers.provider { localProps.getProperty("moneylens.debugApiBaseUrl", "http://127.0.0.1:8081/") })
                .get()
            require(apiUrl.endsWith("/") && (apiUrl.startsWith("http://") || apiUrl.startsWith("https://")))
            buildConfigField("String", "API_BASE_URL", "\"" + apiUrl.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")

            val regMode = providers.gradleProperty("moneylens.auth.registrationMode")
                .orElse(providers.provider { localProps.getProperty("moneylens.auth.registrationMode", "OTP") })
                .get().uppercase()
            buildConfigField("String", "REGISTRATION_MODE", "\"" + (if (regMode == "OTP") "OTP" else "LEGACY") + "\"")

            val googleClientId = providers.gradleProperty("moneylens.googleServerClientId")
                .orElse(providers.provider { localProps.getProperty("moneylens.googleServerClientId", "") })
                .get()
            buildConfigField("String", "GOOGLE_SERVER_CLIENT_ID", "\"" + googleClientId.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
        }
        release {
            buildConfigField("boolean", "BUDDY_RELEASE_ENABLED", "false")
            val apiUrl = providers.gradleProperty("moneylens.releaseApiBaseUrl").orElse("").get()
            require(apiUrl.isEmpty() || (apiUrl.startsWith("https://") && apiUrl.endsWith("/")))
            buildConfigField("String", "API_BASE_URL", "\"" + apiUrl.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
            buildConfigField("String", "REGISTRATION_MODE", "\"LEGACY\"")
            val googleClientId = providers.gradleProperty("moneylens.googleServerClientId")
                .orElse(providers.provider { localProps.getProperty("moneylens.googleServerClientId", "") })
                .get()
            buildConfigField("String", "GOOGLE_SERVER_CLIENT_ID", "\"" + googleClientId.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
            isMinifyEnabled = false

            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)

    // Jetpack Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    // Match the foundation version already selected at runtime by Activity Compose.
    // FlowRow has a different JVM signature in 1.7.x and 1.9.x.
    implementation("androidx.compose.foundation:foundation-layout:1.9.2")

    // Icon mở rộng: BarChart, CameraAlt, ReceiptLong
    implementation("androidx.compose.material:material-icons-extended")

    // CameraX
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)

    // ML Kit Quick Scan (Text Recognition, Barcode Scanning, Image Labeling - bundled)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.barcode.scanning)
    implementation(libs.mlkit.image.labeling)
    // LiteRT 1.4.0 bundled on-device runtime (16KB page-size & x86_64/arm64-v8a compatible)
    implementation("com.google.ai.edge.litert:litert:1.4.0")
    implementation("com.google.ai.edge.litert:litert-api:1.4.0")
    implementation(libs.androidx.exifinterface)

    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("com.caverock:androidsvg-aar:1.4")

    // Điều hướng: NavHost, composable, rememberNavController
    implementation("androidx.navigation:navigation-compose:2.9.8")

    // Google Credential Manager & Google ID
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    // Kiểm thử
    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)

    // Công cụ hỗ trợ giao diện
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    // Retrofit - Ket noi Spring Boot REST API
    implementation("com.squareup.retrofit2:retrofit:3.0.0")
    implementation("com.squareup.retrofit2:converter-gson:3.0.0")
}

abstract class AdbReverseTask : DefaultTask() {
    @get:Internal
    abstract val adbExecutable: RegularFileProperty

    @get:Input
    abstract val port: Property<Int>

    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun runReverse() {
        val adbFile = adbExecutable.orNull?.asFile
        if (adbFile == null || !adbFile.exists()) {
            logger.lifecycle("adbReverseBackend: adb executable not found, skipping.")
            return
        }
        val out = ByteArrayOutputStream()
        val listResult = execOperations.exec {
            executable = adbFile.absolutePath
            args("devices")
            standardOutput = out
            isIgnoreExitValue = true
        }
        if (listResult.exitValue != 0) {
            logger.lifecycle("adbReverseBackend: 'adb devices' exited with ${listResult.exitValue}, skipping.")
            return
        }
        val serials = out.toString(Charsets.UTF_8)
            .lineSequence()
            .drop(1)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val parts = line.split(Regex("\\s+"))
                if (parts.size >= 2 && parts[1] == "device") parts[0] else null
            }
            .toList()

        val targetPort = port.get()
        for (serial in serials) {
            val res = execOperations.exec {
                executable = adbFile.absolutePath
                args("-s", serial, "reverse", "tcp:$targetPort", "tcp:$targetPort")
                isIgnoreExitValue = true
            }
            if (res.exitValue == 0) {
                logger.lifecycle("adbReverseBackend: forwarded tcp:$targetPort -> tcp:$targetPort on $serial")
            } else {
                logger.warn("adbReverseBackend: failed to forward tcp:$targetPort on $serial (exit=${res.exitValue})")
            }
        }
    }
}

val debugBackendPortProvider = providers.gradleProperty("moneylens.debugApiBaseUrl")
    .orElse(providers.provider {
        val f = rootProject.file("local.properties")
        if (f.exists()) {
            Properties().apply { f.inputStream().use { load(it) } }
                .getProperty("moneylens.debugApiBaseUrl", "http://127.0.0.1:8081/")
        } else {
            "http://127.0.0.1:8081/"
        }
    })
    .map { url -> runCatching { URI(url).port }.getOrNull()?.takeIf { it > 0 } ?: 8081 }

val adbReverseBackend = tasks.register<AdbReverseTask>("adbReverseBackend") {
    group = "moneylens"
    description = "Automatically sets up adb reverse for the backend port on all connected devices."
    adbExecutable.set(androidComponents.sdkComponents.adb)
    port.set(debugBackendPortProvider)
    outputs.upToDateWhen { false }
    onlyIf { providers.gradleProperty("moneylens.isolatedQa").orNull != "true" }
}

tasks.matching {
    it.name in setOf("assembleDebug", "installDebug", "createDebugApkListingFileRedirect")
}.configureEach {
    dependsOn(adbReverseBackend)
}
