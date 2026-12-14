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

import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonBuilderFactory;
import jakarta.json.JsonObject;
import org.eclipse.edc.dse.common.query.DseQuerySpec;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.transform.spi.TransformerContext;
import org.eclipse.edc.transform.transformer.edc.from.JsonObjectFromQuerySpecTransformer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

import static org.eclipse.edc.dse.common.query.DseQuerySpec.DSE_QUERY_SPEC_QUERIES;
import static org.eclipse.edc.dse.common.query.DseQuerySpec.DSE_QUERY_SPEC_VERSIONS_FILTER_EXPRESSION;

/**
 * {@code QuerySpec -> JsonObject} transformer that also writes the {@link DseQuerySpec} fields. Registered in place of
 * the upstream one, after it (e.g. in {@code prepare()}), so a {@link DseQuerySpec} does not lose its DSE fields.
 */
public class JsonObjectFromQuerySpecDseTransformer extends JsonObjectFromQuerySpecTransformer {

    private final JsonBuilderFactory jsonFactory;

    public JsonObjectFromQuerySpecDseTransformer(JsonBuilderFactory jsonFactory) {
        super(jsonFactory);
        this.jsonFactory = jsonFactory;
    }

    @Override
    public @Nullable JsonObject transform(@NotNull QuerySpec querySpec, @NotNull TransformerContext context) {
        var base = super.transform(querySpec, context);
        if (base == null || !(querySpec instanceof DseQuerySpec dseQuerySpec)) {
            return base;
        }

        var builder = jsonFactory.createObjectBuilder(base);
        if (!dseQuerySpec.getQueries().isEmpty()) {
            var queries = transformAll(dseQuerySpec.getQueries(), context);
            if (queries == null) {
                return null;
            }
            builder.add(DSE_QUERY_SPEC_QUERIES, queries);
        }
        if (!dseQuerySpec.getVersionsFilterExpression().isEmpty()) {
            var versionsFilterExpression = transformAll(dseQuerySpec.getVersionsFilterExpression(), context);
            if (versionsFilterExpression == null) {
                return null;
            }
            builder.add(DSE_QUERY_SPEC_VERSIONS_FILTER_EXPRESSION, versionsFilterExpression);
        }
        return builder.build();
    }

    private @Nullable JsonArrayBuilder transformAll(List<?> items, TransformerContext context) {
        var array = jsonFactory.createArrayBuilder();
        for (var item : items) {
            var json = context.transform(item, JsonObject.class);
            if (json == null) {
                return null;
            }
            array.add(json);
        }
        return array;
    }
}
