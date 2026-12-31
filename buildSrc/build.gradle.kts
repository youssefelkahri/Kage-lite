plugins { java }
dependencies {
  // The root plugins take the Android and Kotlin plugins from here.
  implementation("com.android.tools.build:gradle:9.5.1")
  implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
  implementation("org.ow2.asm:asm:9.9.1")
}
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
