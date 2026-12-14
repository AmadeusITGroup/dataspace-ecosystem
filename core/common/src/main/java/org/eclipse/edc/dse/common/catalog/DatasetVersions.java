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

package org.eclipse.edc.dse.common.catalog;

import org.eclipse.edc.connector.controlplane.catalog.spi.Dataset;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

import static org.eclipse.edc.jsonld.spi.JsonLdKeywords.ID;

/**
 * Groups the datasets of a single catalog into parents and their versions.
 *
 * <p>A parent lists its versions through {@code dcat:hasVersion}, each entry referencing a version {@code @id}.
 * A dataset with no {@code dcat:hasVersion} that no parent references is a stand-alone dataset, i.e. a parent
 * without versions. A dataset declaring {@code dct:isVersionOf} that no parent references is an orphan and is
 * dropped. Only one level of versions is supported.</p>
 */
public final class DatasetVersions {

    public static final String DCAT_HAS_VERSION = "http://www.w3.org/ns/dcat#hasVersion";
    public static final String DCT_IS_VERSION_OF = "http://purl.org/dc/terms/isVersionOf";

    private DatasetVersions() {
    }

    /**
     * Returns the parents of {@code datasets} in their original order, each with its versions in
     * {@code dcat:hasVersion} order. References to datasets that are not in {@code datasets} are ignored.
     */
    public static List<DatasetGroup> group(Collection<Dataset> datasets) {
        var byId = new LinkedHashMap<String, Dataset>();
        datasets.stream().filter(Objects::nonNull).forEach(ds -> byId.putIfAbsent(ds.getId(), ds));

        var versionIds = new HashSet<String>();
        byId.values().forEach(ds -> versionIdsOf(ds, byId).forEach(versionIds::add));

        var groups = new ArrayList<DatasetGroup>();
        for (var dataset : byId.values()) {
            if (versionIds.contains(dataset.getId()) || dataset.getProperty(DCT_IS_VERSION_OF) != null) {
                continue;
            }
            var versions = versionIdsOf(dataset, byId).map(byId::get).toList();
            groups.add(new DatasetGroup(dataset, versions));
        }
        return groups;
    }

    private static Stream<String> versionIdsOf(Dataset parent, Map<String, Dataset> byId) {
        return referencedIds(parent.getProperty(DCAT_HAS_VERSION))
                .filter(byId::containsKey)
                .filter(id -> !id.equals(parent.getId()))
                .distinct();
    }

    // A single JSON-LD reference is stored as a map, several as a list of maps.
    private static Stream<String> referencedIds(Object value) {
        if (value instanceof Collection<?> collection) {
            return collection.stream().flatMap(DatasetVersions::referencedIds);
        }
        if (value instanceof Map<?, ?> map && map.get(ID) instanceof String id) {
            return Stream.of(id);
        }
        if (value instanceof String id) {
            return Stream.of(id);
        }
        return Stream.empty();
    }

    /**
     * A parent (or stand-alone) dataset with its versions.
     */
    public record DatasetGroup(Dataset parent, List<Dataset> versions) {

        /** The parent followed by its versions. */
        public Stream<Dataset> datasets() {
            return Stream.concat(Stream.of(parent), versions.stream());
        }
    }
}
