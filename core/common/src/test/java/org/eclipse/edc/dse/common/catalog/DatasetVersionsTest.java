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
import org.eclipse.edc.dse.common.catalog.DatasetVersions.DatasetGroup;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.dse.common.catalog.DatasetVersions.DCAT_HAS_VERSION;
import static org.eclipse.edc.dse.common.catalog.DatasetVersions.DCT_IS_VERSION_OF;

class DatasetVersionsTest {

    @Test
    void group_shouldAttachVersionsInHasVersionOrder() {
        var parent = parent("p", "p:2.0.0", "p:1.0.0");
        var v1 = version("p:1.0.0", "p");
        var v2 = version("p:2.0.0", "p");

        var groups = DatasetVersions.group(List.of(v1, parent, v2));

        assertThat(groups).hasSize(1);
        assertThat(groups.get(0).parent()).isSameAs(parent);
        assertThat(groups.get(0).versions()).containsExactly(v2, v1);
    }

    @Test
    void group_shouldSupportSingleReferenceStoredAsMap() {
        var parent = Dataset.Builder.newInstance().id("p").property(DCAT_HAS_VERSION, Map.of("@id", "p:1.0.0")).build();
        var version = version("p:1.0.0", "p");

        var groups = DatasetVersions.group(List.of(parent, version));

        assertThat(groups).singleElement().extracting(DatasetGroup::versions).isEqualTo(List.of(version));
    }

    @Test
    void group_shouldTreatDatasetWithoutVersionsAsParentWithoutVersions() {
        var standalone = Dataset.Builder.newInstance().id("s").build();

        var groups = DatasetVersions.group(List.of(standalone));

        assertThat(groups).singleElement().satisfies(group -> {
            assertThat(group.parent()).isSameAs(standalone);
            assertThat(group.versions()).isEmpty();
        });
    }

    @Test
    void group_shouldDropOrphanVersions() {
        var orphan = version("o:1.0.0", "missing-parent");
        var standalone = Dataset.Builder.newInstance().id("s").build();

        var groups = DatasetVersions.group(List.of(orphan, standalone));

        assertThat(groups).extracting(group -> group.parent().getId()).containsExactly("s");
    }

    @Test
    void group_shouldLinkThroughHasVersionOnly() {
        // the version does not declare isVersionOf, it is still a version because the parent references it
        var parent = parent("p", "c");
        var version = Dataset.Builder.newInstance().id("c").build();

        var groups = DatasetVersions.group(List.of(parent, version));

        assertThat(groups).singleElement().extracting(DatasetGroup::versions).isEqualTo(List.of(version));
    }

    @Test
    void group_shouldIgnoreReferencesToUnknownOrSelf() {
        var parent = parent("p", "unknown", "p");

        var groups = DatasetVersions.group(List.of(parent));

        assertThat(groups).singleElement().extracting(DatasetGroup::versions).isEqualTo(List.of());
    }

    @Test
    void group_shouldIgnoreNullDatasets() {
        var standalone = Dataset.Builder.newInstance().id("s").build();

        var groups = DatasetVersions.group(Arrays.asList(null, standalone));

        assertThat(groups).hasSize(1);
    }

    @Test
    void datasets_shouldReturnParentFollowedByVersions() {
        var parent = parent("p", "c");
        var version = version("c", "p");

        var group = DatasetVersions.group(List.of(version, parent)).get(0);

        assertThat(group.datasets()).containsExactly(parent, version);
    }

    private static Dataset parent(String id, String... versionIds) {
        var refs = Arrays.stream(versionIds).map(versionId -> Map.of("@id", versionId)).toList();
        return Dataset.Builder.newInstance().id(id).property(DCAT_HAS_VERSION, refs).build();
    }

    private static Dataset version(String id, String parentId) {
        return Dataset.Builder.newInstance().id(id).property(DCT_IS_VERSION_OF, Map.of("@id", parentId)).build();
    }
}
