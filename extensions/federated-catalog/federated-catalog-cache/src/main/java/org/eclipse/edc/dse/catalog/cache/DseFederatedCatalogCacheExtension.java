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
import org.eclipse.edc.api.management.schema.ManagementApiJsonSchema;
import org.eclipse.edc.catalog.spi.FederatedCatalogCache;
import org.eclipse.edc.dse.common.catalog.DatasetCriteria;
import org.eclipse.edc.dse.common.query.DseQuerySpec;
import org.eclipse.edc.dse.common.transform.JsonObjectToQuerySpecDseTransformer;
import org.eclipse.edc.jsonld.spi.JsonLd;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.runtime.metamodel.annotation.Provider;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.transform.spi.TypeTransformerRegistry;
import org.eclipse.edc.util.concurrency.LockManager;
import org.eclipse.edc.validator.spi.JsonObjectValidatorRegistry;

import java.util.concurrent.locks.ReentrantReadWriteLock;

import static org.eclipse.edc.api.management.ManagementApi.MANAGEMENT_API_CONTEXT;
import static org.eclipse.edc.spi.query.QuerySpec.EDC_QUERY_SPEC_TYPE_TERM;

/**
 * EDC extension that overrides the default {@link FederatedCatalogCache} with
 * {@link CustomFederatedCatalogCache} backed by {@link DatasetAwareQueryResolver}.
 *
 * <p>The query resolver uses the criterion registry of {@link DatasetCriteria#criterionOperatorRegistry()}, which
 * resolves dataset-level property paths with {@code DsePropertyLookup}; the catalog filter evaluates criteria with
 * the same registry.</p>
 *
 * <p>The {@link Provider} is non-default and unconditionally overrides
 * {@code InMemoryFederatedCatalogCache} from EDC core.</p>
 *
 * <p>It also registers {@link DatasetSortFieldValidator} for the management v4 {@code QuerySpec}
 * ({@code v4:QuerySpec}, {@link #QUERY_SPEC_V4_VALIDATOR_TYPE}), so a sort field that the datasets of this cache
 * cannot have is a {@code 400}. The registry composes the validators of a type, so any other validator of that type
 * still runs.</p>
 *
 * <p>In {@link #prepare()} it registers, in the {@code management-api} transformer context, a {@code JsonObject -> QuerySpec}
 * transformer that returns a {@link DseQuerySpec}, replacing the upstream one: the upstream {@code POST /v4/catalogs/request}
 * reads a {@code QuerySpec} from that context and would otherwise drop {@code queries} and {@code versionsFilterExpression}.
 * The DSE {@code /v4/catalogs/query/count} reads from the same context.</p>
 */
@Extension(value = DseFederatedCatalogCacheExtension.EXTENSION_NAME)
public class DseFederatedCatalogCacheExtension implements ServiceExtension {

    public static final String EXTENSION_NAME = "DSE Federated Catalog Cache";
    /**
     * The validator type the upstream management v4 JSON-LD interceptor validates a {@code QuerySpec} body with
     * ({@code <schema version>:<compact @type>}).
     */
    public static final String QUERY_SPEC_V4_VALIDATOR_TYPE = ManagementApiJsonSchema.V4.version() + ":" + EDC_QUERY_SPEC_TYPE_TERM;

    @Inject
    private JsonObjectValidatorRegistry validatorRegistry;

    @Inject
    private JsonLd jsonLd;

    @Inject
    private TypeTransformerRegistry transformerRegistry;

    @Override
    public String name() {
        return EXTENSION_NAME;
    }

    @Override
    public void initialize(ServiceExtensionContext context) {
        validatorRegistry.register(QUERY_SPEC_V4_VALIDATOR_TYPE, new DatasetSortFieldValidator(jsonLd));
    }

    @Override
    public void prepare() {
        // after initialize(), so this replaces the transformer EDC's management API configuration registers there
        transformerRegistry.forContext(MANAGEMENT_API_CONTEXT).register(new JsonObjectToQuerySpecDseTransformer());
    }

    @Provider
    public FederatedCatalogCache federatedCatalogCache() {
        var lockManager = new LockManager(new ReentrantReadWriteLock());
        var queryResolver = new DatasetAwareQueryResolver(DatasetCriteria.criterionOperatorRegistry());
        return new CustomFederatedCatalogCache(lockManager, queryResolver);
    }
}
