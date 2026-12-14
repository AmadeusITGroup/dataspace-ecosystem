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

package org.eclipse.edc.dse.common.query;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.edc.json.JacksonTypeManager;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.query.SortOrder;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DseQuerySpecTest {

    private final ObjectMapper mapper = new JacksonTypeManager().getMapper();

    @Test
    void builder_shouldHoldStandardFieldsAndSubQueries() {
        var subQuery = QuerySpec.Builder.newInstance().filter(new Criterion("state", "=", "published")).build();

        var spec = DseQuerySpec.Builder.newInstance()
                .offset(5)
                .limit(10)
                .sortField("id")
                .sortOrder(SortOrder.DESC)
                .filter(new Criterion("type", "=", "EVENT"))
                .query(subQuery)
                .versionsFilter(new Criterion("state", "=", "published"))
                .build();

        assertThat(spec.getOffset()).isEqualTo(5);
        assertThat(spec.getLimit()).isEqualTo(10);
        assertThat(spec.getRange().getTo()).isEqualTo(15);
        assertThat(spec.getSortField()).isEqualTo("id");
        assertThat(spec.getSortOrder()).isEqualTo(SortOrder.DESC);
        assertThat(spec.getFilterExpression()).containsExactly(new Criterion("type", "=", "EVENT"));
        assertThat(spec.getQueries()).containsExactly(subQuery);
        assertThat(spec.getVersionsFilterExpression()).containsExactly(new Criterion("state", "=", "published"));
    }

    @Test
    void builder_shouldValidateLimit() {
        assertThatThrownBy(() -> DseQuerySpec.Builder.newInstance().limit(0).build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void from_shouldCopyAllFields() {
        var source = DseQuerySpec.Builder.newInstance()
                .offset(1)
                .limit(2)
                .sortField("id")
                .filter(new Criterion("type", "=", "EVENT"))
                .query(QuerySpec.none())
                .versionsFilter(new Criterion("state", "=", "published"))
                .build();

        assertThat(DseQuerySpec.Builder.from(source).build()).isEqualTo(source);
    }

    @Test
    void jackson_shouldRoundTrip() throws Exception {
        var spec = DseQuerySpec.Builder.newInstance()
                .limit(20)
                .filter(new Criterion("type", "=", "EVENT"))
                .query(QuerySpec.Builder.newInstance().filter(new Criterion("theme", "=", "Order")).build())
                .query(QuerySpec.Builder.newInstance().filter(new Criterion("state", "in", List.of("published"))).build())
                .versionsFilter(new Criterion("state", "in", List.of("PUBLISHED", "DEPRECATED")))
                .build();

        // the control-plane serializes with a plain ObjectMapper, the filter deserializes with the EDC one
        var json = new ObjectMapper().writeValueAsString(spec);
        var deserialized = mapper.readValue(json, DseQuerySpec.class);

        assertThat(deserialized).isEqualTo(spec);
    }

    @Test
    void jackson_shouldReadManagementApiBody() throws Exception {
        var body = """
                {
                  "@context": { "@vocab": "https://w3id.org/edc/v0.0.1/ns/" },
                  "@type": "QuerySpec",
                  "limit": 50,
                  "queries": [
                    { "filterExpression": [{ "operandLeft": "properties.theme", "operator": "=", "operandRight": "Order" }] },
                    { "filterExpression": [{ "operandLeft": "properties.state", "operator": "=", "operandRight": "published" }] }
                  ],
                  "versionsFilterExpression": [{ "operandLeft": "properties.state", "operator": "in", "operandRight": ["PUBLISHED", "DEPRECATED"] }]
                }
                """;

        var spec = mapper.readValue(body, DseQuerySpec.class);

        assertThat(spec.getLimit()).isEqualTo(50);
        assertThat(spec.getFilterExpression()).isEmpty();
        assertThat(spec.getQueries()).hasSize(2);
        assertThat(spec.getQueries().get(1).getFilterExpression())
                .containsExactly(new Criterion("properties.state", "=", "published"));
        assertThat(spec.getVersionsFilterExpression())
                .containsExactly(new Criterion("properties.state", "in", List.of("PUBLISHED", "DEPRECATED")));
    }

    @Test
    void jackson_shouldReadPlainQuerySpecBody() throws Exception {
        var body = """
                { "offset": 3, "limit": 7, "filterExpression": [{ "operandLeft": "id", "operator": "=", "operandRight": "a" }] }
                """;

        var spec = mapper.readValue(body, DseQuerySpec.class);

        assertThat(spec.getOffset()).isEqualTo(3);
        assertThat(spec.getLimit()).isEqualTo(7);
        assertThat(spec.getQueries()).isEmpty();
    }
}
