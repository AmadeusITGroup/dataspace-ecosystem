package org.eclipse.edc.util;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonException;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.eclipse.dse.iam.policy.CatalogDiscoveryPolicyContext;
import org.eclipse.edc.connector.controlplane.catalog.spi.Catalog;
import org.eclipse.edc.connector.controlplane.catalog.spi.Dataset;
import org.eclipse.edc.dse.common.catalog.DatasetCriteria;
import org.eclipse.edc.dse.common.catalog.DatasetVersions;
import org.eclipse.edc.dse.common.query.DseQuerySpec;
import org.eclipse.edc.jsonld.spi.JsonLd;
import org.eclipse.edc.jsonld.spi.JsonLdKeywords;
import org.eclipse.edc.participant.spi.ParticipantAgent;
import org.eclipse.edc.policy.engine.spi.PolicyEngine;
import org.eclipse.edc.policy.model.Policy;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.iam.ClaimToken;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.CriterionOperatorRegistry;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.transform.spi.TypeTransformerRegistry;
import org.eclipse.edc.web.spi.exception.AuthenticationFailedException;
import org.eclipse.edc.web.spi.exception.BadGatewayException;
import org.eclipse.edc.web.spi.exception.EdcApiException;
import org.eclipse.edc.web.spi.exception.InvalidRequestException;
import org.eclipse.edc.web.spi.exception.NotAuthorizedException;
import org.eclipse.edc.web.spi.exception.ObjectConflictException;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

import static org.eclipse.edc.FilterConstants.VC_CLAIMS;
import static org.eclipse.edc.VcCatalogFilterExtension.CATALOG_FILTER_SCOPE;
import static org.eclipse.edc.jsonld.spi.JsonLdKeywords.ID;
import static org.eclipse.edc.jsonld.spi.Namespaces.DCAT_SCHEMA;


public class FederatedCatalogService {

    /**
     * The keys a compacted catalog may hold its datasets under: management v4 ({@code dcat:} prefix), DSP 2025-1 term,
     * full IRI.
     */
    private static final List<String> DATASET_KEYS = List.of("dcat:dataset", "dataset", DCAT_SCHEMA + "dataset");

    /**
     * The keys a compacted catalog may hold nested catalogs under; the DSP transformer reads them as datasets.
     */
    private static final List<String> CATALOG_KEYS = List.of("dcat:catalog", "catalog", DCAT_SCHEMA + "catalog");

    private final HttpClient httpClient;
    private final PolicyEngine policyEngine;
    private final Monitor monitor;
    private final AuthorityCatalogFilterDidResolver didResolver;
    private final TypeTransformerRegistry transformerRegistry;
    private final JsonLd jsonLd;
    private final CriterionOperatorRegistry criterionOperatorRegistry = DatasetCriteria.criterionOperatorRegistry();

    public FederatedCatalogService(PolicyEngine policyEngine, Monitor monitor, AuthorityCatalogFilterDidResolver didResolver, TypeTransformerRegistry transformerRegistry, JsonLd jsonLd, HttpClient httpClient) {
        this.policyEngine = policyEngine;
        this.httpClient = httpClient;
        this.monitor = monitor;
        this.didResolver = didResolver;
        this.transformerRegistry = transformerRegistry;
        this.jsonLd = jsonLd;
    }

    /**
     * Queries the federated catalog and removes the datasets the participant may not see. The reply is the federated
     * catalog's own JSON (management v4 compaction), unchanged apart from the removed datasets.
     */
    public JsonArray fetchAndFilterCatalog(ClaimToken participantVcs, String participantDid, QuerySpec query) throws Exception {
        CatalogDiscoveryPolicyContext policyContext = createContext(participantVcs, participantDid);
        JsonArray catalogs = retrieveCatalog(query);
        if (catalogs.isEmpty()) {
            monitor.warning("No catalogs retrieved from the remote source");
            return catalogs;
        }
        return filterCatalog(catalogs, policyContext, participantDid, query);
    }

    /**
     * Removes from each catalog the datasets whose policies the participant does not satisfy. Each catalog is read into
     * a {@link Catalog} only to evaluate those policies; the returned JSON is the input JSON keeping only the entries
     * that were evaluated and passed (allow-list). The participant's own catalog is returned unchanged; a catalog that
     * cannot be read is dropped.
     * <p>
     * A parent that is not visible is removed with all its versions, a version that is not visible is removed alone.
     * When the query has a {@code versionsFilterExpression}, a parent is also removed with its versions when none of its
     * visible versions match it, since the federated catalog matched it against every version.
     */
    protected JsonArray filterCatalog(JsonArray catalogs, CatalogDiscoveryPolicyContext policyContext, String participantDid,
                                      @Nullable QuerySpec query) {
        var versionsFilter = versionsFilter(query);
        var filteredCatalogs = Json.createArrayBuilder();
        for (var catalogJson : catalogs) {
            if (!(catalogJson instanceof JsonObject catalogObject)) {
                monitor.warning("Skipping non-object entry in catalog array");
                continue;
            }
            var catalog = toCatalog(catalogObject);
            if (catalog == null) {
                continue;
            }
            if (Objects.equals(catalog.getParticipantId(), participantDid)) {
                filteredCatalogs.add(catalogObject);
                continue;
            }
            filteredCatalogs.add(keepVisibleEntries(catalogObject, catalog, policyContext, versionsFilter, null));
        }
        return filteredCatalogs.build();
    }

