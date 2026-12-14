package org.eclipse.edc.test.system;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import org.apache.http.HttpStatus;
import org.eclipse.dse.spi.issuerservice.VisibilityScope;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.CredentialProfile;
import org.eclipse.edc.issuerservice.api.DomainAttestationDto;
import org.eclipse.edc.issuerservice.api.MembershipAttestationDto;
import org.eclipse.edc.issuerservice.api.VisibilityAttestationDto;
import org.eclipse.edc.issuerservice.api.admin.credentialdefinition.v1.unstable.model.CredentialDefinitionDto;
import org.eclipse.edc.issuerservice.api.admin.credentials.v1.unstable.model.AttestationDefinitionRequest;
import org.eclipse.edc.issuerservice.api.admin.holder.v1.unstable.model.HolderDto;
import org.eclipse.edc.issuerservice.spi.issuance.model.MappingDefinition;
import org.eclipse.edc.jsonld.spi.JsonLd;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static io.restassured.RestAssured.given;
import static io.restassured.http.ContentType.JSON;
import static org.eclipse.dse.iam.policy.PolicyConstants.DOMAIN_CREDENTIAL_TYPE;
import static org.eclipse.dse.iam.policy.PolicyConstants.VISIBILITY_CREDENTIAL_TYPE;
import static org.eclipse.edc.test.system.ParticipantConstants.CLUSTER_HOSTNAME;
import static org.eclipse.edc.test.system.ParticipantConstants.SCHEME;

abstract class AbstractAuthority extends AbstractEntity {

    public static final String DOMAIN_ROUTE = "route";
    public static final String DOMAIN_TRAVEL = "travel";

    @Override
    protected String did() {
        return "did:web:" + name() + "-identityhub:api:did";
    }

    @Override
    protected String vaultUrl() {
        return "%s://%s/%s/vault".formatted(SCHEME, CLUSTER_HOSTNAME, name());
    }

    protected String telemetryUrl() {
        return "%s://%s/%s/telemetry-events".formatted(SCHEME, CLUSTER_HOSTNAME, name());
    }

    protected String csvManagerUrl() {
        return "%s://%s/%s/billing-reports".formatted(SCHEME, CLUSTER_HOSTNAME, name());
    }

    @Override
    protected String identityHubIdentityUrl() {
        return "%s://%s/%s/ih/identity".formatted(SCHEME, CLUSTER_HOSTNAME, name());
    }

    /**
     * Management API of the federated catalog, which serves the catalog query ({@code /v4/catalogs/request}) and the DSE asset count ({@code /v4/catalogs/query/count}).
     */
    protected String federatedCatalogManagementUrl() {
        return "%s://%s/%s/fc/management".formatted(SCHEME, CLUSTER_HOSTNAME, name());
    }

    protected String issuerServiceAdminUrl() {
        return "%s://%s/%s/is/issueradmin".formatted(SCHEME, CLUSTER_HOSTNAME, name());
    }

    public void defineMembershipCredential() {
        var attestationId = createMembershipCredentialAttestation();
        createMembershipCredentialDefinition(attestationId);
    }

    public void defineDomainCredential() {
        var attestationId = createDomainCredentialAttestation();
        createDomainCredentialDefinition(attestationId);
    }

    public void defineVisibilityCredential() {
        var attestationId = createVisibilityCredentialAttestation();
        createVisibilityCredentialDefinition(attestationId);
    }

    public void createParticipantVisibilityAttestation(String did) {
        var dto = new VisibilityAttestationDto(did, did, VisibilityScope.ALL);

        given()
                .baseUri(issuerServiceAdminUrl())
                .body(dto)
                .contentType(JSON)
                .when()
                .post("/v1beta/participants/%s/attestation-visibility".formatted(did()))
                .then()
                .statusCode(isStatus2xxOrConflict());
    }

    public void createParticipant(String name, String did) {
        createHolder(name, did);
        createParticipantMembershipAttestation(name, did);
        createParticipantDomainAttestation(did);
        createUnAuthorizedParticipantDomainAttestation(did);
    }

