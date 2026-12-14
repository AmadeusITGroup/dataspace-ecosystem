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

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import org.eclipse.edc.spi.message.Range;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.query.SortOrder;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.eclipse.edc.spi.constants.CoreConstants.EDC_NAMESPACE;

/**
 * A {@link QuerySpec} for catalogs of parent datasets and their versions.
 *
 * <p>Offset, limit and sort apply to parents. A parent matches when it satisfies every criterion of
 * {@link #getFilterExpression()} (AND), every criterion of at least one of {@link #getQueries()} when not empty (OR),
 * and, when {@link #getVersionsFilterExpression()} is not empty, has at least one version satisfying all of its
 * criteria. Offset, limit and sort of the sub-queries are ignored.</p>
 *
 * <p>The standard fields are held in a delegate because {@link QuerySpec} exposes no setters to subclasses.
 * Note that {@link #toBuilder()} returns a plain {@link QuerySpec.Builder}, which drops the DSE-specific fields.</p>
 */
@JsonDeserialize(builder = DseQuerySpec.Builder.class)
public class DseQuerySpec extends QuerySpec {

    public static final String DSE_QUERY_SPEC_QUERIES = EDC_NAMESPACE + "queries";
    public static final String DSE_QUERY_SPEC_VERSIONS_FILTER_EXPRESSION = EDC_NAMESPACE + "versionsFilterExpression";

    private QuerySpec base = QuerySpec.none();
    private final List<QuerySpec> queries = new ArrayList<>();
    private final List<Criterion> versionsFilterExpression = new ArrayList<>();

    private DseQuerySpec() {
    }

    public List<QuerySpec> getQueries() {
        return queries;
    }

    public List<Criterion> getVersionsFilterExpression() {
        return versionsFilterExpression;
    }

    @Override
    public String getSortField() {
        return base.getSortField();
    }

    @Override
    public int getOffset() {
        return base.getOffset();
    }

    @Override
    public int getLimit() {
        return base.getLimit();
    }

    @JsonIgnore
    @Override
    public Range getRange() {
        return base.getRange();
    }

    @Override
    public List<Criterion> getFilterExpression() {
        return base.getFilterExpression();
    }

    @Override
    public SortOrder getSortOrder() {
        return base.getSortOrder();
    }

    @Override
    public QuerySpec.Builder toBuilder() {
        return base.toBuilder();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        var that = (DseQuerySpec) o;
        return base.equals(that.base) && queries.equals(that.queries) && versionsFilterExpression.equals(that.versionsFilterExpression);
    }

    @Override
    public int hashCode() {
        return Objects.hash(base, queries, versionsFilterExpression);
    }

    @Override
    public String toString() {
        return "DseQuerySpec{" +
                "base=" + base +
                ", queries=" + queries +
                ", versionsFilterExpression=" + versionsFilterExpression +
                '}';
    }

    @JsonPOJOBuilder(withPrefix = "")
    public static final class Builder {
        private final QuerySpec.Builder baseBuilder = QuerySpec.Builder.newInstance();
        private final List<QuerySpec> queries = new ArrayList<>();
        private final List<Criterion> versionsFilterExpression = new ArrayList<>();

        private Builder() {
        }

        @JsonCreator
        public static Builder newInstance() {
            return new Builder();
        }

        /**
         * Copies the standard fields, and the DSE-specific ones when {@code spec} is a {@link DseQuerySpec}.
         */
        public static Builder from(QuerySpec spec) {
            var builder = newInstance()
                    .offset(spec.getOffset())
                    .limit(spec.getLimit())
                    .filterExpression(spec.getFilterExpression())
                    .sortOrder(spec.getSortOrder())
                    .sortField(spec.getSortField());
            if (spec instanceof DseQuerySpec dseSpec) {
                builder.queries(dseSpec.getQueries())
                        .versionsFilterExpression(dseSpec.getVersionsFilterExpression());
            }
            return builder;
        }

        public Builder offset(Integer offset) {
            baseBuilder.offset(offset);
            return this;
        }

        public Builder limit(Integer limit) {
            baseBuilder.limit(limit);
            return this;
        }

        public Builder sortOrder(SortOrder sortOrder) {
            if (sortOrder != null) {
                baseBuilder.sortOrder(sortOrder);
            }
            return this;
        }

        public Builder sortField(String sortField) {
            baseBuilder.sortField(sortField);
            return this;
        }

        public Builder filterExpression(List<Criterion> criteria) {
            baseBuilder.filter(criteria);
            return this;
        }

        public Builder filter(Criterion criterion) {
            baseBuilder.filter(criterion);
            return this;
        }

        public Builder queries(List<QuerySpec> queries) {
            if (queries != null) {
                this.queries.addAll(queries);
            }
            return this;
        }

        public Builder query(QuerySpec query) {
            queries.add(query);
            return this;
        }

        public Builder versionsFilterExpression(List<Criterion> criteria) {
            if (criteria != null) {
                versionsFilterExpression.addAll(criteria);
            }
            return this;
        }

        public Builder versionsFilter(Criterion criterion) {
            versionsFilterExpression.add(criterion);
            return this;
        }

        public DseQuerySpec build() {
            var spec = new DseQuerySpec();
            spec.base = baseBuilder.build();
            spec.queries.addAll(queries);
            spec.versionsFilterExpression.addAll(versionsFilterExpression);
            return spec;
        }
    }
}
