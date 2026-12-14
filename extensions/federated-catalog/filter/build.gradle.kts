plugins {
    id("java")
    id(libs.plugins.swagger.get().pluginId)
}

group = "org.eclipse.edc"
version = "unspecified"

dependencies {
    api(project(":spi:common-spi"))
    implementation(project(":core:common"))
    implementation(libs.jackson.core)
    implementation(libs.jackson.databind)
    implementation(libs.jackson.annotations)
    implementation(libs.edc.spi.core)
    implementation(libs.edc.spi.identitytrust)
    implementation(libs.edc.spi.policy.engine)
    implementation(libs.edc.spi.policy.engine.lib)
    implementation(libs.edc.runtime.metamodel)
    implementation(libs.edc.spi.boot)
    implementation(libs.edc.core.jersey)
    implementation(libs.jakarta.rsApi)
    implementation(libs.edc.spi.contract)
    implementation(project(":extensions:common:policies"))
    implementation(libs.edc.spi.catalog)
    implementation(libs.edc.protocol.dsp.catalog.v2025)
    api(libs.edc.spi.controlplane)
    implementation(libs.edc.spi.identity.did)
    implementation(libs.edc.spi.transform)
    implementation(libs.edc.lib.transform)
    implementation(libs.edc.protocol.dsp.catalog)
    implementation(libs.edc.dsp.spi.v2025)
    implementation(libs.edc.lib.jerseyproviders)
    implementation(libs.edc.spi.control.plane.transform)
    implementation(libs.edc.spi.web)
    testImplementation(libs.edc.lib.jsonld)
    testImplementation(libs.edc.lib.query)
    testImplementation(libs.edc.core.junit)
    testImplementation(testFixtures(libs.edc.core.jersey))
    testImplementation(libs.restAssured)
}

tasks.test {
    useJUnitPlatform()
}

edcBuild {
    swagger {
        apiGroup.set("federated-catalog")
    }
}
