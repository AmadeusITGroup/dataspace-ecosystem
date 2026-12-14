/*
 *  Copyright (c) 2026 Amadeus IT Group
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Amadeus IT Group - initial API and implementation
 *
 */

package org.eclipse.edc.dse.common.transform;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import org.eclipse.edc.dse.common.query.DseQuerySpec;
import org.eclipse.edc.json.JacksonTypeManager;
import org.eclipse.edc.jsonld.TitaniumJsonLd;
import org.eclipse.edc.jsonld.util.JacksonJsonLd;
import org.eclipse.edc.query.CriterionOperatorRegistryImpl;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.query.SortOrder;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.transform.TypeTransformerRegistryImpl;
import org.eclipse.edc.transform.spi.TypeTransformerRegistry;
import org.eclipse.edc.transform.transformer.edc.from.JsonObjectFromCriterionTransformer;
import org.eclipse.edc.transform.transformer.edc.from.JsonObjectFromQuerySpecTransformer;
import org.eclipse.edc.transform.transformer.edc.to.JsonObjectToCriterionTransformer;
import org.eclipse.edc.transform.transformer.edc.to.JsonObjectToQuerySpecTransformer;
import org.eclipse.edc.transform.transformer.edc.to.JsonValueToGenericTypeTransformer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.dse.common.query.DseQuerySpec.DSE_QUERY_SPEC_QUERIES;
import static org.eclipse.edc.dse.common.query.DseQuerySpec.DSE_QUERY_SPEC_VERSIONS_FILTER_EXPRESSION;
import static org.eclipse.edc.spi.constants.CoreConstants.EDC_NAMESPACE;
import static org.eclipse.edc.spi.query.QuerySpec.EDC_QUERY_SPEC_LIMIT;
import static org.mockito.Mockito.mock;

class DseQuerySpecTransformerTest {

    private static final String TYPE_CONTEXT = "test";

    private final TypeTransformerRegistryImpl registry = new TypeTransformerRegistryImpl(mock(Monitor.class));
    private final TitaniumJsonLd jsonLd = new TitaniumJsonLd(mock(Monitor.class));
    private final TypeTransformerRegistry dse = registry.forContext("dse");

    @BeforeEach
    void setUp() {
        var factory = Json.createBuilderFactory(Map.of());
        var typeManager = new JacksonTypeManager();
        typeManager.registerContext(TYPE_CONTEXT, JacksonJsonLd.createObjectMapper());
        registry.register(new JsonObjectFromQuerySpecTransformer(factory));
        registry.register(new JsonObjectFromCriterionTransformer(factory, typeManager, TYPE_CONTEXT));
        registry.register(new JsonObjectToQuerySpecTransformer());
        registry.register(new JsonObjectToCriterionTransformer(CriterionOperatorRegistryImpl.ofDefaults()));
        registry.register(new JsonValueToGenericTypeTransformer(typeManager, TYPE_CONTEXT));
        // replaces the upstream QuerySpec writer registered above, as the filter extension does
        registry.register(new JsonObjectFromQuerySpecDseTransformer(factory));
        dse.register(new JsonObjectToQuerySpecDseTransformer());
    }

    @Test
    void shouldRoundTripThroughExpandedJsonLd() {
        var spec = DseQuerySpec.Builder.newInstance()
                .offset(2)
                .limit(20)
                .sortField("id")
                .sortOrder(SortOrder.DESC)
                .filter(new Criterion("properties.type", "=", "EVENT"))
                .query(QuerySpec.Builder.newInstance().filter(new Criterion("properties.theme", "=", "Order")).build())
                .query(QuerySpec.Builder.newInstance()
                        .filter(new Criterion("properties.isVersionOf", "=", "event-order"))
                        .filter(new Criterion("properties.state", "=", "published"))
                        .build())
                .versionsFilter(new Criterion("properties.state", "=", "published"))
                .versionsFilter(new Criterion("properties.channel", "=", "api"))
                .build();

        var serialized = registry.transform(spec, JsonObject.class);
        assertThat(serialized.succeeded()).as(serialized::getFailureDetail).isTrue();
        var expanded = jsonLd.expand(serialized.getContent()).getContent();
        var result = toDse(expanded);

        assertThat(result.succeeded()).isTrue();
        assertThat(result.getContent()).isEqualTo(spec);
    }

    @Test
    void shouldRoundTripInOperatorAsList_onParentsSubQueriesAndVersions() {
        var statuses = List.of("PUBLISHED", "DEPRECATED");
        var spec = DseQuerySpec.Builder.newInstance()
                .filter(new Criterion("properties.status", "in", statuses))
                .query(QuerySpec.Builder.newInstance().filter(new Criterion("properties.status", "in", statuses)).build())
                .versionsFilter(new Criterion("properties.status", "in", statuses))
                // a single value must still be read back as a list, otherwise the IN predicate rejects it
                .versionsFilter(new Criterion("properties.channel", "in", List.of("api")))
                .build();

        var serialized = registry.transform(spec, JsonObject.class);
        assertThat(serialized.succeeded()).as(serialized::getFailureDetail).isTrue();
        var expanded = jsonLd.expand(serialized.getContent()).getContent();
        var result = toDse(expanded);

        assertThat(result.succeeded()).as(result::getFailureDetail).isTrue();
        assertThat(result.getContent()).isEqualTo(spec);
        assertThat(result.getContent().getVersionsFilterExpression().get(1).getOperandRight()).isEqualTo(List.of("api"));
    }

