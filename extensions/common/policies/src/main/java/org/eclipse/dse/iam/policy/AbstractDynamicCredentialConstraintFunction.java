package org.eclipse.dse.iam.policy;

import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.participant.spi.ParticipantAgent;
import org.eclipse.edc.participant.spi.ParticipantAgentPolicyContext;
import org.eclipse.edc.policy.engine.spi.DynamicAtomicConstraintRuleFunction;
import org.eclipse.edc.policy.engine.spi.PolicyContext;
import org.eclipse.edc.policy.model.Operator;
import org.eclipse.edc.policy.model.Permission;
import org.eclipse.edc.spi.result.Result;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import static org.eclipse.dse.iam.policy.CatalogDiscoveryPolicyContext.CATALOG_DISCOVERY_SCOPE;
import static org.eclipse.dse.iam.policy.PolicyConstants.PUBLIC_ACCESS_TYPE;
import static org.eclipse.edc.connector.controlplane.catalog.spi.policy.CatalogPolicyContext.CATALOG_SCOPE;

public abstract class AbstractDynamicCredentialConstraintFunction<C extends ParticipantAgentPolicyContext> implements DynamicAtomicConstraintRuleFunction<Permission, C> {
    public static final String VC_CLAIM = "vc";
    protected static final Collection<Operator> EQUALITY_OPERATORS = List.of(Operator.EQ, Operator.NEQ);
    private static final Set<String> VISIBILITY_BYPASS_SCOPES = Set.of(CATALOG_SCOPE, CATALOG_DISCOVERY_SCOPE);
    private final VisibilityCredentialValidator visibilityCredentialValidator = new VisibilityCredentialValidator();
    private final AccessTypeResolver accessTypeResolver = new AccessTypeResolver();

    protected boolean canBypassWithAllVisibility(C context) {
        if (!VISIBILITY_BYPASS_SCOPES.contains(context.scope())) {
            return false;
        }
        return getCredentialList(context.participantAgent())
                .map(visibilityCredentialValidator::hasAllVisibility)
                .orElse(failure -> false);
    }

    /**
     * Private participants always satisfy the public opt-in constraint ({@code accessType eq public}), in every scope, so
     * that opting an offer in for public participants does not hide it from private ones. Any other constraint, including
     * other access type expressions, is evaluated normally.
     */
    protected boolean canBypassAccessTypeConstraint(Object leftOperand, Operator operator, Object rightOperand, String accessTypeConstraint, C context) {
        return accessTypeConstraint.equals(leftOperand) &&
                operator == Operator.EQ &&
                PUBLIC_ACCESS_TYPE.equals(rightOperand) &&
                !accessTypeResolver.isPublic(context.participantAgent());
    }

    protected boolean checkOperator(Operator actual, PolicyContext context, Collection<Operator> expectedOperators) {
        if (!expectedOperators.contains(actual)) {
            context.reportProblem("Invalid operator: this constraint only allows the following operators: %s, but received '%s'.".formatted(expectedOperators, actual));
            return false;
        }
        return true;
    }

    /**
     * Extracts a {@link List} of {@link VerifiableCredential} objects from the {@link ParticipantAgent}. Credentials must be
     * stored in the agent's claims map using the "vc" key.
     */
    protected Result<List<VerifiableCredential>> getCredentialList(ParticipantAgent agent) {
        var vcListClaim = agent.getClaims().get(VC_CLAIM);

        if (vcListClaim == null) {
            return Result.failure("ParticipantAgent did not contain a '%s' claim.".formatted(VC_CLAIM));
        }
        if (!(vcListClaim instanceof List)) {
            return Result.failure("ParticipantAgent contains a '%s' claim, but the type is incorrect. Expected %s, received %s.".formatted(VC_CLAIM, List.class.getName(), vcListClaim.getClass().getName()));
        }
        var vcList = (List<VerifiableCredential>) vcListClaim;
        if (vcList.isEmpty()) {
            return Result.failure("ParticipantAgent contains a '%s' claim but it did not contain any VerifiableCredentials.".formatted(VC_CLAIM));
        }
        return Result.success(vcList);
    }

}