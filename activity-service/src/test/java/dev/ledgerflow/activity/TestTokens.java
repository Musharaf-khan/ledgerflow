package dev.ledgerflow.activity;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;

/** Signs real tokens with a throwaway key, so tests go through the real JWT checks. */
final class TestTokens {
    static final KeyPair TRUSTED = newKeyPair();
    static final KeyPair UNTRUSTED = newKeyPair();

    private TestTokens() {}

    static String customer(String subject) {
        return sign(TRUSTED, subject, List.of("CUSTOMER"), "ledgerflow", Instant.now().plusSeconds(300));
    }

    static String operator() {
        return sign(TRUSTED, "ops-1", List.of("OPERATOR"), "ledgerflow", Instant.now().plusSeconds(300));
    }

    static String sign(KeyPair keys, String subject, List<String> roles, String audience, Instant expires) {
        try {
            var claims = new JWTClaimsSet.Builder().subject(subject).issuer("ledgerflow-dev").audience(audience)
                    .claim("roles", roles).issueTime(new Date()).expirationTime(Date.from(expires)).build();
            var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
            jwt.sign(new RSASSASigner(keys.getPrivate()));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String publicKeyLocation() {
        try {
            Path file = Files.createTempFile("ledgerflow-test", ".pem");
            file.toFile().deleteOnExit();
            Files.writeString(file, "-----BEGIN PUBLIC KEY-----\n"
                    + Base64.getMimeEncoder().encodeToString(TRUSTED.getPublic().getEncoded())
                    + "\n-----END PUBLIC KEY-----\n");
            return file.toUri().toString();
        } catch (java.io.IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static KeyPair newKeyPair() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
