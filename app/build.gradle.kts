import org.gradle.api.GradleException
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// version.properties is the only place the shipped version is defined.
val versionProperties = Properties().also { props ->
    rootProject.file("version.properties").bufferedReader().use { props.load(it) }
}

fun requiredVersion(key: String): String {
    val value = versionProperties.getProperty(key)?.trim().orEmpty()
    if (value.isEmpty()) throw GradleException("version.properties is missing $key")
    return value
}

val voxVersionMajor = requiredVersion("VERSION_MAJOR").toInt()
val voxVersionMinor = requiredVersion("VERSION_MINOR").toInt()
val voxVersionPatch = requiredVersion("VERSION_PATCH").toInt()
val voxVersionCode = requiredVersion("VERSION_CODE").toInt()
val voxVersionName = requiredVersion("VERSION_NAME")
val voxVersionNameFromParts = "$voxVersionMajor.$voxVersionMinor.$voxVersionPatch"
if (voxVersionName != voxVersionNameFromParts) {
    throw GradleException(
        "VERSION_NAME ($voxVersionName) must match VERSION_MAJOR.VERSION_MINOR.VERSION_PATCH ($voxVersionNameFromParts)",
    )
}

android {
    namespace = "com.voxai.local"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.voxai.local"
        minSdk = 31
        targetSdk = 35
        versionCode = voxVersionCode
        versionName = voxVersionName
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_static",
                    "-DVOX_LLAMA_ROOT=${rootProject.projectDir.absolutePath}/native/llama-android",
                )
            }
        }
    }

    val voxKeystorePath = System.getenv("VOXAI_KEYSTORE_PATH")?.trim().orEmpty()
      val voxKeystorePassword = System.getenv("VOXAI_KEYSTORE_PASSWORD").orEmpty()
      val voxKeyAlias = System.getenv("VOXAI_KEY_ALIAS")?.trim().orEmpty()
      val voxKeyPassword = System.getenv("VOXAI_KEY_PASSWORD").orEmpty()
      val voxSigningValues = linkedMapOf(
          "VOXAI_KEYSTORE_PATH" to voxKeystorePath,
          "VOXAI_KEYSTORE_PASSWORD" to voxKeystorePassword,
          "VOXAI_KEY_ALIAS" to voxKeyAlias,
          "VOXAI_KEY_PASSWORD" to voxKeyPassword,
      )
      val voxSigningRequested = voxSigningValues.values.all { it.isNotEmpty() }
      if (!voxSigningRequested && voxSigningValues.values.any { it.isNotEmpty() }) {
          val missing = voxSigningValues.filterValues { it.isEmpty() }.keys.joinToString(", ")
          throw GradleException("Release signing env is incomplete. Missing $missing")
      }
      val voxKeystoreFile = if (voxSigningRequested) {
          val candidate = File(voxKeystorePath)
          val store = if (candidate.isAbsolute) candidate else rootProject.file(voxKeystorePath)
          if (!store.isFile) throw GradleException("VOXAI_KEYSTORE_PATH is not a file")
          store
      } else {
          null
      }
  
      signingConfigs {
          if (voxKeystoreFile != null) {
              create("release") {
                  storeFile = voxKeystoreFile
                  storePassword = voxKeystorePassword
                  keyAlias = voxKeyAlias
                  keyPassword = voxKeyPassword
              }
          }
      }
  
      buildTypes {
          release {
              isMinifyEnabled = true
              isShrinkResources = true
              isDebuggable = false
              proguardFiles(
                  getDefaultProguardFile("proguard-android-optimize.txt"),
                  "proguard-rules.pro",
              )
              if (voxSigningRequested) {
                  signingConfig = signingConfigs.getByName("release")
              }
          }
      }
  
      compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = false
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
            excludes += setOf(
                "lib/armeabi-v7a/**",
                "lib/x86/**",
                "lib/x86_64/**",
                "**/libsherpa-onnx-c-api.so",
                "**/libsherpa-onnx-cxx-api.so",
            )
        }
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
            )
        }
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    implementation(project(":core"))
    implementation(files("libs/sherpa-onnx-arm64.aar"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.window)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.androidx.compose.bom))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