    private @Nullable Catalog toCatalog(JsonObject catalogObject) {
        var expanded = jsonLd.expand(catalogObject);
        if (expanded.failed()) {
            monitor.warning("Issues with JSON expansion");
            return null;
        }
        var result = transformerRegistry.transform(expanded.getContent(), Catalog.class);
        if (result.failed()) {
            monitor.warning("Failed to transform catalog entry: " + String.join("; ", result.getFailureMessages()));
            return null;
        }
        return result.getContent();
    }

    /**
     * A copy of the compacted catalog that keeps, under its dataset and nested catalog keys, only the entries proven
     * visible: a {@link JsonObject} whose expanded {@code @id} is the id of a dataset that was evaluated and passed.
     * Everything else (denied, never evaluated, not an object, no id, id that cannot be expanded) is dropped, so a
     * mismatch hides an entry instead of showing it. Compacted ids ({@code edc:x}) are expanded in the context of the
     * catalog before the comparison. Nested catalogs that stay are filtered the same way; one the transformer rejects
     * is dropped. Every other key is kept as is.
     *
     * @param versionsFilter   the versions filter of the query, applied to the parents of this catalog only
     * @param inheritedContext the {@code @context} of the enclosing catalog, for nested catalogs without their own
     */
    private JsonObject keepVisibleEntries(JsonObject catalogObject, Catalog catalog, CatalogDiscoveryPolicyContext policyContext,
                                          @Nullable Predicate<Dataset> versionsFilter, @Nullable JsonValue inheritedContext) {
        var context = catalogObject.containsKey(JsonLdKeywords.CONTEXT) ? catalogObject.get(JsonLdKeywords.CONTEXT) : inheritedContext;
        var visibleIds = visibleDatasetIds(catalog, policyContext, versionsFilter);
        var builder = Json.createObjectBuilder(catalogObject);
        var changed = false;
        for (var key : DATASET_KEYS) {
            changed |= filterEntries(catalogObject, builder, key, visibleIds, context, policyContext, false);
        }
        for (var key : CATALOG_KEYS) {
            changed |= filterEntries(catalogObject, builder, key, visibleIds, context, policyContext, true);
        }
        return changed ? builder.build() : catalogObject;
    }

    /**
     * The ids of the datasets of the catalog that passed their policy evaluation, grouped by parent: the versions of a
     * parent that did not pass are not visible, nor is a parent (with its versions) none of whose visible versions match
     * {@code versionsFilter}, nor a version that no parent of the catalog references. An id that is also the id of a
     * denied dataset is not visible.
     */
    private Set<String> visibleDatasetIds(Catalog catalog, CatalogDiscoveryPolicyContext policyContext,
                                          @Nullable Predicate<Dataset> versionsFilter) {
        var passed = new HashSet<String>();
        var denied = new HashSet<String>();
        for (var dataset : catalog.getDatasets()) {
            (evaluateDatasetPolicy(dataset, policyContext) ? passed : denied).add(dataset.getId());
        }
        passed.removeAll(denied);

        var visible = new HashSet<String>();
        for (var group : DatasetVersions.group(catalog.getDatasets())) {
            if (!passed.contains(group.parent().getId())) {
                continue;
            }
            var visibleVersions = group.versions().stream().filter(version -> passed.contains(version.getId())).toList();
            if (versionsFilter != null && visibleVersions.stream().noneMatch(versionsFilter)) {
                continue;
            }
            visible.add(group.parent().getId());
            visibleVersions.forEach(version -> visible.add(version.getId()));
        }
        return visible;
    }

    private @Nullable Predicate<Dataset> versionsFilter(@Nullable QuerySpec query) {
        if (query instanceof DseQuerySpec dseQuery && !dseQuery.getVersionsFilterExpression().isEmpty()) {
            return DatasetCriteria.allOf(criterionOperatorRegistry, dseQuery.getVersionsFilterExpression());
        }
        return null;
    }

