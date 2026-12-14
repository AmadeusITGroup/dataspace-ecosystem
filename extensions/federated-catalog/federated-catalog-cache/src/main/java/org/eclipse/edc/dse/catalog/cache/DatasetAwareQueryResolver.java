/*
 *  Copyright (c) 2024 Amadeus IT Group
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

package org.eclipse.edc.dse.catalog.cache;

import org.eclipse.edc.connector.controlplane.catalog.spi.Catalog;
import org.eclipse.edc.connector.controlplane.catalog.spi.Dataset;
import org.eclipse.edc.dse.common.catalog.DatasetCriteria;
import org.eclipse.edc.dse.common.catalog.DatasetVersions;
import org.eclipse.edc.dse.common.catalog.DatasetVersions.DatasetGroup;
import org.eclipse.edc.dse.common.query.DseQuerySpec;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.CriterionOperatorRegistry;
import org.eclipse.edc.spi.query.QueryResolver;
import org.eclipse.edc.spi.query.QuerySpec;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * A {@link QueryResolver} for {@link Catalog} objects that applies filter, sort, and pagination to parent
 * datasets across all catalogs, always returning each parent together with all its versions.
 * Parents and versions are resolved per catalog by {@link DatasetVersions}; datasets without versions are
 * parents without versions.
 *
 * <p>The full {@link QuerySpec} lifecycle is applied in order:
 * <ol>
 *   <li>Filter — a parent is kept when it satisfies every top-level {@link Criterion} and, for a
 *       {@link DseQuerySpec}, at least one of its sub-queries and, if a versions filter is given, has at
 *       least one version satisfying all versions criteria. Catalogs with no matching parent are dropped.</li>
 *   <li>Sort — parents are sorted across all catalogs using {@link DatasetComparator}.</li>
 *   <li>Paginate — {@code offset} and {@code limit} count parents only.</li>
 *   <li>Regroup — each paginated parent, followed by all its versions, is put back into its source catalog.
 *       Catalogs without datasets are always appended, empty.</li>
 * </ol>
 */
public class DatasetAwareQueryResolver implements QueryResolver<Catalog> {

    private final CriterionOperatorRegistry criterionOperatorRegistry;

    public DatasetAwareQueryResolver(CriterionOperatorRegistry criterionOperatorRegistry) {
        this.criterionOperatorRegistry = criterionOperatorRegistry;
    }

    @Override
    public Stream<Catalog> query(Stream<Catalog> stream, QuerySpec spec) {
        var groupPredicate = toGroupPredicate(spec);
        var matchingGroups = new ArrayList<GroupEntry>();
        var emptyCatalogs = new ArrayList<Catalog>();

        stream.forEach(catalog -> {
            if (catalog.getDatasets() == null || catalog.getDatasets().isEmpty()) {
                emptyCatalogs.add(catalog);
                return;
            }
            DatasetVersions.group(catalog.getDatasets()).stream()
                    .filter(groupPredicate)
                    .forEach(group -> matchingGroups.add(new GroupEntry(group, catalog)));
        });

        sortGroups(matchingGroups, spec);
        var paginatedGroups = matchingGroups.stream()
                .skip(spec.getOffset())
                .limit(spec.getLimit())
                .toList();

        return regroup(paginatedGroups, emptyCatalogs);
    }

    private void sortGroups(List<GroupEntry> groups, QuerySpec spec) {
        var sortField = spec.getSortField();
        if (sortField != null) {
            var comparator = new DatasetComparator(DatasetFieldPaths.toDatasetPath(sortField), spec.getSortOrder());
            groups.sort((g1, g2) -> comparator.compare(g1.group().parent(), g2.group().parent()));
        }
    }

    private Stream<Catalog> regroup(List<GroupEntry> paginatedGroups, List<Catalog> emptyCatalogs) {
        var datasetsByCatalogId = new LinkedHashMap<String, List<Dataset>>();
        var sourceCatalogById = new LinkedHashMap<String, Catalog>();
        for (var entry : paginatedGroups) {
            var key = entry.catalog().getId();
            var datasets = datasetsByCatalogId.computeIfAbsent(key, k -> new ArrayList<>());
            entry.group().datasets().forEach(datasets::add);
            sourceCatalogById.putIfAbsent(key, entry.catalog());
        }

        var regrouped = sourceCatalogById.entrySet().stream()
                .map(e -> copyWithDatasets(e.getValue(), datasetsByCatalogId.get(e.getKey())));
        var empty = emptyCatalogs.stream()
                .map(c -> copyWithDatasets(c, List.of()));

        return Stream.concat(regrouped, empty);
    }

    /**
     * Builds the group predicate for {@code spec}: the parent satisfies all top-level criteria (AND) and, for a
     * {@link DseQuerySpec}, all criteria of at least one sub-query (OR), and at least one version satisfies all
     * versions criteria.
     */
    private Predicate<DatasetGroup> toGroupPredicate(QuerySpec spec) {
        var parentPredicate = allOf(spec.getFilterExpression());
        Predicate<Dataset> versionPredicate = null;
        if (spec instanceof DseQuerySpec dseSpec) {
            if (!dseSpec.getQueries().isEmpty()) {
                var anySubQuery = dseSpec.getQueries().stream()
                        .map(subQuery -> allOf(subQuery.getFilterExpression()))
                        .reduce(x -> false, Predicate::or);
                parentPredicate = parentPredicate.and(anySubQuery);
            }
            if (!dseSpec.getVersionsFilterExpression().isEmpty()) {
                versionPredicate = allOf(dseSpec.getVersionsFilterExpression());
            }
        }

        var matchesParent = parentPredicate;
        if (versionPredicate == null) {
            return group -> matchesParent.test(group.parent());
        }
        var matchesVersion = versionPredicate;
        return group -> matchesParent.test(group.parent()) && group.versions().stream().anyMatch(matchesVersion);
    }

    private Predicate<Dataset> allOf(List<Criterion> criteria) {
        return DatasetCriteria.allOf(criterionOperatorRegistry, criteria);
    }

    /** Copies every {@link Catalog} field, including those inherited from {@link Dataset}, replacing the datasets. */
    private static Catalog copyWithDatasets(Catalog catalog, List<Dataset> datasets) {
        return Catalog.Builder.newInstance()
                .id(catalog.getId())
                .participantId(catalog.getParticipantId())
                .datasets(datasets)
                .dataServices(catalog.getDataServices())
                .properties(catalog.getProperties())
                .offers(catalog.getOffers())
                .distributions(catalog.getDistributions())
                .build();
    }

    /** Pairs a {@link DatasetGroup} with its source {@link Catalog} for regrouping after pagination. */
    private record GroupEntry(DatasetGroup group, Catalog catalog) {}
}

