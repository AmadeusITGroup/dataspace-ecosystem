package org.eclipse.dse.iam.policy;

import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.participant.spi.ParticipantAgent;

import java.util.List;
import java.util.Map;

import static org.eclipse.dse.iam.policy.AbstractDynamicCredentialConstraintFunction.VC_CLAIM;
import static org.eclipse.dse.iam.policy.PolicyConstants.ACCESS_TYPE_CLAIM;
import static org.eclipse.dse.iam.policy.PolicyConstants.MEMBERSHIP_CREDENTIAL_TYPE;
import static org.eclipse.dse.iam.policy.PolicyConstants.PUBLIC_ACCESS_TYPE;

/**
 * Resolves the access type of a participant from the {@code accessType} claim of its Membership credential.
 * A participant is public only when that claim is explicitly {@code public}; anything else is private.
 */
final class AccessTypeResolver {

    private final CredentialTypePredicate membershipCredential = new CredentialTypePredicate(MEMBERSHIP_CREDENTIAL_TYPE);

    boolean isPublic(ParticipantAgent agent) {
        if (!(agent.getClaims().get(VC_CLAIM) instanceof List<?> credentials)) {
            return false;
        }
        return credentials.stream()
                .filter(VerifiableCredential.class::isInstance)
                .map(VerifiableCredential.class::cast)
                .filter(membershipCredential)
                .flatMap(credential -> credential.getCredentialSubject().stream())
                .anyMatch(subject -> hasPublicAccessTypeClaim(subject.getClaims()));
    }

    private boolean hasPublicAccessTypeClaim(Map<String, Object> claims) {
        return claims.entrySet().stream()
                .anyMatch(entry -> isAccessTypeClaim(entry.getKey()) && PUBLIC_ACCESS_TYPE.equals(entry.getValue()));
    }

    private static boolean isAccessTypeClaim(String claimName) {
        return claimName.equals(ACCESS_TYPE_CLAIM) ||
                claimName.endsWith("/" + ACCESS_TYPE_CLAIM) ||
                claimName.endsWith("#" + ACCESS_TYPE_CLAIM);
    }
}
