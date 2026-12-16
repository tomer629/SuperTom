plugins { alias(libs.plugins.jvm) }
kotlin { jvmToolchain(17) }
dependencies {
    implementation(libs.csv)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines)
    testImplementation(libs.kotlin.test)
}