    /**
     * Replaces {@code key} in the builder by its visible entries. Returns whether the key was changed. With
     * {@code nestedCatalogs} the entries are catalogs: the ones that stay are filtered recursively.
     */
    private boolean filterEntries(JsonObject catalogObject, JsonObjectBuilder builder, String key, Set<String> visibleIds,
                                  @Nullable JsonValue context, CatalogDiscoveryPolicyContext policyContext,
                                  boolean nestedCatalogs) {
        var value = catalogObject.get(key);
        if (value == null) {
            return false;
        }
        // a single entry is compacted as an object, several as an array; an unchanged value is left as it is
        List<JsonValue> entries = value instanceof JsonArray array ? array : List.of(value);
        var visible = new ArrayList<JsonValue>();
        var modified = false;
        for (var entry : entries) {
            if (!(entry instanceof JsonObject entryObject)) {
                continue;
            }
            var id = expandedId(entryObject, context);
            if (id == null || !visibleIds.contains(id)) {
                continue;
            }
            if (nestedCatalogs) {
                var nested = filterNestedCatalog(entryObject, policyContext, context);
                if (nested == null) {
                    continue;
                }
                modified |= nested != entryObject;
                visible.add(nested);
            } else {
                visible.add(entryObject);
            }
        }
        if (visible.size() == entries.size() && !modified) {
            return false;
        }
        // same form as the EDC compaction of the federated catalog: no entry = no key, one entry = the object, else an array
        switch (visible.size()) {
            case 0 -> builder.remove(key);
            case 1 -> builder.add(key, visible.get(0));
            default -> builder.add(key, Json.createArrayBuilder(visible));
        }
        return true;
    }

    private @Nullable JsonObject filterNestedCatalog(JsonObject nestedObject, CatalogDiscoveryPolicyContext policyContext, @Nullable JsonValue context) {
        var withContext = withContext(nestedObject, context);
        var nested = toCatalog(withContext);
        if (nested == null) {
            return null;
        }
        var filtered = keepVisibleEntries(withContext, nested, policyContext, null, context);
        // do not add the inherited @context to the entry in the reply
        return filtered == withContext ? nestedObject : removeInheritedContext(filtered, nestedObject);
    }

    private static JsonObject removeInheritedContext(JsonObject filtered, JsonObject original) {
        var builder = Json.createObjectBuilder(filtered);
        if (original.containsKey(JsonLdKeywords.CONTEXT)) {
            builder.add(JsonLdKeywords.CONTEXT, original.get(JsonLdKeywords.CONTEXT));
        } else {
            builder.remove(JsonLdKeywords.CONTEXT);
        }
        return builder.build();
    }

    private static JsonObject withContext(JsonObject entry, @Nullable JsonValue context) {
        if (context == null || entry.containsKey(JsonLdKeywords.CONTEXT)) {
            return entry;
        }
        return Json.createObjectBuilder(entry).add(JsonLdKeywords.CONTEXT, context).build();
    }

    /**
     * The expanded {@code @id} of one compacted entry, expanded in the context of its catalog; null if the entry has
     * no id or cannot be expanded.
     */
    private @Nullable String expandedId(JsonObject entry, @Nullable JsonValue context) {
        if (!entry.containsKey(ID)) {
            return null;
        }
        var expanded = jsonLd.expand(withContext(entry, context));
        if (expanded.failed()) {
            monitor.warning("Issues with JSON expansion of a catalog entry, it is not returned");
            return null;
        }
        return expanded.getContent().getString(ID, null);
    }

    private boolean evaluateDatasetPolicy(Dataset dataset, CatalogDiscoveryPolicyContext policyContext) {
        List<Policy> policies = dataset.getOffers().values().stream().toList();

        if (policies.isEmpty()) {
            monitor.debug(String.format("Dataset %s has no policies", dataset.getId()));
            return true;
        }

        for (Policy policy : policies) {
            Result<Void> evaluationResult = policyEngine.evaluate(policy, policyContext);
            if (!evaluationResult.succeeded()) {
                monitor.debug(String.format("Dataset %s failed policy evaluation", dataset.getId()));
                return false;
            }
        }

        monitor.debug(String.format("Dataset %s passed all policy evaluations", dataset.getId()));
        return true;
    }

    /**
     * Builds the policy evaluation context for the requesting participant.
     * <p>
     * Since EDC 0.16.0 {@link ParticipantAgent} requires a non-null identity, so the requesting participant's DID is
     * passed explicitly rather than relying on the two-argument constructor, which derives the identity from the
     * attributes map.
     *
     * @param participantVcs the verified claims of the requesting participant
     * @param participantDid the DID of the requesting participant, used as the agent identity
     * @return the discovery policy context
     */
    protected CatalogDiscoveryPolicyContext createContext(ClaimToken participantVcs, String participantDid) {
        Map<String, Object> claims = new HashMap<>();
        claims.put(VC_CLAIMS, participantVcs.getClaim(VC_CLAIMS));
        ParticipantAgent agent = new ParticipantAgent(participantDid, claims, Collections.emptyMap());
        return new CatalogDiscoveryPolicyContext(agent);
    }

