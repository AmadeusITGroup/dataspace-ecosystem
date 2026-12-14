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
import org.eclipse.edc.connector.controlplane.catalog.spi.DataService;
import org.eclipse.edc.connector.controlplane.catalog.spi.Dataset;
import org.eclipse.edc.connector.controlplane.catalog.spi.Distribution;
import org.eclipse.edc.dse.common.catalog.DatasetCriteria;
import org.eclipse.edc.dse.common.catalog.DatasetVersions;
import org.eclipse.edc.dse.common.lib.DsePropertyLookup;
import org.eclipse.edc.dse.common.query.DseQuerySpec;
import org.eclipse.edc.policy.model.Policy;
import org.eclipse.edc.query.CriterionOperatorRegistryImpl;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.query.SortOrder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DatasetAwareQueryResolverTest {

    private DatasetAwareQueryResolver resolver;

    /**
     * catalog-a  (provider-a):  ds-a1 "Aviation Data" / subject "flights"
     *                           ds-a2 "Booking Events"
     * catalog-b  (provider-b):  ds-b1 "Flight Prices" / subject "flights"
     */
    private Catalog catalogA;
    private Catalog catalogB;

    @BeforeEach
    void setUp() {
        var registry = CriterionOperatorRegistryImpl.ofDefaults();
        registry.registerPropertyLookup(new DsePropertyLookup());
        resolver = new DatasetAwareQueryResolver(registry);

        catalogA = catalog("cat-a", "provider-a",
                dataset("ds-a1", Map.of("dcterms:title", "Aviation Data", "dcterms:subject", "flights")),
                dataset("ds-a2", Map.of("dcterms:title", "Booking Events")));

        catalogB = catalog("cat-b", "provider-b",
                dataset("ds-b1", Map.of("dcterms:title", "Flight Prices", "dcterms:subject", "flights")));
    }

    // ── No filters ──────────────────────────────────────────────────────────

    @Nested
    @DisplayName("No filters")
    class NoFilters {

        @Test
        @DisplayName("returns all catalogs (by id) when QuerySpec has no filter")
        void query_noFilter_returnsAll() {
            var result = resolver.query(Stream.of(catalogA, catalogB), QuerySpec.none()).toList();
            assertThat(result)
                    .extracting(Catalog::getId)
                    .containsExactlyInAnyOrder("cat-a", "cat-b");
        }

        @Test
        @DisplayName("returns empty list for empty stream")
        void query_emptyStream_returnsEmpty() {
            var result = resolver.query(Stream.empty(), QuerySpec.none()).toList();
            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("catalog with no datasets is always included via sentinel, even without filter")
        void query_catalogWithNoDatasets_isIncluded() {
            var emptyC = catalog("cat-empty", "provider-empty");
            var result = resolver.query(Stream.of(emptyC, catalogA), QuerySpec.none()).toList();
            assertThat(result)
                    .extracting(Catalog::getId)
                    .containsExactlyInAnyOrder("cat-empty", "cat-a");
        }

        @Test
        @DisplayName("empty catalog returned via sentinel has no datasets")
        void query_catalogWithNoDatasets_hasNullOrEmptyDatasets() {
            var emptyC = catalog("cat-empty", "provider-empty");
            var result = resolver.query(Stream.of(emptyC), QuerySpec.none()).toList();
            assertThat(result).hasSize(1);
            var returnedDatasets = result.get(0).getDatasets();
            assertThat(returnedDatasets == null || returnedDatasets.isEmpty()).isTrue();
        }

        @Test
        @DisplayName("catalog with null datasets does not throw")
        void query_catalogWithNullDatasets_handledGracefully() {
            var nullDsC = Catalog.Builder.newInstance().id("cat-null").participantId("p").build();
            assertThat(resolver.query(Stream.of(nullDsC, catalogA), QuerySpec.none()).toList())
                    .extracting(Catalog::getId)
                    .containsExactlyInAnyOrder("cat-null", "cat-a");
        }

        @Test
        @DisplayName("pagination only (no filter, no sort) paginates at dataset level")
        void query_paginationOnly_datasetLevel() {
            // catalogA: 2 datasets, catalogB: 1 dataset → 3 total; limit=2 returns 2 datasets
            var spec = QuerySpec.Builder.newInstance().limit(2).offset(0).build();
            var totalDatasets = resolver.query(Stream.of(catalogA, catalogB), spec)
                    .flatMap(c -> c.getDatasets() != null ? c.getDatasets().stream() : java.util.stream.Stream.empty())
                    .count();
            assertThat(totalDatasets).isEqualTo(2);
        }

        @Test
        @DisplayName("pagination only: offset skips datasets across catalogs")
        void query_paginationOnly_offsetSkipsDatasets() {
            var spec = QuerySpec.Builder.newInstance().limit(50).offset(2).build();
            var totalDatasets = resolver.query(Stream.of(catalogA, catalogB), spec)
                    .flatMap(c -> c.getDatasets() != null ? c.getDatasets().stream() : java.util.stream.Stream.empty())
                    .count();
            assertThat(totalDatasets).isEqualTo(1);
        }

        @Test
        @DisplayName("pagination only: empty catalog still appears even when paginating")
        void query_paginationOnly_emptyCatalogAlwaysIncluded() {
            var emptyC = catalog("cat-empty", "provider-empty");
            var spec = QuerySpec.Builder.newInstance().limit(1).offset(0).build();
            assertThat(resolver.query(Stream.of(emptyC, catalogA), spec).toList())
                    .extracting(Catalog::getId)
                    .contains("cat-empty");
        }
    }

    // ── Dataset-level filtering ──────────────────────────────────────────────

    @Nested
    @DisplayName("Filtering by dataset property")
    class FilterByDatasetProperty {

        @Test
        @DisplayName("exact match returns only the catalog that contains the matching dataset")
        void query_filterByTitle_exact_returnsMatchingCatalog() {
            var spec = specWithFilter("datasets.properties.dcterms:title", "=", "Aviation Data");

            var result = resolver.query(Stream.of(catalogA, catalogB), spec).toList();

            assertThat(result)
                    .extracting(Catalog::getId)
                    .containsExactly("cat-a");
        }

        @Test
        @DisplayName("only the matching dataset is kept inside the returned catalog")
        void query_filterByTitle_stripsNonMatchingDatasetsFromCatalog() {
            // catalogA has ds-a1 ("Aviation Data") and ds-a2 ("Booking Events")
            var spec = specWithFilter("datasets.properties.dcterms:title", "=", "Aviation Data");

            var result = resolver.query(Stream.of(catalogA, catalogB), spec).toList();

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getDatasets())
                    .extracting(Dataset::getId)
                    .containsExactly("ds-a1");           // ds-a2 must NOT be present
        }

        @Test
        @DisplayName("filter with no match returns empty")
        void query_filterByTitle_noMatch_returnsEmpty() {
            var spec = specWithFilter("datasets.properties.dcterms:title", "=", "Unknown");

            assertThat(resolver.query(Stream.of(catalogA, catalogB), spec)).isEmpty();
        }

        @Test
        @DisplayName("filter on shared property returns both catalogs, each with only the matching dataset")
        void query_filterBySharedSubject_returnsBothCatalogs() {
            var spec = specWithFilter("datasets.properties.dcterms:subject", "=", "flights");

            var result = resolver.query(Stream.of(catalogA, catalogB), spec).toList();

            assertThat(result)
                    .extracting(Catalog::getId)
                    .containsExactlyInAnyOrder("cat-a", "cat-b");
            // cat-a must contain only ds-a1 (has subject "flights"); ds-a2 must be stripped
            var catA = result.stream().filter(c -> c.getId().equals("cat-a")).findFirst().orElseThrow();
            assertThat(catA.getDatasets())
                    .extracting(Dataset::getId)
                    .containsExactly("ds-a1");
        }

        @Test
        @DisplayName("LIKE filter matches on partial title")
        void query_likeFilter_onDatasetTitle() {
            var spec = specWithFilter("datasets.properties.dcterms:title", "like", "%Data%");

            var result = resolver.query(Stream.of(catalogA, catalogB), spec).toList();

            assertThat(result)
                    .extracting(Catalog::getId)
                    .containsExactly("cat-a");
        }

        @Test
        @DisplayName("short form path (without 'datasets.' prefix) works identically")
        void query_shortFormPath_worksLikeLongForm() {
            var specLong  = specWithFilter("datasets.properties.dcterms:title", "=", "Flight Prices");
            var specShort = specWithFilter("properties.dcterms:title",          "=", "Flight Prices");

            var longResult  = resolver.query(Stream.of(catalogA, catalogB), specLong).toList();
            var shortResult = resolver.query(Stream.of(catalogA, catalogB), specShort).toList();

            assertThat(shortResult)
                    .extracting(Catalog::getId)
                    .isEqualTo(longResult.stream().map(Catalog::getId).toList());
        }

        @Test
        @DisplayName("AND of two criteria: both must match on the same dataset")
        void query_andCriteria_bothMustMatch() {
            // ds-a1 has both title "Aviation Data" and subject "flights" → matches
            // ds-b1 has subject "flights" but title "Flight Prices" → filtered out by title criterion
            var spec = QuerySpec.Builder.newInstance()
                    .filter(criterion("properties.dcterms:title",   "=", "Aviation Data"))
                    .filter(criterion("properties.dcterms:subject",  "=", "flights"))
                    .build();

            var result = resolver.query(Stream.of(catalogA, catalogB), spec).toList();

            assertThat(result)
                    .extracting(Catalog::getId)
                    .containsExactly("cat-a");
            assertThat(result.get(0).getDatasets())
                    .extracting(Dataset::getId)
                    .containsExactly("ds-a1");
        }
    }

    // ── Sorting (dataset-level) ──────────────────────────────────────────────

    @Nested
    @DisplayName("Sorting at dataset level")
    class Sorting {

        @Test
        @DisplayName("sort ASC by dataset title: datasets interleaved across catalogs in alphabetical order")
        void query_sortAsc_byDatasetTitle() {
            // ds-a1 "Aviation Data", ds-a2 "Booking Events", ds-b1 "Flight Prices"
            // ASC order: Aviation, Booking, Flight
            var spec = QuerySpec.Builder.newInstance()
                    .sortField("properties.dcterms:title")
                    .sortOrder(SortOrder.ASC)
                    .build();

            var result = resolver.query(Stream.of(catalogA, catalogB), spec).toList();
            var datasetIds = result.stream()
                    .flatMap(c -> c.getDatasets().stream())
                    .map(Dataset::getId)
                    .toList();

            assertThat(datasetIds).containsExactly("ds-a1", "ds-a2", "ds-b1");
        }

        @Test
        @DisplayName("sort DESC by dataset title reverses the order")
        void query_sortDesc_byDatasetTitle() {
            var spec = QuerySpec.Builder.newInstance()
                    .sortField("properties.dcterms:title")
                    .sortOrder(SortOrder.DESC)
                    .build();

            var result = resolver.query(Stream.of(catalogA, catalogB), spec).toList();
            var datasetIds = result.stream()
                    .flatMap(c -> c.getDatasets().stream())
                    .map(Dataset::getId)
                    .toList();

            assertThat(datasetIds).containsExactly("ds-b1", "ds-a2", "ds-a1");
        }

        @Test
        @DisplayName("sort by non-existent field throws IllegalArgumentException")
        void query_sortByNonExistentField_throwsException() {
            var spec = QuerySpec.Builder.newInstance()
                    .sortField("nonExistentField")
                    .sortOrder(SortOrder.ASC)
                    .build();

            // Two datasets are required so the comparator is actually invoked
            assertThatThrownBy(() -> resolver.query(Stream.of(catalogA, catalogB), spec).toList())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("nonExistentField");
        }

        @Test
        @DisplayName("sort with empty catalog present: empty catalog appears in result without NPE")
        void query_sort_withEmptyCatalogPresent() {
            var emptyC = catalog("cat-empty", "provider-empty");
            var spec = QuerySpec.Builder.newInstance()
                    .sortField("properties.dcterms:title")
                    .sortOrder(SortOrder.ASC)
                    .build();
            var result = resolver.query(Stream.of(emptyC, catalogA), spec).toList();
            assertThat(result)
                    .extracting(Catalog::getId)
                    .contains("cat-empty", "cat-a");
        }

        @Test
        @DisplayName("sort with multiple empty catalogs: both-null sentinel branch exercised")
        void query_sort_multipleEmptyCatalogs_bothNullSentinelBranch() {
            var emptyC1 = catalog("cat-e1", "p1");
            var emptyC2 = catalog("cat-e2", "p2");
            var spec = QuerySpec.Builder.newInstance()
                    .sortField("properties.dcterms:title")
                    .sortOrder(SortOrder.ASC)
                    .build();
            var result = resolver.query(Stream.of(emptyC1, emptyC2, catalogA), spec).toList();
            assertThat(result)
                    .extracting(Catalog::getId)
                    .contains("cat-e1", "cat-e2", "cat-a");
        }

        @Test
        @DisplayName("filter + sort with empty catalog: empty catalog included as sentinel alongside filtered results")
        void query_filterAndSort_emptyCatalogIncluded() {
            var emptyC = catalog("cat-empty", "provider-empty");
            var spec = QuerySpec.Builder.newInstance()
                    .filter(criterion("properties.dcterms:title", "=", "Aviation Data"))
                    .sortField("properties.dcterms:title")
                    .sortOrder(SortOrder.ASC)
                    .build();
            var ids = resolver.query(Stream.of(emptyC, catalogA, catalogB), spec)
                    .map(Catalog::getId).toList();
            assertThat(ids).contains("cat-empty", "cat-a");
            assertThat(ids).doesNotContain("cat-b");
        }

    }

    // ── Pagination (dataset-level) ───────────────────────────────────────────

    @Nested
    @DisplayName("Pagination at dataset level")
    class Pagination {

        // catalogA: 2 datasets, catalogB: 1 dataset → total 3 datasets
        // Pagination tests always use a filter so the dataset-level flatten path is taken.
        private static final Criterion MATCH_ALL = new Criterion("id", "!=", "__no_match__");

        @Test
        @DisplayName("limit caps the number of datasets returned across all catalogs")
        void query_limit_capsDatasets() {
            var spec = QuerySpec.Builder.newInstance().filter(MATCH_ALL).limit(2).build();

            var totalDatasets = resolver.query(Stream.of(catalogA, catalogB), spec)
                    .flatMap(c -> c.getDatasets().stream())
                    .count();

            assertThat(totalDatasets).isEqualTo(2);
        }

        @Test
        @DisplayName("offset skips leading datasets")
        void query_offset_skipsDatasets() {
            var spec = QuerySpec.Builder.newInstance().filter(MATCH_ALL).offset(2).build();

            var totalDatasets = resolver.query(Stream.of(catalogA, catalogB), spec)
                    .flatMap(c -> c.getDatasets().stream())
                    .count();

            assertThat(totalDatasets).isEqualTo(1);   // 3 total - 2 skipped = 1
        }

        @Test
        @DisplayName("offset beyond total dataset count returns empty")
        void query_offsetBeyondTotal_returnsEmpty() {
            var spec = QuerySpec.Builder.newInstance().filter(MATCH_ALL).offset(10).build();
            assertThat(resolver.query(Stream.of(catalogA, catalogB), spec)).isEmpty();
        }

        @Test
        @DisplayName("a single catalog can be split across two pages")
        void query_pagination_catalogSplitAcrossPages() {
            var firstPage  = QuerySpec.Builder.newInstance().filter(MATCH_ALL).limit(1).offset(0).build();
            var secondPage = QuerySpec.Builder.newInstance().filter(MATCH_ALL).limit(1).offset(1).build();

            var firstDatasets  = resolver.query(Stream.of(catalogA), firstPage)
                    .flatMap(c -> c.getDatasets().stream()).map(Dataset::getId).toList();
            var secondDatasets = resolver.query(Stream.of(catalogA), secondPage)
                    .flatMap(c -> c.getDatasets().stream()).map(Dataset::getId).toList();

            assertThat(firstDatasets).hasSize(1);
            assertThat(secondDatasets).hasSize(1);
            assertThat(firstDatasets).doesNotContainAnyElementsOf(secondDatasets);
        }

        @Test
        @DisplayName("a single page can contain datasets from multiple catalogs")
        void query_pagination_pageMixesCatalogs() {
            var spec = QuerySpec.Builder.newInstance().filter(MATCH_ALL).offset(1).limit(2).build();

            var catalogIds = resolver.query(Stream.of(catalogA, catalogB), spec)
                    .map(Catalog::getId)
                    .toList();

            assertThat(catalogIds).containsExactlyInAnyOrder("cat-a", "cat-b");
        }
    }

    // ── OR between sub-queries (DseQuerySpec) ────────────────────────────────

    @Nested
    @DisplayName("OR between DseQuerySpec sub-queries")
    class OrBetweenSubQueries {

        /**
         * catalog-v (provider-v), stand-alone datasets (no dcat:hasVersion links):
         *   "event-order"    theme "Order"
         *   "event-order-v1" family "event-order" state "published"
         *   "event-order-v2" family "event-order" state "draft"
         *   "event-hotel"    theme "Hotel"
         */
        private Catalog versionedCatalog;

        @BeforeEach
        void setUp() {
            versionedCatalog = catalog("cat-v", "provider-v",
                    dataset("event-order", Map.of("theme", "Order")),
                    dataset("event-order-v1", Map.of("family", "event-order", "state", "published")),
                    dataset("event-order-v2", Map.of("family", "event-order", "state", "draft")),
                    dataset("event-hotel", Map.of("theme", "Hotel")));
        }

        @Test
        @DisplayName("returns datasets matching any sub-query")
        void query_matchesAnySubQuery() {
            var spec = DseQuerySpec.Builder.newInstance()
                    .query(specWithFilter("datasets.properties.theme", "=", "Order"))
                    .query(specWithFilter("datasets.properties.state", "=", "published"))
                    .build();

            assertThat(datasetIds(resolver.query(Stream.of(versionedCatalog), spec)))
                    .containsExactlyInAnyOrder("event-order", "event-order-v1");
        }

        @Test
        @DisplayName("criteria inside a sub-query are combined with AND")
        void query_subQueryCriteriaAreAnded() {
            var spec = DseQuerySpec.Builder.newInstance()
                    .query(QuerySpec.Builder.newInstance()
                            .filter(criterion("properties.family", "=", "event-order"))
                            .filter(criterion("properties.state", "=", "draft"))
                            .build())
                    .query(specWithFilter("properties.theme", "=", "Hotel"))
                    .build();

            assertThat(datasetIds(resolver.query(Stream.of(versionedCatalog), spec)))
                    .containsExactlyInAnyOrder("event-order-v2", "event-hotel");
        }

        @Test
        @DisplayName("top-level filterExpression is ANDed with the OR of the sub-queries")
        void query_topLevelFilterIsAndedWithSubQueries() {
            var spec = DseQuerySpec.Builder.newInstance()
                    .filter(criterion("id", "!=", "event-order"))
                    .query(specWithFilter("properties.theme", "=", "Order"))
                    .query(specWithFilter("properties.state", "=", "published"))
                    .build();

            assertThat(datasetIds(resolver.query(Stream.of(versionedCatalog), spec)))
                    .containsExactly("event-order-v1");
        }

        @Test
        @DisplayName("a dataset matching several sub-queries is returned once")
        void query_datasetMatchingSeveralSubQueries_isReturnedOnce() {
            var spec = DseQuerySpec.Builder.newInstance()
                    .query(specWithFilter("properties.state", "=", "published"))
                    .query(specWithFilter("properties.family", "=", "event-order"))
                    .build();

            assertThat(datasetIds(resolver.query(Stream.of(versionedCatalog), spec)))
                    .containsExactlyInAnyOrder("event-order-v1", "event-order-v2");
        }

        @Test
        @DisplayName("no sub-query matching drops the catalog")
        void query_noSubQueryMatches_returnsEmpty() {
            var spec = DseQuerySpec.Builder.newInstance()
                    .query(specWithFilter("properties.theme", "=", "Unknown"))
                    .query(specWithFilter("properties.state", "=", "retired"))
                    .build();

            assertThat(resolver.query(Stream.of(versionedCatalog), spec)).isEmpty();
        }

        @Test
        @DisplayName("empty sub-query list behaves like a plain QuerySpec")
        void query_emptySubQueries_behavesLikePlainQuerySpec() {
            var spec = DseQuerySpec.Builder.newInstance()
                    .filter(criterion("properties.theme", "=", "Hotel"))
                    .build();

            assertThat(datasetIds(resolver.query(Stream.of(versionedCatalog), spec)))
                    .containsExactly("event-hotel");
        }

        @Test
        @DisplayName("pagination and sort apply to the combined OR result")
        void query_paginationAndSortApplyToCombinedResult() {
            var spec = DseQuerySpec.Builder.newInstance()
                    .query(specWithFilter("properties.theme", "=", "Order"))
                    .query(specWithFilter("properties.theme", "=", "Hotel"))
                    .query(specWithFilter("properties.state", "=", "published"))
                    .sortField("id")
                    .sortOrder(SortOrder.ASC)
                    .offset(1)
                    .limit(2)
                    .build();

            assertThat(datasetIds(resolver.query(Stream.of(versionedCatalog), spec)))
                    .containsExactly("event-order", "event-order-v1");
        }

        private List<String> datasetIds(Stream<Catalog> result) {
            return result.flatMap(c -> c.getDatasets().stream()).map(Dataset::getId).toList();
        }
    }

    // ── Parents and versions (dcat:hasVersion) ───────────────────────────────

    @Nested
    @DisplayName("Parents and their versions")
    class ParentsAndVersions {

        /**
         * catalog-p (provider-p):
         *   p1 theme Order  -> p1:1 draft
         *   p2 theme Order  -> p2:1 published, p2:2 draft
         *   p3 theme Hotel  -> p3:1 published
         *   s  theme Order  (stand-alone, no versions)
         *   o:1 published   (orphan, its parent is not in the catalog)
         */
        private Catalog versioned;

        @BeforeEach
        void setUp() {
            versioned = catalog("cat-p", "provider-p",
                    parent("p1", "Order", "p1:1"),
                    version("p1:1", "p1", "draft"),
                    parent("p2", "Order", "p2:1", "p2:2"),
                    version("p2:1", "p2", "published"),
                    version("p2:2", "p2", "draft"),
                    parent("p3", "Hotel", "p3:1"),
                    version("p3:1", "p3", "published"),
                    dataset("s", Map.of("theme", "Order")),
                    version("o:1", "missing", "published"));
        }

        @Test
        @DisplayName("no filter returns every parent followed by all its versions, orphans dropped")
        void query_noFilter_returnsParentsWithAllVersions() {
            var result = resolver.query(Stream.of(versioned), DseQuerySpec.Builder.newInstance().build());

            assertThat(datasetIds(result)).containsExactly("p1", "p1:1", "p2", "p2:1", "p2:2", "p3", "p3:1", "s");
        }

        @Test
        @DisplayName("limit counts parents only")
        void query_limitCountsParents() {
            var spec = DseQuerySpec.Builder.newInstance().limit(2).build();

            assertThat(datasetIds(resolver.query(Stream.of(versioned), spec)))
                    .containsExactly("p1", "p1:1", "p2", "p2:1", "p2:2");
        }

        @Test
        @DisplayName("offset skips whole parents")
        void query_offsetSkipsParents() {
            var spec = DseQuerySpec.Builder.newInstance().offset(1).limit(1).build();

            assertThat(datasetIds(resolver.query(Stream.of(versioned), spec)))
                    .containsExactly("p2", "p2:1", "p2:2");
        }

        @Test
        @DisplayName("parent filter selects parents and keeps all their versions")
        void query_parentFilter_keepsAllVersions() {
            var spec = DseQuerySpec.Builder.newInstance().filter(criterion("properties.theme", "=", "Order")).build();

            assertThat(datasetIds(resolver.query(Stream.of(versioned), spec)))
                    .containsExactly("p1", "p1:1", "p2", "p2:1", "p2:2", "s");
        }

        @Test
        @DisplayName("parent filter is not evaluated against versions")
        void query_parentFilterOnVersionField_matchesNothing() {
            var spec = DseQuerySpec.Builder.newInstance().filter(criterion("properties.state", "=", "published")).build();

            assertThat(resolver.query(Stream.of(versioned), spec)).isEmpty();
        }

        @Test
        @DisplayName("versions filter keeps parents with at least one matching version, with all their versions")
        void query_versionsFilter_keepsParentsWithMatchingVersion() {
            var spec = DseQuerySpec.Builder.newInstance().versionsFilter(criterion("properties.state", "=", "published")).build();

            assertThat(datasetIds(resolver.query(Stream.of(versioned), spec)))
                    .containsExactly("p2", "p2:1", "p2:2", "p3", "p3:1");
        }

        @Test
        @DisplayName("versions criteria are ANDed on the same version")
        void query_versionsCriteriaAreAndedOnSameVersion() {
            var spec = DseQuerySpec.Builder.newInstance()
                    .versionsFilter(criterion("properties.state", "=", "published"))
                    .versionsFilter(criterion("id", "=", "p2:2"))
                    .build();

            assertThat(resolver.query(Stream.of(versioned), spec)).isEmpty();
        }

        @Test
        @DisplayName("parent and versions filters are combined")
        void query_parentAndVersionsFilter() {
            var spec = DseQuerySpec.Builder.newInstance()
                    .filter(criterion("properties.theme", "=", "Order"))
                    .versionsFilter(criterion("properties.state", "=", "published"))
                    .build();

            assertThat(datasetIds(resolver.query(Stream.of(versioned), spec)))
                    .containsExactly("p2", "p2:1", "p2:2");
        }

        @Test
        @DisplayName("OR sub-queries apply to parents")
        void query_subQueriesApplyToParents() {
            var spec = DseQuerySpec.Builder.newInstance()
                    .query(specWithFilter("id", "=", "p1"))
                    .query(specWithFilter("properties.theme", "=", "Hotel"))
                    .build();

            assertThat(datasetIds(resolver.query(Stream.of(versioned), spec)))
                    .containsExactly("p1", "p1:1", "p3", "p3:1");
        }

        @Test
        @DisplayName("sort orders parents, versions stay after their parent")
        void query_sortOrdersParents() {
            var spec = DseQuerySpec.Builder.newInstance().sortField("id").sortOrder(SortOrder.DESC).build();

            assertThat(datasetIds(resolver.query(Stream.of(versioned), spec)))
                    .containsExactly("s", "p3", "p3:1", "p2", "p2:1", "p2:2", "p1", "p1:1");
        }

        @Test
        @DisplayName("pagination counts parents across catalogs")
        void query_paginationAcrossCatalogs() {
            var other = catalog("cat-q", "provider-q", parent("q1", "Order", "q1:1"), version("q1:1", "q1", "published"));
            var spec = DseQuerySpec.Builder.newInstance()
                    .versionsFilter(criterion("properties.state", "=", "published"))
                    .sortField("id")
                    .offset(1)
                    .limit(2)
                    .build();

            var result = resolver.query(Stream.of(versioned, other), spec).toList();

            assertThat(result).extracting(Catalog::getId).containsExactly("cat-p", "cat-q");
            assertThat(datasetIds(result.stream())).containsExactly("p3", "p3:1", "q1", "q1:1");
        }

        @Test
        @DisplayName("IN on versions matches a version having any of the values (state = draft OR state = published)")
        void query_versionsFilterIn_matchesAnyValue() {
            var spec = DseQuerySpec.Builder.newInstance()
                    .versionsFilter(criterion("properties.state", "in", List.of("draft", "published")))
                    .build();

            assertThat(datasetIds(productionResolver().query(Stream.of(versioned), spec)))
                    .containsExactly("p1", "p1:1", "p2", "p2:1", "p2:2", "p3", "p3:1");
        }

        @Test
        @DisplayName("IN on versions with no matching value returns nothing")
        void query_versionsFilterIn_noMatch() {
            var spec = DseQuerySpec.Builder.newInstance()
                    .versionsFilter(criterion("properties.state", "in", List.of("deprecated", "retired")))
                    .build();

            assertThat(productionResolver().query(Stream.of(versioned), spec)).isEmpty();
        }

        @Test
        @DisplayName("IN on parents and on versions are combined")
        void query_parentInAndVersionsIn() {
            var spec = DseQuerySpec.Builder.newInstance()
                    .filter(criterion("properties.theme", "in", List.of("Order", "Hotel")))
                    .versionsFilter(criterion("properties.state", "in", List.of("draft")))
                    .build();

            assertThat(datasetIds(productionResolver().query(Stream.of(versioned), spec)))
                    .containsExactly("p1", "p1:1", "p2", "p2:1", "p2:2");
        }

        @Test
        @DisplayName("IN on a plain QuerySpec applies to parents")
        void query_plainQuerySpecIn_appliesToParents() {
            var spec = QuerySpec.Builder.newInstance()
                    .filter(criterion("properties.theme", "in", List.of("Hotel", "Unknown")))
                    .build();

            assertThat(datasetIds(productionResolver().query(Stream.of(versioned), spec)))
                    .containsExactly("p3", "p3:1");
        }

        // Same registry as DseFederatedCatalogCacheExtension.
        private DatasetAwareQueryResolver productionResolver() {
            return new DatasetAwareQueryResolver(DatasetCriteria.criterionOperatorRegistry());
        }

        private static Dataset parent(String id, String theme, String... versionIds) {
            var refs = Stream.of(versionIds).map(v -> Map.of("@id", v)).toList();
            return Dataset.Builder.newInstance().id(id)
                    .property("theme", theme)
                    .property(DatasetVersions.DCAT_HAS_VERSION, refs)
                    .build();
        }

        private static Dataset version(String id, String parentId, String state) {
            return Dataset.Builder.newInstance().id(id)
                    .property("state", state)
                    .property(DatasetVersions.DCT_IS_VERSION_OF, Map.of("@id", parentId))
                    .build();
        }

        private List<String> datasetIds(Stream<Catalog> result) {
            return result.flatMap(c -> c.getDatasets().stream()).map(Dataset::getId).toList();
        }
    }

    // ── Catalog fields ───────────────────────────────────────────────────────

    @Nested
    @DisplayName("Catalog fields are preserved")
    class CatalogFieldsPreserved {

        @Test
        @DisplayName("catalog-level offers and distributions survive filtering")
        void query_preservesCatalogOffersAndDistributions() {
            var policy = Policy.Builder.newInstance().build();
            var distribution = Distribution.Builder.newInstance().format("HttpData")
                    .dataService(DataService.Builder.newInstance().id("ds-service").build()).build();
            var source = Catalog.Builder.newInstance().id("cat-o").participantId("provider-o")
                    .offer("offer-1", policy)
                    .distribution(distribution)
                    .dataset(dataset("ds-o1", Map.of("dcterms:title", "Kept")))
                    .build();

            var result = resolver.query(Stream.of(source), specWithFilter("properties.dcterms:title", "=", "Kept")).toList();

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getOffers()).containsEntry("offer-1", policy);
            assertThat(result.get(0).getDistributions()).containsExactly(distribution);
        }

        @Test
        @DisplayName("catalog-level offers and distributions survive on empty (sentinel) catalogs")
        void query_preservesCatalogOffersAndDistributions_onEmptyCatalog() {
            var policy = Policy.Builder.newInstance().build();
            var source = Catalog.Builder.newInstance().id("cat-e").participantId("provider-e")
                    .offer("offer-1", policy)
                    .build();

            var result = resolver.query(Stream.of(source), QuerySpec.none()).toList();

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getOffers()).containsEntry("offer-1", policy);
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static Catalog catalog(String id, String participantId, Dataset... datasets) {
        var builder = Catalog.Builder.newInstance().id(id).participantId(participantId);
        for (var ds : datasets) {
            builder.dataset(ds);
        }
        return builder.build();
    }

    private static Dataset dataset(String id, Map<String, Object> properties) {
        var builder = Dataset.Builder.newInstance().id(id);
        properties.forEach(builder::property);
        return builder.build();
    }

    private static QuerySpec specWithFilter(String left, String op, Object right) {
        return QuerySpec.Builder.newInstance().filter(criterion(left, op, right)).build();
    }

    private static Criterion criterion(String left, String operator, Object right) {
        return new Criterion(left, operator, right);
    }
}