    public List<JsonObject> queryCatalog(ObjectMapper mapper, JsonLd jsonLd, String catalogUrl) throws JsonProcessingException {
        var catalogs = given()
                .baseUri(catalogUrl)
                .contentType(JSON)
                .body("""
                        {
                            "@context": {
                                "@vocab": "https://w3id.org/edc/v0.0.1/ns/"
                            },
                            "@type": "QuerySpec",
                            "filterExpression": [],
                            "limit": 100,
                            "offset": 0
                        }
                        """)
                .when()
                .post()
                .then()
                .statusCode(200)
                .extract().body().asString();

        return mapper.readValue(catalogs, JsonArray.class).stream()
                .map(JsonValue::asJsonObject)
                .map(jsonObject -> jsonLd.expand(jsonObject).orElseThrow(f -> new RuntimeException(f.getFailureDetail())))
                .collect(Collectors.toList());
    }

    private String createMembershipCredentialAttestation() {
        var dto = new AttestationDefinitionRequest(
                "membership-attestation-def-1",
                "json-database",
                Map.of(
                        "dataSourceName", "membership",
                        "tableName", "membership_attestation",
                        "propertiesColumn", "properties"
                )
        );

        given()
                .baseUri(issuerServiceAdminUrl())
                .body(dto)
                .contentType(JSON)
                .when()
                .post("/v1beta/participants/%s/attestations".formatted(did()))
                .then()
                .statusCode(isStatus2xxOrConflict());

        return dto.id();
    }

    private String createDomainCredentialAttestation() {
        var dto = new AttestationDefinitionRequest(
                "domain-attestation-def-1",
                "database",
                Map.of(
                        "dataSourceName", "domain",
                        "tableName", "domain_attestation"
                )
        );

        given()
                .baseUri(issuerServiceAdminUrl())
                .body(dto)
                .contentType(JSON)
                .when()
                .post("/v1beta/participants/%s/attestations".formatted(did()))
                .then()
                .statusCode(isStatus2xxOrConflict());

        return dto.id();
    }

    private String createVisibilityCredentialAttestation() {
        var dto = new AttestationDefinitionRequest(
                "visibility-attestation-def-1",
                "json-database",
                Map.of(
                        "dataSourceName", "default",
                        "tableName", "visibility_attestation",
                        "propertiesColumn", "properties",
                        "required", true
                )
        );

        given()
                .baseUri(issuerServiceAdminUrl())
                .body(dto)
                .contentType(JSON)
                .when()
                .post("/v1beta/participants/%s/attestations".formatted(did()))
                .then()
                .statusCode(isStatus2xxOrConflict());

        return dto.id();
    }

    private void createMembershipCredentialDefinition(String attestationId) {
        var dto = CredentialDefinitionDto.Builder.newInstance()
                .attestation(attestationId)
                .credentialType("MembershipCredential")
                .id("membership-credential-def-1")
                .format(CredentialProfile.DCP_PROFILE_VC11)
                .validity(TimeUnit.DAYS.toSeconds(365 * 10))
                .jsonSchemaUrl("https://example.com/schema/membership-credential.json")
                .mapping(new MappingDefinition("name", "credentialSubject.name", true))
                .mapping(new MappingDefinition("membership_type", "credentialSubject.membership.membershipType", true))
                .mapping(new MappingDefinition("membership_start_date", "credentialSubject.membership.since", true))
                .mapping(new MappingDefinition("companySegment", "credentialSubject.companySegment", false))
                .mapping(new MappingDefinition("accessType", "credentialSubject.accessType", false))
                .build();

        given()
                .baseUri(issuerServiceAdminUrl())
                .body(dto)
                .contentType(JSON)
                .when()
                .post("/v1beta/participants/%s/credentialdefinitions".formatted(did()))
                .then()
                .statusCode(isStatus2xxOrConflict());

    }

