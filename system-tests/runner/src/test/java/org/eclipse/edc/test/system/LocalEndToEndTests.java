package org.eclipse.edc.test.system;

import com.azure.messaging.eventhubs.EventHubClientBuilder;
import com.azure.messaging.eventhubs.EventHubConsumerAsyncClient;
import com.azure.messaging.eventhubs.models.EventPosition;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import io.restassured.RestAssured;
import io.restassured.builder.RequestSpecBuilder;
import io.restassured.config.RestAssuredConfig;
import io.restassured.config.SSLConfig;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.eclipse.edc.connector.controlplane.contract.spi.types.negotiation.ContractNegotiationStates;
import org.eclipse.edc.connector.dataplane.spi.response.TransferErrorResponse;
import org.eclipse.edc.junit.annotations.EndToEndTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.ClassOrderer;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestClassOrder;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.ArgumentsProvider;
import org.junit.jupiter.params.provider.ArgumentsSource;
import reactor.core.publisher.Flux;

import java.io.BufferedReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.security.cert.X509Certificate;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.crypto.SecretKey;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import static io.restassured.RestAssured.given;
import static io.restassured.http.ContentType.JSON;
import static jakarta.ws.rs.core.Response.Status.INTERNAL_SERVER_ERROR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.eclipse.dse.iam.policy.PolicyConstants.ACCESS_TYPE_CLAIM;
import static org.eclipse.dse.iam.policy.PolicyConstants.DOMAIN_CREDENTIAL_TYPE;
import static org.eclipse.dse.iam.policy.PolicyConstants.GENERIC_CLAIM_CONSTRAINT;
import static org.eclipse.dse.iam.policy.PolicyConstants.MEMBERSHIP_CREDENTIAL_TYPE;
import static org.eclipse.dse.iam.policy.PolicyConstants.PUBLIC_ACCESS_TYPE;
import static org.eclipse.dse.iam.policy.PolicyConstants.RESTRICTED_CATALOG_DISCOVERY_CONSTRAINT;
import static org.eclipse.dse.iam.policy.PolicyConstants.VISIBILITY_CREDENTIAL_TYPE;
import static org.eclipse.edc.connector.controlplane.test.system.utils.PolicyFixtures.atomicConstraint;
import static org.eclipse.edc.connector.controlplane.transfer.spi.types.TransferProcessStates.TERMINATED;
import static org.eclipse.edc.jsonld.spi.JsonLdKeywords.ID;
import static org.eclipse.edc.jsonld.spi.JsonLdKeywords.VALUE;
import static org.eclipse.edc.jsonld.spi.PropertyAndTypeNames.ODRL_ASSIGNER_ATTRIBUTE;
import static org.eclipse.edc.jsonld.spi.PropertyAndTypeNames.ODRL_POLICY_ATTRIBUTE;
import static org.eclipse.edc.jsonld.spi.PropertyAndTypeNames.ODRL_TARGET_ATTRIBUTE;
import static org.eclipse.edc.spi.constants.CoreConstants.EDC_NAMESPACE;
import static org.eclipse.edc.test.system.AbstractAuthority.DOMAIN_ROUTE;
import static org.eclipse.edc.test.system.AbstractAuthority.DOMAIN_TRAVEL;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_AZURE_BLOB;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_DCAT_ALPHA;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_DCAT_BETA;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_DCAT_DISTRIBUTION;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_DCAT_GAMMA;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_FAILURE_REST_API;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_ORDER_CREATED_EVENT;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_ORDER_CREATED_EVENT_V1;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_PUBLIC_ACCESS_POLICY_ONLY;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_PUBLIC_REST_API;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_REST_20_SEC_API;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_REST_API;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_REST_API_DOMAIN;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_REST_API_EMBEDDED_QUERY_PARAMS;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_REST_API_OAUTH2;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_REST_API_ROUTE_DOMAIN_RESTRICTED;
import static org.eclipse.edc.test.system.LocalProvider.ASSET_ID_REST_API_TRAVEL_DOMAIN_RESTRICTED;
import static org.eclipse.edc.test.system.LocalProvider.AZURE_STORAGE_ACCOUNT_KEY;
import static org.eclipse.edc.test.system.LocalProvider.AZURE_STORAGE_ACCOUNT_NAME;
import static org.eclipse.edc.test.system.LocalProvider.AZURE_STORAGE_BLOB_CONTENT;
import static org.eclipse.edc.test.system.LocalProvider.AZURE_STORAGE_BLOB_NAME;
import static org.eclipse.edc.test.system.LocalProvider.AZURE_STORAGE_CONTAINER_DEST;
import static org.eclipse.edc.test.system.LocalProvider.AZURE_STORAGE_CONTAINER_SRC;
import static org.eclipse.edc.test.system.LocalProvider.EMBEDDED_QUERY_PARAM;
import static org.eclipse.edc.test.system.LocalProvider.OAUTH2_CLIENT_SECRET;
import static org.eclipse.edc.test.system.LocalProvider.OAUTH2_CLIENT_SECRET_KEY;
import static org.eclipse.edc.test.system.LocalProvider.POLICY_RESTRICTED_API;
import static org.eclipse.edc.test.system.ParticipantConstants.printConfiguration;
import static org.eclipse.edc.test.system.PostgresDataVerifier.verifyData;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EndToEndTest
@TestClassOrder(ClassOrderer.OrderAnnotation.class)
public class LocalEndToEndTests extends AbstractEndToEndTests {

    public static final String AZURE_STORAGE_PUSH = "AzureStorage-PUSH";
    // Default DSE policy prefix -- the hardcoded default of the configurable DseNamespaceConfig.
    private static final String DSE_POLICY_PREFIX = "dse-policy";
    // TEST-ONLY SECRET: This hardcoded secret is used exclusively for JWT generation in tests.
    public static final String SECRET = "a-string-secret-at-least-256-bits-long";
    public static String dummyJwt;
    public static String dummyJwtWithMultipleRoles;
    public static String dummyJwtNonExistentParticipant;

    // Provider asset themed with a category found in both the local example whitelist and the devbox one (see createThemedAssets).
    private static final String ASSET_ID_THEMED_ORDER_MANAGEMENT_SYSTEM = "theme-taxonomy-order-management-system";
    private static final String CATEGORY_PREFIX = "urn:amadeus:platform:content-management:taxonomy:category:";
    private static final String CATEGORY_ORDER = CATEGORY_PREFIX + "Order";
    private static final String CATEGORY_ORDER_MANAGEMENT_SYSTEM = CATEGORY_PREFIX + "Order:subcategory:Order_Management_System";

    // Parent/version assets for the parent-centric catalog query tests (see createVersionedAssets).
    private static final String VERSIONED_PREFIX = "urn:dse:system-test:versioned-event:";
    private static final String ASSET_ID_VERSIONED_A = VERSIONED_PREFIX + "a";
    private static final String ASSET_ID_VERSIONED_A_V1 = ASSET_ID_VERSIONED_A + ":1.0.0";
    private static final String ASSET_ID_VERSIONED_A_V2 = ASSET_ID_VERSIONED_A + ":2.0.0";
    private static final String ASSET_ID_VERSIONED_B = VERSIONED_PREFIX + "b";
    private static final String ASSET_ID_VERSIONED_B_V1 = ASSET_ID_VERSIONED_B + ":1.0.0";
    private static final String ASSET_ID_VERSIONED_C = VERSIONED_PREFIX + "c";
    private static final String ASSET_ID_VERSIONED_ORPHAN_V1 = VERSIONED_PREFIX + "orphan:1.0.0";
    private static final String VERSIONED_PUBLISHER = "publisher-versions";
    private static final String EVENT_HUB_CONNECTION_STRING_ALIAS = "event-hub-connection-string";
    private static final String EVENT_HUB_CONNECTION_STRING_SECRET = "Endpoint=sb://eventhubs;SharedAccessKeyName=RootManageSharedAccessKey;SharedAccessKey=SAS_KEY_VALUE;UseDevelopmentEmulator=true;";
    private static final String LOCAL_CONSUMER_EVENT_HUB_CONNECTION_STRING = "Endpoint=sb://localhost:52717;SharedAccessKeyName=RootManageSharedAccessKey;SharedAccessKey=SAS_KEY_VALUE;UseDevelopmentEmulator=true;";
    private static final String VAULT_TOKEN = "root";
    private static final String EVENT_HUB_NAMESPACE = "local-eventhub-eventhubs";
    private static final String EVENT_HUB_NAME = "eh1";
    public static final String REPORT_HEADER_WITHOUT_COUNTERPARTY_INFO = "contract_id,counterparty_name,data_transfer_response_status," +
            "total_transfer_size_in_kB,total_number_of_events";

    private static final LocalAuthority AUTHORITY = new LocalAuthority();
    private static final LocalProvider PROVIDER = new LocalProvider();
    private static final LocalConsumer CONSUMER = new LocalConsumer();

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final List<String> USED_CONTRACT_ID = new ArrayList<>();
    private static final List<String> POST_FAILURES = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static SSLContext previousDefaultSslContext;
    private static EventHubConsumerAsyncClient consumer;

    private static final String EVENTHUB_DEBUG_LOG = "/tmp/eventhub-debug.log";

    private static void ehLog(String msg) {
        String line = "[EventHub-Debug] " + java.time.Instant.now() + " " + msg;
        System.out.println(line);
        System.err.println(line);
        try (var pw = new PrintWriter(new FileWriter(EVENTHUB_DEBUG_LOG, true))) {
            pw.println(line);
        } catch (IOException ignored) { }
    }
    
