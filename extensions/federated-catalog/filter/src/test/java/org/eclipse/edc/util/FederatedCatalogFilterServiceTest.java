package org.eclipse.edc.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import org.eclipse.dse.iam.core.DefaultScopeExtractor;
import org.eclipse.dse.iam.core.RequestCatalogDiscoveryContext;
import org.eclipse.dse.iam.policy.CatalogDiscoveryConstraintFunction;
import org.eclipse.dse.iam.policy.CatalogDiscoveryPolicyContext;
import org.eclipse.dse.iam.policy.PolicyConstants;
import org.eclipse.edc.connector.controlplane.catalog.spi.Catalog;
import org.eclipse.edc.connector.controlplane.transform.odrl.to.JsonObjectToActionTransformer;
import org.eclipse.edc.connector.controlplane.transform.odrl.to.JsonObjectToConstraintTransformer;
import org.eclipse.edc.connector.controlplane.transform.odrl.to.JsonObjectToOperatorTransformer;
import org.eclipse.edc.connector.controlplane.transform.odrl.to.JsonObjectToPermissionTransformer;
import org.eclipse.edc.connector.controlplane.transform.odrl.to.JsonObjectToPolicyTransformer;
import org.eclipse.edc.dse.common.DseNamespaceConfig;
import org.eclipse.edc.dse.common.query.DseQuerySpec;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialSubject;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.Issuer;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.jsonld.CachedDocumentRegistry;
import org.eclipse.edc.jsonld.TitaniumJsonLd;
import org.eclipse.edc.jsonld.spi.JsonLd;
import org.eclipse.edc.jsonld.spi.JsonLdKeywords;
import org.eclipse.edc.participant.spi.ParticipantIdMapper;
import org.eclipse.edc.policy.engine.PolicyEngineImpl;
import org.eclipse.edc.policy.engine.RuleBindingRegistryImpl;
import org.eclipse.edc.policy.engine.ScopeFilter;
import org.eclipse.edc.policy.engine.spi.PolicyEngine;
import org.eclipse.edc.policy.engine.spi.RuleBindingRegistry;
import org.eclipse.edc.policy.engine.validation.RuleValidator;
import org.eclipse.edc.policy.model.Permission;
import org.eclipse.edc.protocol.dsp.catalog.transform.to.JsonObjectToDataServiceTransformer;
import org.eclipse.edc.protocol.dsp.catalog.transform.to.JsonObjectToDatasetTransformer;
import org.eclipse.edc.protocol.dsp.catalog.transform.to.JsonObjectToDistributionTransformer;
import org.eclipse.edc.protocol.dsp.catalog.transform.v2025.to.JsonObjectToCatalogTransformer;
import org.eclipse.edc.query.CriterionOperatorRegistryImpl;
import org.eclipse.edc.spi.iam.ClaimToken;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.types.TypeManager;
import org.eclipse.edc.transform.TypeTransformerRegistryImpl;
import org.eclipse.edc.transform.spi.TypeTransformerRegistry;
import org.eclipse.edc.transform.transformer.edc.from.JsonObjectFromQuerySpecTransformer;
import org.eclipse.edc.transform.transformer.edc.to.JsonObjectToCriterionTransformer;
import org.eclipse.edc.transform.transformer.edc.to.JsonObjectToQuerySpecTransformer;
import org.eclipse.edc.transform.transformer.edc.to.JsonValueToGenericTypeTransformer;
import org.eclipse.edc.web.spi.exception.BadGatewayException;
import org.eclipse.edc.web.spi.exception.InvalidRequestException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.io.StringReader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.dse.iam.policy.CatalogDiscoveryPolicyContext.CATALOG_DISCOVERY_SCOPE;
import static org.eclipse.dse.iam.policy.PolicyConstants.DOMAIN_CREDENTIAL_TYPE;
import static org.eclipse.dse.iam.policy.PolicyConstants.MEMBERSHIP_CREDENTIAL_TYPE;
import static org.eclipse.edc.VcCatalogFilterExtension.CATALOG_FILTER_SCOPE;
import static org.eclipse.edc.connector.controlplane.contract.spi.policy.ContractNegotiationPolicyContext.NEGOTIATION_SCOPE;
import static org.eclipse.edc.connector.controlplane.contract.spi.policy.TransferProcessPolicyContext.TRANSFER_SCOPE;
import static org.eclipse.edc.jsonld.spi.Namespaces.DSPACE_CONTEXT_2025_1;
import static org.eclipse.edc.jsonld.spi.Namespaces.EDC_DSPACE_CONTEXT;
import static org.eclipse.edc.jsonld.spi.PropertyAndTypeNames.ODRL_USE_ACTION_ATTRIBUTE;
import static org.eclipse.edc.spi.constants.CoreConstants.JSON_LD;
import static org.eclipse.edc.util.IdentityServiceValidator.READ_ALL_CREDENTIAL_SCOPE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class FederatedCatalogFilterServiceTest {

    private static final DseNamespaceConfig DEFAULT_CONFIG = new DseNamespaceConfig(
            "https://w3id.org/dse/v0.0.1/ns/",
            "dse-policy",
            "https://w3id.org/dse/policy/"
    );
    private static final PolicyConstants POLICY_CONSTANTS = new PolicyConstants(DEFAULT_CONFIG);
    private static AuthorityCatalogFilterDidResolver didResolverRegistry = mock();
    private static PolicyEngine policyEngine = null;
    private static RuleBindingRegistry registry = new RuleBindingRegistryImpl();
    private static final String ISSUER = "did:web:issuer";
    private static final String SUBJECT = "did:web:subject";
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Monitor monitor = mock();
    private static final String PARTICIPANT_DID = "did:web:participant";
    private static ParticipantIdMapper participantIdMapper = mock(ParticipantIdMapper.class);
    private static final String CATALOG_REPLY = "/catalogReply.txt";
    private static TypeTransformerRegistry transformerRegistry = new TypeTransformerRegistryImpl(mock(Monitor.class));
    private final JsonLd jsonLd = new TitaniumJsonLd(monitor);
    private static HttpClient httpClient = mock(HttpClient.class);
    private static HttpResponse<String> httpResponse = mock(HttpResponse.class);
    private static TypeManager typeManager = mock(TypeManager.class);


    @BeforeAll
    static void init() throws IOException, InterruptedException {
        policyEngine = new PolicyEngineImpl(new ScopeFilter(registry), new RuleValidator(registry));
        policyEngine.registerPostValidator(RequestCatalogDiscoveryContext.class, new DefaultScopeExtractor<>(Set.of(READ_ALL_CREDENTIAL_SCOPE)));
        registry.bind(ODRL_USE_ACTION_ATTRIBUTE,  CATALOG_DISCOVERY_SCOPE);
        policyEngine.registerFunction(CatalogDiscoveryPolicyContext.class, Permission.class, new CatalogDiscoveryConstraintFunction<>(POLICY_CONSTANTS));
        registry.dynamicBind(s -> s.startsWith(POLICY_CONSTANTS.getDseRestrictedCatalogDiscoveryConstraint()) ? Set.of(CATALOG_DISCOVERY_SCOPE, NEGOTIATION_SCOPE, TRANSFER_SCOPE) : Set.of());
        // generic dataset properties (dcat:hasVersion, status) are read with the JSON-LD mapper
        when(typeManager.getMapper(JSON_LD)).thenReturn(new ObjectMapper());
        registerTransformers();
        when(didResolverRegistry.fetchCatalogFilterUrl()).thenReturn(Result.success("http://example.com/catalog"));
        String reply = loadCatalogFromFile(CATALOG_REPLY);
        when(httpResponse.statusCode()).thenReturn(200);
        when(httpResponse.body()).thenReturn(reply);
        when(httpClient.send(
                any(HttpRequest.class),
                any(HttpResponse.BodyHandler.class)
        )).thenReturn(httpResponse);
    }

    private static void registerTransformers() {
        transformerRegistry.register(new JsonObjectToCatalogTransformer());
        transformerRegistry.register(new JsonObjectToDatasetTransformer());
        transformerRegistry.register(new JsonObjectToPolicyTransformer(participantIdMapper));
        transformerRegistry.register(new JsonObjectToDataServiceTransformer());
        transformerRegistry.register(new JsonObjectToDistributionTransformer());
        transformerRegistry.register(new JsonObjectToQuerySpecTransformer());
        transformerRegistry.register(new JsonObjectToCriterionTransformer(CriterionOperatorRegistryImpl.ofDefaults()));
        transformerRegistry.register(new JsonObjectToPermissionTransformer());
        transformerRegistry.register(new JsonObjectToActionTransformer());
        transformerRegistry.register(new JsonObjectToConstraintTransformer());
        transformerRegistry.register(new JsonObjectToOperatorTransformer());
        transformerRegistry.register(new JsonValueToGenericTypeTransformer(typeManager, JSON_LD));
    }

    @Test
    void filterCatalogSimplePolicies() throws InterruptedException {
        var membershipVc = createVc(MEMBERSHIP_CREDENTIAL_TYPE, Map.of("hello", "world"));
        var domainVc = createVc(DOMAIN_CREDENTIAL_TYPE, Map.of("domain", "route"));
        var credentials = List.of(membershipVc, domainVc);
        ClaimToken tokens = ClaimToken.Builder.newInstance().claim("vc", credentials).build();
        FederatedCatalogService service = new FederatedCatalogService(policyEngine, monitor, didResolverRegistry, transformerRegistry, jsonLd, httpClient);
        var catalogs = service.retrieveCatalog(null);

        var result = service.filterCatalog(catalogs, service.createContext(tokens, PARTICIPANT_DID), PARTICIPANT_DID, QuerySpec.none());

        assertThat(datasetIds(result)).containsExactly("visible-restricted-asset", "restricted-route-asset", "visible-list-asset");
    }

    @Test
    void filterCatalog_keepsTheFederatedCatalogJson_exceptTheHiddenDatasets() throws InterruptedException {
        var tokens = ClaimToken.Builder.newInstance()
                .claim("vc", List.of(createVc(MEMBERSHIP_CREDENTIAL_TYPE, Map.of("hello", "world")), createVc(DOMAIN_CREDENTIAL_TYPE, Map.of("domain", "route"))))
                .build();
        var service = new FederatedCatalogService(policyEngine, monitor, didResolverRegistry, transformerRegistry, jsonLd, httpClient);
        var catalog = service.retrieveCatalog(null).getJsonObject(0);

        var filtered = service.filterCatalog(Json.createArrayBuilder().add(catalog).build(),
                service.createContext(tokens, PARTICIPANT_DID), PARTICIPANT_DID, QuerySpec.none()).getJsonObject(0);

        assertThat(filtered.keySet()).isEqualTo(catalog.keySet());
        catalog.keySet().stream().filter(key -> !key.equals("dcat:dataset"))
                .forEach(key -> assertThat(filtered.get(key)).as(key).isEqualTo(catalog.get(key)));
        var keptDatasets = catalog.getJsonArray("dcat:dataset").stream()
                .filter(dataset -> Set.of("visible-restricted-asset", "restricted-route-asset", "visible-list-asset")
                        .contains(dataset.asJsonObject().getString(JsonLdKeywords.ID)))
                .toList();
        assertThat(filtered.getJsonArray("dcat:dataset")).containsExactlyElementsOf(keptDatasets);
    }

    @Test
    void shouldExposeRestrictedAssetsFromOwnDsp2025Catalog() throws InterruptedException {
        var service = new FederatedCatalogService(policyEngine, monitor, didResolverRegistry, transformerRegistry,
                jsonLd, httpClient);
        var catalogs = service.retrieveCatalog(null);
        var ownerDid = "did:web:consumer-identityhub:api:did";
        var tokens = ClaimToken.Builder.newInstance().claim("vc", List.of()).build();

        var result = service.filterCatalog(catalogs, service.createContext(tokens, ownerDid), ownerDid, QuerySpec.none());

        assertThat(result).isEqualTo(catalogs);
    }

    @Test
    void shouldExposeOwnCatalogWithoutEvaluatingPolicies() {
        var rejectingPolicyEngine = mock(PolicyEngine.class);
        var service = new FederatedCatalogService(rejectingPolicyEngine, monitor, didResolverRegistry,
                transformerRegistry, jsonLd, httpClient);
        var ownCatalog = catalogJson(PARTICIPANT_DID, "restricted-asset");

        var result = service.filterCatalog(Json.createArrayBuilder().add(ownCatalog).build(), mock(CatalogDiscoveryPolicyContext.class), PARTICIPANT_DID, QuerySpec.none());

        assertThat(result.getJsonObject(0)).isEqualTo(ownCatalog);
        verifyNoInteractions(rejectingPolicyEngine);
    }

    @Test
    void shouldEvaluatePoliciesForAnotherParticipantsCatalog() {
        var rejectingPolicyEngine = mock(PolicyEngine.class);
        when(rejectingPolicyEngine.evaluate(any(), any())).thenReturn(Result.failure("missing credential"));
        var service = new FederatedCatalogService(rejectingPolicyEngine, monitor, didResolverRegistry,
                transformerRegistry, jsonLd, httpClient);
        var foreignCatalog = catalogJson("did:web:another-participant", "restricted-asset");

        var result = service.filterCatalog(Json.createArrayBuilder().add(foreignCatalog).build(), mock(CatalogDiscoveryPolicyContext.class), PARTICIPANT_DID, QuerySpec.none());

        // no dataset left: the key is absent, as the federated catalog (EDC compaction) never sends an empty one
        assertThat(result.getJsonObject(0).containsKey("dcat:dataset")).isFalse();
        assertThat(result.getJsonObject(0).getString(JsonLdKeywords.ID)).isEqualTo("catalog-id");
    }

    @Test
    void filterCatalog_removesTheOnlyHiddenDataset_theKeyIsAbsent() {
        var catalog = catalogOf("catalog-id", "dcat:dataset", restrictedDataset("hidden"));

        var result = filterAsMember(catalog);

        assertThat(result.getJsonObject(0).containsKey("dcat:dataset")).isFalse();
        assertThat(result.getJsonObject(0).getString("@id")).isEqualTo("catalog-id");
    }

    @Test
    void filterCatalog_removalLeavesOneDataset_isAnObjectNotAnArray() {
        var catalog = catalogOf("catalog-id", "dcat:dataset", restrictedDataset("edc:hidden-1"), openDataset("visible-1"));

        var dataset = filterAsMember(catalog).getJsonObject(0).get("dcat:dataset");

        assertThat(dataset.getValueType()).isEqualTo(JsonValue.ValueType.OBJECT);
        assertThat(dataset.asJsonObject().getString("@id")).isEqualTo("visible-1");
    }

    @Test
    void filterCatalog_removalLeavesSeveralDatasets_isAnArray() {
        var catalog = catalogOf("catalog-id", "dcat:dataset", restrictedDataset("edc:hidden-1"), openDataset("visible-1"), openDataset("visible-2"));

        var dataset = filterAsMember(catalog).getJsonObject(0).get("dcat:dataset");

        assertThat(dataset.getValueType()).isEqualTo(JsonValue.ValueType.ARRAY);
        assertThat(dataset.asJsonArray()).hasSize(2);
    }

    @Test
    void filterCatalog_aSingleVisibleDatasetCompactedAsAnObject_isReturnedUntouched() {
        var catalog = catalogJsonWithSingleObject("visible-1");

        assertThat(filterAsMember(catalog).getJsonObject(0)).isSameAs(catalog);
    }

    @Test
    void filterCatalog_aSingleHiddenDatasetCompactedAsAnObject_removesTheKey() {
        var single = Json.createObjectBuilder(catalogOf("catalog-id", "dcat:dataset", restrictedDataset("edc:hidden-1")))
                .add("dcat:dataset", restrictedDataset("edc:hidden-1")).build();

        assertThat(filterAsMember(single).getJsonObject(0).containsKey("dcat:dataset")).isFalse();
    }

    private static JsonObject catalogJsonWithSingleObject(String id) {
        return Json.createObjectBuilder(catalogOf("catalog-id", "dcat:dataset", openDataset(id)))
                .add("dcat:dataset", openDataset(id)).build();
    }

    @Test
    void filterCatalog_withNothingHidden_returnsTheCatalogUnchanged() {
        var catalog = catalogJson("did:web:another-participant", "visible");

        assertThat(filterAsMember(catalog).getJsonObject(0)).isSameAs(catalog);
    }

    @ParameterizedTest
    @ValueSource(strings = { "edc:hidden-1", "dcat:hidden-1", "https://w3id.org/edc/v0.0.1/ns/hidden-1", "hidden-plain-2" })
    void filterCatalog_removesAHiddenDatasetWhateverFormItsIdHas(String hiddenId) {
        var catalog = catalogOf("catalog-id", "dcat:dataset",
                openDataset("edc:visible-1"), restrictedDataset(hiddenId), openDataset("visible-plain-2"));

        var datasets = filterAsMember(catalog).getJsonObject(0).getJsonArray("dcat:dataset");

        assertThat(datasets).extracting(dataset -> dataset.asJsonObject().getString("@id"))
                .containsExactly("edc:visible-1", "visible-plain-2");
    }

    @Test
    void filterCatalog_aHiddenDatasetWithAPrefixedIdIsRemovedAlthoughItIsTheOnlyOne() {
        var catalog = catalogOf("catalog-id", "dcat:dataset", restrictedDataset("edc:x"));

        assertThat(filterAsMember(catalog).getJsonObject(0).containsKey("dcat:dataset")).isFalse();
    }

    @Test
    void filterCatalog_aVisibleDatasetWithAPrefixedIdIsKept() {
        var catalog = catalogOf("catalog-id", "dcat:dataset", openDataset("edc:x"), openDataset("dcat:y"));

        assertThat(filterAsMember(catalog).getJsonObject(0)).isSameAs(catalog);
    }

    @Test
    void filterCatalog_dropsAnEntryThatWasNotEvaluated() {
        // a dataset entry that is not an object, one without an id: nothing proves them visible
        var catalog = catalogOf("catalog-id", "dcat:dataset", openDataset("visible"),
                Json.createValue("a-string"), Json.createObjectBuilder().add("@type", "dcat:Dataset").build());

        var dataset = filterAsMember(catalog).getJsonObject(0).getJsonObject("dcat:dataset");

        assertThat(dataset.getString("@id")).isEqualTo("visible");
    }

    @Test
    void filterCatalog_dropsANestedCatalogThatWasNotEvaluated() {
        // the transformer reads the nested catalogs as datasets; an entry without an id cannot be proven visible
        var visibleNested = nestedCatalog("visible-nested");
        var noId = Json.createObjectBuilder().add("@type", "dcat:Catalog");
        var catalog = catalogOf("catalog-id", "dcat:catalog", visibleNested, noId);

        var result = filterAsMember(catalog).getJsonObject(0);

        assertThat(result.getJsonObject("dcat:catalog").getString("@id")).isEqualTo("visible-nested");
    }

    private static jakarta.json.JsonObjectBuilder nestedCatalog(String id) {
        return Json.createObjectBuilder()
                .add("@id", id)
                .add("@type", "dcat:Catalog")
                .add("dspace:participantId", "did:web:another-participant");
    }

    @Test
    void filterCatalog_filtersTheDatasetsOfAVisibleNestedCatalog() {
        var nested = Json.createObjectBuilder()
                .add("@id", "nested-catalog")
                .add("@type", "dcat:Catalog")
                .add("dspace:participantId", "did:web:another-participant")
                .add("dcat:dataset", Json.createArrayBuilder().add(restrictedDataset("edc:hidden-1")).add(openDataset("visible-1")));
        var catalog = catalogOf("catalog-id", "dcat:catalog", nested);

        var result = filterAsMember(catalog).getJsonObject(0);

        // the nested catalog keeps one dataset (object), and is itself the only nested catalog left (object)
        var nestedResult = result.getJsonObject("dcat:catalog");
        assertThat(nestedResult.getJsonObject("dcat:dataset").getString("@id")).isEqualTo("visible-1");
        assertThat(nestedResult.containsKey("@context")).isFalse();
    }

    @Test
    void filterCatalog_dropsACatalogThatTheTransformerRejects() {
        var rejecting = mock(TypeTransformerRegistry.class);
        when(rejecting.transform(any(JsonObject.class), eq(Catalog.class))).thenReturn(Result.failure("not a catalog"));
        var service = new FederatedCatalogService(policyEngine, monitor, didResolverRegistry, rejecting, jsonLd, httpClient);
        var catalog = catalogOf("catalog-id", "dcat:dataset", restrictedDataset("edc:hidden-1"));

        var result = service.filterCatalog(Json.createArrayBuilder().add(catalog).build(), service.createContext(memberToken(), PARTICIPANT_DID), PARTICIPANT_DID, QuerySpec.none());

        assertThat(result).isEmpty();
    }

    @Test
    void filterCatalog_dropsANestedCatalogThatTheTransformerRejects() {
        var nested = nestedCatalog("nested-catalog").add("dcat:dataset", Json.createArrayBuilder().add(restrictedDataset("edc:hidden-1")));
        var catalog = catalogOf("catalog-id", "dcat:catalog", nested);
        var delegate = transformerRegistry;
        var rejectingNested = mock(TypeTransformerRegistry.class);
        when(rejectingNested.transform(any(JsonObject.class), eq(Catalog.class))).thenAnswer(invocation -> {
            var expanded = (JsonObject) invocation.getArgument(0);
            var isNested = expanded.toString().contains("nested-catalog") && !expanded.toString().contains("\"catalog-id\"");
            return isNested ? Result.failure("rejected") : delegate.transform(expanded, Catalog.class);
        });
        var service = new FederatedCatalogService(policyEngine, monitor, didResolverRegistry, rejectingNested, jsonLd, httpClient);

        var result = service.filterCatalog(Json.createArrayBuilder().add(catalog).build(), service.createContext(memberToken(), PARTICIPANT_DID), PARTICIPANT_DID, QuerySpec.none());

        assertThat(result.getJsonObject(0).containsKey("dcat:catalog")).isFalse();
    }

    @Test
    void filterCatalog_dropsTheVersions_whenTheParentIsNotVisible() {
        var catalog = catalogOf("catalog-id", "dcat:dataset",
                withVersions(restrictedDataset("hidden"), "hidden-1"), openDataset("hidden-1"), openDataset("standalone"));

        assertThat(datasetIds(filterAsMember(catalog))).containsExactly("standalone");
    }

    @Test
    void filterCatalog_dropsOnlyTheVersion_whenTheVersionIsNotVisible() {
        var catalog = catalogOf("catalog-id", "dcat:dataset",
                withVersions(openDataset("parent"), "parent-1", "parent-2"), restrictedDataset("parent-1"), openDataset("parent-2"));

        assertThat(datasetIds(filterAsMember(catalog))).containsExactly("parent", "parent-2");
    }

    @Test
    void filterCatalog_dropsTheParent_whenOnlyHiddenVersionsMatchTheVersionsFilter() {
        var catalog = catalogOf("catalog-id", "dcat:dataset",
                withVersions(openDataset("parent"), "parent-1", "parent-2"),
                restrictedDataset("parent-1").add("status", "RETIRED"), openDataset("parent-2").add("status", "PUBLISHED"));

        assertThat(datasetIds(filterAsMember(catalog, statusQuery("RETIRED")))).isEmpty();
    }

    @Test
    void filterCatalog_keepsTheParentWithAllItsVisibleVersions_whenOneVisibleVersionMatchesTheVersionsFilter() {
        var catalog = catalogOf("catalog-id", "dcat:dataset",
                withVersions(openDataset("parent"), "parent-1", "parent-2", "parent-3"),
                restrictedDataset("parent-1").add("status", "PUBLISHED"),
                openDataset("parent-2").add("status", "PUBLISHED"),
                openDataset("parent-3").add("status", "RETIRED"));

        assertThat(datasetIds(filterAsMember(catalog, statusQuery("PUBLISHED")))).containsExactly("parent", "parent-2", "parent-3");
    }

    private static jakarta.json.JsonObjectBuilder withVersions(jakarta.json.JsonObjectBuilder parent, String... versionIds) {
        var refs = Json.createArrayBuilder();
        for (var versionId : versionIds) {
            refs.add(Json.createObjectBuilder().add("@id", versionId));
        }
        return parent.add("dcat:hasVersion", refs);
    }

    private static QuerySpec statusQuery(String status) {
        return DseQuerySpec.Builder.newInstance()
                .versionsFilter(new Criterion("properties.'https://w3id.org/edc/v0.0.1/ns/status'", "=", status))
                .build();
    }

    private static ClaimToken memberToken() {
        return ClaimToken.Builder.newInstance()
                .claim("vc", List.of(createVc(MEMBERSHIP_CREDENTIAL_TYPE, Map.of("hello", "world"))))
                .build();
    }

    /** Filters for a participant that holds only a membership credential (no domain credential). */
    private JsonArray filterAsMember(JsonObject catalog) {
        return filterAsMember(catalog, QuerySpec.none());
    }

    private JsonArray filterAsMember(JsonObject catalog, QuerySpec query) {
        var service = new FederatedCatalogService(policyEngine, monitor, didResolverRegistry, transformerRegistry, jsonLd, httpClient);
        return service.filterCatalog(Json.createArrayBuilder().add(catalog).build(), service.createContext(memberToken(), PARTICIPANT_DID), PARTICIPANT_DID, query);
    }

    /** Entries are JsonObjectBuilders or JsonValues. */
    private static JsonObject catalogOf(String id, String key, Object... entries) {
        var array = Json.createArrayBuilder();
        for (var entry : entries) {
            if (entry instanceof jakarta.json.JsonObjectBuilder builder) {
                array.add(builder);
            } else {
                array.add((jakarta.json.JsonValue) entry);
            }
        }
        return catalogOf(id, key, array);
    }

    private static JsonObject catalogOf(String id, String key, jakarta.json.JsonArrayBuilder entries) {
        return Json.createObjectBuilder()
                .add("@context", Json.createObjectBuilder()
                        .add("@vocab", "https://w3id.org/edc/v0.0.1/ns/")
                        .add("edc", "https://w3id.org/edc/v0.0.1/ns/")
                        .add("odrl", "http://www.w3.org/ns/odrl/2/")
                        .add("dcat", "http://www.w3.org/ns/dcat#")
                        .add("dse-policy", "https://w3id.org/dse/policy/")
                        .add("dspace", "https://w3id.org/dspace/2025/1/"))
                .add("@id", id)
                .add("@type", "dcat:Catalog")
                .add("dspace:participantId", "did:web:another-participant")
                .add(key, entries)
                .build();
    }

    private static jakarta.json.JsonObjectBuilder openDataset(String id) {
        return Json.createObjectBuilder()
                .add("@id", id)
                .add("@type", "dcat:Dataset")
                .add("odrl:hasPolicy", Json.createObjectBuilder()
                        .add("@id", "offer-" + id)
                        .add("@type", "odrl:Offer")
                        .add("odrl:permission", Json.createObjectBuilder().add("odrl:action", Json.createObjectBuilder().add("@id", "odrl:use"))));
    }

    /** A dataset restricted to participants with DomainCredential domain "route". */
    private static jakarta.json.JsonObjectBuilder restrictedDataset(String id) {
        return Json.createObjectBuilder()
                .add("@id", id)
                .add("@type", "dcat:Dataset")
                .add("odrl:hasPolicy", Json.createObjectBuilder()
                        .add("@id", "offer-" + id)
                        .add("@type", "odrl:Offer")
                        .add("odrl:permission", Json.createObjectBuilder()
                                .add("odrl:action", Json.createObjectBuilder().add("@id", "odrl:use"))
                                .add("odrl:constraint", Json.createObjectBuilder()
                                        .add("odrl:leftOperand", Json.createObjectBuilder().add("@id", "dse-policy:RestrictedDiscoveryClaim.$.DomainCredential.domain"))
                                        .add("odrl:operator", Json.createObjectBuilder().add("@id", "odrl:eq"))
                                        .add("odrl:rightOperand", "route"))));
    }

    /**
     * A catalog compacted as the federated catalog does, with one offer per dataset.
     */
    private static JsonObject catalogJson(String participantDid, String... datasetIds) {
        var datasets = Json.createArrayBuilder();
        for (var datasetId : datasetIds) {
            datasets.add(Json.createObjectBuilder()
                    .add("@id", datasetId)
                    .add("@type", "dcat:Dataset")
                    .add("odrl:hasPolicy", Json.createObjectBuilder()
                            .add("@id", "offer-" + datasetId)
                            .add("@type", "odrl:Offer")
                            .add("odrl:permission", Json.createObjectBuilder().add("odrl:action", Json.createObjectBuilder().add("@id", "odrl:use")))));
        }
        return Json.createObjectBuilder()
                .add("@context", Json.createObjectBuilder()
                        .add("@vocab", "https://w3id.org/edc/v0.0.1/ns/")
                        .add("odrl", "http://www.w3.org/ns/odrl/2/")
                        .add("dcat", "http://www.w3.org/ns/dcat#")
                        .add("dspace", "https://w3id.org/dspace/2025/1/"))
                .add("@id", "catalog-id")
                .add("@type", "dcat:Catalog")
                .add("dspace:participantId", participantDid)
                .add("dcat:dataset", datasets)
                .build();
    }

    private static List<String> datasetIds(JsonArray catalogs) {
        return catalogs.stream()
                .flatMap(catalog -> {
                    var datasets = catalog.asJsonObject().get("dcat:dataset");
                    return datasets == null ? java.util.stream.Stream.<jakarta.json.JsonValue>empty()
                            : datasets instanceof JsonArray array ? array.stream() : java.util.stream.Stream.of(datasets);
                })
                .map(dataset -> dataset.asJsonObject().getString(JsonLdKeywords.ID))
                .toList();
    }

    @Test
    void retrieveCatalog_withQuerySpec_postsCompactedQuerySpecAsJson() throws IOException, InterruptedException {
        var registry = new TypeTransformerRegistryImpl(mock(Monitor.class));
        registry.register(new JsonObjectFromQuerySpecTransformer(Json.createBuilderFactory(Map.of())));
        registry.register(new JsonObjectToCatalogTransformer());
        registry.register(new JsonObjectToDatasetTransformer());
        registry.register(new JsonObjectToPolicyTransformer(participantIdMapper));
        registry.register(new JsonObjectToDataServiceTransformer());
        registry.register(new JsonObjectToDistributionTransformer());
        registry.register(new JsonObjectToPermissionTransformer());
        registry.register(new JsonObjectToActionTransformer());
        registry.register(new JsonObjectToConstraintTransformer());
        registry.register(new JsonObjectToOperatorTransformer());
        registry.register(new JsonValueToGenericTypeTransformer(typeManager, JSON_LD));
        HttpClient capturingClient = mock();
        var requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        when(capturingClient.send(requestCaptor.capture(), any(HttpResponse.BodyHandler.class))).thenReturn(httpResponse);
        // same contexts as VcCatalogFilterExtension registers for CATALOG_FILTER_SCOPE in production
        var scopedJsonLd = new TitaniumJsonLd(monitor);
        CachedDocumentRegistry.getDocuments().forEach(document -> document
                .onSuccess(context -> scopedJsonLd.registerCachedDocument(context.url(), context.resource())));
        scopedJsonLd.registerContext(DSPACE_CONTEXT_2025_1, CATALOG_FILTER_SCOPE);
        scopedJsonLd.registerContext(EDC_DSPACE_CONTEXT, CATALOG_FILTER_SCOPE);
        var service = new FederatedCatalogService(policyEngine, monitor, didResolverRegistry, registry, scopedJsonLd, capturingClient);

        var catalogs = service.retrieveCatalog(QuerySpec.Builder.newInstance().offset(3).limit(9)
                .sortField("properties.'http://purl.org/dc/terms/title'").build());

        assertFalse(catalogs.isEmpty());
        var request = requestCaptor.getValue();
        assertEquals("POST", request.method());
        assertEquals("application/json", request.headers().firstValue("Content-Type").orElseThrow());
        var body = Json.createReader(new StringReader(readBody(request))).readObject();
        assertEquals("QuerySpec", body.getString(JsonLdKeywords.TYPE), body.toString());
        assertEquals(3, body.getInt("offset"), body.toString());
        assertEquals(9, body.getInt("limit"), body.toString());
        // compact "sortField": the key the federated catalog v4 validation reads (DatasetSortFieldValidator)
        assertEquals("properties.'http://purl.org/dc/terms/title'", body.getString("sortField"), body.toString());
    }

    @Test
    void retrieveCatalog_whenQuerySpecCannotBeTransformed_doesNotCallTheCatalog() {
        TypeTransformerRegistry failingRegistry = mock();
        when(failingRegistry.transform(any(QuerySpec.class), eq(JsonObject.class))).thenReturn(Result.failure("boom"));
        HttpClient unusedClient = mock();
        var service = new FederatedCatalogService(policyEngine, monitor, didResolverRegistry, failingRegistry, jsonLd, unusedClient);

        var exception = assertThrows(RuntimeException.class, () -> service.retrieveCatalog(QuerySpec.none()));

        assertTrue(exception.getMessage().contains("QuerySpec transform failed"));
        verifyNoInteractions(unusedClient);
    }

    @Test
    void federatedCatalogError_400_keepsEveryMessageOfTheEdcErrorBody() {
        var error = FederatedCatalogService.federatedCatalogError(400,
                "[{\"message\":\"first\",\"type\":\"ValidationFailure\",\"path\":\"sortField\",\"invalidValue\":\"x\"}," +
                        "{\"message\":\"second\",\"type\":\"ValidationFailure\",\"path\":null,\"invalidValue\":null}]");

        assertInstanceOf(InvalidRequestException.class, error);
        assertEquals(List.of("first", "second"), error.getMessages());
    }

    @ParameterizedTest
    @CsvSource({"400, InvalidRequest", "401, AuthenticationFailed", "403, NotAuthorized", "409, ObjectConflict"})
    void federatedCatalogError_statusWithEdcException_keepsTheStatusAndTheMessage(int status, String type) {
        var error = FederatedCatalogService.federatedCatalogError(status, "[{\"message\":\"no\",\"type\":\"X\"}]");

        assertEquals(type, error.getType());
        assertEquals(List.of("no"), error.getMessages());
    }

    @Test
    void federatedCatalogError_withNonJsonBody_doesNotForwardTheBody() {
        var error = FederatedCatalogService.federatedCatalogError(400, "<html><body><h2>HTTP ERROR 400 Bad Request</h2></body></html>");

        assertEquals(List.of("The federated catalog replied HTTP 400"), error.getMessages());
    }

    @Test
    void federatedCatalogError_withJsonThatIsNotAnEdcErrorBody_doesNotForwardTheBody() {
        var error = FederatedCatalogService.federatedCatalogError(403, "{\"statusCode\":403,\"message\":\"Access denied\"}");

        assertEquals(List.of("The federated catalog replied HTTP 403"), error.getMessages());
    }

    @Test
    void federatedCatalogError_withoutBody_stillHasMessage() {
        var error = FederatedCatalogService.federatedCatalogError(400, "");

        assertEquals(List.of("The federated catalog replied HTTP 400"), error.getMessages());
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 500, 502, 503, 504})
    void federatedCatalogError_statusWithoutEdcException_isBadGatewayWithTheStatusAndTheMessage(int status) {
        var error = FederatedCatalogService.federatedCatalogError(status, "[{\"message\":\"upstream says no\",\"type\":\"X\"}]");

        assertInstanceOf(BadGatewayException.class, error);
        assertEquals("The federated catalog query failed with HTTP %d: upstream says no".formatted(status), error.getMessage());
    }

    @Test
    void federatedCatalogError_500WithTheJettyErrorPage_isBadGatewayWithTheStatusOnly() {
        var error = FederatedCatalogService.federatedCatalogError(500, "<html><body><h2>HTTP ERROR 500 Internal Server Error</h2></body></html>");

        assertInstanceOf(BadGatewayException.class, error);
        assertEquals(List.of("The federated catalog query failed with HTTP 500"), error.getMessages());
    }

    @Test
    void retrieveCatalog_whenTheUrlCannotBeResolved_isBadGateway() {
        AuthorityCatalogFilterDidResolver failingResolver = mock();
        when(failingResolver.fetchCatalogFilterUrl()).thenReturn(Result.failure("no FederatedCatalogService"));
        HttpClient unusedClient = mock();
        var service = new FederatedCatalogService(policyEngine, monitor, failingResolver, transformerRegistry, jsonLd, unusedClient);

        var exception = assertThrows(BadGatewayException.class, () -> service.retrieveCatalog(null));

        assertTrue(exception.getMessage().contains("no FederatedCatalogService"), exception.getMessage());
        verifyNoInteractions(unusedClient);
    }

    @Test
    void retrieveCatalog_whenTheFederatedCatalogCannotBeReached_isBadGateway() throws IOException, InterruptedException {
        HttpClient failingClient = mock();
        when(failingClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenThrow(new IOException("Connection refused"));
        var service = new FederatedCatalogService(policyEngine, monitor, didResolverRegistry, transformerRegistry, jsonLd, failingClient);

        var exception = assertThrows(BadGatewayException.class, () -> service.retrieveCatalog(null));

        assertTrue(exception.getMessage().startsWith("Could not reach the federated catalog http://example.com/catalog"), exception.getMessage());
    }

    @Test
    void retrieveCatalog_whenTheFederatedCatalogRepliesWithAnError_throwsTheMappedException() throws IOException, InterruptedException {
        HttpClient errorClient = mock();
        HttpResponse<String> errorResponse = mock();
        when(errorResponse.statusCode()).thenReturn(400);
        when(errorResponse.body()).thenReturn("[{\"message\":\"Cannot sort by 'x': field does not exist in Dataset\",\"type\":\"InvalidRequest\"}]");
        when(errorClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(errorResponse);
        var service = new FederatedCatalogService(policyEngine, monitor, didResolverRegistry, transformerRegistry, jsonLd, errorClient);

        var exception = assertThrows(InvalidRequestException.class, () -> service.retrieveCatalog(null));

        assertEquals(List.of("Cannot sort by 'x': field does not exist in Dataset"), exception.getMessages());
    }

    private static String readBody(HttpRequest request) {
        var body = new StringBuilder();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer item) {
                body.append(StandardCharsets.UTF_8.decode(item));
            }

            @Override
            public void onError(Throwable throwable) {
                throw new IllegalStateException(throwable);
            }

            @Override
            public void onComplete() {
                // nothing to do
            }
        });
        return body.toString();
    }

    private static VerifiableCredential createVc(String type, Map<String, Object> claims) {
        return VerifiableCredential.Builder.newInstance()
                .type(type)
                .issuer(new Issuer(ISSUER))
                .issuanceDate(Instant.now())
                .credentialSubject(CredentialSubject.Builder.newInstance().claims(claims).id(SUBJECT).build())
                .build();
    }

    private static String loadCatalogFromFile(String resourcePath) throws IOException {
        String catalogReply;
        try (var is = FederatedCatalogFilterServiceTest.class.getResourceAsStream("/catalogReply.txt")) {
            catalogReply = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
        return catalogReply;
    }
}
