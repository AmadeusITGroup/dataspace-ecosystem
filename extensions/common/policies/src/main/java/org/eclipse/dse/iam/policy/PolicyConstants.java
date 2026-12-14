package org.eclipse.dse.iam.policy;

import org.eclipse.edc.dse.common.DseNamespaceConfig;

public class PolicyConstants {
    public static final String MEMBERSHIP_CREDENTIAL_TYPE = "MembershipCredential";
    public static final String DOMAIN_CREDENTIAL_TYPE = "DomainCredential";
    public static final String VISIBILITY_CREDENTIAL_TYPE = "VisibilityCredential";

    public static final String MEMBERSHIP_CONSTRAINT = "Membership";
    public static final String GENERIC_CLAIM_CONSTRAINT = "GenericClaim";
    public static final String RESTRICTED_CATALOG_DISCOVERY_CONSTRAINT = "RestrictedDiscoveryClaim";

    public static final String ACCESS_TYPE_CLAIM = "accessType";
    public static final String PUBLIC_ACCESS_TYPE = "public";

    private final String dseMembershipConstraint;
    private final String dseGenericClaimConstraint;
    private final String dseRestrictedCatalogDiscoveryConstraint;
    private final String dseAccessTypeConstraint;

    public PolicyConstants(DseNamespaceConfig config) {
        this.dseMembershipConstraint = config.dsePolicyNamespace() + MEMBERSHIP_CONSTRAINT;
        this.dseGenericClaimConstraint = config.dsePolicyNamespace() + GENERIC_CLAIM_CONSTRAINT;
        this.dseRestrictedCatalogDiscoveryConstraint = config.dsePolicyNamespace() + RESTRICTED_CATALOG_DISCOVERY_CONSTRAINT;
        this.dseAccessTypeConstraint = "%s.$.%s.%s".formatted(dseGenericClaimConstraint, MEMBERSHIP_CREDENTIAL_TYPE, ACCESS_TYPE_CLAIM);
    }

    public String getDseMembershipConstraint() {
        return dseMembershipConstraint;
    }

    public String getDseGenericClaimConstraint() {
        return dseGenericClaimConstraint;
    }

    public String getDseRestrictedCatalogDiscoveryConstraint() {
        return dseRestrictedCatalogDiscoveryConstraint;
    }

    /**
     * Left operand of the GenericClaim constraint that opts an offer in for public participants.
     */
    public String getDseAccessTypeConstraint() {
        return dseAccessTypeConstraint;
    }
}