    /**
     * Queries the federated catalog of the authority (management v4 {@code POST /v4/catalogs/request}) and returns its
     * reply as is.
     * <p>
     * Failures are EDC exceptions, written by the EDC exception mappers of the catalog filter API: the federated
     * catalog URL cannot be resolved or the federated catalog cannot be reached: {@link BadGatewayException} (502);
     * the federated catalog replies with an error: see {@link #federatedCatalogError(int, String)}.
     */
    protected JsonArray retrieveCatalog(QuerySpec query) throws InterruptedException {
        String catalogUrl = didResolver.fetchCatalogFilterUrl()
                .orElseThrow(failure -> new BadGatewayException("Could not resolve the federated catalog url: " + failure.getFailureDetail()));

        JsonObject jsonBody = null;
        if (query != null) {
            JsonObject expandedBody = transformerRegistry.transform(query, JsonObject.class)
                    .orElseThrow(failure -> new EdcException("QuerySpec transform failed: " + failure.getFailureDetail()));
            // the federated catalog management v4 API expects the compacted form ("@type": "QuerySpec")
            jsonBody = jsonLd.compact(expandedBody, CATALOG_FILTER_SCOPE)
                    .orElseThrow(failure -> new EdcException("QuerySpec compaction failed: " + failure.getFailureDetail()));
        }

        HttpResponse<String> response = send(catalogUrl, jsonBody);
        if (response.statusCode() != 200) {
            monitor.warning("The federated catalog %s replied HTTP %d: %s".formatted(catalogUrl, response.statusCode(), response.body()));
            throw federatedCatalogError(response.statusCode(), response.body());
        }

        try (JsonReader reader = Json.createReader(new StringReader(response.body()))) {
            return reader.readArray();
        }
    }

    /**
     * Maps an error reply of the federated catalog to the upstream EDC exception that the EDC exception mapper turns
     * into the same HTTP status, keeping the federated catalog messages: the {@code message} fields of its EDC error body
     * ({@code [{"message": ..., "type": ...}]}). Any other body (e.g. the Jetty error page of a 500, which EDC sends
     * without an entity) is not forwarded; {@link #retrieveCatalog(QuerySpec)} logs it.
     * <p>
     * Only 400, 401, 403 and 409 have an upstream EDC exception that keeps these messages. Any other status (e.g. 404,
     * 500, 503) has no upstream exception that keeps the federated catalog message ({@code ObjectNotFoundException} has a
     * fixed text), so it is reported as {@link BadGatewayException} (502), the EDC exception for a failed call to an
     * external endpoint, with the federated catalog status and messages in its message.
     */
    static EdcApiException federatedCatalogError(int status, @Nullable String body) {
        var messages = edcErrorMessages(body);
        var keptMessages = messages.isEmpty()
                ? List.of("The federated catalog replied HTTP %d".formatted(status))
                : messages;
        return switch (status) {
            case 400 -> new InvalidRequestException(keptMessages);
            case 401 -> new AuthenticationFailedException(String.join(", ", keptMessages));
            case 403 -> new NotAuthorizedException(String.join(", ", keptMessages));
            case 409 -> new ObjectConflictException(keptMessages);
            default -> new BadGatewayException(messages.isEmpty()
                    ? "The federated catalog query failed with HTTP %d".formatted(status)
                    : "The federated catalog query failed with HTTP %d: %s".formatted(status, String.join(", ", messages)));
        };
    }

    private HttpResponse<String> send(String catalogUrl, @Nullable JsonObject body) throws InterruptedException {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(catalogUrl));
            if (body != null) {
                builder.header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
            } else {
                builder.POST(HttpRequest.BodyPublishers.noBody());
            }
            return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException | IllegalArgumentException e) {
            var message = "Could not reach the federated catalog %s: %s".formatted(catalogUrl, e);
            monitor.warning(message, e);
            throw new BadGatewayException(message);
        }
    }

    /**
     * The {@code message} fields of an EDC error body; empty for any other body.
     */
    private static List<String> edcErrorMessages(@Nullable String body) {
        if (body == null || body.isBlank()) {
            return List.of();
        }
        try (JsonReader reader = Json.createReader(new StringReader(body))) {
            if (reader.readValue() instanceof JsonArray errors) {
                return errors.stream()
                        .filter(JsonObject.class::isInstance)
                        .map(error -> error.asJsonObject().get("message"))
                        .filter(JsonString.class::isInstance)
                        .map(message -> ((JsonString) message).getString())
                        .toList();
            }
            return List.of();
        } catch (JsonException e) {
            return List.of();
        }
    }
}