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

package org.eclipse.edc;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.edc.dse.common.query.DseQuerySpec;
import org.eclipse.edc.json.JacksonTypeManager;
import org.eclipse.edc.spi.iam.TokenRepresentation;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FilterRequestTest {

    private final ObjectMapper filterMapper = new JacksonTypeManager().getMapper();

    @Test
    void jackson_shouldKeepTheDseQuerySpecFields_fromTheControlPlaneToTheFilter() throws Exception {
        QuerySpec query = DseQuerySpec.Builder.newInstance()
                .filter(new Criterion("properties.type", "=", "EVENT"))
                .query(QuerySpec.Builder.newInstance().filter(new Criterion("properties.theme", "=", "Order")).build())
                .versionsFilter(new Criterion("properties.status", "in", List.of("PUBLISHED", "DEPRECATED")))
                .build();
        var request = new FilterRequest(TokenRepresentation.Builder.newInstance().token("jwt").build(), "did:web:participant", query);

        // the control plane serializes with a plain ObjectMapper, the filter deserializes with the EDC one
        var json = new ObjectMapper().writeValueAsString(request);
        var deserialized = filterMapper.readValue(json, FilterRequest.class);

        assertThat(deserialized.query()).isEqualTo(query);
        assertThat(deserialized.participantDid()).isEqualTo("did:web:participant");
    }

    @Test
    void jackson_shouldReadAPlainQuerySpec() throws Exception {
        var request = new FilterRequest(TokenRepresentation.Builder.newInstance().token("jwt").build(), "did:web:participant",
                QuerySpec.Builder.newInstance().limit(7).filter(new Criterion("id", "=", "a")).build());

        var deserialized = filterMapper.readValue(new ObjectMapper().writeValueAsString(request), FilterRequest.class);

        assertThat(deserialized.query().getLimit()).isEqualTo(7);
        assertThat(deserialized.query().getFilterExpression()).containsExactly(new Criterion("id", "=", "a"));
    }
}
