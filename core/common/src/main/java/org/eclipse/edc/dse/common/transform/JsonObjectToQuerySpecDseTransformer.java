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

import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import org.eclipse.edc.dse.common.query.DseQuerySpec;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.transform.spi.TransformerContext;
import org.eclipse.edc.transform.transformer.edc.to.JsonObjectToQuerySpecTransformer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

import static org.eclipse.edc.dse.common.query.DseQuerySpec.DSE_QUERY_SPEC_QUERIES;
import static org.eclipse.edc.dse.common.query.DseQuerySpec.DSE_QUERY_SPEC_VERSIONS_FILTER_EXPRESSION;
import static org.eclipse.edc.jsonld.spi.JsonLdKeywords.LIST;
import static org.eclipse.edc.jsonld.spi.JsonLdKeywords.VALUE;
import static org.eclipse.edc.spi.query.Criterion.CRITERION_OPERAND_LEFT;
import static org.eclipse.edc.spi.query.Criterion.CRITERION_OPERATOR;
import static org.eclipse.edc.spi.query.QuerySpec.EDC_QUERY_SPEC_FILTER_EXPRESSION;

/**
 * {@code JsonObject -> QuerySpec} transformer that returns a {@link DseQuerySpec}. Registered in place of the upstream
 * one where an endpoint reads a {@link QuerySpec} (e.g. the federated catalog {@code POST /v4/catalogs/request}), so the
 * DSE fields reach the query resolver instead of being dropped. The standard fields, and those of each {@code queries}
 * entry, are read by the upstream transformer through {@code super}, not the registry, where this one replaces it.
 */
public class JsonObjectToQuerySpecDseTransformer extends JsonObjectToQuerySpecTransformer {

    @Override
    public @Nullable DseQuerySpec transform(@NotNull JsonObject input, @NotNull TransformerContext context) {
        var base = super.transform(input, context);
        if (base == null) {
            return null;
        }

        var builder = DseQuerySpec.Builder.from(base);
        var queries = input.get(DSE_QUERY_SPEC_QUERIES);
        if (queries != null) {
            var subQueries = new ArrayList<QuerySpec>();
            for (var query : asList(queries)) {
                // scalars and lists are expanded to value and list objects, which the upstream transformer would read as a match-all query
                if (!(query instanceof JsonObject queryObject) || queryObject.containsKey(VALUE) || queryObject.containsKey(LIST)) {
                    context.reportProblem("Each entry of 'queries' must be a QuerySpec object");
                    return null;
                }
                if (!hasValidCriteria(queryObject.get(EDC_QUERY_SPEC_FILTER_EXPRESSION), "queries", context)) {
                    return null;
                }
                var subQuery = super.transform(queryObject, context);
                if (subQuery == null) {
                    return null;
                }
                subQueries.add(subQuery);
            }
            builder.queries(subQueries);
        }
        var versionsFilterExpression = input.get(DSE_QUERY_SPEC_VERSIONS_FILTER_EXPRESSION);
        if (versionsFilterExpression != null) {
            if (!hasValidCriteria(versionsFilterExpression, "versionsFilterExpression", context)) {
                return null;
            }
            builder.versionsFilterExpression(transformArray(versionsFilterExpression, Criterion.class, context));
        }
        return builder.build();
    }

    // these criteria are not covered by the management API schema, which only validates the top-level filterExpression
    private static boolean hasValidCriteria(@Nullable JsonValue criteria, String field, TransformerContext context) {
        if (criteria == null) {
            return true;
        }
        for (var criterion : asList(criteria)) {
            if (!(criterion instanceof JsonObject object) || !object.containsKey(CRITERION_OPERAND_LEFT) || !object.containsKey(CRITERION_OPERATOR)) {
                context.reportProblem("Each criterion of '%s' must have an operandLeft and an operator".formatted(field));
                return false;
            }
        }
        return true;
    }

    private static List<JsonValue> asList(JsonValue value) {
        return value instanceof JsonArray array ? array : List.of(value);
    }
}
