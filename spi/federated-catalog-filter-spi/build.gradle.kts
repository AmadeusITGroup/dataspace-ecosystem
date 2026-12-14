plugins {
    `java-library`
}

dependencies {
    api(libs.edc.spi.core)
    api(project(":spi:common-spi"))
    implementation(libs.jackson.databind)

    testImplementation(libs.edc.lib.json)
}