val forbiddenPermissions = listOf(
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.ACCESS_WIFI_STATE",
    "android.permission.CHANGE_NETWORK_STATE",
    "android.permission.CHANGE_WIFI_STATE",
    "android.permission.CHANGE_WIFI_MULTICAST_STATE",
)

val forbiddenApiTokens = listOf(
    "java.net.URL",
    "java.net.URI",
    "java.net.HttpURLConnection",
    "java.net.Socket",
    "javax.net.",
    "okhttp3",
    "retrofit2",
    "HttpURLConnection",
    "ConnectivityManager",
    "android.net.http.",
    "getaddrinfo",
    "curl/",
)

val forbiddenNativeTokens = listOf(
    "curl/",
    "getaddrinfo",
    "http://",
    "https://",
    "socket(",
)

tasks.register("verifyNoForbiddenPermissions") {
    group = "verification"
    description = "Fails the build if a network permission or network API is present."
    dependsOn("processReleaseMainManifest")
    doLast {
        val mergedRoot = layout.buildDirectory.get().asFile.resolve("intermediates/merged_manifest/release")
        val manifests = mergedRoot.walkTopDown().filter { it.isFile && it.name == "AndroidManifest.xml" }.toList()
        if (manifests.isEmpty()) {
            throw GradleException("Merged release manifest was not produced under $mergedRoot")
        }
        val problems = mutableListOf<String>()
        val xml = manifests.joinToString("\n") { it.readText() }
        for (permission in forbiddenPermissions) {
            if (xml.contains(permission)) problems += "merged manifest contains $permission"
        }
        if (Regex("""android:usesCleartextTraffic\s*=\s*"true"""").containsMatchIn(xml)) {
            problems += "merged manifest allows cleartext traffic"
        }
        if (Regex("""android:allowBackup\s*=\s*"true"""").containsMatchIn(xml)) {
            problems += "merged manifest allows backup"
        }
        val sourceRoots = listOf(
            rootProject.file("core/src/main"),
            rootProject.file("app/src/main"),
        )
        sourceRoots.forEach { root ->
            if (!root.exists()) return@forEach
            root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.forEach { file ->
                val text = file.readText()
                forbiddenApiTokens.forEach { token ->
                    if (text.contains(token)) problems += "${file.relativeTo(rootProject.projectDir)} contains $token"
                }
            }
            root.walkTopDown().filter { it.isFile && it.extension in setOf("cpp", "h", "hpp") }.forEach { file ->
                val text = file.readText()
                forbiddenNativeTokens.forEach { token ->
                    if (text.contains(token)) problems += "${file.relativeTo(rootProject.projectDir)} contains $token"
                }
            }
        }
        val bannedArtifacts = listOf("okhttp", "retrofit", "ktor-client", "cronet", "volley")
        val classpath = configurations.getByName("releaseRuntimeClasspath")
        classpath.incoming.resolutionResult.allComponents.forEach { component ->
            val id = component.id.toString().lowercase()
            if (bannedArtifacts.any { ban -> id.contains(ban) }) {
                problems += "network dependency $id"
            }
        }
        if (problems.isNotEmpty()) {
            throw GradleException("Forbidden network surface:\n" + problems.joinToString("\n"))
        }
        logger.lifecycle("verifyNoForbiddenPermissions: release manifest has no network permission")
    }
}

tasks.matching { it.name == "assembleRelease" }.configureEach {
    dependsOn("verifyNoForbiddenPermissions")
}

tasks.register<Exec>("buildLlamaAndroid") {
    group = "build"
    description = "Cross-compile llama.cpp and mtmd for arm64-v8a."
    workingDir = rootProject.projectDir
    commandLine("bash", "scripts/build-llama-android.sh")
    environment(
        "ANDROID_HOME",
        System.getenv("ANDROID_HOME") ?: "${System.getProperty("user.home")}/android-sdk",
    )
}

tasks.configureEach {
    if (name.contains("CMake") || name.contains("externalNativeBuild")) {
        dependsOn("buildLlamaAndroid")
    }
}
