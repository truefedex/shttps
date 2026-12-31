package com.phlox.server;

import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.X509ExtendedKeyManager;

/**
 * Serves the certificate of a key store that can be exchanged while the server runs. Handshakes that
 * have not chosen yet get the new one, established connections notice nothing.
 * <p>
 * A handshake asks three times: for an alias, its chain and its key. The aliases carry a number, so
 * that all three answers come from the same key store even if it is replaced in between.
 */
final class ReplaceableKeyManager extends X509ExtendedKeyManager {
    private static final class Generation {
        final int number;
        final X509ExtendedKeyManager keys;
        final Generation previous;

        Generation(int number, X509ExtendedKeyManager keys, Generation previous) {
            this.number = number;
            this.keys = keys;
            this.previous = previous;
        }
    }

    /** What clients that ask for one particular protocol get instead. */
    static final class Special {
        private static final String PREFIX = "special";
        private static final AtomicInteger COUNTER = new AtomicInteger();

        final String protocol;
        private final X509ExtendedKeyManager keys;
        private final ProtocolNegotiator negotiator;
        //of its own, for a handshake that began with the one before
        private final String prefix = PREFIX + COUNTER.incrementAndGet() + ".";

        Special(String protocol, KeyStore keyStore, String keyPassword, ProtocolNegotiator negotiator)
                throws GeneralSecurityException {
            this.protocol = protocol;
            this.keys = open(keyStore, keyPassword);
            this.negotiator = negotiator;
        }
    }

    private volatile Generation current;
    volatile Special special;

    ReplaceableKeyManager(KeyStore keyStore, String keyPassword) throws GeneralSecurityException {
        current = new Generation(0, open(keyStore, keyPassword), null);
    }

    synchronized void replace(KeyStore keyStore, String keyPassword) throws GeneralSecurityException {
        Generation old = current;
        //one back is enough for a handshake under way, and more would never be let go of
        current = new Generation(old.number + 1, open(keyStore, keyPassword),
                new Generation(old.number, old.keys, null));
    }

    private static X509ExtendedKeyManager open(KeyStore keyStore, String keyPassword) throws GeneralSecurityException {
        KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        factory.init(keyStore, keyPassword.toCharArray());
        for (KeyManager manager : factory.getKeyManagers()) {
            if (manager instanceof X509ExtendedKeyManager) return (X509ExtendedKeyManager) manager;
        }
        throw new GeneralSecurityException("No suitable key manager");
    }

    private static String toAlias(Generation generation, String alias) {
        return alias == null ? null : generation.number + "." + alias;
    }

    private static Generation find(Generation newest, String alias) {
        int dot = alias.indexOf('.');
        String number = dot < 0 ? "" : alias.substring(0, dot);
        for (Generation g = newest; g != null; g = g.previous) {
            if (Integer.toString(g.number).equals(number)) return g;
        }
        return null;
    }

    private static String original(String alias) {
        return alias.substring(alias.indexOf('.') + 1);
    }

    @Override
    public String chooseServerAlias(String keyType, Principal[] issuers, Socket socket) {
        Special s = special;
        if (s != null && s.negotiator.isRequested(socket, s.protocol)) {
            String alias = s.keys.chooseServerAlias(keyType, issuers, socket);
            return alias == null ? null : s.prefix + alias;
        }
        Generation g = current;
        return toAlias(g, g.keys.chooseServerAlias(keyType, issuers, socket));
    }

    @Override
    public String chooseEngineServerAlias(String keyType, Principal[] issuers, SSLEngine engine) {
        Generation g = current;
        return toAlias(g, g.keys.chooseEngineServerAlias(keyType, issuers, engine));
    }

    @Override
    public String[] getServerAliases(String keyType, Principal[] issuers) {
        Generation g = current;
        String[] aliases = g.keys.getServerAliases(keyType, issuers);
        if (aliases == null) return null;
        String[] result = new String[aliases.length];
        for (int i = 0; i < aliases.length; i++) result[i] = toAlias(g, aliases[i]);
        return result;
    }

    @Override
    public X509Certificate[] getCertificateChain(String alias) {
        Special s = special;
        if (s != null && alias != null && alias.startsWith(s.prefix)) {
            return s.keys.getCertificateChain(original(alias));
        }
        Generation g = alias == null ? null : find(current, alias);
        return g == null ? null : g.keys.getCertificateChain(original(alias));
    }

    @Override
    public PrivateKey getPrivateKey(String alias) {
        Special s = special;
        if (s != null && alias != null && alias.startsWith(s.prefix)) {
            return s.keys.getPrivateKey(original(alias));
        }
        Generation g = alias == null ? null : find(current, alias);
        return g == null ? null : g.keys.getPrivateKey(original(alias));
    }

    @Override
    public String[] getClientAliases(String keyType, Principal[] issuers) {
        return null;
    }

    @Override
    public String chooseClientAlias(String[] keyType, Principal[] issuers, Socket socket) {
        return null;
    }
}