    @Test
    void from_shouldBeSelectedForDseQuerySpec_andWriteSubQueries() {
        var spec = DseQuerySpec.Builder.newInstance().query(QuerySpec.none()).build();

        var json = registry.transform(spec, JsonObject.class).getContent();

        assertThat(json.getJsonArray(DSE_QUERY_SPEC_QUERIES)).hasSize(1);
    }

    @Test
    void from_shouldOmitDseFields_whenEmpty() {
        var json = registry.transform(DseQuerySpec.Builder.newInstance().limit(5).build(), JsonObject.class).getContent();

        assertThat(json).doesNotContainKey(DSE_QUERY_SPEC_QUERIES);
        assertThat(json).doesNotContainKey(DSE_QUERY_SPEC_VERSIONS_FILTER_EXPRESSION);
        assertThat(json.getInt(EDC_QUERY_SPEC_LIMIT)).isEqualTo(5);
    }

    @Test
    void to_shouldReadPlainQuerySpec() {
        var plain = registry.transform(QuerySpec.Builder.newInstance().limit(7).build(), JsonObject.class).getContent();
        var expanded = jsonLd.expand(plain).getContent();

        var result = toDse(expanded).getContent();

        assertThat(result.getLimit()).isEqualTo(7);
        assertThat(result.getQueries()).isEmpty();
    }

    @Test
    void to_shouldFail_whenQueriesEntryIsNotAnObject() {
        var result = toDse(expand("""
                { "@type": "QuerySpec", "queries": [ 42 ] }
                """));

        assertThat(result.failed()).isTrue();
        assertThat(result.getFailureDetail()).contains("'queries'");
    }

    @Test
    void to_shouldFail_whenQueriesEntryIsListObject() {
        var result = toDse(expand("""
                { "@type": "QuerySpec", "queries": [ { "@list": [ 42 ] } ] }
                """));

        assertThat(result.failed()).isTrue();
        assertThat(result.getFailureDetail()).contains("'queries'");
    }

    @Test
    void to_shouldFail_whenSubQueryCriterionHasNoOperator() {
        var result = toDse(expand("""
                { "@type": "QuerySpec", "queries": [ { "@type": "QuerySpec",
                  "filterExpression": [ { "@type": "Criterion", "operandLeft": "properties.status", "operandRight": "PUBLISHED" } ] } ] }
                """));

        assertThat(result.failed()).isTrue();
        assertThat(result.getFailureDetail()).contains("'queries'");
    }

    @Test
    void to_shouldFail_whenVersionsCriterionHasNoOperator() {
        var result = toDse(expand("""
                { "@type": "QuerySpec",
                  "versionsFilterExpression": [ { "@type": "Criterion", "operandLeft": "properties.status", "operandRight": "PUBLISHED" } ] }
                """));

        assertThat(result.failed()).isTrue();
        assertThat(result.getFailureDetail()).contains("'versionsFilterExpression'");
    }

    private JsonObject expand(String body) {
        var compacted = Json.createObjectBuilder(Json.createReader(new StringReader(body)).readObject())
                .add("@context", Json.createObjectBuilder().add("@vocab", EDC_NAMESPACE))
                .build();
        return jsonLd.expand(compacted).getContent();
    }

    private Result<DseQuerySpec> toDse(JsonObject expanded) {
        return dse.transform(expanded, QuerySpec.class).map(DseQuerySpec.class::cast);
    }

    @Test
    void querySpecOverride_inChildContext_returnsDseQuerySpec_andLeavesTheParentUnchanged() {
        var spec = DseQuerySpec.Builder.newInstance()
                .filter(new Criterion("properties.type", "=", "EVENT"))
                .query(QuerySpec.Builder.newInstance().filter(new Criterion("properties.theme", "=", "Order")).build())
                .versionsFilter(new Criterion("properties.status", "in", List.of("PUBLISHED", "DEPRECATED")))
                .build();
        var expanded = jsonLd.expand(registry.transform(spec, JsonObject.class).getContent()).getContent();

        var fromChild = dse.transform(expanded, QuerySpec.class);
        var fromParent = registry.transform(expanded, QuerySpec.class);

        assertThat(fromChild.succeeded()).as(fromChild::getFailureDetail).isTrue();
        assertThat(fromChild.getContent()).isEqualTo(spec);
        // sub-queries stay plain QuerySpecs: the override must not call itself through the registry
        assertThat(((DseQuerySpec) fromChild.getContent()).getQueries()).allSatisfy(q -> assertThat(q).isExactlyInstanceOf(QuerySpec.class));
        assertThat(fromParent.getContent()).isExactlyInstanceOf(QuerySpec.class);
    }
}
