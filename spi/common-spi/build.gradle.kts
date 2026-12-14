plugins {
    `java-library`
}

dependencies {
    api(libs.edc.spi.core)
    implementation(libs.jackson.annotations)
    implementation(libs.jackson.databind)

    testImplementation(libs.edc.lib.json)
}
