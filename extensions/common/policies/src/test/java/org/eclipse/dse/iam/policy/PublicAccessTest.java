package org.eclipse.dse.iam.policy;

import org.eclipse.edc.dse.common.DseNamespaceConfig;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialSubject;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.Issuer;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.participant.spi.ParticipantAgent;
import org.eclipse.edc.participant.spi.ParticipantAgentPolicyContext;
import org.eclipse.edc.policy.engine.spi.PolicyContextImpl;
import org.eclipse.edc.policy.model.Action;
import org.eclipse.edc.policy.model.AndConstraint;
import org.eclipse.edc.policy.model.AtomicConstraint;
import org.eclipse.edc.policy.model.Constraint;
import org.eclipse.edc.policy.model.LiteralExpression;
import org.eclipse.edc.policy.model.Operator;
import org.eclipse.edc.policy.model.OrConstraint;
import org.eclipse.edc.policy.model.Permission;
import org.eclipse.edc.policy.model.Policy;
import org.eclipse.edc.policy.model.Prohibition;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static java.util.Collections.emptyMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.dse.iam.policy.AbstractDynamicCredentialConstraintFunction.VC_CLAIM;
import static org.eclipse.dse.iam.policy.CatalogDiscoveryPolicyContext.CATALOG_DISCOVERY_SCOPE;
import static org.eclipse.dse.iam.policy.PolicyConstants.MEMBERSHIP_CREDENTIAL_TYPE;
import static org.eclipse.dse.iam.policy.PolicyConstants.VISIBILITY_CREDENTIAL_TYPE;
import static org.eclipse.edc.connector.controlplane.catalog.spi.policy.CatalogPolicyContext.CATALOG_SCOPE;
import static org.eclipse.edc.connector.controlplane.contract.spi.policy.ContractNegotiationPolicyContext.NEGOTIATION_SCOPE;
import static org.eclipse.edc.connector.controlplane.contract.spi.policy.TransferProcessPolicyContext.TRANSFER_SCOPE;

class PublicAccessTest {

    private static final PolicyConstants POLICY_CONSTANTS = new PolicyConstants(new DseNamespaceConfig(
            "https://w3id.org/dse/v0.0.1/ns/",
            "dse-policy",
            "https://w3id.org/dse/policy/"
    ));
    private static final String ACCESS_TYPE_OPERAND = POLICY_CONSTANTS.getDseAccessTypeConstraint();
    private static final String COUNTRY_OPERAND = POLICY_CONSTANTS.getDseGenericClaimConstraint() + ".$.MembershipCredential.country";

    @Test
    void accessTypeConstraint_shouldTargetMembershipCredentialGenericClaim() {
        assertThat(ACCESS_TYPE_OPERAND).isEqualTo("https://w3id.org/dse/policy/GenericClaim.$.MembershipCredential.accessType");
    }

    @Nested
    class Resolver {

        private final AccessTypeResolver resolver = new AccessTypeResolver();

        @Test
        void shouldBePublic_whenMembershipClaimIsPublic() {
            assertThat(resolver.isPublic(agent(membership(Map.of("accessType", "public"))))).isTrue();
        }

        @Test
        void shouldBePublic_whenClaimIsExpandedIri() {
            assertThat(resolver.isPublic(agent(membership(Map.of("https://w3id.org/dse/accessType", "public"))))).isTrue();
        }

        @Test
        void shouldBePrivate_whenClaimIsMissing() {
            assertThat(resolver.isPublic(agent(membership(Map.of("companySegment", "Airlines"))))).isFalse();
        }

        @Test
        void shouldBePrivate_whenClaimIsPrivate() {
            assertThat(resolver.isPublic(agent(membership(Map.of("accessType", "private"))))).isFalse();
        }

        @Test
        void shouldBePrivate_whenClaimIsOnAnotherCredential() {
            assertThat(resolver.isPublic(agent(credential(VISIBILITY_CREDENTIAL_TYPE, Map.of("accessType", "public"))))).isFalse();
        }

