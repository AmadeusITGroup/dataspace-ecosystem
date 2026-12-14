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
import org.eclipse.edc.dse.common.lib.DseInOperatorPredicate;
import org.eclipse.edc.dse.common.lib.DsePropertyLookup;
import org.eclipse.edc.query.CriterionOperatorRegistryImpl;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.CriterionOperatorRegistry;

import java.util.List;
import java.util.function.Predicate;

/**
 * Dataset-level evaluation of federated catalog query criteria, shared by the federated catalog query resolution and
 * the authority catalog filter so that both match datasets with the same rules.
 */
public final class DatasetCriteria {

    public static final String IN = "in";
    private static final String DATASETS_PREFIX = "datasets.";

    private DatasetCriteria() {
    }

    /**
     * A new registry with the EDC default operators, {@link DsePropertyLookup} for nested dataset property paths and
     * {@link DseInOperatorPredicate} for {@code in}.
     */
    public static CriterionOperatorRegistry criterionOperatorRegistry() {
        var registry = CriterionOperatorRegistryImpl.ofDefaults();
        registry.registerPropertyLookup(new DsePropertyLookup());
        // the right operand of IN is a list, as for the upstream IN operator (CriterionOperatorRegistryImpl.ofDefaults())
        registry.registerOperator(IN, Iterable.class, DseInOperatorPredicate.in());
        return registry;
    }

    /**
     * The dataset-level path of a query path: the query applies to datasets, so a leading {@code datasets.} is removed.
     *
     * @param queryPath a sort field or the left operand of a criterion
     * @return the path relative to a {@link Dataset}
     */
    public static String toDatasetPath(String queryPath) {
        return queryPath.startsWith(DATASETS_PREFIX)
                ? queryPath.substring(DATASETS_PREFIX.length())
                : queryPath;
    }

    /**
     * A predicate matching the datasets that satisfy every criterion; no criteria match every dataset.
     */
    public static Predicate<Dataset> allOf(CriterionOperatorRegistry registry, List<Criterion> criteria) {
        return criteria.stream()
                .map(criterion -> registry.<Dataset>toPredicate(new Criterion(
                        toDatasetPath(criterion.getOperandLeft().toString()), criterion.getOperator(), criterion.getOperandRight())))
                .reduce(x -> true, Predicate::and);
    }
}
