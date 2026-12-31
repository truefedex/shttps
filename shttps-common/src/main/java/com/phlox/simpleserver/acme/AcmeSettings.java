package com.phlox.simpleserver.acme;

import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.ddns.ExternalHost;
import com.phlox.simpleserver.tls.GeneratedCertificate;

import org.jetbrains.annotations.Nullable;

/**
 * What the user is editing about the certificate of Let's Encrypt: the text of the fields as it is,
 * checked and stored in one go. Shared by the applications so that they agree on what is acceptable.
 */
public final class AcmeSettings {
    public enum Problem {
        /** No domain name, or one there are no certificates for, such as an IP address. */
        NO_DOMAIN_NAME,
        /** {@link AcmeValidation#DNS}: not a name at DuckDNS, deSEC or Cloudflare, or without its token. */
        NO_DNS_SERVICE,
        /** {@link AcmeValidation#CNAME}: no name to be sent on to, or the domain name itself. */
        BAD_ALIAS,
        /** The same: no token for it. */
        NO_ALIAS_TOKEN
    }

    public AcmeValidation validation;
    /** For {@link AcmeValidation#CNAME}: the name at DuckDNS or deSEC. */
    public String alias;
    public String aliasToken;

    public static AcmeSettings load(SHTTPSConfig config) {
        AcmeSettings result = new AcmeSettings();
        result.validation = AcmeValidation.of(config);
        result.alias = config.getAcmeAlias();
        result.aliasToken = config.getAcmeAliasToken();
        return result;
    }

    /** For storing it on another thread while the user may go on editing. */
    public AcmeSettings copy() {
        AcmeSettings result = new AcmeSettings();
        result.validation = validation;
        result.alias = alias;
        result.aliasToken = aliasToken;
        return result;
    }

    /** The name as it would be stored, or null if the field is empty or holds something else. */
    public @Nullable String getNormalizedAlias() {
        String name = ExternalHost.normalize(alias);
        if (name == null) return null;
        //whoever copies it from the record they have created
        if (name.startsWith(DnsTxtRecord.LABEL + ".")) name = name.substring(DnsTxtRecord.LABEL.length() + 1);
        return isDomainName(name) ? name : null;
    }

    public @Nullable Problem check(SHTTPSConfig config) {
        String host = config.getExternalHost();
        //an underscore is fine for DNS but not in a certificate
        if (!isDomainName(host) || !GeneratedCertificate.canContain(host)) return Problem.NO_DOMAIN_NAME;
        switch (validation) {
            case DNS:
                return DnsTxtRecord.isPossible(config) ? null : Problem.NO_DNS_SERVICE;
            case CNAME:
                String name = getNormalizedAlias();
                if (name == null || name.equals(host)) return Problem.BAD_ALIAS;
                return aliasToken.trim().isEmpty() ? Problem.NO_ALIAS_TOKEN : null;
            default:
                return null;
        }
    }

    /** Also compares what is stored but not in use, unlike {@link #isChangedFrom}. */
    public boolean isSameAs(AcmeSettings other) {
        return validation == other.validation && alias.equals(other.alias) && aliasToken.equals(other.aliasToken);
    }

    /** Whether {@link #save} would make a difference to what {@link #load} has returned before. */
    public boolean isChangedFrom(AcmeSettings old) {
        if (validation != old.validation) return true;
        return validation == AcmeValidation.CNAME &&
                (!old.alias.equals(getNormalizedAlias()) || !old.aliasToken.equals(aliasToken.trim()));
    }

    /**
     * Stores what {@link #check} had nothing against. If something was changed, that has to be
     * followed by {@link com.phlox.simpleserver.SHTTPSApp#onAcmeSettingsChanged}.
     */
    public void save(SHTTPSConfig config) {
        if (!validation.id.equals(config.getAcmeValidation())) config.setAcmeValidation(validation.id);
        if (validation != AcmeValidation.CNAME) return;
        String name = getNormalizedAlias();
        if (name == null) throw new IllegalStateException("Not checked");
        if (!name.equals(config.getAcmeAlias())) config.setAcmeAlias(name);
        String token = aliasToken.trim();
        if (!token.equals(config.getAcmeAliasToken())) config.setAcmeAliasToken(token);
    }

    /** The name of the CNAME record the user has to create. */
    public static String getRecordName(SHTTPSConfig config) {
        return DnsTxtRecord.LABEL + "." + config.getExternalHost();
    }

    /** What that record has to lead to, or null without a usable name. */
    public @Nullable String getRecordValue() {
        String name = getNormalizedAlias();
        return name == null ? null : DnsTxtRecord.LABEL + "." + name;
    }

    /** @return "DuckDNS", "deSEC" or "Cloudflare", for showing it, or null if the name is not known to be theirs */
    public static @Nullable String getServiceName(SHTTPSConfig config) {
        return DnsTxtRecord.isPossible(config) ? DnsTxtRecord.getDisplayName(config.getDdnsProvider()) : null;
    }

    /** Rather than an address or a name of the local network. */
    private static boolean isDomainName(String host) {
        int dot = host.lastIndexOf('.');
        return dot > 0 && !host.substring(dot + 1).matches("[0-9]+");
    }
}
