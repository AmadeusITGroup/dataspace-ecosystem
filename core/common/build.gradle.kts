plugins {
    `java-library`
}

dependencies {
    api(project(":spi:common-spi"))
    implementation(libs.edc.runtime.metamodel)
    implementation(libs.edc.spi.core)
    implementation(libs.edc.lib.util)
    implementation(libs.edc.spi.jsonld)
    implementation(libs.edc.spi.transform)
    // JsonObjectToQuerySpecDseTransformer extends a transformer from this library
    api(libs.edc.lib.transform)
    implementation(libs.edc.spi.catalog)
    implementation(libs.edc.lib.query)
    
    testImplementation(libs.edc.core.junit)
    testImplementation(libs.edc.lib.json)
    testImplementation(libs.edc.lib.jsonld)
}