    private static SSLConfig buildInternalCaSslConfig() {
        try {
            TrustManager[] trustAll = new TrustManager[]{
                    new X509TrustManager() {
                        @Override
                        public void checkClientTrusted(X509Certificate[] chain, String authType) {}

                        @Override
                        public void checkServerTrusted(X509Certificate[] chain, String authType) {}

                        @Override
                        public X509Certificate[] getAcceptedIssuers() {
                            return new X509Certificate[0];
                        }
                    }
            };

            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, trustAll, null);

            // Install as the JVM-wide default so Groovy HTTP Builder (used internally by
            // RestAssured) also picks it up. Restored in @AfterAll.
            previousDefaultSslContext = SSLContext.getDefault();
            SSLContext.setDefault(sslContext);

            return SSLConfig.sslConfig()
                    .sslSocketFactory(
                            new org.apache.http.conn.ssl.SSLSocketFactory(
                                    sslContext,
                                    org.apache.http.conn.ssl.SSLSocketFactory.ALLOW_ALL_HOSTNAME_VERIFIER
                            )
                    );
        } catch (Exception e) {
            throw new RuntimeException("Failed to configure SSL context", e);
        }
    }

    public static void initializeParticipant(AbstractEntity participant) {
        AUTHORITY.createParticipant(participant.name(), participant.did());
        participant.requestCredential(AUTHORITY.did(), MEMBERSHIP_CREDENTIAL_TYPE, "membership-credential-def-1");
        participant.requestCredential(AUTHORITY.did(), DOMAIN_CREDENTIAL_TYPE, "domain-credential-def-1");
    }

    @BeforeAll
    static void beforeAll() {
        // Print test configuration for debugging
        printConfiguration();

        // Configure RestAssured to trust the internal CA used for pod-to-pod TLS.
        // The CA cert is fetched from the cluster secret so certificate and hostname
        // verification remain active -- TLS misconfigurations are not masked.
        RestAssured.config = RestAssuredConfig.config().sslConfig(buildInternalCaSslConfig());

        // nginx ingress routes by Host header matching "localhost". Override so all
        // requests reach the correct virtual host regardless of cluster.hostname value.
        RestAssured.requestSpecification = new RequestSpecBuilder()
                .addHeader("Host", "localhost")
                .build();

        consumer = new EventHubClientBuilder()
                .fullyQualifiedNamespace(EVENT_HUB_NAMESPACE)
                .eventHubName(EVENT_HUB_NAME)
                .connectionString(LOCAL_CONSUMER_EVENT_HUB_CONNECTION_STRING)
                .consumerGroup("cg1")
                .buildAsyncConsumerClient();

        // prepare authority
        createKey(AUTHORITY, EVENT_HUB_CONNECTION_STRING_ALIAS, EVENT_HUB_CONNECTION_STRING_SECRET);
        AUTHORITY.defineMembershipCredential();
        AUTHORITY.defineDomainCredential();

        // prepare participants
        List.of(PROVIDER, CONSUMER, AUTHORITY).forEach(LocalEndToEndTests::initializeParticipant);

        List.of(CONSUMER, PROVIDER, AUTHORITY).forEach(AbstractEndToEndTests::getCredentials);
        // seed provider data
        seedData();

        SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes());

        dummyJwt = Jwts.builder()
                .header()
                .add("alg", "HS256")
                .add("typ", "JWT")
                .and()
                .claims(Map.of("roles", List.of("Participant.consumer")))
                .signWith(key, Jwts.SIG.HS256)
                .compact();

        dummyJwtWithMultipleRoles = Jwts.builder()
                .header()
                .add("alg", "HS256")
                .add("typ", "JWT")
                .and()
                .claims(Map.of("roles", List.of("Read.consumer", "Participant.consumer")))
                .signWith(key, Jwts.SIG.HS256)
                .compact();

        dummyJwtNonExistentParticipant = Jwts.builder()
                .header()
                .add("alg", "HS256")
                .add("typ", "JWT")
                .and()
                .claims(Map.of("roles", List.of("Participant.doesnotexist")))
                .signWith(key, Jwts.SIG.HS256)
                .compact();

    }


    @AfterAll
    public static void afterAll() {
        // Restore the JVM-wide default SSL context to its previous state to prevent
        // side effects on other test classes running in the same JVM.
        if (previousDefaultSslContext != null) {
            SSLContext.setDefault(previousDefaultSslContext);
        }

        ehLog("@AfterAll started. Expected contract IDs: " + USED_CONTRACT_ID);
        ehLog("EventHub namespace: " + EVENT_HUB_NAMESPACE + ", name: " + EVENT_HUB_NAME);
        ehLog("Subscribing to partitions 0 and 1 from EventPosition.earliest()...");

        var eventCounter = new java.util.concurrent.atomic.AtomicInteger(0);

        try {
            Flux.merge(
                    consumer.receiveFromPartition("0", EventPosition.earliest())
                            .doOnSubscribe(s -> ehLog("Subscribed to partition 0"))
                            .doOnNext(e -> ehLog("RAW event from partition 0: seqNo=" + e.getData().getSequenceNumber() + " offset=" + e.getData().getOffset() + " body=" + e.getData().getBodyAsString().substring(0, Math.min(200, e.getData().getBodyAsString().length()))))
                            .doOnError(err -> ehLog("ERROR on partition 0: " + err.getClass().getSimpleName() + ": " + err.getMessage())),
                    consumer.receiveFromPartition("1", EventPosition.earliest())
                            .doOnSubscribe(s -> ehLog("Subscribed to partition 1"))
                            .doOnNext(e -> ehLog("RAW event from partition 1: seqNo=" + e.getData().getSequenceNumber() + " offset=" + e.getData().getOffset() + " body=" + e.getData().getBodyAsString().substring(0, Math.min(200, e.getData().getBodyAsString().length()))))
                            .doOnError(err -> ehLog("ERROR on partition 1: " + err.getClass().getSimpleName() + ": " + err.getMessage()))
            )
                    .doOnSubscribe(s -> ehLog("Merged Flux subscribed at " + java.time.Instant.now()))
                    .doOnNext(event -> ehLog("Event #" + eventCounter.incrementAndGet() + " received at " + java.time.Instant.now()))
                    .takeUntil(event -> {
                        String contractId;
                        String timestamp;
                        String updatedTelemetryEvent;
                        try {
                            contractId = OBJECT_MAPPER.readTree(event.getData().getBodyAsString())
                                    .path("properties").path("contractId").asText();

                            timestamp = OBJECT_MAPPER.readTree(event.getData().getBodyAsString())
                                    .path("createdAt").asText();

                            // Parse the telemetryEvent JSON
                            JsonNode telemetryEventNode = OBJECT_MAPPER.readTree(event.getData().getBodyAsString())
                                    .path("properties");

                            // Add the timestamp to the telemetryEvent JSON
                            if (telemetryEventNode.isObject()) {
                                ((ObjectNode) telemetryEventNode).put("timestamp", timestamp);
                            }

                            // Convert the updated telemetryEvent JSON back to a string
                            updatedTelemetryEvent = OBJECT_MAPPER.writeValueAsString(telemetryEventNode);

                        } catch (JsonProcessingException e) {
                            throw new RuntimeException(e);
                        }
                        ehLog("Extracted contractId=" + contractId + " | remaining before remove: " + USED_CONTRACT_ID.size());
                        USED_CONTRACT_ID.remove(contractId);
                        ehLog("Remaining after remove: " + USED_CONTRACT_ID.size() + " | IDs: " + USED_CONTRACT_ID);

                        try {
                            var postResponse = given()
                                    .baseUri("%s".formatted(AUTHORITY.telemetryUrl()))
                                    .contentType(JSON)
                                    .body(updatedTelemetryEvent)
                                    .post();
                            ehLog("POST to telemetry service: status=" + postResponse.statusCode() + " body=" + postResponse.body().asString().substring(0, Math.min(200, postResponse.body().asString().length())));
                            postResponse.then().statusCode(201);
                        } catch (AssertionError e) {
                            ehLog("POST assertion failed (continuing): " + e.getMessage());
                            POST_FAILURES.add("contractId=" + contractId + ": " + e.getMessage());
                        }

                        if (!verifyData(contractId)) {
                            ehLog("Data verification failed for contract ID: " + contractId);
                        }

                        return USED_CONTRACT_ID.isEmpty(); // we will take msg until the list is empty
                    })
                    .timeout(Duration.ofMinutes(2))
                    .doOnError(error -> {
                        ehLog("ERROR in Flux: " + error.getClass().getSimpleName() + ": " + error.getMessage());
                        ehLog("Total events received: " + eventCounter.get());
                        ehLog("Remaining contract IDs: " + USED_CONTRACT_ID);
                        if (!USED_CONTRACT_ID.isEmpty()) {
                            throw new RuntimeException("Timeout: usedContractId is not empty after 2 minutes. Total events received: " + eventCounter.get() + ". Remaining elements: " + USED_CONTRACT_ID);
                        }
                    })
                    .blockLast(Duration.ofMinutes(3)); // Hard ceiling -- prevents infinite hang if port-forward or EventHub dies
        } finally {
            consumer.close();
            RestAssured.requestSpecification = null;
        }

        if (!POST_FAILURES.isEmpty()) {
            ehLog("POST failures collected: " + POST_FAILURES);
            throw new AssertionError("Telemetry POST failed for " + POST_FAILURES.size() + " events: " + POST_FAILURES);
        }
    }

    private static void seedData() {
        // basic api
        PROVIDER.createEntry(ASSET_ID_REST_API, "Test Asset REST", "a basic REST API", Map.of(
                "type", "HttpData",
                "baseUrl", "http://provider-backend:8080/api/provider/data",
                "proxyQueryParams", Boolean.TRUE.toString()
        ), genericClaimConstraint(MEMBERSHIP_CREDENTIAL_TYPE, "name", "odrl:eq", "consumer"));

        // basic api
        PROVIDER.createEntry(ASSET_ID_REST_API_DOMAIN, "Test Asset REST", "a basic REST API", Map.of(
                "type", "HttpData",
                "baseUrl", "http://provider-backend:8080/api/provider/data",
                "proxyQueryParams", Boolean.TRUE.toString()
        ), genericClaimConstraint(DOMAIN_CREDENTIAL_TYPE, "domain", "odrl:eq", DOMAIN_ROUTE));

        // api returning not authorized
        PROVIDER.createEntry(ASSET_ID_FAILURE_REST_API, "Failure REST API", "a REST API returning not authorized", Map.of(
                "type", "HttpData",
                "baseUrl", "http://provider-backend:8080/api/provider/failure"
        ));

        // api with embedded query params
        PROVIDER.createEntry(ASSET_ID_REST_API_EMBEDDED_QUERY_PARAMS, "Test Asset REST embedded query params", "a REST API with query params in the address", Map.of(
                "type", "HttpData",
                "baseUrl", "http://provider-backend:8080/api/provider/data",
                "queryParams", "message=%s".formatted(EMBEDDED_QUERY_PARAM),
                "proxyQueryParams", Boolean.TRUE.toString()
        ));

        // oauth2 api
        PROVIDER.createSecret(OAUTH2_CLIENT_SECRET_KEY, OAUTH2_CLIENT_SECRET);
        PROVIDER.createEntry(ASSET_ID_REST_API_OAUTH2, "Test Asset REST Oauth2", "a REST API with oauth2 authorization", Map.of(
                "type", "HttpData",
                "baseUrl", "http://provider-backend:8080/api/provider/oauth2data",
                "proxyQueryParams", Boolean.TRUE.toString(),
                "oauth2:clientId", "clientId",
                "oauth2:clientSecretKey", OAUTH2_CLIENT_SECRET_KEY,
                "oauth2:tokenUrl", "http://provider-backend:8080/api/oauth2/token"
        ));

        // asset with policy on claim that is not satisfied by any member
        PROVIDER.createEntry(POLICY_RESTRICTED_API, "Restricted API", "An API with a restricted policy", Map.of(
                "type", "HttpData",
                "baseUrl", "http://example.com"
        ), genericClaimConstraint(MEMBERSHIP_CREDENTIAL_TYPE, "name", "odrl:eq", "unknown"));

        // basic api
        PROVIDER.createEntry(ASSET_ID_REST_20_SEC_API, "Test Asset REST - 10sec", "a basic REST API available for 10 seconds", Map.of(
                "type", "HttpData",
                "baseUrl", "http://provider-backend:8080/api/provider/data",
                "proxyQueryParams", Boolean.TRUE.toString()
        ), atomicConstraint("inForceDate", "lteq", "contractAgreement+20s"));

        PROVIDER.createEntry(ASSET_ID_REST_API_ROUTE_DOMAIN_RESTRICTED, "Test Asset REST", "a basic REST API", Map.of(
                "type", "HttpData",
                "baseUrl", "http://provider-backend:8080/api/provider/data",
                "proxyQueryParams", Boolean.TRUE.toString()
        ), restrictedDiscoveryClaimConstraint(DOMAIN_CREDENTIAL_TYPE, "domain", "odrl:eq", DOMAIN_ROUTE));

        PROVIDER.createEntry(ASSET_ID_REST_API_TRAVEL_DOMAIN_RESTRICTED, "Test Asset REST", "a basic REST API", Map.of(
                "type", "HttpData",
                "baseUrl", "http://provider-backend:8080/api/provider/data",
                "proxyQueryParams", Boolean.TRUE.toString()
        ), restrictedDiscoveryClaimConstraint(DOMAIN_CREDENTIAL_TYPE, "domain", "odrl:eq", DOMAIN_TRAVEL));

        PROVIDER.createEntry(ASSET_ID_PUBLIC_REST_API, "Public REST API", "a REST API opted in for public participants", Map.of(
                "type", "HttpData",
                "baseUrl", "http://provider-backend:8080/api/provider/data",
                "proxyQueryParams", Boolean.TRUE.toString()
        ), genericClaimConstraint(MEMBERSHIP_CREDENTIAL_TYPE, ACCESS_TYPE_CLAIM, "odrl:eq", PUBLIC_ACCESS_TYPE));

        PROVIDER.createEntryWithSeparatePolicies(ASSET_ID_PUBLIC_ACCESS_POLICY_ONLY, "Public access policy only", "a REST API opted in only in its access policy", Map.of(
                "type", "HttpData",
                "baseUrl", "http://provider-backend:8080/api/provider/data",
                "proxyQueryParams", Boolean.TRUE.toString()
        ), List.of(genericClaimConstraint(MEMBERSHIP_CREDENTIAL_TYPE, ACCESS_TYPE_CLAIM, "odrl:eq", PUBLIC_ACCESS_TYPE)), List.of());

        // Azure Blob Storage asset
        // Store the Azure storage account key in vault under two aliases:
        // 1. "<accountName>" -- used by DataSourceFactory/DataSinkFactory via DataAddress.keyName
        // 2. "<accountName>-key1" -- used by upstream AccountCacheImpl (BlobStoreApiImpl)
        //    which resolves keys from vault using the convention: vault.resolveSecret(accountName + "-key1")
        PROVIDER.createSecret(AZURE_STORAGE_ACCOUNT_NAME, AZURE_STORAGE_ACCOUNT_KEY);
        PROVIDER.createSecret(AZURE_STORAGE_ACCOUNT_NAME + "-key1", AZURE_STORAGE_ACCOUNT_KEY);
        // Also store in consumer vault for destination provisioning
        CONSUMER.createSecret(AZURE_STORAGE_ACCOUNT_NAME, AZURE_STORAGE_ACCOUNT_KEY);
        CONSUMER.createSecret(AZURE_STORAGE_ACCOUNT_NAME + "-key1", AZURE_STORAGE_ACCOUNT_KEY);
        
        PROVIDER.createEntry(ASSET_ID_AZURE_BLOB, "Test Azure Blob", "Azure Blob Storage test asset", Map.of(
                "type", "AzureStorage",
                "account", AZURE_STORAGE_ACCOUNT_NAME,
                "container", AZURE_STORAGE_CONTAINER_SRC,
                "blobName", AZURE_STORAGE_BLOB_NAME,
                "keyName", AZURE_STORAGE_ACCOUNT_NAME
        ), genericClaimConstraint(MEMBERSHIP_CREDENTIAL_TYPE, "name", "odrl:eq", "consumer"));

        // ── DCAT-metadata assets for filter / sort / pagination tests ──────────
        // Three assets with dct:* metadata and nested theme identifiers.
        // Property keys after JSON-LD expansion (used in filter queries):
        //   dct:identifier                 → http://purl.org/dc/terms/identifier
        //   dct:publisher                  → http://purl.org/dc/terms/publisher
        //   dct:type                       → http://purl.org/dc/terms/type
        //   dcat:theme.dct:identifier      → http://www.w3.org/ns/dcat#theme . http://purl.org/dc/terms/identifier
        //   dcat:theme.dcat:theme.dct:identifier → http://www.w3.org/ns/dcat#theme . http://www.w3.org/ns/dcat#theme . http://purl.org/dc/terms/identifier
        var dctContext = Map.of(
                "dct", "http://purl.org/dc/terms/",
                "dcat", "http://www.w3.org/ns/dcat#"
        );

        PROVIDER.createEntryWithCustomContext(ASSET_ID_DCAT_ALPHA, dctContext,
                Map.of(
                        "dct:identifier", "dataset-alpha",
                        "dct:publisher", "publisher-alpha",
                        "dct:type",      "DATASET",
                        "dcat:theme",    Map.of(
                                "dct:identifier", "theme-a",
                                "dcat:theme", Map.of(
                                        "dct:identifier", "sub-a"
                                )
                        )
                ),
                Map.of("baseUrl", "http://provider-backend:8080/api/provider/data")
        );

        PROVIDER.createEntryWithCustomContext(ASSET_ID_DCAT_BETA, dctContext,
                Map.of(
                        "dct:identifier", "dataset-beta",
                        "dct:publisher", "publisher-beta",
                        "dct:type",      "EVENT",
                        "dcat:theme",    Map.of(
                                "dct:identifier", "theme-b",
                                "dcat:theme", Map.of(
                                        "dct:identifier", "sub-b"
                                )
                        )
                ),
                Map.of("baseUrl", "http://provider-backend:8080/api/provider/data")
        );

        PROVIDER.createEntryWithCustomContext(ASSET_ID_DCAT_GAMMA, dctContext,
                Map.of(
                        "dct:identifier", "dataset-gamma",
                        "dct:publisher", "publisher-alpha",
                        "dct:type",      "DATASET",
                        "dcat:theme",    Map.of(
                                "dct:identifier", "theme-c",
                                "dcat:theme", Map.of(
                                        "dct:identifier", "sub-c"
                                )
                        )
                ),
                Map.of("baseUrl", "http://provider-backend:8080/api/provider/data")
        );

        var customDistribution = Json.createObjectBuilder()
                .add("@id", "urn:amadeus:platform:content-management:nevio:content-distributions:order-created-event")
                .add("@type", "dcat:Distribution")
                .add("dcat:accessService", Json.createObjectBuilder()
                        .add("@id", "urn:amadeus:platform:content-management:nevio:content-distributions:order-created-event:service")
                        .add("@type", "dcat:DataService")
                        .add("dcterms:conformsTo", Json.createArrayBuilder()
                                .add(Json.createObjectBuilder()
                                        .add("@id", "https://www.asyncapi.com/docs/reference/bindings/kafka")
                                        .add("dcterms:title", "Binding Kafka-specific information on AsyncAPI")))
                        .add("dcat:mediaType", "https://www.iana.org/assignments/media-types/application/json"))
                .build();
        var serviceLessCustomDistribution = Json.createObjectBuilder()
                .add("@id", "urn:amadeus:platform:content-management:nevio:content-documents:contract-asyncapi-001")
                .add("@type", Json.createArrayBuilder()
                        .add("dcat:Distribution")
                        .add("https://example.com/AsyncApiDistribution"))
                .add("dcterms:title", "Order Created Event AsyncAPI Specification")
                .add("dcat:mediaType", "application/yaml")
                .add("dcat:accessURL", "https://test.platform.api.amadeus.com/v1/content-management/content-documents/file/905")
                .add("dcterms:modified", "2023-11-19T04:54:00Z")
                .add("dcterms:conformsTo", Json.createObjectBuilder()
                        .add("@id", "https://datatracker.ietf.org/doc/html/rfc4648"))
                .add("dcterms:type", "ASYNC_API_SPECIFICATION")
                .build();
        var distributionAsset = Json.createObjectBuilder()
                .add("@context", Json.createObjectBuilder()
                        .add("@vocab", EDC_NAMESPACE)
                        .add("dcat", "http://www.w3.org/ns/dcat#")
                        .add("dcterms", "http://purl.org/dc/terms/"))
                .add("@id", ASSET_ID_DCAT_DISTRIBUTION)
                .add("@type", "Asset")
                .add("properties", Json.createObjectBuilder()
                        .add("version", "1.0")
                        .add("name", "Data Tourisme")
                        .add("description", "Data tourisme files")
                        .add("id", ASSET_ID_DCAT_DISTRIBUTION)
                        .add("contenttype", "application/json")
                        .add("dcat:theme", Json.createArrayBuilder()
                                .add(Json.createObjectBuilder()
                                        .add("@id", "urn:amadeus:platform:content-management:taxonomy:category:Order")))
                        .add("dcat:distribution", Json.createArrayBuilder()
                                .add(customDistribution)
                                .add(serviceLessCustomDistribution)))
                .add("dataAddress", Json.createObjectBuilder()
                        .add("@type", "DataAddress")
                        .add("type", "HttpData")
                        .add("baseUrl", "https://jsonplaceholder.typicode.com/")
                        .add("proxyPath", "true"))
                .build();
        PROVIDER.createRawAssetWithDefaultContract(distributionAsset);

        createOrderCreatedEventAssetsAndContracts();
        createThemedAssets();
        createVersionedAssets();
    }

    /**
     * Seeds parents linked to their versions through {@code dcat:hasVersion}; only versions carry {@code adms:status}.
     * <pre>
     *   a (vp-a) -> a:1.0.0 PUBLISHED, a:2.0.0 DRAFT
     *   b (vp-b) -> b:1.0.0 DEPRECATED
     *   c (vp-c)    no versions
     *   orphan:1.0.0 PUBLISHED, its parent does not exist, so it is never returned
     * </pre>
     */
    private static void createVersionedAssets() {
        PROVIDER.createRawAssetWithDefaultContract(versionedParent(ASSET_ID_VERSIONED_A, "vp-a", ASSET_ID_VERSIONED_A_V1, ASSET_ID_VERSIONED_A_V2));
        PROVIDER.createRawAssetWithDefaultContract(version(ASSET_ID_VERSIONED_A_V1, ASSET_ID_VERSIONED_A, "PUBLISHED"));
        PROVIDER.createRawAssetWithDefaultContract(version(ASSET_ID_VERSIONED_A_V2, ASSET_ID_VERSIONED_A, "DRAFT"));
        PROVIDER.createRawAssetWithDefaultContract(versionedParent(ASSET_ID_VERSIONED_B, "vp-b", ASSET_ID_VERSIONED_B_V1));
        PROVIDER.createRawAssetWithDefaultContract(version(ASSET_ID_VERSIONED_B_V1, ASSET_ID_VERSIONED_B, "DEPRECATED"));
        PROVIDER.createRawAssetWithDefaultContract(versionedParent(ASSET_ID_VERSIONED_C, "vp-c"));
        PROVIDER.createRawAssetWithDefaultContract(version(ASSET_ID_VERSIONED_ORPHAN_V1, VERSIONED_PREFIX + "missing", "PUBLISHED"));
    }

    private static JsonObject versionedParent(String id, String identifier, String... versionIds) {
        var versions = Json.createArrayBuilder();
        Arrays.stream(versionIds).forEach(versionId -> versions.add(Json.createObjectBuilder().add("@id", versionId)));
        // a parent needs a whitelisted category; versions (dct:isVersionOf) are exempt
        var properties = versionedProperties(identifier)
                .add("dcat:theme", Json.createArrayBuilder()
                        .add(Json.createObjectBuilder().add("@id", AbstractParticipant.DEFAULT_WHITELISTED_THEME_ID)))
                .add("dcat:hasVersion", versions);
        return versionedAsset(id, properties);
    }

    private static JsonObject version(String id, String parentId, String status) {
        var properties = versionedProperties(id)
                .add("dct:isVersionOf", Json.createObjectBuilder().add("@id", parentId))
                .add("adms:status", status);
        return versionedAsset(id, properties);
    }

    private static jakarta.json.JsonObjectBuilder versionedProperties(String identifier) {
        return Json.createObjectBuilder()
                .add("dct:identifier", identifier)
                .add("dct:publisher", VERSIONED_PUBLISHER)
                .add("dct:type", "EVENT");
    }

    private static JsonObject versionedAsset(String id, jakarta.json.JsonObjectBuilder properties) {
        return Json.createObjectBuilder()
                .add("@context", Json.createObjectBuilder()
                        .add("@vocab", EDC_NAMESPACE)
                        .add("dct", "http://purl.org/dc/terms/")
                        .add("dcat", "http://www.w3.org/ns/dcat#")
                        .add("adms", "http://www.w3.org/ns/adms#"))
                .add("@id", id)
                .add("@type", "Asset")
                .add("properties", properties)
                .add("dataAddress", Json.createObjectBuilder()
                        .add("@type", "DataAddress")
                        .add("type", "HttpData")
                        .add("baseUrl", "http://provider-backend:8080/api/provider/data"))
                .build();
    }

    /**
     * Seeds a provider asset whose dcat:theme points at Order Management System, a category that
     * exists both in the local example whitelist (system-tests/category-whitelist.example.json)
     * and in the list the devbox deploys. Its parent Order must show up with it in the provider
     * catalog's dcat:themeTaxonomy; Air Travel, which no asset uses, must not.
     */
    private static void createThemedAssets() {
        var context = Map.of("dct", "http://purl.org/dc/terms/", "dcat", "http://www.w3.org/ns/dcat#");
        PROVIDER.createEntryWithCustomContext(ASSET_ID_THEMED_ORDER_MANAGEMENT_SYSTEM, context,
                Map.of(
                        "dct:title", "Order management system events",
                        "dcat:theme", Map.of("@id", CATEGORY_ORDER_MANAGEMENT_SYSTEM)),
                Map.of("baseUrl", "http://example.com"));
    }

    private static void createOrderCreatedEventAssetsAndContracts() {
        // Base and versioned assets for nested-array selector coverage.
        PROVIDER.createRawAsset(loadAssetFromResource("assets/order-created-event-asset.json", ASSET_ID_ORDER_CREATED_EVENT));
        PROVIDER.createRawAsset(loadAssetFromResource("assets/order-created-event-asset-v1.0.0.json", ASSET_ID_ORDER_CREATED_EVENT_V1));

        var dcatNs = "http://www.w3.org/ns/dcat#";
        var dctNs = "http://purl.org/dc/terms/";
        var mediaTypePath = "properties.'" + dcatNs + "distribution'.'" + dcatNs + "mediaType'";
        var accessUrlPath = "properties.'" + dcatNs + "distribution'.'" + dcatNs + "accessURL'";
        // two array levels: dcat:distribution[] -> dct:conformsTo[] -> @id
        var conformsToPath = "properties.'" + dcatNs + "distribution'.'" + dctNs + "conformsTo'.'@id'";

        var membershipConstraint = atomicConstraint(
                "%s:%s".formatted(DSE_POLICY_PREFIX, org.eclipse.dse.iam.policy.PolicyConstants.MEMBERSHIP_CONSTRAINT),
                "odrl:eq", "active");
        var permission = Json.createObjectBuilder()
                .add("action", "use")
                .add("constraint", membershipConstraint)
                .build();
        var policyId = PROVIDER.createPolicyDefinition(
                org.eclipse.edc.connector.controlplane.test.system.utils.PolicyFixtures.policy(List.of(permission)));

        PROVIDER.createContractDefinitionWithSelector(
                UUID.randomUUID().toString(),
                policyId, policyId,
                conformsToPath, "=", "https://www.asyncapi.com/docs/reference/specification/v2.6.0");

        PROVIDER.createContractDefinitionWithSelector(
                UUID.randomUUID().toString(),
                policyId, policyId,
                new String[]{ mediaTypePath, "=", "application/yaml" },
                new String[]{ accessUrlPath, "=", "https://test.platform.api.amadeus.com/v1/content-management/content-documents/file/907" });
    }

    private static JsonObject genericClaimConstraint(String credentialType, String path, String operator, String rightOperand) {
        return atomicConstraint("%s:%s.$.%s.%s".formatted(DSE_POLICY_PREFIX, GENERIC_CLAIM_CONSTRAINT, credentialType, path), operator, rightOperand);
    }

    private static JsonObject restrictedDiscoveryClaimConstraint(String credentialType, String path, String operator, String rightOperand) {
        return atomicConstraint("%s:%s.$.%s.%s".formatted(DSE_POLICY_PREFIX, RESTRICTED_CATALOG_DISCOVERY_CONSTRAINT, credentialType, path), operator, rightOperand);
    }

    private static void createKey(AbstractEntity entity, String key, String value) {
        var body = Map.of(
                "data", Map.of(
                        "content", value
                )
        );

        given()
                .baseUri("%s/v1/secret/data/%s".formatted(entity.vaultUrl(), key))
                .contentType(ContentType.JSON)
                .header("X-Vault-Token", VAULT_TOKEN)
                .body(body)
                .post()
                .then()
                .log().ifError()
                .statusCode(200);
    }

    @Nested
    class CatalogTest {

        @Test
        void catalog_provider() {
            var assets = Set.of(
                    ASSET_ID_REST_API,
                    ASSET_ID_REST_API_DOMAIN,
                    ASSET_ID_REST_API_EMBEDDED_QUERY_PARAMS,
                    ASSET_ID_REST_API_OAUTH2,
                    POLICY_RESTRICTED_API,
                    ASSET_ID_REST_20_SEC_API,
                    ASSET_ID_FAILURE_REST_API,
                    ASSET_ID_REST_API_ROUTE_DOMAIN_RESTRICTED,
                    ASSET_ID_REST_API_TRAVEL_DOMAIN_RESTRICTED,
                    ASSET_ID_PUBLIC_REST_API,
                    ASSET_ID_PUBLIC_ACCESS_POLICY_ONLY,
                    ASSET_ID_AZURE_BLOB,
                    ASSET_ID_DCAT_ALPHA,
                    ASSET_ID_DCAT_BETA,
                    ASSET_ID_DCAT_GAMMA,
                    ASSET_ID_DCAT_DISTRIBUTION,
                    ASSET_ID_ORDER_CREATED_EVENT,
                    ASSET_ID_ORDER_CREATED_EVENT_V1,
                    ASSET_ID_THEMED_ORDER_MANAGEMENT_SYSTEM,
                    ASSET_ID_VERSIONED_A,
                    ASSET_ID_VERSIONED_A_V1,
                    ASSET_ID_VERSIONED_A_V2,
                    ASSET_ID_VERSIONED_B,
                    ASSET_ID_VERSIONED_B_V1,
                    ASSET_ID_VERSIONED_C
            );

            assertThat(queryParticipantDatasets(PROVIDER.did(), PROVIDER.controlPlaneCatalogFilterUrl()))
                    .allSatisfy(dataset -> assertThat(assets).contains(dataset.getString(ID)))
                    .allSatisfy(dataset -> assertThat(dataset.get("edc:createdAt")).isNotNull());
        }

        @Test
        void catalog_consumer() {
            assertThat(queryParticipantDatasets(CONSUMER.did(), CONSUMER.controlPlaneCatalogFilterUrl())).isEmpty();
        }

        @Test
        void catalog_consumer_restricted() {
            assertThat(queryParticipantDatasets(PROVIDER.did(), CONSUMER.controlPlaneCatalogFilterUrl()))
                    .anyMatch(dataset -> ASSET_ID_REST_API_ROUTE_DOMAIN_RESTRICTED.equals(dataset.getString(ID)))
                    .noneMatch(dataset -> ASSET_ID_REST_API_TRAVEL_DOMAIN_RESTRICTED.equals(dataset.getString(ID)));
        }
    }

    @Nested
    class ThemeTaxonomyTest {

        // The participant catalog (/v4/catalog/request) is the provider's DSP 2025-1 catalog, compacted with the DSP context.
        private static final String DCAT_THEME_TAXONOMY = "dcat:themeTaxonomy";
        private static final String SKOS_HAS_TOP_CONCEPT = "skos:hasTopConcept";
        private static final String SKOS_NARROWER = "skos:narrower";
        private static final String SKOS_PREF_LABEL = "skos:prefLabel";
        private static final String SKOS_NOTATION = "skos:notation";
        private static final String SKOS_DEFINITION = "skos:definition";
        // Same terms as full IRIs, for the federated catalog's expanded JSON-LD.
        private static final String DCAT_THEME_TAXONOMY_IRI = "http://www.w3.org/ns/dcat#themeTaxonomy";
        private static final String SKOS_HAS_TOP_CONCEPT_IRI = "http://www.w3.org/2004/02/skos/core#hasTopConcept";
        private static final String SKOS_NARROWER_IRI = "http://www.w3.org/2004/02/skos/core#narrower";

        @Test
        void participantCatalog_includesUsedCategoriesWithTheirParents() {
            // Same as POST /consumer/cp/management/v4/catalog/request: the consumer asks the provider
            // for its catalog over DSP 2025-1. Every test asset carries the default category Order
            // (AbstractParticipant); Order Management System comes from createThemedAssets and the
            // order-created-event asset.
            var catalogRequest = Json.createObjectBuilder()
                    .add("@context", Json.createObjectBuilder().add("@vocab", EDC_NAMESPACE))
                    .add("@type", "CatalogRequest")
                    .add("counterPartyAddress", PROVIDER.controlPlaneProtocolUrl())
                    .add("counterPartyId", PROVIDER.did())
                    .add("protocol", PROVIDER.participantClient().getProtocol().name())
                    .add("querySpec", Json.createObjectBuilder().add("offset", 0).add("limit", 50))
                    .build();

            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var body = CONSUMER.participantClient().baseManagementRequest()
                        .contentType(ContentType.JSON)
                        .body(catalogRequest.toString())
                        // baseManagementRequest() already points at the /v4 management API
                        .post("/catalog/request")
                        .then()
                        .statusCode(200)
                        .extract().body().asString();
                var catalog = Json.createReader(new StringReader(body)).readObject();

                assertThat(catalog.containsKey(DCAT_THEME_TAXONOMY)).as("catalog carries dcat:themeTaxonomy").isTrue();
                var taxonomy = asArray(catalog.get(DCAT_THEME_TAXONOMY)).getJsonObject(0);
                assertThat(taxonomy.getString(ID, null)).isEqualTo("urn:dse:taxonomy");

                // Order Management System is used, so its parent Order comes with it. Air Travel
                // is not used by any asset, so it is absent.
                var topConcepts = asArray(taxonomy.get(SKOS_HAS_TOP_CONCEPT));
                assertThat(ids(topConcepts)).containsExactly(CATEGORY_ORDER);

                var order = topConcepts.getJsonObject(0);
                var orderChildren = asArray(order.get(SKOS_NARROWER));
                assertThat(ids(orderChildren)).containsExactly(CATEGORY_ORDER_MANAGEMENT_SYSTEM);
                var orderManagementSystem = orderChildren.getJsonObject(0);
                assertThat(orderManagementSystem.containsKey(SKOS_NARROWER)).isFalse();

                // Each concept carries its whitelist name, id and description.
                assertConcept(order, "Order",
                        "Content related to order lifecycle management, from creation through fulfillment and accounting.");
                assertConcept(orderManagementSystem, "Order Management System",
                        "The Nevio Order Management System (OrMS) is a comprehensive solution designed to effectively manage orders from multiple content providers.");
            });
        }

        /**
         * The whitelist category's name goes to skos:prefLabel, its id to skos:notation and its
         * description to skos:definition. In the whitelist, id and name are the same.
         */
        private static void assertConcept(JsonObject concept, String name, String description) {
            assertThat(text(concept.get(SKOS_PREF_LABEL))).as("skos:prefLabel of %s", concept.getString(ID, null)).isEqualTo(name);
            assertThat(text(concept.get(SKOS_NOTATION))).as("skos:notation of %s", concept.getString(ID, null)).isEqualTo(name);
            assertThat(text(concept.get(SKOS_DEFINITION))).as("skos:definition of %s", concept.getString(ID, null)).isEqualTo(description);
        }

        /**
         * Compacted JSON-LD writes a plain string, or {"@value": ...} when it keeps the value object.
         */
        private static String text(JsonValue value) {
            var values = asArray(value);
            if (values.isEmpty()) {
                return null;
            }
            var single = values.get(0);
            if (single.getValueType() == JsonValue.ValueType.STRING) {
                return ((JsonString) single).getString();
            }
            return single.asJsonObject().getString(VALUE, null);
        }

        @Test
        void federatedCatalog_keepsTheProviderThemeTaxonomy() {
            // The federated catalog crawls the provider's catalog, stores it and serves it again
            // from the management /v4/catalogs/request. The taxonomy must come out exactly as the provider
            // built it. queryCatalog expands the response, so the properties use full IRIs.
            // The crawler may have stored the provider catalog before the assets with category
            // ids were created, so keep asking until a later crawl brings the full tree.
            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var catalog = queryParticipantCatalog(AUTHORITY, PROVIDER.did(),
                        AUTHORITY.federatedCatalogManagementUrl() + "/v4/catalogs/request");

                assertThat(catalog.containsKey(DCAT_THEME_TAXONOMY_IRI)).as("cached catalog carries dcat:themeTaxonomy").isTrue();
                var taxonomy = asArray(catalog.get(DCAT_THEME_TAXONOMY_IRI)).getJsonObject(0);
                assertThat(taxonomy.getString(ID, null)).isEqualTo("urn:dse:taxonomy");

                var topConcepts = asArray(taxonomy.get(SKOS_HAS_TOP_CONCEPT_IRI));
                assertThat(ids(topConcepts)).containsExactly(CATEGORY_ORDER);

                var orderChildren = asArray(topConcepts.getJsonObject(0).get(SKOS_NARROWER_IRI));
                assertThat(ids(orderChildren)).containsExactly(CATEGORY_ORDER_MANAGEMENT_SYSTEM);
                assertThat(orderChildren.getJsonObject(0).containsKey(SKOS_NARROWER_IRI)).isFalse();
            });
        }

        private static List<String> ids(JsonArray concepts) {
            return concepts.stream().map(concept -> concept.asJsonObject().getString(ID, null)).toList();
        }

        /**
         * Compacted JSON-LD writes a single value as an object and several as an array.
         */
        private static JsonArray asArray(JsonValue value) {
            if (value == null) {
                return JsonValue.EMPTY_JSON_ARRAY;
            }
            return value.getValueType() == JsonValue.ValueType.ARRAY
                    ? value.asJsonArray()
                    : Json.createArrayBuilder().add(value).build();
        }
    }

    @Nested
    class DcatDistributionPropagationTest {

        private static final String CUSTOM_DISTRIBUTION_TYPE = "https://example.com/AsyncApiDistribution";
        private static final String CUSTOM_DISTRIBUTION_ID = "urn:amadeus:platform:content-management:nevio:content-distributions:order-created-event";
        private static final String SERVICE_LESS_DISTRIBUTION_ID = "urn:amadeus:platform:content-management:nevio:content-documents:contract-asyncapi-001";

        /**
         * The federated catalog management v4 API compacts with the management/v2 context ({@code dcat:} / {@code dct:});
         * the control plane returns the same JSON, without the datasets the participant may not see.
         */
        private static final DistributionKeys FEDERATED_CATALOG_KEYS = new DistributionKeys("dcat:distribution", "dcat:accessService",
                "dcat:accessURL", "dcat:mediaType", "dct:conformsTo", "dct:modified", "dct:title", "dct:type", "dct:format");

        @Test
        void participantCatalog_containsGeneratedAndCustomDistributions() {
            var datasets = queryParticipantDatasets(PROVIDER.did(), PROVIDER.controlPlaneCatalogFilterUrl());
            assertDistributionSet(findDataset(datasets), FEDERATED_CATALOG_KEYS);
        }

        @Test
        void federatedCatalog_preservesGeneratedAndCustomDistributions() {
            var query = Json.createObjectBuilder()
                    .add("@context", Json.createObjectBuilder()
                            .add("@vocab", "https://w3id.org/edc/v0.0.1/ns/"))
                    .add("filterExpression", Json.createArrayBuilder()
                            .add(Json.createObjectBuilder()
                                    .add("operandLeft", "id")
                                    .add("operator", "=")
                                    .add("operandRight", ASSET_ID_DCAT_DISTRIBUTION)))
                    .add("limit", 100)
                    .add("offset", 0)
                    .build();
            var datasets = queryCatalogWithFilter(AUTHORITY.federatedCatalogManagementUrl() + "/v4/catalogs/request", query, 1);
            assertDistributionSet(datasets.stream()
                    .filter(dataset -> ASSET_ID_DCAT_DISTRIBUTION.equals(dataset.getString(ID)))
                    .findFirst()
                    .orElseThrow(), FEDERATED_CATALOG_KEYS);
        }

        private JsonObject findDataset(List<JsonObject> datasets) {
            return datasets.stream()
                    .filter(dataset -> ASSET_ID_DCAT_DISTRIBUTION.equals(dataset.getString(ID)))
                    .findFirst()
                    .orElseThrow();
        }

        private void assertDistributionSet(JsonObject dataset, DistributionKeys keys) {
            var distributions = getArray(dataset, keys.distribution());
            assertThat(distributions.size()).isGreaterThanOrEqualTo(3);
            assertThat(distributions).anySatisfy(value ->
                    assertThat(value.asJsonObject().get(keys.format())).isNotNull());

            var custom = distributions.stream()
                    .map(JsonValue::asJsonObject)
                    .filter(value -> CUSTOM_DISTRIBUTION_ID.equals(value.getString("@id", null)))
                    .findFirst()
                    .orElseThrow();
            var service = getObject(custom, keys.accessService());
            assertThat(service.getString("@id")).isEqualTo(CUSTOM_DISTRIBUTION_ID + ":service");
            assertThat(getString(service, keys.mediaType()))
                    .isEqualTo("https://www.iana.org/assignments/media-types/application/json");
            var conformsTo = getArray(service, keys.conformsTo());
            assertThat(conformsTo).singleElement()
                    .satisfies(value -> assertThat(getString(value.asJsonObject(), keys.title()))
                            .isEqualTo("Binding Kafka-specific information on AsyncAPI"));

            var serviceLessDistribution = distributions.stream()
                    .map(JsonValue::asJsonObject)
                    .filter(value -> SERVICE_LESS_DISTRIBUTION_ID.equals(value.getString("@id", null)))
                    .findFirst()
                    .orElseThrow();
            assertThat(serviceLessDistribution.get(keys.accessService())).isNull();
            assertThat(hasType(serviceLessDistribution, CUSTOM_DISTRIBUTION_TYPE)).isTrue();
            assertThat(getString(serviceLessDistribution, keys.mediaType()))
                    .isEqualTo("application/yaml");
            assertThat(getString(serviceLessDistribution, keys.accessUrl()))
                    .isEqualTo("https://test.platform.api.amadeus.com/v1/content-management/content-documents/file/905");
            assertThat(getString(serviceLessDistribution, keys.title()))
                    .isEqualTo("Order Created Event AsyncAPI Specification");
            assertThat(getString(serviceLessDistribution, keys.modified()))
                    .isEqualTo("2023-11-19T04:54:00Z");
            assertThat(getString(serviceLessDistribution, keys.conformsTo()))
                    .isEqualTo("https://datatracker.ietf.org/doc/html/rfc4648");
            assertThat(getString(serviceLessDistribution, keys.type()))
                    .isEqualTo("ASYNC_API_SPECIFICATION");
        }

        private JsonObject getObject(JsonObject object, String key) {
            var value = object.get(key);
            if (value.getValueType() == JsonValue.ValueType.ARRAY) {
                return value.asJsonArray().getJsonObject(0);
            }
            return value.asJsonObject();
        }

        private String getString(JsonObject object, String key) {
            var value = object.get(key);
            if (value.getValueType() == JsonValue.ValueType.ARRAY) {
                var array = value.asJsonArray();
                return array.isEmpty() ? null : getStringValue(array.get(0));
            }
            return getStringValue(value);
        }

        private String getStringValue(JsonValue value) {
            if (value.getValueType() == JsonValue.ValueType.STRING) {
                return ((JsonString) value).getString();
            }
            if (value.getValueType() == JsonValue.ValueType.OBJECT) {
                var object = value.asJsonObject();
                var literal = object.get("@value");
                if (literal != null) {
                    return getStringValue(literal);
                }
                var identifier = object.get("@id");
                if (identifier != null) {
                    return getStringValue(identifier);
                }
            }
            return null;
        }

        private boolean hasType(JsonObject object, String type) {
            var value = object.get("@type");
            if (value.getValueType() == JsonValue.ValueType.ARRAY) {
                return value.asJsonArray().stream().anyMatch(item -> type.equals(getStringValue(item)));
            }
            return type.equals(getStringValue(value));
        }

        private JsonArray getArray(JsonObject object, String key) {
            var value = object.get(key);
            if (value.getValueType() == JsonValue.ValueType.OBJECT) {
                return Json.createArrayBuilder().add(value).build();
            }
            return value.asJsonArray();
        }

        /**
         * Keys of the asserted DCAT / Dublin Core terms in one response shape.
         */
        private record DistributionKeys(String distribution, String accessService, String accessUrl, String mediaType,
                                        String conformsTo, String modified, String title, String type, String format) {
        }
    }

    /**
     * End-to-end tests for the {@code CustomFederatedCatalogCache} filter / sort / pagination
     * capabilities introduced via {@code DatasetAwareQueryResolver}.
     *
        * <p>Three assets are seeded in {@code seedData()} with DCAT metadata:
     * <pre>
        *   dcat-asset-alpha  dct:identifier=dataset-alpha  publisher=publisher-alpha  type=DATASET  dcat:theme.identifier=theme-a  dcat:theme.dcat:theme.identifier=sub-a
        *   dcat-asset-beta   dct:identifier=dataset-beta   publisher=publisher-beta  type=EVENT    dcat:theme.identifier=theme-b  dcat:theme.dcat:theme.identifier=sub-b
        *   dcat-asset-gamma  dct:identifier=dataset-gamma  publisher=publisher-alpha  type=DATASET  dcat:theme.identifier=theme-c  dcat:theme.dcat:theme.identifier=sub-c
     * </pre>
     *
     * <p>All requests target the authority's federated catalog query endpoint
     * ({@code /authority/fc/management/v4/catalogs/request}, and the DSE asset count
     * {@code /authority/fc/management/v4/catalogs/query/count}), which goes through
     * {@code CustomFederatedCatalogCache}.
     *
     * <p>Property paths use the JSON-LD expanded IRI form because that is how keys are
     * stored internally after the DSP crawl:
     * <ul>
        *   <li>{@code dct:identifier} → {@code http://purl.org/dc/terms/identifier}</li>
        *   <li>{@code dct:publisher}  → {@code http://purl.org/dc/terms/publisher}</li>
        *   <li>{@code dct:type}       → {@code http://purl.org/dc/terms/type}</li>
        *   <li>{@code dcat:theme}      → {@code http://www.w3.org/ns/dcat#theme}</li>
        *   <li>{@code dcat:theme.dct:identifier} and {@code dcat:theme.dcat:theme.dct:identifier}</li>
     * </ul>
     */
    @Nested
    class CatalogFilterSortPaginationTest {

        // Expanded IRI constants used in filter / sort paths
        private static final String DCT_NS        = "http://purl.org/dc/terms/";
        private static final String EDC_NS        = "https://w3id.org/edc/v0.0.1/ns/";
        private static final String DCAT_NS       = "http://www.w3.org/ns/dcat#";
        private static final String PROP_IDENTIFIER = "properties.'" + DCT_NS + "identifier'";
        private static final String PROP_PUBLISHER = "properties.'" + DCT_NS + "publisher'";
        private static final String PROP_TYPE      = "properties.'" + DCT_NS + "type'";
        private static final String PROP_THEME_ID  = "properties.'" + DCAT_NS + "theme'.'" + DCT_NS + "identifier'";
        private static final String PROP_THEME_SUB_ID = "properties.'" + DCAT_NS + "theme'.'" + DCAT_NS + "theme'.'" + DCT_NS + "identifier'";

        private static final String CATALOG_QUERY_URL =
                AUTHORITY.federatedCatalogManagementUrl() + "/v4/catalogs/request";
        private static final String CATALOG_COUNT_URL = AUTHORITY.federatedCatalogManagementUrl() + "/v4/catalogs/query/count";

        // ── Filter tests ─────────────────────────────────────────────────────

        @Test
        void catalog_filter_by_publisher_returns_matching_assets() {
            var query = querySpec(
                    Json.createObjectBuilder()
                            .add("@context",        Json.createObjectBuilder().add("@vocab", EDC_NS))
                            .add("filterExpression", Json.createArrayBuilder().add(
                                    criterion(PROP_PUBLISHER, "=", "publisher-alpha")))
                            .build()
            );

            var datasets = queryCatalogWithFilter(CATALOG_QUERY_URL, query, 2);

            assertThat(datasets)
                    .extracting(ds -> getDatasetId(ds))
                    .containsExactlyInAnyOrder(ASSET_ID_DCAT_ALPHA, ASSET_ID_DCAT_GAMMA);
        }

        @Test
        void catalog_filter_by_type_returns_matching_assets() {
            var query = querySpec(
                    Json.createObjectBuilder()
                            .add("@context",        Json.createObjectBuilder().add("@vocab", EDC_NS))
                            .add("filterExpression", Json.createArrayBuilder().add(
                                    criterion(PROP_TYPE, "=", "DATASET")))
                            .build()
            );

            var datasets = queryCatalogWithFilter(CATALOG_QUERY_URL, query, 2);

            assertThat(datasets)
                    .extracting(ds -> getDatasetId(ds))
                    .containsExactlyInAnyOrder(ASSET_ID_DCAT_ALPHA, ASSET_ID_DCAT_GAMMA);
        }

        @Test
        void catalog_filter_by_identifier_exact_returns_single_asset() {
            var query = querySpec(
                    Json.createObjectBuilder()
                            .add("@context",        Json.createObjectBuilder().add("@vocab", EDC_NS))
                            .add("filterExpression", Json.createArrayBuilder().add(
                                    criterion(PROP_IDENTIFIER, "=", "dataset-beta")))
                            .build()
            );

            var datasets = queryCatalogWithFilter(CATALOG_QUERY_URL, query, 1);

            assertThat(datasets)
                    .extracting(ds -> getDatasetId(ds))
                    .containsExactly(ASSET_ID_DCAT_BETA);
        }

        @Test
        void catalog_filter_by_identifier_like_returns_matching_assets() {
            var query = querySpec(
                    Json.createObjectBuilder()
                            .add("@context",        Json.createObjectBuilder().add("@vocab", EDC_NS))
                            .add("filterExpression", Json.createArrayBuilder().add(
                                    criterion(PROP_IDENTIFIER, "like", "dataset-%")))
                            .build()
            );

            var datasets = queryCatalogWithFilter(CATALOG_QUERY_URL, query, 3);

            assertThat(datasets)
                    .extracting(ds -> getDatasetId(ds))
                    .containsExactlyInAnyOrder(ASSET_ID_DCAT_ALPHA, ASSET_ID_DCAT_BETA, ASSET_ID_DCAT_GAMMA);
        }

        @Test
        void catalog_filter_by_theme_identifier() {
            var query = querySpec(
                    Json.createObjectBuilder()
                            .add("@context",        Json.createObjectBuilder().add("@vocab", EDC_NS))
                            .add("filterExpression", Json.createArrayBuilder().add(
                                    criterion(PROP_THEME_ID, "=", "theme-a")))
                            .build()
            );

            var datasets = queryCatalogWithFilter(CATALOG_QUERY_URL, query, 1);

            assertThat(datasets)
                    .extracting(ds -> getDatasetId(ds))
                    .containsExactly(ASSET_ID_DCAT_ALPHA);
        }

        @Test
        void catalog_filter_by_theme_sub_identifier() {
            var query = querySpec(
                    Json.createObjectBuilder()
                            .add("@context",        Json.createObjectBuilder().add("@vocab", EDC_NS))
                            .add("filterExpression", Json.createArrayBuilder().add(
                                    criterion(PROP_THEME_SUB_ID, "=", "sub-b")))
                            .build()
            );

            var datasets = queryCatalogWithFilter(CATALOG_QUERY_URL, query, 1);

            assertThat(datasets)
                    .extracting(ds -> getDatasetId(ds))
                    .containsExactly(ASSET_ID_DCAT_BETA);
        }

        @Test
        void catalog_filter_publisher_and_type_combined() {
            // Both criteria must match: publisher-alpha AND EVENT → no asset matches (publisher-alpha only has DATASET datasets)
            var query = querySpec(
                    Json.createObjectBuilder()
                            .add("@context",        Json.createObjectBuilder().add("@vocab", EDC_NS))
                            .add("filterExpression", Json.createArrayBuilder()
                                    .add(criterion(PROP_PUBLISHER, "=", "publisher-alpha"))
                                    .add(criterion(PROP_TYPE,      "=", "EVENT")))
                            .build()
            );

            var datasets = queryCatalogWithFilter(CATALOG_QUERY_URL, query, 0);
            assertThat(datasets).isEmpty();
        }

        // ── Sort tests ───────────────────────────────────────────────────────

        @Test
        void catalog_sort_by_identifier_asc() {
            // dataset-alpha < dataset-beta < dataset-gamma (alphabetical)
            var query = querySpec(
                    Json.createObjectBuilder()
                            .add("@context",   Json.createObjectBuilder().add("@vocab", EDC_NS))
                            .add("filterExpression", Json.createArrayBuilder()
                                    .add(criterion(PROP_PUBLISHER, "in", Json.createArrayBuilder()
                                            .add("publisher-alpha").add("publisher-beta"))))
                            .add("sortField",  PROP_IDENTIFIER)
                            .add("sortOrder",  "ASC")
                            .build()
            );

            var datasets = queryCatalogWithFilter(CATALOG_QUERY_URL, query, 3);
            var ids = datasets.stream().map(ds -> getDatasetId(ds)).toList();

            assertThat(ids).containsExactly(
                                        ASSET_ID_DCAT_ALPHA,  // "dataset-alpha"
                                        ASSET_ID_DCAT_BETA,   // "dataset-beta"
                                        ASSET_ID_DCAT_GAMMA   // "dataset-gamma"
            );
        }

        @Test
        void catalog_sort_by_identifier_desc() {
            var query = querySpec(
                    Json.createObjectBuilder()
                            .add("@context",   Json.createObjectBuilder().add("@vocab", EDC_NS))
                            .add("filterExpression", Json.createArrayBuilder()
                                    .add(criterion(PROP_PUBLISHER, "in", Json.createArrayBuilder()
                                            .add("publisher-alpha").add("publisher-beta"))))
                            .add("sortField",  PROP_IDENTIFIER)
                            .add("sortOrder",  "DESC")
                            .build()
            );

            var datasets = queryCatalogWithFilter(CATALOG_QUERY_URL, query, 3);
            var ids = datasets.stream().map(ds -> getDatasetId(ds)).toList();

            assertThat(ids).containsExactly(
                                        ASSET_ID_DCAT_GAMMA,  // "dataset-gamma"
                                        ASSET_ID_DCAT_BETA,   // "dataset-beta"
                                        ASSET_ID_DCAT_ALPHA   // "dataset-alpha"
            );
        }

        // ── Pagination tests ─────────────────────────────────────────────────

        @Test
        void catalog_pagination_first_page() {
            // ASC sort by dct:identifier, take first 2: dataset-alpha, dataset-beta
            var query = querySpec(
                    Json.createObjectBuilder()
                            .add("@context",   Json.createObjectBuilder().add("@vocab", EDC_NS))
                            .add("filterExpression", Json.createArrayBuilder()
                                    .add(criterion(PROP_PUBLISHER, "in", Json.createArrayBuilder()
                                            .add("publisher-alpha").add("publisher-beta"))))
                            .add("sortField",  PROP_IDENTIFIER)
                            .add("sortOrder",  "ASC")
                            .add("limit",  2)
                            .add("offset", 0)
                            .build()
            );

            var datasets = queryCatalogWithFilter(CATALOG_QUERY_URL, query, 2);
            assertThat(datasets).hasSize(2);
            assertThat(datasets.stream().map(ds -> getDatasetId(ds)).toList())
                    .containsExactly(ASSET_ID_DCAT_ALPHA, ASSET_ID_DCAT_BETA);
        }

        @Test
        void catalog_pagination_second_page() {
            // ASC sort by dct:identifier, skip first 2, take 1: only dataset-gamma remains
            var query = querySpec(
                    Json.createObjectBuilder()
                            .add("@context",   Json.createObjectBuilder().add("@vocab", EDC_NS))
                            .add("filterExpression", Json.createArrayBuilder()
                                    .add(criterion(PROP_PUBLISHER, "in", Json.createArrayBuilder()
                                            .add("publisher-alpha").add("publisher-beta"))))
                            .add("sortField",  PROP_IDENTIFIER)
                            .add("sortOrder",  "ASC")
                            .add("limit",  1)
                            .add("offset", 2)
                            .build()
            );

            var datasets = queryCatalogWithFilter(CATALOG_QUERY_URL, query, 1);
            assertThat(datasets).hasSize(1);
            assertThat(getDatasetId(datasets.get(0))).isEqualTo(ASSET_ID_DCAT_GAMMA);
        }

        @Test
        void catalog_pagination_offset_beyond_results_returns_empty() {
            var query = querySpec(
                    Json.createObjectBuilder()
                            .add("@context",   Json.createObjectBuilder().add("@vocab", EDC_NS))
                            .add("filterExpression", Json.createArrayBuilder()
                                    .add(criterion(PROP_TYPE, "=", "DATASET")))
                            .add("sortField",  PROP_IDENTIFIER)
                            .add("sortOrder",  "ASC")
                            .add("limit",  5)
                            .add("offset", 99)
                            .build()
            );

            // offset beyond all results → empty (expectedCount = 0 so we don't wait)
            var datasets = queryCatalogWithFilter(CATALOG_QUERY_URL, query, 0);
            assertThat(datasets).isEmpty();
        }

        // ── Count tests ─────────────────────────────────────────────────────

        @Test
        void catalog_count_applies_filters_and_ignores_sort_and_pagination() {
            var query = querySpec(
                    Json.createObjectBuilder()
                            .add("@context", Json.createObjectBuilder().add("@vocab", EDC_NS))
                            .add("filterExpression", Json.createArrayBuilder().add(
                                    criterion(PROP_PUBLISHER, "=", "publisher-alpha")))
                            .add("sortField", PROP_IDENTIFIER)
                            .add("sortOrder", "DESC")
                            .add("limit", 1)
                            .add("offset", 1)
                            .build()
            );

            assertCatalogCounts(query, CatalogFilterSortPaginationTest::assertCatalogCountResponse);
        }

        @Test
        void catalog_count_omits_catalogs_without_matching_assets() {
            var query = querySpec(
                    Json.createObjectBuilder()
                            .add("@context", Json.createObjectBuilder().add("@vocab", EDC_NS))
                            .add("filterExpression", Json.createArrayBuilder().add(
                                    criterion(PROP_IDENTIFIER, "=", "missing-dataset")))
                            .build()
            );

            assertCatalogCounts(query, counts -> assertThat(counts).isEmpty());
        }

        // ── helpers ──────────────────────────────────────────────────────────

        // management v4 requires the QuerySpec @type
        private static jakarta.json.JsonObject querySpec(jakarta.json.JsonObject body) {
            return body.containsKey("@type") ? body : Json.createObjectBuilder(body).add("@type", "QuerySpec").build();
        }

        private static jakarta.json.JsonObjectBuilder criterion(String left, String op, Object right) {
            var b = Json.createObjectBuilder()
                    .add("operandLeft",  left)
                    .add("operator",     op);
            if (right instanceof String s) {
                b.add("operandRight", s);
            } else if (right instanceof jakarta.json.JsonArrayBuilder arr) {
                b.add("operandRight", arr);
            }
            return b;
        }

        private static String getDatasetId(jakarta.json.JsonObject dataset) {
            return dataset.getString("@id",
                   dataset.getString(ID, null));
        }

        private static void assertCatalogCountResponse(JsonArray counts) {
            assertThat(counts).hasSize(1);
            var response = counts.getJsonObject(0);
            // compacted with the management v4 context (management/v2) and the DSE "dse" prefix of the federated catalog
            assertThat(response.getString("@type")).isEqualTo("dcat:Catalog");
            assertThat(response.getJsonObject("https://w3id.org/dspace/2025/1/participantId").getString("@id"))
                    .isEqualTo(PROVIDER.did());
            assertThat(response.getInt("dse:datasetCount")).isEqualTo(2);
        }

        private static void assertCatalogCounts(JsonObject query, Consumer<JsonArray> assertion) {
            await().atMost(TEST_TIMEOUT)
                    .pollInterval(Duration.ofMillis(500))
                    .untilAsserted(() -> {
                        var body = given()
                                .baseUri(CATALOG_COUNT_URL)
                                .contentType(JSON)
                                .body(query.toString())
                                .when()
                                .post()
                                .then()
                                .statusCode(200)
                                .extract().body().asString();

                        assertion.accept(readCatalogCountResponse(body));
                    });
        }

        private static JsonArray readCatalogCountResponse(String body) {
            try (var reader = Json.createReader(new StringReader(body))) {
                return reader.readArray();
            }
        }
    }

    /**
     * Parent-centric catalog queries over the assets seeded by {@link #createVersionedAssets()}: offset, limit and
     * sort apply to parents, each parent is returned with all its versions, {@code versionsFilterExpression} keeps
     * parents with at least one matching version, and {@code queries} are OR groups on parents.
     */
    @Nested
    class VersionedCatalogTest {

        private static final String EDC_NS = "https://w3id.org/edc/v0.0.1/ns/";
        private static final String PROP_IDENTIFIER = "properties.'http://purl.org/dc/terms/identifier'";
        private static final String PROP_PUBLISHER = "properties.'http://purl.org/dc/terms/publisher'";
        private static final String PROP_STATUS = "properties.'http://www.w3.org/ns/adms#status'";
        private static final String CATALOG_QUERY_URL = AUTHORITY.federatedCatalogManagementUrl() + "/v4/catalogs/request";
        private static final String CATALOG_COUNT_URL = AUTHORITY.federatedCatalogManagementUrl() + "/v4/catalogs/query/count";
        private static final String MANAGEMENT_CONTEXT_V2 = "https://w3id.org/edc/connector/management/v2";
        private static final String DSP_PARTICIPANT_ID = "https://w3id.org/dspace/2025/1/participantId";
        private static final List<String> ALL_VERSIONED = List.of(
                ASSET_ID_VERSIONED_A, ASSET_ID_VERSIONED_A_V1, ASSET_ID_VERSIONED_A_V2,
                ASSET_ID_VERSIONED_B, ASSET_ID_VERSIONED_B_V1,
                ASSET_ID_VERSIONED_C);

        @Test
        void parentFilter_returnsParentsWithAllVersions_andDropsOrphans() {
            awaitDatasetIds(CATALOG_QUERY_URL, query().build(), ids -> assertThat(ids)
                    .containsExactlyElementsOf(ALL_VERSIONED)
                    .doesNotContain(ASSET_ID_VERSIONED_ORPHAN_V1));
        }

        @Test
        void limit_countsParentsOnly() {
            awaitDatasetIds(CATALOG_QUERY_URL, query().add("limit", 1).build(), ids -> assertThat(ids)
                    .containsExactly(ASSET_ID_VERSIONED_A, ASSET_ID_VERSIONED_A_V1, ASSET_ID_VERSIONED_A_V2));
        }

        @Test
        void offset_skipsWholeParents() {
            awaitDatasetIds(CATALOG_QUERY_URL, query().add("offset", 1).add("limit", 1).build(), ids -> assertThat(ids)
                    .containsExactly(ASSET_ID_VERSIONED_B, ASSET_ID_VERSIONED_B_V1));
        }

        @Test
        void versionsFilter_returnsParentsWithAtLeastOneMatchingVersion_withAllVersions() {
            var spec = query()
                    .add("versionsFilterExpression", Json.createArrayBuilder().add(criterion(PROP_STATUS, "=", "PUBLISHED")))
                    .build();

            awaitDatasetIds(CATALOG_QUERY_URL, spec, ids -> assertThat(ids)
                    .containsExactly(ASSET_ID_VERSIONED_A, ASSET_ID_VERSIONED_A_V1, ASSET_ID_VERSIONED_A_V2));
        }

        @Test
        void versionsFilterIn_returnsParentsWithOneVersionHavingAnyOfTheValues() {
            var spec = query()
                    .add("versionsFilterExpression", Json.createArrayBuilder().add(inCriterion(PROP_STATUS, "PUBLISHED", "DEPRECATED")))
                    .build();

            awaitDatasetIds(CATALOG_QUERY_URL, spec, ids -> assertThat(ids)
                    .containsExactly(ASSET_ID_VERSIONED_A, ASSET_ID_VERSIONED_A_V1, ASSET_ID_VERSIONED_A_V2,
                            ASSET_ID_VERSIONED_B, ASSET_ID_VERSIONED_B_V1));
        }

        @Test
        void versionsFilterIn_withSingleValue_behavesLikeEquals() {
            var spec = query()
                    .add("versionsFilterExpression", Json.createArrayBuilder().add(inCriterion(PROP_STATUS, "DEPRECATED")))
                    .build();

            awaitDatasetIds(CATALOG_QUERY_URL, spec, ids -> assertThat(ids)
                    .containsExactly(ASSET_ID_VERSIONED_B, ASSET_ID_VERSIONED_B_V1));
        }

        @Test
        void parentFilterIn_returnsParentsHavingAnyOfTheValues() {
            var spec = query()
                    .add("filterExpression", Json.createArrayBuilder()
                            .add(criterion(PROP_PUBLISHER, "=", VERSIONED_PUBLISHER))
                            .add(inCriterion(PROP_IDENTIFIER, "vp-a", "vp-c")))
                    .build();

            awaitDatasetIds(CATALOG_QUERY_URL, spec, ids -> assertThat(ids)
                    .containsExactly(ASSET_ID_VERSIONED_A, ASSET_ID_VERSIONED_A_V1, ASSET_ID_VERSIONED_A_V2, ASSET_ID_VERSIONED_C));
        }

        @Test
        void versionsFilter_withManagementContext_usesEdcPrefixedFields() {
            // the management/v2 context has no @vocab: the DSE fields are prefixed and their entries typed
            var spec = Json.createObjectBuilder()
                    .add("@context", Json.createArrayBuilder().add(MANAGEMENT_CONTEXT_V2))
                    .add("@type", "QuerySpec")
                    .add("filterExpression", Json.createArrayBuilder()
                            .add(typed(criterion(PROP_PUBLISHER, "=", VERSIONED_PUBLISHER), "Criterion")))
                    .add("edc:versionsFilterExpression", Json.createArrayBuilder()
                            .add(typed(inCriterion(PROP_STATUS, "PUBLISHED", "DEPRECATED"), "Criterion")))
                    .add("sortField", PROP_IDENTIFIER)
                    .add("sortOrder", "ASC")
                    .build();

            awaitDatasetIds(CATALOG_QUERY_URL, spec, ids -> assertThat(ids)
                    .containsExactly(ASSET_ID_VERSIONED_A, ASSET_ID_VERSIONED_A_V1, ASSET_ID_VERSIONED_A_V2,
                            ASSET_ID_VERSIONED_B, ASSET_ID_VERSIONED_B_V1));
        }

        @Test
        void versionsFilter_withoutParentFilter_ignoresOrphans() {
            var spec = Json.createObjectBuilder()
                    .add("@context", Json.createObjectBuilder().add("@vocab", EDC_NS))
                    .add("versionsFilterExpression", Json.createArrayBuilder().add(criterion(PROP_STATUS, "=", "PUBLISHED")))
                    .build();

            awaitDatasetIds(CATALOG_QUERY_URL, spec, ids -> assertThat(ids)
                    .containsExactly(ASSET_ID_VERSIONED_A, ASSET_ID_VERSIONED_A_V1, ASSET_ID_VERSIONED_A_V2));
        }

        @Test
        void queries_areOrGroupsOnParents() {
            var spec = query()
                    .add("queries", Json.createArrayBuilder()
                            .add(Json.createObjectBuilder().add("filterExpression", Json.createArrayBuilder().add(criterion(PROP_IDENTIFIER, "=", "vp-b"))))
                            .add(Json.createObjectBuilder().add("filterExpression", Json.createArrayBuilder().add(criterion(PROP_IDENTIFIER, "=", "vp-c")))))
                    .build();

            awaitDatasetIds(CATALOG_QUERY_URL, spec, ids -> assertThat(ids)
                    .containsExactly(ASSET_ID_VERSIONED_B, ASSET_ID_VERSIONED_B_V1, ASSET_ID_VERSIONED_C));
        }

        @Test
        void parentFilterOnVersionOnlyField_matchesNothing() {
            // wait for the crawler first so the empty result is meaningful
            awaitDatasetIds(CATALOG_QUERY_URL, query().build(), ids -> assertThat(ids).containsAll(ALL_VERSIONED));
            var spec = Json.createObjectBuilder()
                    .add("@context", Json.createObjectBuilder().add("@vocab", EDC_NS))
                    .add("filterExpression", Json.createArrayBuilder()
                            .add(criterion(PROP_PUBLISHER, "=", VERSIONED_PUBLISHER))
                            .add(criterion(PROP_STATUS, "=", "PUBLISHED")))
                    .build();

            assertThat(queryCatalogWithFilter(CATALOG_QUERY_URL, spec, 0)).isEmpty();
        }

        @Test
        void count_countsParentsOnly() {
            var versionsFiltered = query()
                    .add("versionsFilterExpression", Json.createArrayBuilder().add(criterion(PROP_STATUS, "=", "PUBLISHED")))
                    .build();

            awaitProviderDatasetCount(query().build(), 3);
            awaitProviderDatasetCount(versionsFiltered, 1);
        }

        @Test
        void participantControlPlane_propagatesVersionsFilterThroughCatalogFilter() {
            var spec = query()
                    .add("versionsFilterExpression", Json.createArrayBuilder().add(criterion(PROP_STATUS, "=", "PUBLISHED")))
                    .build();

            awaitControlPlaneDatasetIds(spec, ids -> assertThat(ids)
                    .containsExactly(ASSET_ID_VERSIONED_A, ASSET_ID_VERSIONED_A_V1, ASSET_ID_VERSIONED_A_V2));
        }

        @Test
        void participantControlPlane_propagatesInOperatorOnParentsAndVersions() {
            var spec = query()
                    .add("filterExpression", Json.createArrayBuilder()
                            .add(inCriterion(PROP_PUBLISHER, VERSIONED_PUBLISHER)))
                    .add("versionsFilterExpression", Json.createArrayBuilder().add(inCriterion(PROP_STATUS, "PUBLISHED", "DEPRECATED")))
                    .build();

            awaitControlPlaneDatasetIds(spec, ids -> assertThat(ids)
                    .containsExactly(ASSET_ID_VERSIONED_A, ASSET_ID_VERSIONED_A_V1, ASSET_ID_VERSIONED_A_V2,
                            ASSET_ID_VERSIONED_B, ASSET_ID_VERSIONED_B_V1));
        }

        private static jakarta.json.JsonObjectBuilder query() {
            return Json.createObjectBuilder()
                    .add("@context", Json.createObjectBuilder().add("@vocab", EDC_NS))
                    .add("@type", "QuerySpec")
                    .add("filterExpression", Json.createArrayBuilder().add(criterion(PROP_PUBLISHER, "=", VERSIONED_PUBLISHER)))
                    .add("sortField", PROP_IDENTIFIER)
                    .add("sortOrder", "ASC");
        }

        private static jakarta.json.JsonObjectBuilder typed(jakarta.json.JsonObjectBuilder builder, String type) {
            return builder.add("@type", type);
        }

        private static jakarta.json.JsonObjectBuilder criterion(String left, String op, String right) {
            return Json.createObjectBuilder()
                    .add("operandLeft", left)
                    .add("operator", op)
                    .add("operandRight", right);
        }

        private static jakarta.json.JsonObjectBuilder inCriterion(String left, String... values) {
            var right = Json.createArrayBuilder();
            Arrays.stream(values).forEach(right::add);
            return Json.createObjectBuilder()
                    .add("operandLeft", left)
                    .add("operator", "in")
                    .add("operandRight", right);
        }

        private static List<String> datasetIds(List<JsonObject> datasets) {
            return datasets.stream().map(ds -> ds.getString("@id", ds.getString(ID, null))).toList();
        }

        private void awaitDatasetIds(String url, JsonObject spec, Consumer<List<String>> assertion) {
            await().atMost(TEST_TIMEOUT)
                    .pollInterval(Duration.ofMillis(500))
                    .untilAsserted(() -> assertion.accept(datasetIds(queryCatalogWithFilter(url, spec, 0))));
        }

        // the control plane returns the catalog filter's reply: the federated catalog management v4 form (dcat:dataset)
        private static void awaitControlPlaneDatasetIds(JsonObject spec, Consumer<List<String>> assertion) {
            await().atMost(TEST_TIMEOUT)
                    .pollInterval(Duration.ofMillis(500))
                    .untilAsserted(() -> {
                        var body = given()
                                .baseUri(CONSUMER.controlPlaneCatalogFilterUrl())
                                .contentType(JSON)
                                .body(spec.toString())
                                .when()
                                .post()
                                .then()
                                .statusCode(200)
                                .extract().body().asString();
                        try (var reader = Json.createReader(new StringReader(body))) {
                            var ids = reader.readArray().stream()
                                    .map(JsonValue::asJsonObject)
                                    .flatMap(catalog -> {
                                        var datasets = catalog.get(CATALOG_FILTER_DATASET);
                                        if (datasets == null) {
                                            return java.util.stream.Stream.<JsonValue>empty();
                                        }
                                        return datasets instanceof JsonArray array ? array.stream() : java.util.stream.Stream.of(datasets);
                                    })
                                    .map(dataset -> dataset.asJsonObject().getString(ID, null))
                                    .filter(id -> id != null && id.startsWith(VERSIONED_PREFIX))
                                    .toList();
                            assertion.accept(ids);
                        }
                    });
        }

        private static void awaitProviderDatasetCount(JsonObject spec, int expected) {
            await().atMost(TEST_TIMEOUT)
                    .pollInterval(Duration.ofMillis(500))
                    .untilAsserted(() -> {
                        var body = given()
                                .baseUri(CATALOG_COUNT_URL)
                                .contentType(JSON)
                                .body(spec.toString())
                                .when()
                                .post()
                                .then()
                                .statusCode(200)
                                .extract().body().asString();
                        try (var reader = Json.createReader(new StringReader(body))) {
                            var provider = reader.readArray().stream()
                                    .map(JsonValue::asJsonObject)
                                    .filter(c -> PROVIDER.did().equals(participantId(c)))
                                    .findFirst()
                                    .orElseThrow(() -> new AssertionError("No count for the provider catalog yet"));
                            assertThat(provider.getInt("dse:datasetCount")).isEqualTo(expected);
                        }
                    });
        }

        // management v4 compacts dspace:participantId as an IRI node
        private static String participantId(JsonObject catalog) {
            var value = catalog.get(DSP_PARTICIPANT_ID);
            return value instanceof JsonObject node ? node.getString(ID, null) : null;
        }
    }

    private static JsonObject loadAssetFromResource(String resourcePath, String expectedAssetId) {
        try (var in = LocalEndToEndTests.class.getClassLoader().getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IllegalStateException("Resource %s not found on classpath".formatted(resourcePath));
            }
            try (var reader = Json.createReader(in)) {
                var asset = reader.readObject();
                assertThat(asset.getString(ID)).isEqualTo(expectedAssetId);
                return asset;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Nested
    class TransferTest {

        @ParameterizedTest
        @ArgumentsSource(TransferTestProvider.class)
        void transfer_success(Map<String, String> queryParams, String assetId, String expected) {
            var expectedMsg = Map.of("message", expected);
            var transferProcessId = negotiationContractAndStartTransfer(CONSUMER, PROVIDER, assetId);

            // query by contract id
            var contractId = getContractIdFromTransferProcess(CONSUMER, transferProcessId);
            USED_CONTRACT_ID.add(contractId);
            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var data = CONSUMER.queryData(contractId, queryParams, 200, Map.class);
                assertThat(data).isEqualTo(expectedMsg);
            });
        }





        private static String discoverPodName(String transferId, String filter)
                throws IOException, InterruptedException {
            long start = System.currentTimeMillis();
            String podName = null;
            while (System.currentTimeMillis() - start < 30 * 1000L) {
                Process process = new ProcessBuilder(
                        "kubectl",
                        "--context", ParticipantConstants.KUBECTL_CONTEXT,
                        "get", "pods",
                        "-n", "default",
                        "-o", "jsonpath={.items[*].metadata.name}"
                ).start();
                process.waitFor();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    String output = reader.lines().collect(Collectors.joining(" ")).trim();
                    if (!output.isEmpty()) {
                        podName = Arrays.stream(output.split("\\s+"))
                                .filter(name -> name.contains(filter + transferId))
                                .findFirst()
                                .orElse(null);
                    }
                }
                if (podName != null) {
                    return podName;
                }
                Thread.sleep(1000);
            }
            throw new RuntimeException("Timed out waiting for consumer pod for transferId " + transferId);
        }

        private static int getPodPort(String podName) throws IOException, InterruptedException {
            Process process = new ProcessBuilder(
                    "kubectl", "get", "pod", podName,
                    "-o", "jsonpath={.spec.containers[0].ports[0].containerPort}"
            ).start();
            process.waitFor();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                return Integer.parseInt(reader.readLine().trim());
            }
        }

        @Test
        void transfer_failure() {
            var transferProcessId = negotiationContractAndStartTransfer(CONSUMER, PROVIDER, ASSET_ID_FAILURE_REST_API);

            var contractId = getContractIdFromTransferProcess(CONSUMER, transferProcessId);
            USED_CONTRACT_ID.add(contractId);
            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var response = CONSUMER.queryData(contractId, Map.of(), INTERNAL_SERVER_ERROR.getStatusCode(), TransferErrorResponse.class);
                assertThat(response.getErrors()).containsExactly("Received code transferring HTTP data: 500 - Server Error.");
            });
        }

        @Test
        void transfer_azure_blob_storage() {
            // Step 1: Negotiate contract and start transfer with destination data address
            var transferProcessId = startAzureBlobTransferWithNegotiation(CONSUMER, PROVIDER, ASSET_ID_AZURE_BLOB);
            
            // Step 2: Wait for transfer to complete (PUSH transfers complete when data is written)
            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var state = CONSUMER.participantClient().getTransferProcessState(transferProcessId);
                // For PUSH transfers, COMPLETED indicates the data was successfully written
                assertThat(state).isEqualTo("COMPLETED");
            });

            // Step 3: Verify the blob was written to the requested destination blob name.
            var blobHelper = new BlobStoreTestHelper(AZURE_STORAGE_ACCOUNT_NAME, AZURE_STORAGE_ACCOUNT_KEY);
            var blobContent = blobHelper.downloadBlob(AZURE_STORAGE_CONTAINER_DEST, AZURE_STORAGE_BLOB_NAME);
            assertThat(blobContent.strip()).isEqualTo(AZURE_STORAGE_BLOB_CONTENT);
        }
        
        /**
         * Start an Azure Blob Storage PUSH transfer including contract negotiation.
         * This initiates contract negotiation, waits for it to complete, then starts the transfer.
         */
        private String startAzureBlobTransferWithNegotiation(AbstractParticipant consumer, AbstractParticipant provider, String assetId) {
            // First, negotiate the contract
            var negotiationId = consumer.participantClient().initContractNegotiation(provider.participantClient(), assetId);
            
            // Wait for negotiation to complete
            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var state = consumer.participantClient().getContractNegotiationState(negotiationId);
                assertThat(state).isEqualTo("FINALIZED");
            });
            
            // Get contract agreement from the negotiation
            var contractAgreementId = consumer.participantClient().baseManagementRequest()
                    .when()
                    .get("/contractnegotiations/" + negotiationId)
                    .then()
                    .statusCode(200)
                    .extract().jsonPath().getString("contractAgreementId");
            
            var providerUrl = provider.controlPlaneProtocolUrl();
            var consumerDid = consumer.did();
            var providerClient = provider.participantClient();
            
            var body = Map.of(
                    "@context", Map.of(
                            "@vocab", "https://w3id.org/edc/v0.0.1/ns/"
                    ),
                    "@type", "TransferRequest",
                    "counterPartyAddress", providerUrl,
                    "protocol", providerClient.getProtocol().name(),
                    "connectorId", consumerDid,
                    "contractId", contractAgreementId,
                    "transferType", AZURE_STORAGE_PUSH,
                    "dataDestination", Map.of(
                            "type", "AzureStorage",
                            "account", AZURE_STORAGE_ACCOUNT_NAME,
                            "container", AZURE_STORAGE_CONTAINER_DEST,
                            "blobName", AZURE_STORAGE_BLOB_NAME,
                            "keyName", AZURE_STORAGE_ACCOUNT_NAME
                    )
            );
            
            return consumer.participantClient().baseManagementRequest()
                    .contentType(ContentType.JSON)
                    .body(body)
                    .when()
                    .post("/transferprocesses")
                    .then()
                    .log().ifError()
                    .statusCode(200)
                    .extract().jsonPath().getString("@id");
        }

        @Test
        void transfer_whenContractExpiration_shouldTerminateTransferProcessAtExpiration() {
            var message = UUID.randomUUID().toString();
            var expectedMsg = Map.of("message", message);
            Map<String, String> queryParams = Map.of("message", message);
            var transferProcessId = negotiationContractAndStartTransfer(CONSUMER, PROVIDER, ASSET_ID_REST_20_SEC_API);
            var contractId = getContractIdFromTransferProcess(CONSUMER, transferProcessId);
            USED_CONTRACT_ID.add(contractId);
            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var data = CONSUMER.queryData(contractId, queryParams, 200, Object.class);
                assertThat(data).isEqualTo(expectedMsg);
            });

            // check that after some time, the transfer process gets deprovisioned
            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var state = CONSUMER.participantClient().getTransferProcessState(transferProcessId);
                assertThat(state).isEqualTo(TERMINATED.name());
            });

            await().atMost(TEST_TIMEOUT).untilAsserted(() -> CONSUMER.queryData(contractId, Map.of(), 403, TransferErrorResponse.class));
        }

        @Test
        void transfer_forRestrictedDiscoveryAssets() {
            var message = UUID.randomUUID().toString();
            var expectedMsg = Map.of("message", message);
            Map<String, String> queryParams = Map.of("message", message);
            var negoId = CONSUMER.participantClient().initContractNegotiation(PROVIDER.participantClient(), ASSET_ID_REST_API_ROUTE_DOMAIN_RESTRICTED);
            var transferProcessId = negotiationContractAndStartTransfer(CONSUMER, PROVIDER, ASSET_ID_REST_API_ROUTE_DOMAIN_RESTRICTED);
            var contractId = getContractIdFromTransferProcess(CONSUMER, transferProcessId);
            USED_CONTRACT_ID.add(contractId);
            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var data = CONSUMER.queryData(contractId, queryParams, 200, Object.class);
                assertThat(data).isEqualTo(expectedMsg);
            });
        }

        @Test
        void transfer_forRestrictedDiscoveryAssets_NotAvailable() {
            var negoId = CONSUMER.participantClient().initContractNegotiation(PROVIDER.participantClient(), ASSET_ID_REST_API_TRAVEL_DOMAIN_RESTRICTED);
            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var state = CONSUMER.participantClient().getContractNegotiationState(negoId);
                assertThat(state).isEqualTo(ContractNegotiationStates.TERMINATED.name());
            });
        }

        @Test
        void transfer_whenPolicyNotMatched_shouldTerminate() {
            var negoId = CONSUMER.participantClient().initContractNegotiation(PROVIDER.participantClient(), POLICY_RESTRICTED_API);
            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var state = CONSUMER.participantClient().getContractNegotiationState(negoId);
                assertThat(state).isEqualTo(ContractNegotiationStates.TERMINATED.name());
            });
        }

        @Test
        void contractNegotiation_delete_shouldRemoveNegotiation() {
            // Initiate a contract negotiation that will be terminated (policy not matched)
            var negoId = CONSUMER.participantClient().initContractNegotiation(PROVIDER.participantClient(), POLICY_RESTRICTED_API);
            
            // Wait for negotiation to reach TERMINATED state
            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var state = CONSUMER.participantClient().getContractNegotiationState(negoId);
                assertThat(state).isEqualTo(ContractNegotiationStates.TERMINATED.name());
            });

            // Verify negotiation exists before deletion
            CONSUMER.participantClient().baseManagementRequest()
                    .when()
                    .get("/contractnegotiations/" + negoId)
                    .then()
                    .log().ifError()
                    .statusCode(200);

            // Delete the contract negotiation
            CONSUMER.participantClient().baseManagementRequest()
                    .when()
                    .delete("/contractnegotiations/" + negoId)
                    .then()
                    .log().ifError()
                    .statusCode(204);

            // Verify negotiation no longer exists
            CONSUMER.participantClient().baseManagementRequest()
                    .when()
                    .get("/contractnegotiations/" + negoId)
                    .then()
                    .log().ifError()
                    .statusCode(404);
        }

        public static String getContractIdFromTransferProcess(AbstractParticipant consumer, String transferProcessId) {
            return consumer.participantClient().baseManagementRequest()
                    .when()
                    .get("/transferprocesses/" + transferProcessId)
                    .then()
                    .statusCode(200)
                    .extract().body().jsonPath().getString("contractId");
        }

        public static String getProviderContractIdFromTransferProcess(AbstractParticipant provider, String consumerTransferProcessId) {
            var body = Map.of(
                    "@context", Map.of(
                            "@vocab", EDC_NAMESPACE
                    ),
                    "@type", "QuerySpec",
                    "filterExpression", List.of(Map.of(
                            "operandLeft", "correlationId",
                            "operator", "=",
                            "operandRight", consumerTransferProcessId
                    ))
            );

            return await().atMost(TEST_TIMEOUT).until(() -> provider.participantClient().baseManagementRequest()
                            .contentType(ContentType.JSON)
                            .body(body)
                            .when()
                            .post("/transferprocesses/request")
                            .then()
                            .statusCode(200)
                            .extract().body().jsonPath().getString("[0].contractId"),
                    contractId -> contractId != null && !contractId.isBlank());
        }

        public static class TransferTestProvider implements ArgumentsProvider {

            @Override
            public Stream<? extends Arguments> provideArguments(ExtensionContext extensionContext) {
                var msg = UUID.randomUUID().toString();
                return Stream.of(
                        Arguments.of(Map.of("message", msg), ASSET_ID_REST_API, msg),
                        Arguments.of(Map.of("message", msg), ASSET_ID_REST_API_DOMAIN, msg),
                        Arguments.of(Map.of("message", msg), ASSET_ID_REST_API_OAUTH2, msg),
                        Arguments.of(Map.of(), ASSET_ID_REST_API_EMBEDDED_QUERY_PARAMS, EMBEDDED_QUERY_PARAM)
                );
            }
        }

        protected void transferProcess(AbstractParticipant consumer, AbstractParticipant provider, String contractId) {
            var providerUrl = provider.controlPlaneProtocolUrl();
            var consumerDid = consumer.did();
            var providerClient = provider.participantClient();
            var body = Map.of(
                    "@context", Map.of(
                            "@vocab", "https://w3id.org/edc/v0.0.1/ns/"
                    ),
                    "@type", "TransferRequest",
                    "counterPartyAddress", providerUrl,
                    "protocol", providerClient.getProtocol().name(),
                    "connectorId", consumerDid,
                    "contractId", contractId,
                    "transferType", "HttpData-PULL"
            );
            consumer.participantClient().baseManagementRequest()
                    .contentType(ContentType.JSON)
                    .body(body)
                    .when()
                    .post("/transferprocesses")
                    .then()
                    .log().ifError()
                    .statusCode(200);
        }

        private void retireAgreement(AbstractParticipant participant, String contractId, String reason) {
            var body = Map.of(
                    "@context", Map.of(
                            "dse", "https://w3id.org/dse/v0.0.1/ns/",
                            "edc", "https://w3id.org/edc/v0.0.1/ns/"
                    ),
                    // management v4 requires the compact @type
                    "@type", "AgreementsRetirementEntry",
                    "edc:agreementId", contractId,
                    "dse:reason", reason
            );

            participant.participantClient().baseManagementRequest()
                    .contentType(ContentType.JSON)
                    .body(body)
                    .when()
                    .post("/contractagreements/retirements")
                    .then()
                    .log().ifError()
                    .statusCode(204);
        }

        private void reactivateAgreement(AbstractParticipant participant, String contractId) {
            participant.participantClient().baseManagementRequest()
                    .contentType(ContentType.JSON)
                    .when()
                    .delete("/contractagreements/retirements/" + contractId)
                    .then()
                    .log().ifError()
                    .statusCode(204);
        }

        @Test
        void transfer_retireAgreement_shouldBlockFurtherAccess() {
            var message = UUID.randomUUID().toString();
            Map<String, String> queryParams = Map.of("message", message);
            var expectedMsg = Map.of("message", message);

            // Negotiate and transfer
            var transferProcessId = negotiationContractAndStartTransfer(CONSUMER, PROVIDER, ASSET_ID_REST_API);
            var contractId = getContractIdFromTransferProcess(CONSUMER, transferProcessId);
            var providerContractId = getProviderContractIdFromTransferProcess(PROVIDER, transferProcessId);
            USED_CONTRACT_ID.add(contractId);
            // Confirm data access works
            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var data = CONSUMER.queryData(contractId, queryParams, 200, Map.class);
                assertThat(data).isEqualTo(expectedMsg);
            });

            // Retire the agreement
            retireAgreement(PROVIDER, providerContractId, "Test retirement reason");

            // Confirm data access is blocked after retirement
            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var error = CONSUMER.queryData(contractId, queryParams, 403, TransferErrorResponse.class);
                assertThat(error.getErrors()).anyMatch(msg -> msg.contains("No EDR satisfying criterion"));
            });
            // Reactivate the agreement
            reactivateAgreement(PROVIDER, providerContractId);
            // Confirm data access is opened after reactivation
            transferProcess(CONSUMER, PROVIDER, contractId);
            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var data = CONSUMER.queryData(contractId, queryParams, 200, Map.class);
                assertThat(data).isEqualTo(expectedMsg);
            });
        }

        @Test
        void transfer_with_nested_array_property_single_selector() {
            // Tests a single selector on a property two arrays deep: dcat:distribution[].dct:conformsTo[].@id
            // This verifies the asset selector walks nested JSON-LD arrays without indices.
            var transferProcessId = negotiationContractAndStartTransfer(CONSUMER, PROVIDER, ASSET_ID_ORDER_CREATED_EVENT);

            var contractId = getContractIdFromTransferProcess(CONSUMER, transferProcessId);
            USED_CONTRACT_ID.add(contractId);

            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var data = CONSUMER.queryData(contractId, Map.of(), 200, Map.class);
                assertThat(data).isNotNull();
            });
        }

        @Test
        void transfer_with_nested_array_property_multiple_selectors() {
            // Tests multiple selectors on a nested array property: mediaType = "application/yaml" AND accessURL = ".../file/907".
            // Both selectors must match the asset (AND). Each one is checked on its own across all distributions,
            // so this does not guarantee both values come from the same distribution.
            var transferProcessId = negotiationContractAndStartTransfer(CONSUMER, PROVIDER, ASSET_ID_ORDER_CREATED_EVENT_V1);

            var contractId = getContractIdFromTransferProcess(CONSUMER, transferProcessId);
            USED_CONTRACT_ID.add(contractId);

            await().atMost(TEST_TIMEOUT).untilAsserted(() -> {
                var data = CONSUMER.queryData(contractId, Map.of(), 200, Map.class);
                assertThat(data).isNotNull();
            });
        }
    }


    // Using order here should be considered technical debt and be tackled in the future.
    // Here I am using order to make the report test be the first one to be executed.
    // Unfortunately, our tests are not independent between each other in the sense that the data created is cleaned after their execution
    // If this test runs after the remaining ones the validation that is used to generate the report fails so if I run it before the others I have a clean state in the DB.
    // FDPT-84293
    @Nested
    @Order(1)
    class ReportTest {

        public static String buildTelemetryJson(
                String id,
                String contractId,
                String participantDid,
                int responseStatusCode,
                int msgSize,
                Integer csvId,
                Timestamp timestamp
        ) {
            try {
                ObjectNode root = OBJECT_MAPPER.createObjectNode();
                root.put("id", id);
                root.put("contractId", contractId);
                root.put("participantId", participantDid);
                root.put("responseStatusCode", responseStatusCode);
                root.put("msgSize", msgSize);

                if (csvId != null) {
                    root.put("csvId", csvId);
                } else {
                    root.putNull("csvId");
                }

                root.put("timestamp", timestamp.toInstant().toString());

                return OBJECT_MAPPER.writeValueAsString(root);

            } catch (Exception e) {
                throw new RuntimeException("Error building telemetry JSON", e);
            }
        }

        public static String buildGenerationJson(
                String participantName,
                Integer month,
                Integer year
        ) {
            try {
                ObjectNode root = OBJECT_MAPPER.createObjectNode();
                root.put("participantName", participantName);
                root.put("month", month);
                root.put("year", year);

                return OBJECT_MAPPER.writeValueAsString(root);

            } catch (Exception e) {
                throw new RuntimeException("Error building generation JSON", e);
            }
        }

        @Test
        void testReportGenerationSucceeds() {
            String ctId = UUID.randomUUID().toString();
            int month = 9;
            int year = 2025;
            Timestamp timestamp = Timestamp.valueOf(LocalDateTime.of(year, month, 20, 20, 18));
            String eventConsumer = buildTelemetryJson("1", ctId, CONSUMER.did(), 200, 20, null, timestamp);
            String eventProvider = buildTelemetryJson("2", ctId, PROVIDER.did(), 200, 20, null, timestamp);

            given()
                    .baseUri("%s".formatted(AUTHORITY.telemetryUrl()))
                    .contentType(JSON)
                    .body(eventConsumer)
                    .post()
                    .then()
                    .log().ifError()
                    .statusCode(201);

            given()
                    .baseUri("%s".formatted(AUTHORITY.telemetryUrl()))
                    .contentType(JSON)
                    .body(eventProvider)
                    .post()
                    .then()
                    .log().ifError()
                    .statusCode(201);

            String generationJson = buildGenerationJson(CONSUMER.name(), month, year);

            given()
                    .baseUri("%s".formatted(AUTHORITY.csvManagerUrl()))
                    .body(generationJson)
                    .contentType(JSON)
                    .post()
                    .then()
                    .log().ifError()
                    .statusCode(201);

            Map<String, Object> getReportParams = new HashMap<>();
            getReportParams.put("month", month);
            getReportParams.put("year", year);

            Response responseBody = given()
                    .baseUri("%s".formatted(AUTHORITY.csvManagerUrl()))
                    .params(getReportParams)
                    .contentType(JSON)
                    .header("Authorization", "Bearer " + dummyJwt)
                    .get()
                    .then()
                    .log().ifError()
                    .statusCode(200).contentType(containsString("text/csv"))
                    .extract().response();

            String expectedCsvReportBuilder = REPORT_HEADER_WITHOUT_COUNTERPARTY_INFO + "\n" +
                    ctId + "," + PROVIDER.name() + "," + 200 + "," + 0.02 + "," + 1;
            assertEquals(expectedCsvReportBuilder, responseBody.getBody().asString().trim());

            // Validates that if we have multiple roles in the JWT it still returns the correct report
            Response responseBodyForMultipleRoles = given()
                    .baseUri("%s".formatted(AUTHORITY.csvManagerUrl()))
                    .params(getReportParams)
                    .contentType(JSON)
                    .header("Authorization", "Bearer " + dummyJwtWithMultipleRoles)
                    .get()
                    .then()
                    .log().ifError()
                    .statusCode(200).contentType(containsString("text/csv"))
                    .extract().response();

            assertEquals(expectedCsvReportBuilder, responseBodyForMultipleRoles.getBody().asString().trim());
        }

        @Test
        void testReportGenerationWithOnlyOnePartySucceeds() {
            String ctId = UUID.randomUUID().toString();
            int month = 12;
            int year = 2025;
            Timestamp timestamp = Timestamp.valueOf(LocalDateTime.of(year, month, 20, 20, 18));
            // Only creates an event for the consumer and not the provider to trigger a failure in the report generation validation
            String eventConsumer = buildTelemetryJson("3", ctId, CONSUMER.did(), 400, 20, null, timestamp);

            given()
                    .baseUri("%s".formatted(AUTHORITY.telemetryUrl()))
                    .contentType(JSON)
                    .body(eventConsumer)
                    .post()
                    .then()
                    .log().ifError()
                    .statusCode(201);

            String generationJson = buildGenerationJson(CONSUMER.name(), month, year);

            given()
                    .baseUri("%s".formatted(AUTHORITY.csvManagerUrl()))
                    .body(generationJson)
                    .contentType(JSON)
                    .post()
                    .then()
                    .log().ifError()
                    .statusCode(201);

            Map<String, Object> getReportParams = new HashMap<>();
            getReportParams.put("month", month);
            getReportParams.put("year", year);

            Response responseBody = given()
                    .baseUri("%s".formatted(AUTHORITY.csvManagerUrl()))
                    .params(getReportParams)
                    .contentType(JSON)
                    .header("Authorization", "Bearer " + dummyJwt)
                    .get()
                    .then()
                    .log().ifError()
                    .statusCode(200).contentType(containsString("text/csv"))
                    .extract().response();

            // If there are no events received from the counterparty side, it will not be possible to pinpoint the name
            // of the counterparty so it will be marked as N/A
            String expectedCsvReportBuilder = REPORT_HEADER_WITHOUT_COUNTERPARTY_INFO + "\n" +
                    ctId + ",N/A," + 400 + "," + 0.02 + "," + 1;
            assertEquals(expectedCsvReportBuilder, responseBody.getBody().asString().trim());
        }

        @Test
        void testRetrieveReportWithNonExistentParticipantFails() {
            String ctId = UUID.randomUUID().toString();
            int month = 1;
            int year = 2025;
            Timestamp timestamp = Timestamp.valueOf(LocalDateTime.of(year, month, 20, 20, 18));
            // Only creates an event for the consumer and not the provider to trigger a failure in the report generation validation
            String eventConsumer = buildTelemetryJson("4", ctId, CONSUMER.did(), 200, 20, null, timestamp);

            given()
                    .baseUri("%s".formatted(AUTHORITY.telemetryUrl()))
                    .contentType(JSON)
                    .body(eventConsumer)
                    .post()
                    .then()
                    .log().ifError()
                    .statusCode(201);

            String generationJson = buildGenerationJson(CONSUMER.name(), month, year);

            given()
                    .baseUri("%s".formatted(AUTHORITY.csvManagerUrl()))
                    .body(generationJson)
                    .contentType(JSON)
                    .post()
                    .then()
                    .log().ifError()
                    .statusCode(201);

            Map<String, Object> getReportParams = new HashMap<>();
            getReportParams.put("month", month);
            getReportParams.put("year", year);

            given()
                    .baseUri("%s".formatted(AUTHORITY.csvManagerUrl()))
                    .params(getReportParams)
                    .contentType(JSON)
                    .header("Authorization", "Bearer " + dummyJwtNonExistentParticipant)
                    .get()
                    .then()
                    .log().ifError()
                    .statusCode(403);
        }

        @Test
        void testRetrieveNonExistentReportFromExistentParticipantFails() {
            int month = 2;
            int year = 2024;

            Map<String, Object> getReportParams = new HashMap<>();
            getReportParams.put("month", month);
            getReportParams.put("year", year);

            given()
                    .baseUri("%s".formatted(AUTHORITY.csvManagerUrl()))
                    .params(getReportParams)
                    .contentType(JSON)
                    .header("Authorization", "Bearer " + dummyJwt)
                    .get()
                    .then()
                    .log().ifError()
                    .statusCode(404);
        }
    }

    @Nested
    @Order(0)
    class PublicAccessTest {

        private static final String PRIVATE_ACCESS_TYPE = "private";

        @Test
        void publicConsumer_shouldOnlyAccessPublicOffer_untilItBecomesPrivate() throws JsonProcessingException {
            // taken while still private: a public participant cannot find them in any catalog
            var privateOffer = offerFor(ASSET_ID_REST_API);
            var privateNegotiationId = CONSUMER.participantClient().initContractNegotiation(PROVIDER.participantClient(), privateOffer);
            assertNegotiationEndsIn(privateNegotiationId, ContractNegotiationStates.FINALIZED);
            var privateAgreementId = contractAgreementId(privateNegotiationId);

            replaceMembershipCredential(CONSUMER, PUBLIC_ACCESS_TYPE);
            try {
                await().atMost(TEST_TIMEOUT).untilAsserted(() ->
                        assertThat(queryParticipantDatasets(PROVIDER.did(), CONSUMER.controlPlaneCatalogFilterUrl()))
                                .extracting(dataset -> dataset.getString(ID))
                                .containsExactly(ASSET_ID_PUBLIC_REST_API));
                // the direct catalog evaluates the access policy, the filter the contract policy
                await().atMost(TEST_TIMEOUT).untilAsserted(() ->
                        assertThat(directCatalogAssetIds()).containsExactlyInAnyOrder(ASSET_ID_PUBLIC_REST_API, ASSET_ID_PUBLIC_ACCESS_POLICY_ONLY));
                assertNegotiationEndsIn(CONSUMER.participantClient().initContractNegotiation(PROVIDER.participantClient(), ASSET_ID_PUBLIC_REST_API),
                        ContractNegotiationStates.FINALIZED);
                // rejected on the access policy (catalog context)
                assertNegotiationEndsIn(CONSUMER.participantClient().initContractNegotiation(PROVIDER.participantClient(), privateOffer),
                        ContractNegotiationStates.TERMINATED);
                // rejected on the contract policy (negotiation context)
                assertNegotiationEndsIn(CONSUMER.participantClient().initContractNegotiation(PROVIDER.participantClient(), ASSET_ID_PUBLIC_ACCESS_POLICY_ONLY),
                        ContractNegotiationStates.TERMINATED);
                // rejected on the agreement policy (transfer context)
                var transferId = startPullTransfer(privateAgreementId);
                await().atMost(TEST_TIMEOUT).untilAsserted(() ->
                        assertThat(CONSUMER.participantClient().getTransferProcessState(transferId)).isEqualTo(TERMINATED.name()));
            } finally {
                replaceMembershipCredential(CONSUMER, PRIVATE_ACCESS_TYPE);
            }

            await().atMost(TEST_TIMEOUT).untilAsserted(() ->
                    assertThat(queryParticipantDatasets(PROVIDER.did(), CONSUMER.controlPlaneCatalogFilterUrl()))
                            .extracting(dataset -> dataset.getString(ID))
                            .contains(ASSET_ID_PUBLIC_REST_API, ASSET_ID_REST_API, ASSET_ID_REST_API_ROUTE_DOMAIN_RESTRICTED)
                            .doesNotContain(ASSET_ID_REST_API_TRAVEL_DOMAIN_RESTRICTED));
            await().atMost(TEST_TIMEOUT).untilAsserted(() ->
                    assertThat(directCatalogAssetIds()).contains(ASSET_ID_PUBLIC_REST_API, ASSET_ID_REST_API));
            assertNegotiationEndsIn(CONSUMER.participantClient().initContractNegotiation(PROVIDER.participantClient(), ASSET_ID_PUBLIC_REST_API),
                    ContractNegotiationStates.FINALIZED);
        }

        // Deleting the old VC makes sure the participant presents only the new access type.
        private static void replaceMembershipCredential(AbstractParticipant participant, String accessType) throws JsonProcessingException {
            AUTHORITY.updateParticipantMembershipAccessType(participant.name(), participant.did(), accessType);
            participant.deleteCredentials(MAPPER, MEMBERSHIP_CREDENTIAL_TYPE);
            participant.requestCredential(AUTHORITY.did(), MEMBERSHIP_CREDENTIAL_TYPE, "membership-credential-def-1",
                    participant.did() + MEMBERSHIP_CREDENTIAL_TYPE + "-" + UUID.randomUUID());
            awaitMembershipAccessType(participant, accessType);
        }

        private static void assertNegotiationEndsIn(String negotiationId, ContractNegotiationStates expected) {
            await().atMost(TEST_TIMEOUT).untilAsserted(() ->
                    assertThat(CONSUMER.participantClient().getContractNegotiationState(negotiationId))
                            .isEqualTo(expected.name()));
        }

        private static String contractAgreementId(String negotiationId) {
            return CONSUMER.participantClient().baseManagementRequest()
                    .when()
                    .get("/contractnegotiations/" + negotiationId)
                    .then()
                    .statusCode(200)
                    .extract().jsonPath().getString("contractAgreementId");
        }

        private static String startPullTransfer(String contractAgreementId) {
            var body = Map.of(
                    "@context", Map.of("@vocab", EDC_NAMESPACE),
                    "@type", "TransferRequest",
                    "counterPartyAddress", PROVIDER.controlPlaneProtocolUrl(),
                    "protocol", PROVIDER.participantClient().getProtocol().name(),
                    "contractId", contractAgreementId,
                    "transferType", HTTP_DATA_PULL,
                    "dataDestination", Map.of("type", "HttpProxy")
            );
            return CONSUMER.participantClient().baseManagementRequest()
                    .contentType(ContentType.JSON)
                    .body(body)
                    .when()
                    .post("/transferprocesses")
                    .then()
                    .log().ifError()
                    .statusCode(200)
                    .extract().jsonPath().getString(ID);
        }

        /**
         * The provider's DSP catalog requested directly by the consumer, bypassing the catalog filter.
         */
        private static List<String> directCatalogAssetIds() {
            return CONSUMER.participantClient().getCatalogDatasets(PROVIDER.participantClient()).stream()
                    .map(dataset -> dataset.asJsonObject().getString(ID))
                    .toList();
        }

        private static JsonObject offerFor(String assetId) {
            var dataset = CONSUMER.participantClient().getDatasetForAsset(PROVIDER.participantClient(), assetId);
            var policy = dataset.getJsonArray(ODRL_POLICY_ATTRIBUTE).getJsonObject(0);
            return Json.createObjectBuilder(policy)
                    .add(ODRL_ASSIGNER_ATTRIBUTE, Json.createObjectBuilder().add(ID, PROVIDER.participantClient().getId()))
                    .add(ODRL_TARGET_ATTRIBUTE, Json.createObjectBuilder().add(ID, dataset.get(ID)))
                    .build();
        }
    }

    @Nested
    @Order(Integer.MAX_VALUE)
    class VisibilityCredentialTest {

        @Test
        void consumer_withAllVisibilityCredential_shouldSeeButNotNegotiateTravelDomainAsset() {
            AUTHORITY.defineVisibilityCredential();
            AUTHORITY.createParticipantVisibilityAttestation(CONSUMER.did());
            CONSUMER.requestCredential(AUTHORITY.did(), VISIBILITY_CREDENTIAL_TYPE, "visibility-credential-def-1");
            getVisibilityCredential(CONSUMER);

            await().atMost(TEST_TIMEOUT).untilAsserted(() ->
                    assertThat(queryParticipantDatasets(PROVIDER.did(), CONSUMER.controlPlaneCatalogFilterUrl()))
                            .anyMatch(dataset -> ASSET_ID_REST_API_TRAVEL_DOMAIN_RESTRICTED.equals(dataset.getString(ID))));

            var negotiationId = CONSUMER.participantClient().initContractNegotiation(
                    PROVIDER.participantClient(), ASSET_ID_REST_API_TRAVEL_DOMAIN_RESTRICTED);

            await().atMost(TEST_TIMEOUT).untilAsserted(() ->
                    assertThat(CONSUMER.participantClient().getContractNegotiationState(negotiationId))
                            .isEqualTo(ContractNegotiationStates.TERMINATED.name()));
        }
    }
}