        @Test
        void shouldBePrivate_whenNoCredentials() {
            assertThat(resolver.isPublic(new ParticipantAgent("did:web:p", emptyMap(), emptyMap()))).isFalse();
        }
    }

    @Nested
    class PreValidator {

        private final PublicAccessPreValidator<TestPolicyContext> validator = new PublicAccessPreValidator<>(POLICY_CONSTANTS);

        @Test
        void shouldAllowPrivateParticipant_whenPolicyIsNotOptedIn() {
            var context = context(membership(Map.of("companySegment", "Airlines")), NEGOTIATION_SCOPE);

            assertThat(validator.apply(policy(constraint(COUNTRY_OPERAND, Operator.EQ, "PT")), context)).isTrue();
            assertThat(context.getProblems()).isEmpty();
        }

        @Test
        void shouldRejectPublicParticipant_whenPolicyIsNotOptedIn() {
            var context = publicContext();

            assertThat(validator.apply(policy(constraint(COUNTRY_OPERAND, Operator.EQ, "PT")), context)).isFalse();
            assertThat(context.getProblems()).isNotEmpty();
        }

        @Test
        void shouldRejectPublicParticipant_whenPolicyHasNoConstraint() {
            assertThat(validator.apply(Policy.Builder.newInstance().build(), publicContext())).isFalse();
        }

        @Test
        void shouldAllowPublicParticipant_whenPolicyIsOptedIn() {
            assertThat(validator.apply(policy(constraint(ACCESS_TYPE_OPERAND, Operator.EQ, "public")), publicContext())).isTrue();
        }

        @Test
        void shouldAllowPublicParticipant_whenOptInIsNested() {
            var nested = AndConstraint.Builder.newInstance()
                    .constraint(constraint(COUNTRY_OPERAND, Operator.EQ, "PT"))
                    .constraint(OrConstraint.Builder.newInstance()
                            .constraint(constraint(ACCESS_TYPE_OPERAND, Operator.EQ, "public"))
                            .build())
                    .build();

            assertThat(validator.apply(policy(nested), publicContext())).isTrue();
        }

        @Test
        void shouldRejectPublicParticipant_whenOptInIsInProhibition() {
            var policy = Policy.Builder.newInstance()
                    .prohibition(Prohibition.Builder.newInstance()
                            .action(Action.Builder.newInstance().type("use").build())
                            .constraint(constraint(ACCESS_TYPE_OPERAND, Operator.EQ, "public"))
                            .build())
                    .build();

            assertThat(validator.apply(policy, publicContext())).isFalse();
        }

        @Test
        void shouldRejectPublicParticipant_whenConstraintDoesNotGrantPublicAccess() {
            assertThat(validator.apply(policy(constraint(ACCESS_TYPE_OPERAND, Operator.NEQ, "public")), publicContext())).isFalse();
            assertThat(validator.apply(policy(constraint(ACCESS_TYPE_OPERAND, Operator.EQ, "private")), publicContext())).isFalse();
        }

        private TestPolicyContext publicContext() {
            return context(membership(Map.of("accessType", "public")), NEGOTIATION_SCOPE);
        }
    }

    @Nested
    class GenericClaimFunction {

        private final JsonPathCredentialConstraintFunction<TestPolicyContext> function = new JsonPathCredentialConstraintFunction<>(POLICY_CONSTANTS);

        @ParameterizedTest
        @ValueSource(strings = { CATALOG_SCOPE, CATALOG_DISCOVERY_SCOPE, NEGOTIATION_SCOPE, TRANSFER_SCOPE })
        void shouldSatisfyAccessTypeConstraint_forPrivateParticipant(String scope) {
            var context = context(membership(Map.of("companySegment", "Airlines")), scope);

            assertThat(function.evaluate(ACCESS_TYPE_OPERAND, Operator.EQ, "public", null, context)).isTrue();
        }

