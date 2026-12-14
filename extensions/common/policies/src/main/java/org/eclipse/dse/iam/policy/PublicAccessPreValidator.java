package org.eclipse.dse.iam.policy;

import org.eclipse.edc.participant.spi.ParticipantAgentPolicyContext;
import org.eclipse.edc.policy.engine.spi.PolicyValidatorRule;
import org.eclipse.edc.policy.model.AtomicConstraint;
import org.eclipse.edc.policy.model.Constraint;
import org.eclipse.edc.policy.model.LiteralExpression;
import org.eclipse.edc.policy.model.MultiplicityConstraint;
import org.eclipse.edc.policy.model.Operator;
import org.eclipse.edc.policy.model.Policy;

import static org.eclipse.dse.iam.policy.PolicyConstants.PUBLIC_ACCESS_TYPE;

/**
 * Hides every policy from public participants unless the policy explicitly opts in with the access type constraint
 * ({@code GenericClaim.$.MembershipCredential.accessType eq public}). Private participants are not affected.
 * <p>
 * Registered as a pre-validator because it must see the whole policy, before constraints are filtered by scope.
 */
public class PublicAccessPreValidator<C extends ParticipantAgentPolicyContext> implements PolicyValidatorRule<C> {

    private final AccessTypeResolver accessTypeResolver = new AccessTypeResolver();
    private final String accessTypeConstraint;

    public PublicAccessPreValidator(PolicyConstants policyConstants) {
        this.accessTypeConstraint = policyConstants.getDseAccessTypeConstraint();
    }

    @Override
    public Boolean apply(Policy policy, C context) {
        if (!accessTypeResolver.isPublic(context.participantAgent())) {
            return true;
        }

        var optedIn = policy.getPermissions().stream()
                .flatMap(permission -> permission.getConstraints().stream())
                .anyMatch(this::allowsPublicAccess);
        if (!optedIn) {
            context.reportProblem("Policy is not available to public participants");
        }
        return optedIn;
    }

    private boolean allowsPublicAccess(Constraint constraint) {
        if (constraint instanceof MultiplicityConstraint multiplicity) {
            return multiplicity.getConstraints().stream().anyMatch(this::allowsPublicAccess);
        }
        return constraint instanceof AtomicConstraint atomic &&
                atomic.getOperator() == Operator.EQ &&
                atomic.getLeftExpression() instanceof LiteralExpression left &&
                accessTypeConstraint.equals(left.getValue()) &&
                atomic.getRightExpression() instanceof LiteralExpression right &&
                PUBLIC_ACCESS_TYPE.equals(right.getValue());
    }
}