    private void createDomainCredentialDefinition(String attestationId) {
        var dto = CredentialDefinitionDto.Builder.newInstance()
                .attestation(attestationId)
                .credentialType(DOMAIN_CREDENTIAL_TYPE)
                .id("domain-credential-def-1")
                .format(CredentialProfile.DCP_PROFILE_VC11)
                .validity(TimeUnit.DAYS.toSeconds(365 * 10))
                .jsonSchemaUrl("https://example.com/schema/domain-credential.json")
                .mapping(new MappingDefinition("domain", "credentialSubject.domain", true))
                .build();

        given()
                .baseUri(issuerServiceAdminUrl())
                .body(dto)
                .contentType(JSON)
                .when()
                .post("/v1beta/participants/%s/credentialdefinitions".formatted(did()))
                .then()
                .statusCode(isStatus2xxOrConflict());

    }

    private void createVisibilityCredentialDefinition(String attestationId) {
        var dto = CredentialDefinitionDto.Builder.newInstance()
                .attestation(attestationId)
                .credentialType(VISIBILITY_CREDENTIAL_TYPE)
                .id("visibility-credential-def-1")
                .format(CredentialProfile.DCP_PROFILE_VC11)
                .validity(TimeUnit.DAYS.toSeconds(365 * 10))
                .jsonSchemaUrl("https://example.com/schema/visibility-credential.json")
                .mapping(new MappingDefinition("visibility_scope", "credentialSubject.visibility_scope", true))
                .build();

        given()
                .baseUri(issuerServiceAdminUrl())
                .body(dto)
                .contentType(JSON)
                .when()
                .post("/v1beta/participants/%s/credentialdefinitions".formatted(did()))
                .then()
                .statusCode(isStatus2xxOrConflict());
    }

    private void createHolder(String name, String did) {
        var dto = new HolderDto(did, did, name, Map.of());

        given()
                .baseUri(issuerServiceAdminUrl())
                .body(dto)
                .contentType(JSON)
                .when()
                .post("/v1beta/participants/%s/holders".formatted(did()))
                .then()
                .statusCode(isStatus2xxOrConflict());
    }

    private void createParticipantMembershipAttestation(String name, String did) {
        given()
                .baseUri(issuerServiceAdminUrl())
                .body(membershipAttestation(name, did, Map.of()))
                .contentType(JSON)
                .when()
                .post("/v1beta/participants/%s/attestation-membership".formatted(did()))
                .then()
                .statusCode(isStatus2xxOrConflict());

    }

    /**
     * Sets the {@code accessType} property of the participant's membership attestation, issued in the next Membership VC.
     */
    public void updateParticipantMembershipAccessType(String name, String did, String accessType) {
        given()
                .baseUri(issuerServiceAdminUrl())
                .body(membershipAttestation(name, did, Map.of("accessType", accessType)))
                .contentType(JSON)
                .when()
                .put("/v1beta/participants/%s/attestation-membership".formatted(did()))
                .then()
                .statusCode(isStatus2xx());
    }

    // The update endpoint replaces the whole properties blob, so both create and update start from the same defaults.
    private static MembershipAttestationDto membershipAttestation(String name, String did, Map<String, Object> extraProperties) {
        var properties = new HashMap<String, Object>(Map.of("companySegment", "Airlines"));
        properties.putAll(extraProperties);
        return new MembershipAttestationDto(did, name, did, "FullMember", properties);
    }

    private void createParticipantDomainAttestation(String did) {
        var dto = new DomainAttestationDto(
                null,
                did,
                DOMAIN_ROUTE
        );
        given()
                .baseUri(issuerServiceAdminUrl())
                .body(dto)
                .contentType(JSON)
                .when()
                .post("/v1beta/participants/%s/attestation-domain".formatted(did()))
                .then()
                .statusCode(isStatus2xxOrConflict());
    }

    private void createUnAuthorizedParticipantDomainAttestation(String did) {
        var dto = new DomainAttestationDto(
                null,
                did,
                DOMAIN_TRAVEL
        );
        given()
                .baseUri(issuerServiceAdminUrl())
                .body(dto)
                .contentType(JSON)
                .when()
                .post("/v1beta/participants/%s/attestation-domain".formatted(did()))
                .then()
                .statusCode(HttpStatus.SC_FORBIDDEN);
    }

}
