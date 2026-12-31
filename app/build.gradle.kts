import com.android.build.api.instrumentation.FramesComputationMode
import com.android.build.api.instrumentation.InstrumentationScope
import java.util.Properties
plugins { id("com.android.application"); id("org.jetbrains.kotlin.plugin.compose") }

val keys = Properties().apply { rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }

/** What belongs to one person (see private.properties.example); the app builds without it. */
val own = Properties().apply { rootProject.file("about.properties").reader().use { load(it) }; rootProject.file("private.properties").takeIf { it.exists() }?.reader()?.use { load(it) } }
fun own(k: String) = "\"" + own.getProperty(k, "").trim().replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
  namespace = "app.kagem"
  compileSdk { version = release(37) }
  buildToolsVersion = "36.0.0"
  defaultConfig {
    applicationId = "app.kagem"
    minSdk = 24
    targetSdk = 36
    versionCode = (providers.gradleProperty("code").orNull ?: "16").toInt()
    versionName = providers.gradleProperty("name").orNull ?: "0.9.4"
    for (k in listOf("TMDB_KEY", "STARTER_REPOS", "STARTER_LIST", "MAKER", "CHANNEL", "CHANNEL_CODE", "GITHUB", "GITHUB_CODE", "SUPPORT", "SUPPORT_CODE", "SUPPORT2", "SUPPORT2_CODE")) buildConfigField("String", k, own(k))
    // -Pupdates=… asks another place for new versions, to try them out.
    buildConfigField("String", "UPDATES", "\"${providers.gradleProperty("updates").orNull ?: own.getProperty("UPDATES", "")}\"")
    ndk { abiFilters += (providers.gradleProperty("abis").orNull ?: "arm64-v8a,armeabi-v7a").split(",") }
  }
  signingConfigs {
    if (keys.containsKey("storeFile")) create("release") {
      storeFile = rootProject.file(keys.getProperty("storeFile")); storePassword = keys.getProperty("storePassword")
      keyAlias = keys.getProperty("keyAlias"); keyPassword = keys.getProperty("keyPassword")
    }
  }
  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "ext-keep.pro")
      signingConfig = signingConfigs.findByName("release")
    }
  }
  buildFeatures { compose = true; buildConfig = true }
  compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17; isCoreLibraryDesugaringEnabled = true }
  packaging {
    resources.excludes += listOf("META-INF/{AL2.0,LGPL2.1,DEPENDENCIES,LICENSE*,NOTICE*,INDEX.LIST,*.md,versions/9/OSGI-INF/**}", "mozilla/public-suffix-list.txt", "META-INF/androidx/**", "google/protobuf/*.proto")
    jniLibs.useLegacyPackaging = true
    dex.useLegacyPackaging = true
  }
  // The libraries bring a hundred languages; the app speaks three.
  androidResources { localeFilters += listOf("ar", "en", "fr") }
  lint { checkReleaseBuilds = false }
  dependenciesInfo { includeInApk = false }
}
// Two faults inside libraries are led to the app's own code: hidden pages that stay open, and searches that hold hundreds of copies of a page.
androidComponents { onVariants { v ->
  v.instrumentation.transformClassesWith(fix.HiddenPages::class.java, InstrumentationScope.ALL) {}
  v.instrumentation.transformClassesWith(fix.LightMatches::class.java, InstrumentationScope.ALL) {}
  v.instrumentation.setAsmFramesComputationMode(FramesComputationMode.COPY_FRAMES)
} }
kotlin { compilerOptions { optIn.addAll("com.lagradost.cloudstream3.Prerelease", "com.lagradost.cloudstream3.UnsafeSSL", "com.lagradost.cloudstream3.InternalAPI", "kotlin.uuid.ExperimentalUuidApi", "androidx.media3.common.util.UnstableApi") } }

// Android 7 (minSdk 24) cannot run newer Jackson lines.
// Android ships its own org.json; a second copy crashes after shrinking.
configurations.matching { !it.name.contains("test", true) }.configureEach { exclude(group = "org.json", module = "json") }
configurations.all { resolutionStrategy { force("com.fasterxml.jackson.core:jackson-databind:2.13.5", "com.fasterxml.jackson.core:jackson-core:2.13.5", "com.fasterxml.jackson.core:jackson-annotations:2.13.5", "com.fasterxml.jackson.module:jackson-module-kotlin:2.13.5") } }


dependencies {
  coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
  implementation(platform("androidx.compose:compose-bom:2026.09.00"))
  implementation("androidx.compose.ui:ui"); implementation("androidx.compose.foundation:foundation"); implementation("androidx.compose.material3:material3")
  implementation("androidx.compose.material:material-icons-core")
  implementation("androidx.activity:activity-compose:1.13.0")
  implementation("androidx.core:core-ktx:1.19.1")
  implementation("androidx.appcompat:appcompat:1.8.0")
  implementation("androidx.fragment:fragment-ktx:1.9.1")
  implementation("androidx.preference:preference-ktx:1.2.1")
  implementation("androidx.recyclerview:recyclerview:1.4.0")
  implementation("com.google.android.material:material:1.14.0")
  for (m in listOf("exoplayer", "exoplayer-hls", "exoplayer-dash", "datasource-okhttp", "ui")) implementation("androidx.media3:media3-$m:1.11.1")
  implementation("io.coil-kt:coil-compose:2.7.0")
  implementation("com.squareup.okhttp3:okhttp:5.5.1")
  implementation("org.conscrypt:conscrypt-android:2.5.3")
  implementation("com.github.recloudstream.cloudstream:library-android:4.8.0")
  implementation("com.github.Blatzar:NiceHttp:0.4.18")
  implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.13.5")
  implementation("com.google.code.gson:gson:2.13.2")
  implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
  implementation("org.jetbrains.kotlinx:kotlinx-collections-immutable:0.4.0")
  testImplementation("junit:junit:4.13.2")
}
