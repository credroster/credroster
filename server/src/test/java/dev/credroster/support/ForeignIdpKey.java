package dev.credroster.support;

import io.micronaut.context.annotation.Requires;
import io.micronaut.security.token.jwt.signature.rsa.RSASignatureConfiguration;
import jakarta.inject.Singleton;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

/**
 * Stands in for the identity provider's signing key: Micronaut trusts it for every JWT, the way it trusts the provider's
 * {@code jwks_uri} in a real deployment. Tests sign tokens with {@link #privateKey()} to act as the provider. Only on
 * when a test sets {@code credroster.test.foreign-idp=true}.
 */
@Singleton
@Requires(property = "credroster.test.foreign-idp", value = "true")
public class ForeignIdpKey implements RSASignatureConfiguration {

    private final KeyPair pair;

    public ForeignIdpKey() throws NoSuchAlgorithmException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        this.pair = generator.generateKeyPair();
    }

    @Override
    public RSAPublicKey getPublicKey() {
        return (RSAPublicKey) pair.getPublic();
    }

    public RSAPrivateKey privateKey() {
        return (RSAPrivateKey) pair.getPrivate();
    }
}