        @Test
        void shouldEvaluateNonOptInAccessTypeConstraints_forPrivateParticipant() {
            var context = context(membership(Map.of("accessType", "private")), NEGOTIATION_SCOPE);

            assertThat(function.evaluate(ACCESS_TYPE_OPERAND, Operator.NEQ, "private", null, context)).isFalse();
            assertThat(function.evaluate(ACCESS_TYPE_OPERAND, Operator.IN, "['public']", null, context)).isFalse();
            assertThat(function.evaluate(ACCESS_TYPE_OPERAND, Operator.EQ, "other", null, context)).isFalse();
            assertThat(function.evaluate(ACCESS_TYPE_OPERAND, Operator.EQ, "private", null, context)).isTrue();
        }

        @Test
        void shouldEvaluateNonOptInAccessTypeConstraints_forPrivateParticipantWithoutClaim() {
            var context = context(membership(Map.of("companySegment", "Airlines")), NEGOTIATION_SCOPE);

            assertThat(function.evaluate(ACCESS_TYPE_OPERAND, Operator.NEQ, "private", null, context)).isFalse();
            assertThat(context.getProblems()).isNotEmpty();
        }

        @Test
        void shouldSatisfyAccessTypeConstraint_forPublicParticipant() {
            var context = context(membership(Map.of("accessType", "public")), NEGOTIATION_SCOPE);

            assertThat(function.evaluate(ACCESS_TYPE_OPERAND, Operator.EQ, "public", null, context)).isTrue();
        }

        @Test
        void shouldNotBypassOtherConstraints_forPrivateParticipant() {
            var context = context(membership(Map.of("country", "FR")), NEGOTIATION_SCOPE);

            assertThat(function.evaluate(COUNTRY_OPERAND, Operator.EQ, "PT", null, context)).isFalse();
        }

        @Test
        void shouldEvaluateOtherConstraints_forPublicParticipant() {
            var context = context(membership(Map.of("accessType", "public", "country", "FR")), NEGOTIATION_SCOPE);

            assertThat(function.evaluate(COUNTRY_OPERAND, Operator.EQ, "PT", null, context)).isFalse();
            assertThat(function.evaluate(COUNTRY_OPERAND, Operator.EQ, "FR", null, context)).isTrue();
        }
    }

    private static Policy policy(Constraint constraint) {
        return Policy.Builder.newInstance()
                .permission(Permission.Builder.newInstance()
                        .action(Action.Builder.newInstance().type("use").build())
                        .constraint(constraint)
                        .build())
                .build();
    }

    private static AtomicConstraint constraint(String left, Operator operator, String right) {
        return AtomicConstraint.Builder.newInstance()
                .leftExpression(new LiteralExpression(left))
                .operator(operator)
                .rightExpression(new LiteralExpression(right))
                .build();
    }

    private static TestPolicyContext context(VerifiableCredential credential, String scope) {
        return new TestPolicyContext(agent(credential), scope);
    }

    private static ParticipantAgent agent(VerifiableCredential credential) {
        return new ParticipantAgent("did:web:participant", Map.of(VC_CLAIM, List.of(credential)), emptyMap());
    }

    private static VerifiableCredential membership(Map<String, Object> claims) {
        return credential(MEMBERSHIP_CREDENTIAL_TYPE, claims);
    }

    private static VerifiableCredential credential(String type, Map<String, Object> claims) {
        return VerifiableCredential.Builder.newInstance()
                .type(type)
                .issuer(new Issuer("did:web:authority"))
                .issuanceDate(Instant.now())
                .credentialSubject(CredentialSubject.Builder.newInstance()
                        .claims(claims)
                        .id("did:web:subject")
                        .build())
                .build();
    }

    private static class TestPolicyContext extends PolicyContextImpl implements ParticipantAgentPolicyContext {

        private final ParticipantAgent participantAgent;
        private final String scope;

        TestPolicyContext(ParticipantAgent participantAgent, String scope) {
            this.participantAgent = participantAgent;
            this.scope = scope;
        }

        @Override
        public ParticipantAgent participantAgent() {
            return participantAgent;
        }

        @Override
        public String scope() {
            return scope;
        }
    }
}
