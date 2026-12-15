package org.eclipse.edc.dse.controlplane.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.eclipse.edc.iam.decentralizedclaims.service.verification.MultiFormatPresentationVerifier;
import org.eclipse.edc.iam.decentralizedclaims.transform.to.JwtToVerifiableCredentialTransformer;
import org.eclipse.edc.iam.decentralizedclaims.transform.to.JwtToVerifiablePresentationTransformer;
import org.eclipse.edc.iam.verifiablecredentials.VerifiableCredentialValidationServiceImpl;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.DataModelVersion;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.Issuer;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.RevocationServiceRegistry;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiablePresentation;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiablePresentationContainer;
import org.eclipse.edc.iam.verifiablecredentials.spi.validation.TrustedIssuerRegistry;
import org.eclipse.edc.jsonld.TitaniumJsonLd;
import org.eclipse.edc.jsonld.util.JacksonJsonLd;
import org.eclipse.edc.keys.spi.PublicKeyResolver;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.types.TypeManager;
import org.eclipse.edc.token.TokenValidationRulesRegistryImpl;
import org.eclipse.edc.token.TokenValidationServiceImpl;
import org.eclipse.edc.token.rules.ExpirationIssuedAtValidationRule;
import org.eclipse.edc.token.rules.HasSubjectRule;
import org.eclipse.edc.token.rules.NotBeforeValidationRule;
import org.eclipse.edc.transform.TypeTransformerRegistryImpl;
import org.eclipse.edc.verifiablecredentials.jwt.JwtPresentationVerifier;
import org.eclipse.edc.verifiablecredentials.jwt.Vcdm20JosePresentationVerifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.security.PublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.verifiablecredentials.jwt.Constants.JWT_VC_TOKEN_CONTEXT;
import static org.eclipse.edc.verifiablecredentials.jwt.Constants.JWT_VP_TOKEN_CONTEXT;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Regression test for the presentation validation fix of EDC 0.18.2 (PSMP-12384, eclipse-edc/Connector#6214).
 *
 * <p>Up to EDC 0.18.1 a presentation JWT could mix the two Verifiable Credentials Data Models: a VCDM 1.1 {@code vp} claim
 * with an empty {@code verifiableCredential} list AND the VCDM 2.0 {@code @context} with the credentials of the presentation.
 * The presentation verifier picked the VCDM 1.1 verifier (because of the {@code vp} claim), which found nothing to verify
 * and succeeded. The transformer, which reads the presentation for the policy engine, picked VCDM 2.0 (because of the
 * {@code @context}) and returned the VCDM 2.0 credentials, which were never verified. Their issuer was only compared with the
 * trusted issuers, so a credential forged in the name of the authority reached the policy engine.
 *
 * <p>The test runs a presented VP token through the same steps and the same EDC classes as the control plane:
 * {@code DefaultCredentialServiceClient} turns the token into a {@link VerifiablePresentationContainer} with the transformer
 * registry, then {@link VerifiableCredentialValidationServiceImpl} verifies it with the {@link MultiFormatPresentationVerifier}
 * built by {@code DcpCoreExtension} (JWT and VCDM 2.0 JOSE verifiers, the token rules of {@code DcpCoreExtension}, presentation
 * binding not required = the DSE default) and checks the credentials against the trusted issuers. The Linked-Data verifier
 * of the control plane is left out: it does not handle JWT presentations.
 *
 * <p>The two well-formed presentations are the controls: they must be accepted, so a rejection of the mixed ones is caused by
 * their format and not by the test setup. With EDC 0.18.1 {@link #mixed_envelopedPresentation_rejected()} fails: the forged
 * credential is accepted.
 */
class MixedVcdmPresentationTest {

    private static final String VC_V1_CONTEXT = "https://www.w3.org/2018/credentials/v1";
    private static final String VC_V2_CONTEXT = "https://www.w3.org/ns/credentials/v2";
    private static final String TYPE_CONTEXT = "test";

    private static final String AUTHORITY_DID = "did:web:authority-identityhub:api:did";
    private static final String CONSUMER_DID = "did:web:consumer-identityhub:api:did";
    private static final String ATTACKER_DID = "did:web:attacker-identityhub:api:did";
    private static final String PROVIDER_DID = "did:web:provider-identityhub:api:did";
    private static final String MEMBERSHIP_CREDENTIAL = "MembershipCredential";
    // EDC messages of the format guard (JwtToVerifiablePresentationTransformer, VerifierContext)
    private static final String TRANSFORMER_MIXED_FORMAT_ERROR = "is not a presentation of either VCDM 1.1";
    private static final String NO_VERIFIER_ERROR = "No verifier could handle the input data";

    private final Clock clock = Clock.systemUTC();
    private final Map<String, PublicKey> publicKeys = new HashMap<>();
    private ECKey authorityKey;
    private ECKey consumerKey;
    private ECKey attackerKey;
    private TypeTransformerRegistryImpl transformers;
    private MultiFormatPresentationVerifier presentationVerifier;
    private VerifiableCredentialValidationServiceImpl validationService;

    @BeforeEach
    void setUp() throws JOSEException {
        authorityKey = key(AUTHORITY_DID);
        consumerKey = key(CONSUMER_DID);
        attackerKey = key(ATTACKER_DID);   // the attacker is a participant with its own DID and key

        var monitor = mock(Monitor.class);
        var typeManager = mock(TypeManager.class);
        when(typeManager.getMapper(TYPE_CONTEXT)).thenReturn(JacksonJsonLd.createObjectMapper());

        // DcpTransformExtension: VP and VC JWTs -> VerifiablePresentation / VerifiableCredential
        transformers = new TypeTransformerRegistryImpl(monitor);
        transformers.register(new JwtToVerifiablePresentationTransformer(monitor, typeManager, TYPE_CONTEXT, new TitaniumJsonLd(monitor)));
        transformers.register(new JwtToVerifiableCredentialTransformer(monitor));

        // DcpCoreExtension: token rules and presentation verifier (edc.iam.presentation.binding.required = false)
        var rules = new TokenValidationRulesRegistryImpl();
        rules.addRule(JWT_VC_TOKEN_CONTEXT, new HasSubjectRule());
        rules.addRule(JWT_VP_TOKEN_CONTEXT, new ExpirationIssuedAtValidationRule(clock, 5, true));
        rules.addRule(JWT_VP_TOKEN_CONTEXT, new NotBeforeValidationRule(clock, 5, true));
        var tokenValidationService = new TokenValidationServiceImpl();
        PublicKeyResolver didPublicKeyResolver = keyId -> publicKeys.containsKey(keyId) ?
                Result.success(publicKeys.get(keyId)) : Result.failure("unknown key " + keyId);
        presentationVerifier = new MultiFormatPresentationVerifier(
                new JwtPresentationVerifier(typeManager, TYPE_CONTEXT, tokenValidationService, rules, didPublicKeyResolver),
                new Vcdm20JosePresentationVerifier(monitor, tokenValidationService, rules, didPublicKeyResolver, false));

        // the authority is the only trusted issuer (DSE: edc.iam.trusted-issuer.authority.id)
        var trustedIssuers = new TrustedIssuerRegistry() {
            @Override
            public void register(Issuer issuer, String credentialType) {
            }

            @Override
            public Set<String> getSupportedTypes(Issuer issuer) {
                return AUTHORITY_DID.equals(issuer.id()) ? Set.of(TrustedIssuerRegistry.WILDCARD) : Set.of();
            }
        };
        var revocation = mock(RevocationServiceRegistry.class);
        when(revocation.checkValidity(any())).thenReturn(Result.success());

        validationService = new VerifiableCredentialValidationServiceImpl(presentationVerifier, trustedIssuers, revocation, clock,
                JacksonJsonLd.createObjectMapper());
    }

    @Nested
    @DisplayName("controls: well-formed presentations")
    class Controls {

        @Test
        @DisplayName("VCDM 1.1 presentation with a credential of the authority is accepted")
        void vcdm11Presentation_accepted() throws JOSEException {
            var credential = vcdm11Credential(authorityKey, CONSUMER_DID);
            var vp = vcdm11Presentation(consumerKey, CONSUMER_DID, List.of(credential));

            var result = presentToControlPlane(vp);

            assertThat(result.succeeded()).as(result.getFailureMessages().toString()).isTrue();
            assertThat(result.getContent()).singleElement()
                    .satisfies(vc -> assertThat(vc.getType()).contains(MEMBERSHIP_CREDENTIAL));
        }

        @Test
        @DisplayName("VCDM 2.0 enveloped presentation with a credential of the authority is accepted")
        void vcdm20Presentation_accepted() throws JOSEException {
            var credential = vcdm20Credential(authorityKey, CONSUMER_DID);
            var vp = vcdm20EnvelopedPresentation(consumerKey, CONSUMER_DID, List.of(credential), null);

            var result = presentToControlPlane(vp);

            assertThat(result.succeeded()).as(result.getFailureMessages().toString()).isTrue();
            assertThat(result.getContent()).singleElement()
                    .satisfies(vc -> assertThat(vc.getType()).contains(MEMBERSHIP_CREDENTIAL));
        }

        @Test
        @DisplayName("VCDM 2.0 enveloped presentation with a forged credential is rejected")
        void vcdm20Presentation_forgedCredential_rejected() throws JOSEException {
            var forged = vcdm20Credential(forgedAuthorityKey(), ATTACKER_DID);
            var vp = vcdm20EnvelopedPresentation(attackerKey, ATTACKER_DID, List.of(forged), null);

            assertThat(presentToControlPlane(vp).failed()).isTrue();
        }
    }

    @Nested
    @DisplayName("mixed VCDM 1.1 / VCDM 2.0 presentations (fixed in EDC 0.18.2)")
    class Mixed {

        @Test
        @DisplayName("enveloped VCDM 2.0 presentation with an empty VCDM 1.1 'vp' claim: the forged credential is rejected")
        void mixed_envelopedPresentation_rejected() throws JOSEException {
            var forged = vcdm20Credential(forgedAuthorityKey(), ATTACKER_DID);
            var vp = vcdm20EnvelopedPresentation(attackerKey, ATTACKER_DID, List.of(forged), emptyVcdm11VpClaim());

            assertRejectedAsMixedFormat(vp);
        }

        @Test
        @DisplayName("VCDM 2.0 presentation with an empty VCDM 1.1 'vp' claim (example of the advisory): rejected")
        void mixed_plainPresentation_rejected() throws JOSEException {
            var forged = vcdm20Credential(forgedAuthorityKey(), ATTACKER_DID);
            var claims = vcdm20PresentationClaims(ATTACKER_DID, List.of(forged));
            claims.put("vp", emptyVcdm11VpClaim());
            var vp = sign(attackerKey, claims, "vp+jwt");

            assertRejectedAsMixedFormat(vp);
        }
    }

    /**
     * The mixed presentation must be rejected BECAUSE of its format, by both components that used to disagree: a rejection for
     * another reason (e.g. the signature of the forged credential, if both picked VCDM 2.0) would hide a lost format guard.
     */
    private void assertRejectedAsMixedFormat(String vp) {
        var result = presentToControlPlane(vp);
        assertThat(result.failed())
                .as("the forged credential of a mixed presentation reached the policy engine: %s", result.succeeded() ? result.getContent() : "")
                .isTrue();

        // the transformer (what the policy engine reads) refuses the format
        var presentation = transformers.transform(vp, VerifiablePresentation.class);
        assertThat(presentation.failed()).as("the transformer read a mixed VCDM 1.1 / 2.0 presentation").isTrue();
        assertThat(presentation.getFailureDetail()).contains(TRANSFORMER_MIXED_FORMAT_ERROR);

        // the presentation verifier alone refuses it too: no verifier handles the format (EDC 0.18.1: the VCDM 1.1 verifier
        // handled it, and its empty credential list verified successfully)
        var verification = presentationVerifier.verifyPresentation(container(vp), PROVIDER_DID);
        assertThat(verification.failed()).as("the presentation verifier accepted a mixed VCDM 1.1 / 2.0 presentation").isTrue();
        assertThat(verification.getFailureDetail()).contains(NO_VERIFIER_ERROR);
    }

    /**
     * What the control plane does with a VP token returned by the counter-party's credential service:
     * {@code DefaultCredentialServiceClient#parseJwtVp}, then {@code VerifiableCredentialValidationService#validate} with the own
     * DID as audience. Returns the credentials that are handed to the policy engine.
     */
    private Result<List<VerifiableCredential>> presentToControlPlane(String vpToken) {
        var presentation = transformers.transform(vpToken, VerifiablePresentation.class);
        if (presentation.failed()) {
            return Result.failure(presentation.getFailureDetail());
        }
        var format = presentation.getContent().getDataModelVersion() == DataModelVersion.V_2_0 ?
                CredentialFormat.VC2_0_JOSE : CredentialFormat.VC1_0_JWT;
        var container = new VerifiablePresentationContainer(vpToken, format, presentation.getContent());
        return validationService.validate(List.of(container), PROVIDER_DID, List.of())
                .map(ignored -> presentation.getContent().getCredentials());
    }

    /** The container as the control plane would build it for a VCDM 2.0 presentation (the format the transformer would see). */
    private static VerifiablePresentationContainer container(String vpToken) {
        var presentation = VerifiablePresentation.Builder.newInstance().type("VerifiablePresentation").holder(ATTACKER_DID).build();
        return new VerifiablePresentationContainer(vpToken, CredentialFormat.VC2_0_JOSE, presentation);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // tokens

    private String vcdm11Credential(ECKey issuerKey, String subject) throws JOSEException {
        var claims = registeredClaims(AUTHORITY_DID, subject);
        claims.put("vc", Map.of(
                "@context", List.of(VC_V1_CONTEXT),
                "type", List.of("VerifiableCredential", MEMBERSHIP_CREDENTIAL),
                "issuer", AUTHORITY_DID,
                "issuanceDate", Instant.now().minus(1, ChronoUnit.DAYS).toString(),
                "credentialSubject", membershipSubject(subject)));
        return sign(issuerKey, claims, null);
    }

    private String vcdm20Credential(ECKey issuerKey, String subject) throws JOSEException {
        var claims = registeredClaims(AUTHORITY_DID, subject);
        claims.put("@context", List.of(VC_V2_CONTEXT));
        claims.put("type", List.of("VerifiableCredential", MEMBERSHIP_CREDENTIAL));
        claims.put("issuer", AUTHORITY_DID);
        claims.put("validFrom", Instant.now().minus(1, ChronoUnit.DAYS).toString());
        claims.put("credentialSubject", membershipSubject(subject));
        return sign(issuerKey, claims, "vc+jwt");
    }

    private String vcdm11Presentation(ECKey holderKey, String holder, List<String> credentials) throws JOSEException {
        var claims = registeredClaims(holder, holder);
        claims.put("aud", PROVIDER_DID);
        claims.put("vp", Map.of(
                "@context", List.of(VC_V1_CONTEXT),
                "type", List.of("VerifiablePresentation"),
                "verifiableCredential", credentials));
        return sign(holderKey, claims, null);
    }

    /**
     * VCDM 2.0 presentation in an {@code EnvelopedVerifiablePresentation}, both signed by the holder.
     * {@code vpClaim} != null adds a VCDM 1.1 {@code vp} claim to the envelope: the mixed presentation.
     */
    private String vcdm20EnvelopedPresentation(ECKey holderKey, String holder, List<String> credentials, Map<String, Object> vpClaim)
            throws JOSEException {
        var inner = sign(holderKey, vcdm20PresentationClaims(holder, credentials), "vp+jwt");
        var claims = registeredClaims(holder, holder);
        claims.put("aud", PROVIDER_DID);
        claims.put("@context", List.of(VC_V2_CONTEXT));
        claims.put("type", "EnvelopedVerifiablePresentation");
        claims.put("id", "data:application/vp+jwt," + inner);
        if (vpClaim != null) {
            claims.put("vp", vpClaim);
        }
        return sign(holderKey, claims, "vp+jwt");
    }

    private Map<String, Object> vcdm20PresentationClaims(String holder, List<String> credentials) {
        var claims = registeredClaims(holder, holder);
        claims.put("aud", PROVIDER_DID);
        claims.put("@context", List.of(VC_V2_CONTEXT));
        claims.put("type", "VerifiablePresentation");
        claims.put("holder", holder);
        claims.put("verifiableCredential", credentials.stream()
                .map(vc -> Map.of("type", "EnvelopedVerifiableCredential", "id", "data:application/vc+jwt," + vc))
                .toList());
        return claims;
    }

    private static Map<String, Object> emptyVcdm11VpClaim() {
        return Map.of(
                "@context", List.of(VC_V1_CONTEXT),
                "type", List.of("VerifiablePresentation"),
                "verifiableCredential", List.of());
    }

    private static Map<String, Object> membershipSubject(String subject) {
        return Map.of("id", subject, "name", "attacker-or-member",
                "membership", Map.of("membershipType", "FullMember", "since", "2025-07-16T10:02:31Z"));
    }

    private Map<String, Object> registeredClaims(String issuer, String subject) {
        var now = Instant.now();
        var claims = new HashMap<String, Object>();
        claims.put("iss", issuer);
        claims.put("sub", subject);
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("iat", Date.from(now));
        claims.put("nbf", Date.from(now.minus(1, ChronoUnit.MINUTES)));
        claims.put("exp", Date.from(now.plus(5, ChronoUnit.MINUTES)));
        return claims;
    }

    private static String sign(ECKey key, Map<String, Object> claims, String type) throws JOSEException {
        var header = new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(key.getKeyID());
        if (type != null) {
            header.type(new JOSEObjectType(type));
        }
        var builder = new JWTClaimsSet.Builder();
        claims.forEach(builder::claim);
        var jwt = new SignedJWT(header.build(), builder.build());
        jwt.sign(new ECDSASigner(key));
        return jwt.serialize();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // keys: published in the DID documents (resolved by key id), as the DID resolver of the control plane does

    private ECKey key(String did) throws JOSEException {
        var key = new ECKeyGenerator(Curve.P_256).keyID(did + "#key-1").generate();
        publicKeys.put(key.getKeyID(), key.toPublicKey());
        return key;
    }

    /** A key of the attacker that claims to be the authority's key: its public key is not in the authority's DID document. */
    private ECKey forgedAuthorityKey() throws JOSEException {
        return new ECKeyGenerator(Curve.P_256).keyID(AUTHORITY_DID + "#key-1").generate();
    }
}
