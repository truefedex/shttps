package com.phlox.simpleserver;

import com.phlox.server.handlers.router.middleware.impl.CORSMiddleware;
import com.phlox.server.handlers.router.middleware.impl.CustomHeadersMiddleware;
import com.phlox.server.handlers.router.middleware.impl.RedirectsMiddleware;
import com.phlox.server.utils.HTTPUtils;
import com.phlox.server.utils.MultiMap;
import com.phlox.server.utils.docfile.DocumentFile;
import com.phlox.simpleserver.auth.User;
import com.phlox.simpleserver.channels.ChannelDefinition;
import com.phlox.simpleserver.acme.AcmeUpdater;
import com.phlox.simpleserver.ddns.DdnsProvider;
import com.phlox.simpleserver.mdns.LanName;
import com.phlox.simpleserver.exec.CgiType;
import com.phlox.simpleserver.handlers.HandlersUtils;
import com.phlox.simpleserver.screenshare.ScreenStreamQuality;
import com.phlox.simpleserver.utils.Utils;


import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jetbrains.annotations.Nullable;

import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import proguard.annotation.Keep;

@SuppressWarnings("DeprecatedIsStillUsed")
public interface SHTTPSConfig {
    int CONFIG_VERSION = 6;
    String KEY_ROOT_DIR = "root_dir";
    String KEY_RENDER_FOLDERS = "render_folders";
    String KEY_ALLOW_EDITING = "allow_editing";
    String KEY_PORT = "port";
    @Deprecated String KEY_USE_BASIC_AUTH = "use_basic_auth";
    String KEY_USERNAME = "username";
    String KEY_PASSWORD = "password";
    String KEY_REDIRECT_TO_INDEX = "redirect_to_index";
    String KEY_USE_TLS = "use_tls";
    String KEY_TLS_CERT = "tls_cert";
    String KEY_TLS_CERT_KEYSTORE_PASS = "tls_cert_pass";
    String KEY_TLS_CERT_KEY_PASS = "tls_key_pass";
    String KEY_TLS_GENERATED_CERT = "tls_generated_cert";
    String KEY_TLS_GENERATED_KEY = "tls_generated_key";
    String KEY_ACME_ENABLED = "acme_enabled";
    String KEY_ACME_TERMS_ACCEPTED = "acme_terms_accepted";
    String KEY_ACME_DIRECTORY = "acme_directory";
    String KEY_ACME_VALIDATION = "acme_validation";
    String KEY_ACME_ALIAS = "acme_alias";
    String KEY_ACME_ALIAS_TOKEN = "acme_alias_token";
    String KEY_ACME_ACCOUNT_KEY = "acme_account_key";
    String KEY_ACME_CERT = "acme_cert";
    String KEY_ACME_KEY = "acme_key";
    /** Not part of an export, see {@link #getAcmeState()}. */
    String KEY_ACME_STATE = "acme_state";
    /** Not part of an export, see {@link #getAcmePending()}. */
    String KEY_ACME_PENDING = "acme_pending";
    String KEY_ALLOWED_NETWORK_INTERFACES = "allowed_network_interfaces";
    String KEY_WHITE_LIST_MODE = "white_list_mode";
    String KEY_WHITE_LIST_OF_IPS = "white_list_of_ips";
    @Deprecated String KEY_CUSTOM_HEADERS = "custom_headers";
    String KEY_DATABASE_ENABLED = "database_enabled";
    String KEY_DATABASE_PATH = "database_path";
    String KEY_ALLOW_DATABASE_TABLE_DATA_EDITING_API = "allow_database_table_data_editing_api";
    String KEY_ALLOW_DATABASE_CUSTOM_SQL_REMOTE_API = "allow_database_custom_sql_remote_api";
    String KEY_DB_TRANSACTION_MAX_LIFETIME_MS = "db_transaction_max_lifetime_ms";
    String KEY_DB_TRANSACTION_INACTIVITY_TIMEOUT_MS = "db_transaction_inactivity_timeout_ms";
    String KEY_REDIRECT_RULES = "redirect_rules";
    String KEY_CONFIG_VERSION = "config_version";
    String KEY_AUTH_MODE = "auth_mode";
    String KEY_USERS = "users";
    String KEY_STORE_USERS_IN_DATABASE = "store_users_in_database";
    /**
     * Further names requests may be for while {@link #KEY_VERIFY_HOST} is on, separated by commas.
     * To be read through {@link com.phlox.simpleserver.ddns.HostVerification}.
     */
    String KEY_HOST = "host";
    String KEY_VERIFY_HOST = "verify_host";
    /**
     * The name the server is reachable by from the internet. Not to be entered in
     * {@link #KEY_HOST} as well.
     */
    String KEY_EXTERNAL_HOST = "external_host";
    String KEY_EXTERNAL_PORT = "external_port";
    /** Whether to have the router open {@link #KEY_EXTERNAL_PORT} while the server runs. */
    String KEY_UPNP_ENABLED = "upnp_enabled";
    /** The name in the local network, "myservice.local"; see {@link com.phlox.simpleserver.mdns.LanName}. */
    String KEY_LAN_NAME = "lan_name";
    String KEY_DDNS_ENABLED = "ddns_enabled";
    String KEY_DDNS_PROVIDER = "ddns_provider";
    String KEY_DDNS_SERVER = "ddns_server";
    String KEY_DDNS_USERNAME = "ddns_username";
    String KEY_DDNS_SECRET = "ddns_secret";
    String KEY_DDNS_URL = "ddns_url";
    String KEY_DDNS_WIFI_ONLY = "ddns_wifi_only";
    /** What was last sent to the provider. Not a setting, so it is left out of an export. */
    String KEY_DDNS_STATE = "ddns_state";
    String KEY_ALLOW_USER_REGISTRATION = "allow_user_registration";
    String KEY_DEFAULT_ROLE_FOR_NEW_USER = "default_new_user_role";
    String KEY_GLOBAL_RATE_LIMIT = "global_rate_limit";
    String KEY_RATE_LIMITER_TRUST_IP_HEADERS = "rate_limiter_trust_ip_headers";
    String KEY_NEW_USER_DIR_PATTERN = "new_user_dir_pattern";
    String KEY_ENABLE_CGI = "enable_cgi";
    String KEY_CGI_FOLDER = "cgi_folder";
    String KEY_CGI_PATH_PREFIX = "cgi_path_prefix";
    String KEY_CGI_TYPES = "cgi_types";
    String KEY_CORS_RULES = "cors_rules";
    String KEY_DEFAULT_TEXT_CHARSET = "default_text_charset";
    String KEY_HEADERS_OVERRIDES = "headers_overrides";
    String KEY_COMPRESSION = "compression";
    String KEY_FILE_CACHE_MAX_AGE = "file_cache_max_age";
    String KEY_FILE_CACHE_PRIVATE = "file_cache_private";
    String KEY_WEBDAV_SUPPORT = "webdav_support";
    String KEY_ATOMIC_UPLOADS = "atomic_uploads";
    String KEY_SCREEN_SHARE = "screen_share";
    String KEY_SCREEN_MONITOR = "screen_monitor";
    /**
     * Deliberately the same string the Android build has always written into its own preferences,
     * so that hoisting this setting up here left every stored value where it was.
     */
    String KEY_ALLOW_REMOTE_CONTROL = "allow_remote_control";
    String KEY_SCREEN_SHARE_CONFIRM = "screen_share_confirm";
    String KEY_SCREEN_SHARE_MAX_QUALITY = "screen_share_max_quality";

    /** {@link #getScreenMonitor()} value meaning "whichever display is primary right now". */
    int SCREEN_MONITOR_PRIMARY = -1;
    String KEY_CHANNELS_ENABLED = "channels_enabled";
    String KEY_ALLOW_DYNAMIC_CHANNEL_CREATION = "allow_dynamic_channel_creation";
    String KEY_MAX_DYNAMIC_CHANNELS = "max_dynamic_channels";
    String KEY_MAX_PARTICIPANTS_PER_CHANNEL = "max_participants_per_channel";
    String KEY_CHANNEL_IDLE_TIMEOUT_MS = "channel_idle_timeout_ms";
    String KEY_CHANNEL_MESSAGE_RATE_LIMIT_PER_SECOND = "channel_message_rate_limit_per_second";
    String KEY_CHANNEL_MAX_MESSAGE_BYTES = "channel_max_message_bytes";
    String KEY_PREDEFINED_CHANNELS = "predefined_channels";

    default void runMigrations() {
        if (getConfigVersion() == CONFIG_VERSION) return;
        //a file that never carried a version is a fresh install, unless it still has the
        //pre-version-4 username. That one has to enter the version-3 branch below or the only
        //account is dropped. Everything else is stamped current, so the next migration (the one
        //that will be "if (getConfigVersion() == CONFIG_VERSION)") actually runs for it.
        if (getConfigVersion() < 3) {
            boolean legacyAccount = !getUsername().isEmpty() || getBoolean(KEY_USE_BASIC_AUTH, false);
            if (!legacyAccount) {
                setConfigVersion(CONFIG_VERSION);
                return;
            }
            setConfigVersion(3);
        }
        if (getConfigVersion() == 3) {
            if (getBoolean(KEY_USE_BASIC_AUTH, false)) {
                setAuthMode(AuthMode.WEB);
            }
            if (!getUsername().isEmpty()) {
                List<User> users = new ArrayList<>(1);
                users.add(new User(
                        getUsername(),
                        Objects.requireNonNull(Utils.sha256(Utils.hashFNV1a32(getPassword()))),
                        null,
                        EnumSet.allOf(User.FileSystemRights.class),
                        EnumSet.allOf(User.DBRights.class),
                        null,
                        System.currentTimeMillis(), null, null,
                        EnumSet.of(User.SystemRights.READ_STATUS),
                        0
                ));
                setUsers(users);
            }
            setConfigVersion(4);
        }
        if (getConfigVersion() == 4) {
            String customResponseHeadersStr = getCustomHeaders();
            if (customResponseHeadersStr != null && !customResponseHeadersStr.isEmpty()) {
                MultiMap<String, String> headersMap = HTTPUtils.parseHttpHeaders(customResponseHeadersStr);
                if (!headersMap.isEmpty()) {
                    List<CustomHeadersMiddleware.Rule> rules = getHeadersOverrides();
                    if (rules == null) rules = new ArrayList<>();
                    rules.add(new CustomHeadersMiddleware.Rule(
                            "/",
                            headersMap,
                            CustomHeadersMiddleware.IfHeadersExist.APPEND,
                            null,
                            null,
                            null
                    ));
                    setHeadersOverrides(rules);
                }
                setCustomHeaders(null);
            }
            setConfigVersion(5);
        }
        if (getConfigVersion() == 5) {
            //channels arrived with version 6; every one of their settings defaults to off, so an
            //existing configuration needs nothing converted - only stamping, so this branch is not
            //re-entered
            setConfigVersion(6);
        }
    }

    DocumentFile getRootDir();

    void setRootDir(String value);

    default boolean getRenderFolders() {
        return getBoolean(KEY_RENDER_FOLDERS, true);
    }

    default void setRenderFolders(boolean value) {
        setBoolean(KEY_RENDER_FOLDERS, value);
    }

    default boolean getAllowEditing() {
        return getBoolean(KEY_ALLOW_EDITING, false);
    }

    default void setAllowEditing(boolean value) {
        setBoolean(KEY_ALLOW_EDITING, value);
    }

    default int getPort() {
        return getInt(KEY_PORT, 8080);
    }

    default void setPort(int value) {
        setInt(KEY_PORT, value);
    }

    @Deprecated
    default String getUsername() {
        return getString(KEY_USERNAME, "");
    }

    @Deprecated
    default String getPassword() {
        return getSecretString(KEY_PASSWORD, "");
    }

    default boolean getRedirectToIndex() {
        return getBoolean(KEY_REDIRECT_TO_INDEX, true);
    }

    default void setRedirectToIndex(boolean value) {
        setBoolean(KEY_REDIRECT_TO_INDEX, value);
    }

    default boolean getUseTLS() {
        return getBoolean(KEY_USE_TLS, false);
    }

    default void setUseTLS(boolean value) {
        setBoolean(KEY_USE_TLS, value);
    }

    KeyStore getTLSCert();

    void setTLSCert(byte [] value);

    default String getTLSKeystorePassword() {
        return getSecretString(KEY_TLS_CERT_KEYSTORE_PASS, null);
    }

    default void setTLSKeystorePassword(String value) {
        setSecretString(KEY_TLS_CERT_KEYSTORE_PASS, value);
    }

    default String getTLSKeyPassword() {
        return getSecretString(KEY_TLS_CERT_KEY_PASS, null);
    }

    default void setTLSKeyPassword(String value) {
        setSecretString(KEY_TLS_CERT_KEY_PASS, value);
    }

    /**
     * The certificate this server has made for itself (DER, Base64), or null. Used while the user has
     * installed none, see {@link com.phlox.simpleserver.tls.GeneratedCertificate}. Deliberately not
     * what {@link #getTLSCert()} returns: that one says whether there is a certificate of the user's.
     */
    default String getGeneratedTLSCert() {
        return getString(KEY_TLS_GENERATED_CERT, null);
    }

    default void setGeneratedTLSCert(String value) {
        setString(KEY_TLS_GENERATED_CERT, value);
    }

    /** The private key of {@link #getGeneratedTLSCert()} (PKCS#8, Base64), or null. */
    default String getGeneratedTLSKey() {
        return getSecretString(KEY_TLS_GENERATED_KEY, null);
    }

    default void setGeneratedTLSKey(String value) {
        setSecretString(KEY_TLS_GENERATED_KEY, value);
    }

    /**
     * Whether the server is to use a certificate of Let's Encrypt, and keep it valid, as long as the
     * user has not installed one; see {@link com.phlox.simpleserver.acme.AcmeUpdater}.
     */
    default boolean isAcmeEnabled() {
        return getBoolean(KEY_ACME_ENABLED, false);
    }

    default void setAcmeEnabled(boolean value) {
        setBoolean(KEY_ACME_ENABLED, value);
    }

    /** Whether the user has agreed to the terms of Let's Encrypt. Nothing is sent there before. */
    default boolean isAcmeTermsAccepted() {
        return getBoolean(KEY_ACME_TERMS_ACCEPTED, false);
    }

    default void setAcmeTermsAccepted(boolean value) {
        setBoolean(KEY_ACME_TERMS_ACCEPTED, value);
    }

    /**
     * The directory of the authority. Not in the user interface: it is for trying things out with
     * the test environment of Let's Encrypt, https://acme-staging-v02.api.letsencrypt.org/directory
     */
    default String getAcmeDirectory() {
        String value = getString(KEY_ACME_DIRECTORY, "");
        return value == null || value.isEmpty() ? AcmeUpdater.LETS_ENCRYPT_DIRECTORY : value;
    }

    default void setAcmeDirectory(String value) {
        setString(KEY_ACME_DIRECTORY, value == null ? "" : value);
    }

    /**
     * The {@link com.phlox.simpleserver.acme.AcmeValidation#id} the user has chosen, or empty; use
     * {@link com.phlox.simpleserver.acme.AcmeValidation#of}.
     */
    default String getAcmeValidation() {
        String value = getString(KEY_ACME_VALIDATION, "");
        return value == null ? "" : value;
    }

    default void setAcmeValidation(String value) {
        setString(KEY_ACME_VALIDATION, value == null ? "" : value);
    }

    /** The name at DuckDNS or deSEC a CNAME record leads to, only used to validate the domain name. */
    default String getAcmeAlias() {
        String value = getString(KEY_ACME_ALIAS, "");
        return value == null ? "" : value;
    }

    default void setAcmeAlias(String value) {
        setString(KEY_ACME_ALIAS, value == null ? "" : value);
    }

    /** The token for that name; not the one for DDNS, which may be at another provider. */
    default String getAcmeAliasToken() {
        String value = getSecretString(KEY_ACME_ALIAS_TOKEN, "");
        return value == null ? "" : value;
    }

    default void setAcmeAliasToken(String value) {
        setSecretString(KEY_ACME_ALIAS_TOKEN, value == null ? "" : value);
    }

    /** What identifies the account at the authority, or null as long as there is none. */
    default String getAcmeAccountKey() {
        return getSecretString(KEY_ACME_ACCOUNT_KEY, null);
    }

    default void setAcmeAccountKey(String value) {
        setSecretString(KEY_ACME_ACCOUNT_KEY, value);
    }

    /** Belongs to {@link com.phlox.simpleserver.tls.IssuedCertificate}, as does the key. */
    default String getAcmeCert() {
        return getString(KEY_ACME_CERT, null);
    }

    default void setAcmeCert(String value) {
        setString(KEY_ACME_CERT, value);
    }

    default String getAcmeKey() {
        return getSecretString(KEY_ACME_KEY, null);
    }

    default void setAcmeKey(String value) {
        setSecretString(KEY_ACME_KEY, value);
    }

    /** When to renew and when to try again; the business of this installation. */
    default String getAcmeState() {
        String value = getString(KEY_ACME_STATE, "");
        return value == null ? "" : value;
    }

    default void setAcmeState(String value) {
        setString(KEY_ACME_STATE, value == null ? "" : value);
    }

    /** An order that has been placed, but whose certificate has not been collected yet. */
    default String getAcmePending() {
        return getSecretString(KEY_ACME_PENDING, null);
    }

    default void setAcmePending(String value) {
        setSecretString(KEY_ACME_PENDING, value);
    }

    /**
     * Interfaces the server is allowed to accept connections on, or null for no restriction.
     * Every entry is either a numeric interface index or an interface name; platform
     * implementations of SHTTPSPlatformUtils.findInterfaces() accept both forms. Entries are
     * trimmed and blanks dropped so that a hand-edited "3, eth0" works as written.
     */
    default String[] getAllowedNetworkInterfaces() {
        String value = getString(KEY_ALLOWED_NETWORK_INTERFACES, "");
        if (value == null || value.isEmpty()) return null;
        ArrayList<String> result = new ArrayList<>();
        for (String entry : value.split(",")) {
            entry = entry.trim();
            if (!entry.isEmpty()) result.add(entry);
        }
        return result.isEmpty() ? null : result.toArray(new String[0]);
    }

    default void setAllowedNetworkInterfaces(String[] value) {
        setString(KEY_ALLOWED_NETWORK_INTERFACES, value == null ? null : String.join(",", value));
    }

    default Set<WhiteListMode> getWhiteListMode() {
        return WhiteListMode.fromInt(getInt(KEY_WHITE_LIST_MODE, 0));
    }

    default void setWhiteListMode(Set<WhiteListMode> value) {
        setInt(KEY_WHITE_LIST_MODE, value == null ? 0 : WhiteListMode.toInt(value));
    }

    default HashSet<String> getWhiteList() {
        HashSet<String> result = new HashSet<>();
        String value = getString(KEY_WHITE_LIST_OF_IPS, "");
        if (value == null || value.isEmpty()) return result;
        Collections.addAll(result, value.split(","));
        return result;
    }

    default void setWhiteList(Set<String> value) {
        setString(KEY_WHITE_LIST_OF_IPS, value == null ? null : String.join(",", value));
    }

    default void setCustomHeaders(String value) {
        setString(KEY_CUSTOM_HEADERS, value);
    }

    default String getCustomHeaders() {
        return getString(KEY_CUSTOM_HEADERS, "");
    }

    default boolean isDatabaseEnabled() {
        return getBoolean(KEY_DATABASE_ENABLED, false);
    }

    default void setDatabaseEnabled(boolean value) {
        setBoolean(KEY_DATABASE_ENABLED, value);
    }

    default @Nullable String getDatabasePath() {
        return getString(KEY_DATABASE_PATH, null);
    }

    default void setDatabasePath(@Nullable String value) {
        setString(KEY_DATABASE_PATH, value);
    }

    /**
     * Where this platform would keep a database when {@link #KEY_DATABASE_ENABLED} is on but no
     * {@link #KEY_DATABASE_PATH} was ever set - the database counterpart of
     * {@link com.phlox.simpleserver.utils.SHTTPSPlatformUtils#getDefaultRootDir()}. Deliberately
     * not folded into {@link #getDatabasePath()}: that getter answers what the config actually
     * holds, and a derived value there would travel into {@link #serializeAll()} and into every
     * "has the user picked a database?" check that today compares against null or "".
     * <p>
     * Null means this platform has nowhere sensible to put one, in which case
     * {@link SHTTPSApp#initIO()} reports the missing key rather than guessing. Defaulted so that
     * adding it does not break config implementations living outside this build.
     */
    default @Nullable String getDefaultDatabasePath() {
        return null;
    }

    default boolean isAllowDatabaseTableDataEditingApi() {
        return getBoolean(KEY_ALLOW_DATABASE_TABLE_DATA_EDITING_API, false);
    }

    default void setAllowDatabaseTableDataEditingApi(boolean value) {
        setBoolean(KEY_ALLOW_DATABASE_TABLE_DATA_EDITING_API, value);
    }

    default boolean isAllowDatabaseCustomSqlRemoteApi() {
        return getBoolean(KEY_ALLOW_DATABASE_CUSTOM_SQL_REMOTE_API, false);
    }

    default void setAllowDatabaseCustomSqlRemoteApi(boolean value) {
        setBoolean(KEY_ALLOW_DATABASE_CUSTOM_SQL_REMOTE_API, value);
    }

    int DB_TRANSACTION_TIMEOUT_MIN_MS = 100;
    int DB_TRANSACTION_TIMEOUT_MAX_MS = 60_000;

    /**
     * How long a transaction driven over {@code /api/db/transaction} may live, however busy the
     * client keeps it.
     * <p>
     * Such a transaction holds the database's single write thread for its whole life, so every other
     * write waits behind it - this is the cap that keeps that bounded, not a nicety. Clamped on read
     * so a hand-edited configuration can not produce an effectively unbounded transaction.
     */
    default int getDBTransactionMaxLifetimeMillis() {
        return clampDBTransactionTimeout(getInt(KEY_DB_TRANSACTION_MAX_LIFETIME_MS, 5000));
    }

    default void setDBTransactionMaxLifetimeMillis(int millis) {
        setInt(KEY_DB_TRANSACTION_MAX_LIFETIME_MS, millis);
    }

    /**
     * How long a transaction driven over {@code /api/db/transaction} may sit without a command
     * before it is rolled back. Bounds the common case of a client that opened a transaction and
     * then went away or got distracted.
     */
    default int getDBTransactionInactivityTimeoutMillis() {
        return clampDBTransactionTimeout(getInt(KEY_DB_TRANSACTION_INACTIVITY_TIMEOUT_MS, 2000));
    }

    default void setDBTransactionInactivityTimeoutMillis(int millis) {
        setInt(KEY_DB_TRANSACTION_INACTIVITY_TIMEOUT_MS, millis);
    }

    static int clampDBTransactionTimeout(int millis) {
        return Math.max(DB_TRANSACTION_TIMEOUT_MIN_MS, Math.min(DB_TRANSACTION_TIMEOUT_MAX_MS, millis));
    }

    /**
     * Redirect rules are stored as a JSON-array string via the string primitives so that
     * rule order is preserved on every platform ({@link #setJSONArray(String, JSONArray)}
     * is set-backed on Android and would lose it). Legacy desktop configs stored the value
     * as a nested JSON array; {@code getString} stringifies it, so both forms parse here.
     */
    default @Nullable List<RedirectsMiddleware.RedirectRule> getRedirectRules() {
        String value = getString(KEY_REDIRECT_RULES, null);
        if (value == null || value.isEmpty()) return null;
        try {
            JSONArray array = new JSONArray(value);
            List<RedirectsMiddleware.RedirectRule> result = new ArrayList<>(array.length());
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.optJSONObject(i);
                if (json != null) {
                    result.add(HandlersUtils.ruleFromJson(json));
                }
            }
            return result;
        } catch (JSONException e) {
            return null;
        }
    }

    default void setRedirectRules(@Nullable List<RedirectsMiddleware.RedirectRule> value) {
        if (value == null) {
            setString(KEY_REDIRECT_RULES, null);
            return;
        }
        JSONArray array = new JSONArray();
        for (RedirectsMiddleware.RedirectRule rule : value) {
            array.put(HandlersUtils.ruleToJson(rule));
        }
        setString(KEY_REDIRECT_RULES, array.toString());
    }

    default List<User> getUsers() {
        JSONArray jsArr = getJsonArray(KEY_USERS, null);
        List<User> users = new ArrayList<>();
        if (jsArr == null) return users;
        for (int i = 0; i < jsArr.length(); i++) {
            JSONObject json = jsArr.optJSONObject(i);
            if (json == null) continue;
            try {
                users.add(User.deserialize(json));
            } catch (JSONException ignored) {
                // skip malformed user
            }
        }
        return users;
    }

    default void setUsers(Collection<User> users) {
        JSONArray jsArr = new JSONArray();
        for (User user : users) {
            jsArr.put(user.serialize());
        }
        setJSONArray(KEY_USERS, jsArr);
    }

    default AuthMode getAuthMode() {
        return AuthMode.valueOf(getString(KEY_AUTH_MODE, AuthMode.NONE.name()));
    }

    default void setAuthMode(AuthMode value) {
        setString(KEY_AUTH_MODE, value.name());
    }

    default boolean isStoreUsersInDatabase() {
        return getBoolean(KEY_STORE_USERS_IN_DATABASE, false);
    }

    default void setStoreUsersInDatabase(boolean value) {
        setBoolean(KEY_STORE_USERS_IN_DATABASE, value);
    }

    default String getHost() {
        return getString(KEY_HOST, null);
    }

    default void setHost(String value) {
        setString(KEY_HOST, value);
    }

    default boolean getVerifyHost() { return getBoolean(KEY_VERIFY_HOST, false); }

    default void setVerifyHost(boolean value) {
        setBoolean(KEY_VERIFY_HOST, value);
    }

    /** The domain name for access from the internet, or an empty string when there is none. */
    default String getExternalHost() {
        String value = getString(KEY_EXTERNAL_HOST, "");
        return value == null ? "" : value;
    }

    default void setExternalHost(String value) {
        setString(KEY_EXTERNAL_HOST, value == null ? "" : value);
    }

    /** The port the router forwards to this server; 0 when it is the same as {@link #getPort()}. */
    default int getExternalPort() {
        return getInt(KEY_EXTERNAL_PORT, 0);
    }

    default void setExternalPort(int value) {
        setInt(KEY_EXTERNAL_PORT, value);
    }

    default boolean isUpnpEnabled() {
        return getBoolean(KEY_UPNP_ENABLED, false);
    }

    default void setUpnpEnabled(boolean value) {
        setBoolean(KEY_UPNP_ENABLED, value);
    }

    /** @return the name in the local network, "myservice.local", or an empty string for none. */
    default String getLanName() {
        String value = getString(KEY_LAN_NAME, "");
        return value == null ? "" : value;
    }

    default void setLanName(String value) {
        setString(KEY_LAN_NAME, value == null ? "" : value);
    }

    default boolean isDdnsEnabled() {
        return getBoolean(KEY_DDNS_ENABLED, false);
    }

    default void setDdnsEnabled(boolean value) {
        setBoolean(KEY_DDNS_ENABLED, value);
    }

    default DdnsProvider getDdnsProvider() {
        return DdnsProvider.fromId(getString(KEY_DDNS_PROVIDER, DdnsProvider.DUCKDNS.id));
    }

    default void setDdnsProvider(DdnsProvider value) {
        setString(KEY_DDNS_PROVIDER, value.id);
    }

    /** The update address for {@link DdnsProvider#DYNDNS2}; the other providers bring their own. */
    default String getDdnsServer() {
        String value = getString(KEY_DDNS_SERVER, "");
        return value == null ? "" : value;
    }

    default void setDdnsServer(String value) {
        setString(KEY_DDNS_SERVER, value == null ? "" : value);
    }

    default String getDdnsUsername() {
        String value = getString(KEY_DDNS_USERNAME, "");
        return value == null ? "" : value;
    }

    default void setDdnsUsername(String value) {
        setString(KEY_DDNS_USERNAME, value == null ? "" : value);
    }

    /** The token or password for the provider. */
    default String getDdnsSecret() {
        String value = getSecretString(KEY_DDNS_SECRET, "");
        return value == null ? "" : value;
    }

    default void setDdnsSecret(String value) {
        setSecretString(KEY_DDNS_SECRET, value == null || value.isEmpty() ? null : value);
    }

    /** The template for {@link DdnsProvider#CUSTOM_URL}. A secret, because it carries the token. */
    default String getDdnsUrl() {
        String value = getSecretString(KEY_DDNS_URL, "");
        return value == null ? "" : value;
    }

    default void setDdnsUrl(String value) {
        setSecretString(KEY_DDNS_URL, value == null || value.isEmpty() ? null : value);
    }

    /**
     * Whether a mobile device leaves the name alone while it is on a mobile network. Nothing but the
     * Android app can tell the networks apart, so elsewhere this has no effect.
     */
    default boolean isDdnsWifiOnly() {
        return getBoolean(KEY_DDNS_WIFI_ONLY, true);
    }

    default void setDdnsWifiOnly(boolean value) {
        setBoolean(KEY_DDNS_WIFI_ONLY, value);
    }

    default String getDdnsState() {
        String value = getString(KEY_DDNS_STATE, "");
        return value == null ? "" : value;
    }

    default void setDdnsState(String value) {
        setString(KEY_DDNS_STATE, value == null ? "" : value);
    }

    default void setConfigVersion(int value) {
        setInt(KEY_CONFIG_VERSION, value);
    }

    default int getConfigVersion() {
        return getInt(KEY_CONFIG_VERSION, 0);
    }

    default boolean isAllowedUserRegistration() {
        return getBoolean(KEY_ALLOW_USER_REGISTRATION, false);
    }

    default void setAllowedUserRegistration(boolean value) {
        setBoolean(KEY_ALLOW_USER_REGISTRATION, value);
    }

    default String getDefaultRoleForNewUser() {
        return getString(KEY_DEFAULT_ROLE_FOR_NEW_USER, "");
    }

    default void setDefaultRoleForNewUser(String value) {
        setString(KEY_DEFAULT_ROLE_FOR_NEW_USER, value);
    }

    default int getGlobalRateLimit() {
        return getInt(KEY_GLOBAL_RATE_LIMIT, 0);
    }

    default void setGlobalRateLimit(int requestsPerMinute) {
        setInt(KEY_GLOBAL_RATE_LIMIT, requestsPerMinute);
    }

    default boolean getRateLimiterTrustToIPHeaders() {
        return getBoolean(KEY_RATE_LIMITER_TRUST_IP_HEADERS, false);
    }

    default void setRateLimiterTrustToIPHeaders(boolean value) {
        setBoolean(KEY_RATE_LIMITER_TRUST_IP_HEADERS, value);
    }

    default void setNewUserDirPattern(String pattern) {
        setString(KEY_NEW_USER_DIR_PATTERN, pattern);
    }

    default String getNewUserDirPattern() {
        return getString(KEY_NEW_USER_DIR_PATTERN, "");
    }

    default boolean isCGIEnabled() {
        return getBoolean(KEY_ENABLE_CGI, false);
    }

    default void setCGIEnabled(boolean enabled) {
        setBoolean(KEY_ENABLE_CGI, enabled);
    }

    default @Nullable String getCGIFolder() {
        return getString(KEY_CGI_FOLDER, null);
    }

    default void setCGIFolder(@Nullable String folder) {
        setString(KEY_CGI_FOLDER, folder);
    }

    default @Nullable String getCGIPathPrefix() {
        return getString(KEY_CGI_PATH_PREFIX, "/cgi-bin");
    }

    default void setCGIPathPrefix(@Nullable String prefix) {
        setString(KEY_CGI_PATH_PREFIX, prefix);
    }

    default @Nullable List<CgiType> getCGITypes() {
        JSONArray jCgiTypes = getJsonArray(KEY_CGI_TYPES, null);
        if (jCgiTypes == null) return null;
        ArrayList<CgiType> cgiTypes = new ArrayList<>(jCgiTypes.length());
        for (int i = 0; i < jCgiTypes.length(); ++i) {
            Object obj = jCgiTypes.opt(i);
            if (obj instanceof JSONObject) {
                cgiTypes.add(CgiType.deserialize((JSONObject) obj));
            }
        }
        return cgiTypes;
    }
    default void setCGITypes(@Nullable List<CgiType> list) {
        JSONArray jCgiTypes = new JSONArray();
        if (list != null) {
            for (CgiType type : list) {
                jCgiTypes.put(type.serialize());
            }
        }
        setJSONArray(KEY_CGI_TYPES, jCgiTypes);
    }

    /**
     * The master switch for WebSocket channels ({@code /api/channels/**}). Off by default: a
     * server that does not need channels should not be listening for them.
     */
    default boolean isChannelsEnabled() {
        return getBoolean(KEY_CHANNELS_ENABLED, false);
    }

    default void setChannelsEnabled(boolean enabled) {
        setBoolean(KEY_CHANNELS_ENABLED, enabled);
    }

    /** Whether {@code POST /api/channels} may create channels at runtime. */
    default boolean getAllowDynamicChannelCreation() {
        return getBoolean(KEY_ALLOW_DYNAMIC_CHANNEL_CREATION, false);
    }

    default void setAllowDynamicChannelCreation(boolean allow) {
        setBoolean(KEY_ALLOW_DYNAMIC_CHANNEL_CREATION, allow);
    }

    /** Cap on the number of channels created at runtime, predefined ones not counted. */
    default int getMaxDynamicChannels() {
        return getInt(KEY_MAX_DYNAMIC_CHANNELS, 20);
    }

    default void setMaxDynamicChannels(int value) {
        setInt(KEY_MAX_DYNAMIC_CHANNELS, value);
    }

    /** Default participant cap; a channel may lower or raise it for itself. */
    default int getMaxParticipantsPerChannel() {
        return getInt(KEY_MAX_PARTICIPANTS_PER_CHANNEL, 50);
    }

    default void setMaxParticipantsPerChannel(int value) {
        setInt(KEY_MAX_PARTICIPANTS_PER_CHANNEL, value);
    }

    /** How long an empty, non-persistent channel survives before it is collected. */
    default int getChannelIdleTimeoutMillis() {
        return getInt(KEY_CHANNEL_IDLE_TIMEOUT_MS, 600_000);
    }

    default void setChannelIdleTimeoutMillis(int millis) {
        setInt(KEY_CHANNEL_IDLE_TIMEOUT_MS, millis);
    }

    /**
     * Incoming-message limit per channel connection, enforced by a token bucket per open socket;
     * a connection that exceeds it is closed with 4429. Zero or less turns the limit off.
     */
    default int getChannelMessageRateLimitPerSecond() {
        return getInt(KEY_CHANNEL_MESSAGE_RATE_LIMIT_PER_SECOND, 20);
    }

    default void setChannelMessageRateLimitPerSecond(int value) {
        setInt(KEY_CHANNEL_MESSAGE_RATE_LIMIT_PER_SECOND, value);
    }

    /**
     * The biggest message a channel connection may send, in bytes - the cap that makes binary relay
     * ({@code binaryAllowed}, §7.1) safe to leave on.
     * <p>
     * <b>It applies to the whole endpoint, not to one channel.</b> All channels share a single
     * {@code ChannelWebSocketHandler} and therefore a single set of WebSocket options, and the limit
     * is enforced by the frame reader before any channel is consulted; a connection that goes over
     * it is closed with 1009. So raising this to carry 8 MB blobs on one channel lets every other
     * channel's connection buffer 8 MB too - which is the memory a single talking peer can make the
     * server allocate, per connection. Raise it deliberately.
     */
    default int getChannelMaxMessageBytes() {
        return getInt(KEY_CHANNEL_MAX_MESSAGE_BYTES, 1024 * 1024);
    }

    default void setChannelMaxMessageBytes(int value) {
        setInt(KEY_CHANNEL_MAX_MESSAGE_BYTES, value);
    }

    /**
     * Channels that exist for as long as the server runs. Order carries no meaning here - a
     * channel is always addressed by its id - so the set-backed array storage on Android is fine.
     * <p>
     * An entry that does not parse - a hand-edited file, an imported blob, a mode from a later
     * version - is skipped rather than thrown out of: this list is read while the server starts, and
     * one unusable channel must not be the reason the server does not come up at all.
     */
    default @Nullable List<ChannelDefinition> getPredefinedChannels() {
        JSONArray jChannels = getJsonArray(KEY_PREDEFINED_CHANNELS, null);
        if (jChannels == null) return null;
        ArrayList<ChannelDefinition> channels = new ArrayList<>(jChannels.length());
        for (int i = 0; i < jChannels.length(); ++i) {
            Object obj = jChannels.opt(i);
            if (obj instanceof JSONObject) {
                try {
                    channels.add(ChannelDefinition.deserialize((JSONObject) obj));
                } catch (JSONException ignored) {
                }
            }
        }
        return channels;
    }

    default void setPredefinedChannels(@Nullable List<ChannelDefinition> list) {
        JSONArray jChannels = new JSONArray();
        if (list != null) {
            for (ChannelDefinition channel : list) {
                jChannels.put(channel.serialize());
            }
        }
        setJSONArray(KEY_PREDEFINED_CHANNELS, jChannels);
    }

    default @Nullable List<CORSMiddleware.CORSRule> getCORSRules() {
        JSONArray jCorsRules = getJsonArray(KEY_CORS_RULES, null);
        if (jCorsRules == null) return null;
        ArrayList<CORSMiddleware.CORSRule> corsRules = new ArrayList<>(jCorsRules.length());
        for (int i = 0; i < jCorsRules.length(); ++i) {
            Object obj = jCorsRules.opt(i);
            if (obj instanceof JSONObject) {
                JSONObject json = (JSONObject) obj;
                CORSMiddleware.CORSRule corsRule = new CORSMiddleware.CORSRule();
                corsRule.origin = json.optString("origin", "*");
                String allowMethods = json.optString("allow_methods", null);
                if (allowMethods != null && !allowMethods.isEmpty()) {
                    corsRule.allowMethods = allowMethods.split(",");
                }
                String allowHeaders = json.optString("allow_headers", null);
                if (allowHeaders != null && !allowHeaders.isEmpty()) {
                    corsRule.allowHeaders = allowHeaders.split(",");
                }
                if (json.has("allow_credentials")) {
                    corsRule.allowCredentials = json.getBoolean("allow_credentials");
                }
                String exposeHeaders = json.optString("expose_headers", null);
                if (exposeHeaders != null && !exposeHeaders.isEmpty()) {
                    corsRule.exposeHeaders = exposeHeaders.split(",");
                }
                int maxAge = json.optInt("max_age", 0);
                if (maxAge > 0) {
                    corsRule.maxAge = maxAge;
                }
                corsRules.add(corsRule);
            }
        }
        return corsRules;
    }

    default void setCORSRules(@Nullable List<CORSMiddleware.CORSRule> list) {
        JSONArray jCorsRules = new JSONArray();
        if (list != null) {
            for (CORSMiddleware.CORSRule corsRule : list) {
                JSONObject json = new JSONObject();
                json.put("origin", corsRule.origin != null ? corsRule.origin : "");
                json.put("allow_methods", corsRule.allowMethods != null ? String.join(",", corsRule.allowMethods) : "");
                json.put("allow_headers", corsRule.allowHeaders != null ? String.join(",", corsRule.allowHeaders) : "");
                if (corsRule.allowCredentials != null) {
                    json.put("allow_credentials", corsRule.allowCredentials);
                }
                json.put("expose_headers", corsRule.exposeHeaders != null ? String.join(",", corsRule.exposeHeaders) : "");
                json.put("max_age", corsRule.maxAge);
                jCorsRules.put(json);
            }
        }
        setJSONArray(KEY_CORS_RULES, jCorsRules);
    }

    default @Nullable String getDefaultTextCharset() {
        return getString(KEY_DEFAULT_TEXT_CHARSET, null);
    }

    default void setDefaultTextCharset(@Nullable String charset) {
        setString(KEY_DEFAULT_TEXT_CHARSET, charset);
    }

    /**
     * Whether text is gzipped for the clients that take it. Read when the server starts. A single
     * response can opt out with {@code Cache-Control: no-transform}, for which a header rule will do.
     */
    default boolean isCompressionEnabled() {
        return getBoolean(KEY_COMPRESSION, true);
    }

    default void setCompressionEnabled(boolean value) {
        setBoolean(KEY_COMPRESSION, value);
    }

    /** {@link #getFileCacheMaxAgeSeconds()} value meaning "say nothing and let the browser decide". */
    int FILE_CACHE_UNSPECIFIED = -1;
    /** {@link #getFileCacheMaxAgeSeconds()} value meaning "ask the server every time". */
    int FILE_CACHE_REVALIDATE = 0;
    /** A year, which is as long as anybody honours it. */
    int FILE_CACHE_MAX_AGE_LIMIT_SECONDS = 365 * 24 * 60 * 60;

    /**
     * For how long a browser may show a file of the user without asking whether it has changed, or
     * one of the two constants above. Concerns the files only: the bundled web interface is always
     * revalidated, and listings and API responses carry no such header. A rule for
     * {@code Cache-Control} among the header overrides takes precedence. Read per request.
     */
    default int getFileCacheMaxAgeSeconds() {
        return clampFileCacheMaxAge(getInt(KEY_FILE_CACHE_MAX_AGE, FILE_CACHE_UNSPECIFIED));
    }

    default void setFileCacheMaxAgeSeconds(int seconds) {
        setInt(KEY_FILE_CACHE_MAX_AGE, clampFileCacheMaxAge(seconds));
    }

    static int clampFileCacheMaxAge(int seconds) {
        return Math.max(FILE_CACHE_UNSPECIFIED, Math.min(FILE_CACHE_MAX_AGE_LIMIT_SECONDS, seconds));
    }

    /**
     * Whether only the browser itself may keep files of the user, and no proxy or CDN on the way.
     * Off by default, and deliberately not implied by a login: sites are run behind a caching proxy
     * on purpose, and those have a login too, for whoever maintains them. Read per request.
     */
    default boolean isFileCachePrivate() {
        return getBoolean(KEY_FILE_CACHE_PRIVATE, false);
    }

    default void setFileCachePrivate(boolean value) {
        setBoolean(KEY_FILE_CACHE_PRIVATE, value);
    }

    /**
     * The {@code Cache-Control} value for {@link #getFileCacheMaxAgeSeconds()} and
     * {@link #isFileCachePrivate()}, null for none.
     */
    static @Nullable String cacheControlFor(int maxAgeSeconds, boolean onlyInBrowser) {
        String age = maxAgeSeconds < 0 ? null :
                maxAgeSeconds == FILE_CACHE_REVALIDATE ? "no-cache" : "max-age=" + maxAgeSeconds;
        if (!onlyInBrowser) return age;
        return age == null ? "private" : "private, " + age;
    }

    default int getLimit(ServerLimit limit) {
        return limit.clamp(getInt(limit.key, limit.defaultValue));
    }

    default void setLimit(ServerLimit limit, int value) {
        setInt(limit.key, limit.clamp(value));
    }

    default void setHeadersOverrides(@Nullable List<CustomHeadersMiddleware.Rule> rules) {
        JSONArray jRules = new JSONArray();
        if (rules != null) {
            for (CustomHeadersMiddleware.Rule rule : rules) {
                JSONObject json = new JSONObject();

                json.put("path", rule.path != null ? rule.path : "");

                JSONObject jHeaders = new JSONObject();
                if (rule.headers != null) {
                    rule.headers.forEach((name, values) -> {
                        JSONArray jValues = new JSONArray();
                        if (values != null) {
                            for (String value : values) {
                                jValues.put(value);
                            }
                        }
                        jHeaders.put(name, jValues);
                    });
                }
                json.put("headers", jHeaders);

                CustomHeadersMiddleware.IfHeadersExist ifExists = rule.ifHeadersExist;
                json.put("if_headers_exist", ifExists != null ? ifExists.name() : "");

                if (rule.filterMethods != null) {
                    JSONArray jMethods = new JSONArray();
                    for (String m : rule.filterMethods) {
                        jMethods.put(m);
                    }
                    json.put("filter_methods", jMethods);
                }

                if (rule.filterStatusCodes != null) {
                    JSONArray jCodes = new JSONArray();
                    for (Integer code : rule.filterStatusCodes) {
                        if (code != null) {
                            jCodes.put(code);
                        }
                    }
                    json.put("filter_status_codes", jCodes);
                }

                if (rule.filterPostfixes != null) {
                    JSONArray jPostfixes = new JSONArray();
                    for (String postfix : rule.filterPostfixes) {
                        jPostfixes.put(postfix);
                    }
                    json.put("filter_postfixes", jPostfixes);
                }

                jRules.put(json);
            }
        }
        setJSONArray(KEY_HEADERS_OVERRIDES, jRules);
    }

    default @Nullable List<CustomHeadersMiddleware.Rule> getHeadersOverrides() {
        JSONArray jRules = getJsonArray(KEY_HEADERS_OVERRIDES, null);
        if (jRules == null) return null;

        ArrayList<CustomHeadersMiddleware.Rule> rules = new ArrayList<>(jRules.length());
        for (int i = 0; i < jRules.length(); ++i) {
            Object obj = jRules.opt(i);
            if (!(obj instanceof JSONObject)) continue;

            JSONObject json = (JSONObject) obj;

            String path = json.optString("path", "");

            MultiMap<String, String> headers = new MultiMap<>();
            JSONObject jHeaders = json.optJSONObject("headers");
            if (jHeaders != null) {
                Iterator<String> keys = jHeaders.keys();
                while (keys.hasNext()) {
                    String name = keys.next();
                    Object valuesObj = jHeaders.opt(name);
                    if (valuesObj instanceof JSONArray) {
                        JSONArray jValues = (JSONArray) valuesObj;
                        for (int vi = 0; vi < jValues.length(); ++vi) {
                            Object v = jValues.opt(vi);
                            if (v != null) {
                                headers.add(name, String.valueOf(v));
                            }
                        }
                    } else if (valuesObj != null) {
                        // Backward/forward compatibility: accept scalar as single value.
                        headers.add(name, String.valueOf(valuesObj));
                    }
                }
            }

            CustomHeadersMiddleware.IfHeadersExist ifHeadersExist = CustomHeadersMiddleware.IfHeadersExist.OVERRIDE;
            String ifExists = json.optString("if_headers_exist", null);
            if (ifExists != null && !ifExists.isEmpty()) {
                try {
                    ifHeadersExist = CustomHeadersMiddleware.IfHeadersExist.valueOf(ifExists);
                } catch (IllegalArgumentException ignored) {
                    // keep default
                }
            }

            HashSet<String> filterMethods = null;
            JSONArray jMethods = json.optJSONArray("filter_methods");
            if (jMethods != null && jMethods.length() > 0) {
                filterMethods = new HashSet<>();
                for (int mi = 0; mi < jMethods.length(); ++mi) {
                    String m = jMethods.optString(mi, null);
                    if (m != null && !m.isEmpty()) {
                        filterMethods.add(m);
                    }
                }
                if (filterMethods.isEmpty()) filterMethods = null;
            }

            HashSet<Integer> filterStatusCodes = null;
            JSONArray jCodes = json.optJSONArray("filter_status_codes");
            if (jCodes != null && jCodes.length() > 0) {
                filterStatusCodes = new HashSet<>();
                for (int ci = 0; ci < jCodes.length(); ++ci) {
                    Object c = jCodes.opt(ci);
                    if (c instanceof Number) {
                        filterStatusCodes.add(((Number) c).intValue());
                    } else if (c != null) {
                        try {
                            filterStatusCodes.add(Integer.parseInt(String.valueOf(c)));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
                if (filterStatusCodes.isEmpty()) filterStatusCodes = null;
            }

            HashSet<String> filterPostfixes = null;
            JSONArray jPostfixes = json.optJSONArray("filter_postfixes");
            if (jPostfixes != null && jPostfixes.length() > 0) {
                filterPostfixes = new HashSet<>();
                for (int pi = 0; pi < jPostfixes.length(); ++pi) {
                    String p = jPostfixes.optString(pi, null);
                    if (p != null && !p.isEmpty()) {
                        filterPostfixes.add(p);
                    }
                }
                if (filterPostfixes.isEmpty()) filterPostfixes = null;
            }

            rules.add(new CustomHeadersMiddleware.Rule(
                    path,
                    headers,
                    ifHeadersExist,
                    filterMethods,
                    filterStatusCodes,
                    filterPostfixes
            ));
        }
        return rules;
    }

    default boolean getWebDavSupport() {
        return getBoolean(KEY_WEBDAV_SUPPORT, false);
    }

    default void setWebDavSupport(boolean value) {
        setBoolean(KEY_WEBDAV_SUPPORT, value);
    }

    /**
     * Uploads (and WebDAV COPY/MOVE over an existing destination) write into a temporary sibling
     * and replace the destination only after the whole body was received, so a failed or
     * interrupted transfer leaves the previous file intact. <b>Off by default</b>: while it runs
     * the old and the new copy both occupy the disk, and users expect a file to fit into exactly
     * as much free space as it is large. WebDAV reads it when the server starts.
     */
    default boolean isAtomicUploadsEnabled() {
        return getBoolean(KEY_ATOMIC_UPLOADS, false);
    }

    default void setAtomicUploadsEnabled(boolean value) {
        setBoolean(KEY_ATOMIC_UPLOADS, value);
    }

    /**
     * Whether the device screen may be watched through the web interface. Only platforms that
     * implement screen capture act on it; the rest simply never turn it on.
     */
    default boolean isScreenShareEnabled() {
        return getBoolean(KEY_SCREEN_SHARE, false);
    }

    default void setScreenShareEnabled(boolean value) {
        setBoolean(KEY_SCREEN_SHARE, value);
    }

    /**
     * Which display to share, as an index into the screens the platform reports, or
     * {@link #SCREEN_MONITOR_PRIMARY} for whichever one is primary at the time.
     * <p>
     * An index that no longer exists - the monitor was unplugged since it was chosen - is
     * expected to fall back to the primary display rather than fail to start.
     */
    default int getScreenMonitor() {
        return getInt(KEY_SCREEN_MONITOR, SCREEN_MONITOR_PRIMARY);
    }

    default void setScreenMonitor(int value) {
        setInt(KEY_SCREEN_MONITOR, value);
    }

    /**
     * Whether a viewer allowed to watch the screen may also drive it - move the pointer, click and
     * type. Off by default, and meaningless without {@link #isScreenShareEnabled()}, which is what
     * registers the endpoint this travels over.
     * <p>
     * Turning it on is not on its own enough to be controlled: the platform still has to be able to
     * inject input at all - an accessibility service the user granted, on Android - and the account
     * doing it still needs {@code CONTROL_SCREEN} on top of {@code VIEW_SCREEN}.
     */
    default boolean isRemoteControlEnabled() {
        return getBoolean(KEY_ALLOW_REMOTE_CONTROL, false);
    }

    default void setRemoteControlEnabled(boolean value) {
        setBoolean(KEY_ALLOW_REMOTE_CONTROL, value);
    }

    /**
     * Whether every new screen viewer has to be let in by the person at the device, who is shown
     * who is asking and whether they would also get control. On by default: an account with
     * {@code VIEW_SCREEN} - or anyone at all, with authentication off - would otherwise be watching
     * without the user ever knowing.
     */
    default boolean isScreenShareConfirmationEnabled() {
        return getBoolean(KEY_SCREEN_SHARE_CONFIRM, true);
    }

    default void setScreenShareConfirmationEnabled(boolean value) {
        setBoolean(KEY_SCREEN_SHARE_CONFIRM, value);
    }

    /**
     * The most a screen stream may carry, whatever a viewer asks for. The best level by default;
     * lowering it is for a machine whose processor or uplink should not be spent on someone
     * else's sharper picture. Anything unreadable in the stored value counts as no limit.
     */
    default ScreenStreamQuality getScreenShareMaxQuality() {
        ScreenStreamQuality quality = ScreenStreamQuality.fromWireName(
                getString(KEY_SCREEN_SHARE_MAX_QUALITY, ScreenStreamQuality.HIGH.wireName()));
        return quality == null ? ScreenStreamQuality.HIGH : quality;
    }

    default void setScreenShareMaxQuality(ScreenStreamQuality value) {
        setString(KEY_SCREEN_SHARE_MAX_QUALITY, value.wireName());
    }

    int getInt(String key, int defaultValue);

    void setInt(String key, int value);

    boolean getBoolean(String key, boolean defaultValue);

    void setBoolean(String key, boolean value);

    String getString(String key, String defaultValue);

    void setString(String key, String value);

    /**
     * Reads a sensitive value (password, key passphrase, etc). Platforms that can
     * protect secrets at rest (e.g. Android via KeyStore-backed encryption) override
     * this pair; by default secrets are stored via the plain string primitives.
     * Passing {@code null} to the setter removes the stored value.
     */
    default String getSecretString(String key, String defaultValue) {
        return getString(key, defaultValue);
    }

    default void setSecretString(String key, String value) {
        setString(key, value);
    }

    JSONArray getJsonArray(String key, JSONArray defaultValue);

    /* Store array of JSONObject (other types currently not supported!) */
    void setJSONArray(String key, JSONArray value);

    /**
     * Returns the raw bytes of the TLS keystore (PKCS12/BKS) currently configured,
     * or {@code null} if no certificate is set. Implementations should resolve the
     * platform-specific storage of the certificate (e.g. file path on desktop,
     * Base64-encoded blob on Android) and return the raw keystore file contents
     * suitable for re-importing.
     */
    default byte[] getTLSCertBytes() {
        return null;
    }

    /**
     * Serializes the entire configuration into a single {@link JSONObject}.
     * <p>
     * The TLS certificate raw bytes are intentionally NOT included here because
     * the storage format differs between platforms (file path on desktop,
     * Base64 blob on Android). The certificate should be exported separately
     * via {@link #getTLSCertBytes()}.
     * <p>
     * Implementations may override this if they need to include
     * platform-specific keys; the default implementation covers all keys
     * defined by this interface.
     */
    @SuppressWarnings("deprecation")
    default JSONObject serializeAll() {
        JSONObject result = new JSONObject();
        result.put(KEY_CONFIG_VERSION, getConfigVersion());

        DocumentFile rootDir = getRootDir();
        if (rootDir != null) {
            result.put(KEY_ROOT_DIR, rootDir.getUri());
        }
        result.put(KEY_RENDER_FOLDERS, getRenderFolders());
        result.put(KEY_ALLOW_EDITING, getAllowEditing());
        result.put(KEY_PORT, getPort());

        String username = getUsername();
        if (username != null && !username.isEmpty()) {
            result.put(KEY_USERNAME, username);
        }
        String password = getPassword();
        if (password != null && !password.isEmpty()) {
            result.put(KEY_PASSWORD, password);
        }

        result.put(KEY_REDIRECT_TO_INDEX, getRedirectToIndex());
        result.put(KEY_USE_TLS, getUseTLS());
        // KEY_TLS_CERT itself is intentionally omitted - the keystore bytes are exported separately.
        String tlsKeystorePass = getTLSKeystorePassword();
        if (tlsKeystorePass != null) {
            result.put(KEY_TLS_CERT_KEYSTORE_PASS, tlsKeystorePass);
        }
        String tlsKeyPass = getTLSKeyPassword();
        if (tlsKeyPass != null) {
            result.put(KEY_TLS_CERT_KEY_PASS, tlsKeyPass);
        }
        //the generated certificate is part of the config, so that a restored server is still the one
        //its browsers have accepted
        String generatedCert = getGeneratedTLSCert();
        String generatedKey = getGeneratedTLSKey();
        if (generatedCert != null && generatedKey != null) {
            result.put(KEY_TLS_GENERATED_CERT, generatedCert);
            result.put(KEY_TLS_GENERATED_KEY, generatedKey);
        }
        result.put(KEY_ACME_ENABLED, isAcmeEnabled());
        result.put(KEY_ACME_TERMS_ACCEPTED, isAcmeTermsAccepted());
        result.put(KEY_ACME_DIRECTORY, getString(KEY_ACME_DIRECTORY, ""));
        result.put(KEY_ACME_VALIDATION, getAcmeValidation());
        result.put(KEY_ACME_ALIAS, getAcmeAlias());
        result.put(KEY_ACME_ALIAS_TOKEN, getAcmeAliasToken());
        //KEY_ACME_STATE and KEY_ACME_PENDING are intentionally omitted. The certificate is not:
        //the authority only issues so many of them for one name
        String acmeAccountKey = getAcmeAccountKey();
        if (acmeAccountKey != null) result.put(KEY_ACME_ACCOUNT_KEY, acmeAccountKey);
        String acmeCert = getAcmeCert();
        String acmeKey = getAcmeKey();
        if (acmeCert != null && acmeKey != null) {
            result.put(KEY_ACME_CERT, acmeCert);
            result.put(KEY_ACME_KEY, acmeKey);
        }

        String[] interfaces = getAllowedNetworkInterfaces();
        if (interfaces != null && interfaces.length > 0) {
            JSONArray jArr = new JSONArray();
            for (String i : interfaces) jArr.put(i);
            result.put(KEY_ALLOWED_NETWORK_INTERFACES, jArr);
        }

        result.put(KEY_WHITE_LIST_MODE, WhiteListMode.toInt(getWhiteListMode()));
        Set<String> whiteList = getWhiteList();
        if (whiteList != null && !whiteList.isEmpty()) {
            JSONArray jArr = new JSONArray();
            for (String s : whiteList) jArr.put(s);
            result.put(KEY_WHITE_LIST_OF_IPS, jArr);
        }

        String customHeaders = getCustomHeaders();
        if (customHeaders != null && !customHeaders.isEmpty()) {
            result.put(KEY_CUSTOM_HEADERS, customHeaders);
        }

        result.put(KEY_DATABASE_ENABLED, isDatabaseEnabled());
        String dbPath = getDatabasePath();
        if (dbPath != null) {
            result.put(KEY_DATABASE_PATH, dbPath);
        }
        result.put(KEY_ALLOW_DATABASE_TABLE_DATA_EDITING_API, isAllowDatabaseTableDataEditingApi());
        result.put(KEY_ALLOW_DATABASE_CUSTOM_SQL_REMOTE_API, isAllowDatabaseCustomSqlRemoteApi());
        result.put(KEY_DB_TRANSACTION_MAX_LIFETIME_MS, getDBTransactionMaxLifetimeMillis());
        result.put(KEY_DB_TRANSACTION_INACTIVITY_TIMEOUT_MS, getDBTransactionInactivityTimeoutMillis());

        List<RedirectsMiddleware.RedirectRule> redirectRules = getRedirectRules();
        if (redirectRules != null) {
            JSONArray jArr = new JSONArray();
            for (RedirectsMiddleware.RedirectRule r : redirectRules) {
                jArr.put(HandlersUtils.ruleToJson(r));
            }
            result.put(KEY_REDIRECT_RULES, jArr);
        }

        result.put(KEY_AUTH_MODE, getAuthMode().name());

        List<User> users = getUsers();
        if (users != null && !users.isEmpty()) {
            JSONArray jUsers = new JSONArray();
            for (User u : users) jUsers.put(u.serialize());
            result.put(KEY_USERS, jUsers);
        }
        result.put(KEY_STORE_USERS_IN_DATABASE, isStoreUsersInDatabase());

        String host = getHost();
        if (host != null) result.put(KEY_HOST, host);
        result.put(KEY_VERIFY_HOST, getVerifyHost());
        result.put(KEY_EXTERNAL_HOST, getExternalHost());
        result.put(KEY_EXTERNAL_PORT, getExternalPort());
        result.put(KEY_UPNP_ENABLED, isUpnpEnabled());
        result.put(KEY_LAN_NAME, getLanName());
        //KEY_DDNS_STATE is intentionally omitted - it says what this installation last sent
        result.put(KEY_DDNS_ENABLED, isDdnsEnabled());
        result.put(KEY_DDNS_PROVIDER, getDdnsProvider().id);
        result.put(KEY_DDNS_SERVER, getDdnsServer());
        result.put(KEY_DDNS_USERNAME, getDdnsUsername());
        result.put(KEY_DDNS_SECRET, getDdnsSecret());
        result.put(KEY_DDNS_URL, getDdnsUrl());
        result.put(KEY_DDNS_WIFI_ONLY, isDdnsWifiOnly());
        result.put(KEY_ALLOW_USER_REGISTRATION, isAllowedUserRegistration());
        result.put(KEY_DEFAULT_ROLE_FOR_NEW_USER, getDefaultRoleForNewUser());
        result.put(KEY_GLOBAL_RATE_LIMIT, getGlobalRateLimit());
        result.put(KEY_RATE_LIMITER_TRUST_IP_HEADERS, getRateLimiterTrustToIPHeaders());
        result.put(KEY_NEW_USER_DIR_PATTERN, getNewUserDirPattern());

        result.put(KEY_ENABLE_CGI, isCGIEnabled());
        String cgiFolder = getCGIFolder();
        if (cgiFolder != null) result.put(KEY_CGI_FOLDER, cgiFolder);
        String cgiPathPrefix = getCGIPathPrefix();
        if (cgiPathPrefix != null) result.put(KEY_CGI_PATH_PREFIX, cgiPathPrefix);

        // CGI types are stored as a JSON array of objects, fetch the raw form directly.
        JSONArray cgiTypesRaw = getJsonArray(KEY_CGI_TYPES, null);
        if (cgiTypesRaw != null) {
            result.put(KEY_CGI_TYPES, cgiTypesRaw);
        }

        // CORS rules and Header overrides are also serialized into JSON arrays internally.
        JSONArray corsRulesRaw = getJsonArray(KEY_CORS_RULES, null);
        if (corsRulesRaw != null) {
            result.put(KEY_CORS_RULES, corsRulesRaw);
        }

        JSONArray headerOverridesRaw = getJsonArray(KEY_HEADERS_OVERRIDES, null);
        if (headerOverridesRaw != null) {
            result.put(KEY_HEADERS_OVERRIDES, headerOverridesRaw);
        }

        result.put(KEY_CHANNELS_ENABLED, isChannelsEnabled());
        result.put(KEY_ALLOW_DYNAMIC_CHANNEL_CREATION, getAllowDynamicChannelCreation());
        result.put(KEY_MAX_DYNAMIC_CHANNELS, getMaxDynamicChannels());
        result.put(KEY_MAX_PARTICIPANTS_PER_CHANNEL, getMaxParticipantsPerChannel());
        result.put(KEY_CHANNEL_IDLE_TIMEOUT_MS, getChannelIdleTimeoutMillis());
        result.put(KEY_CHANNEL_MESSAGE_RATE_LIMIT_PER_SECOND, getChannelMessageRateLimitPerSecond());
        result.put(KEY_CHANNEL_MAX_MESSAGE_BYTES, getChannelMaxMessageBytes());

        //predefined channels carry only the hash of a channel password, so the exported blob holds
        //no channel secret in readable form
        JSONArray predefinedChannelsRaw = getJsonArray(KEY_PREDEFINED_CHANNELS, null);
        if (predefinedChannelsRaw != null) {
            result.put(KEY_PREDEFINED_CHANNELS, predefinedChannelsRaw);
        }

        String defaultCharset = getDefaultTextCharset();
        if (defaultCharset != null) result.put(KEY_DEFAULT_TEXT_CHARSET, defaultCharset);
        result.put(KEY_COMPRESSION, isCompressionEnabled());
        result.put(KEY_FILE_CACHE_MAX_AGE, getFileCacheMaxAgeSeconds());
        result.put(KEY_FILE_CACHE_PRIVATE, isFileCachePrivate());
        for (ServerLimit limit : ServerLimit.values()) {
            result.put(limit.key, getLimit(limit));
        }

        //WebDAV and screen sharing. Both KEY_WEBDAV_SUPPORT and KEY_SCREEN_SHARE were missing here
        //since they were introduced, which is exactly the kind of omission ChannelsConfigTest was
        //written to catch
        result.put(KEY_WEBDAV_SUPPORT, getWebDavSupport());
        result.put(KEY_ATOMIC_UPLOADS, isAtomicUploadsEnabled());
        result.put(KEY_SCREEN_SHARE, isScreenShareEnabled());
        result.put(KEY_SCREEN_MONITOR, getScreenMonitor());
        result.put(KEY_ALLOW_REMOTE_CONTROL, isRemoteControlEnabled());
        result.put(KEY_SCREEN_SHARE_CONFIRM, isScreenShareConfirmationEnabled());
        result.put(KEY_SCREEN_SHARE_MAX_QUALITY, getScreenShareMaxQuality().wireName());

        return result;
    }

    /**
     * Installs the given raw TLS keystore bytes (PKCS12/BKS) as the active certificate.
     * Symmetric counterpart of {@link #getTLSCertBytes()} - implementations should
     * persist the bytes in the platform-native form (e.g. write to disk and store
     * the file path on desktop, Base64-encode into preferences on Android) and
     * update {@code KEY_TLS_CERT} accordingly.
     * <p>
     * Default no-op so that platforms which do not support importing a certificate
     * (e.g. simple test stubs) can still implement {@link SHTTPSConfig}.
     */
    default void installTLSCertBytes(byte[] bytes) {
        // no-op
    }

    /**
     * Applies the values from a previously serialized configuration (see
     * {@link #serializeAll()}) onto this instance. Any key that is present in
     * {@code json} replaces the current value. Keys that are absent are left
     * untouched.
     * <p>
     * The TLS certificate bytes are intentionally NOT handled here - the caller
     * should invoke {@link #installTLSCertBytes(byte[])} separately.
     * <p>
     * The deprecated {@code KEY_USERNAME}/{@code KEY_PASSWORD} pair is skipped
     * because (a) it is replaced by {@code KEY_USERS} during config migration
     * and (b) writing the password through generic {@link #setString(String, String)}
     * would bypass platform-specific encryption.
     */
    @SuppressWarnings("deprecation")
    default void applyAll(JSONObject json) {
        if (json == null) return;

        if (json.has(KEY_ROOT_DIR)) {
            Object v = json.opt(KEY_ROOT_DIR);
            setRootDir(v == null || v == JSONObject.NULL ? null : String.valueOf(v));
        }
        if (json.has(KEY_RENDER_FOLDERS)) setRenderFolders(json.optBoolean(KEY_RENDER_FOLDERS, true));
        if (json.has(KEY_ALLOW_EDITING)) setAllowEditing(json.optBoolean(KEY_ALLOW_EDITING, false));
        if (json.has(KEY_PORT)) setPort(json.optInt(KEY_PORT, 8080));

        // KEY_USERNAME / KEY_PASSWORD intentionally skipped - handled by config migration into KEY_USERS.

        if (json.has(KEY_REDIRECT_TO_INDEX)) setRedirectToIndex(json.optBoolean(KEY_REDIRECT_TO_INDEX, true));
        if (json.has(KEY_USE_TLS)) setUseTLS(json.optBoolean(KEY_USE_TLS, false));
        // KEY_TLS_CERT intentionally skipped - handled via installTLSCertBytes().
        if (json.has(KEY_TLS_CERT_KEYSTORE_PASS)) {
            setTLSKeystorePassword(json.optString(KEY_TLS_CERT_KEYSTORE_PASS, null));
        }
        if (json.has(KEY_TLS_CERT_KEY_PASS)) {
            setTLSKeyPassword(json.optString(KEY_TLS_CERT_KEY_PASS, null));
        }
        if (json.has(KEY_TLS_GENERATED_CERT) && json.has(KEY_TLS_GENERATED_KEY)) {
            setGeneratedTLSKey(json.optString(KEY_TLS_GENERATED_KEY, null));
            setGeneratedTLSCert(json.optString(KEY_TLS_GENERATED_CERT, null));
        }
        if (json.has(KEY_ACME_ENABLED)) setAcmeEnabled(json.optBoolean(KEY_ACME_ENABLED, false));
        if (json.has(KEY_ACME_TERMS_ACCEPTED)) {
            setAcmeTermsAccepted(json.optBoolean(KEY_ACME_TERMS_ACCEPTED, false));
        }
        if (json.has(KEY_ACME_DIRECTORY)) setAcmeDirectory(json.optString(KEY_ACME_DIRECTORY, ""));
        if (json.has(KEY_ACME_VALIDATION)) setAcmeValidation(json.optString(KEY_ACME_VALIDATION, ""));
        if (json.has(KEY_ACME_ALIAS)) setAcmeAlias(json.optString(KEY_ACME_ALIAS, ""));
        if (json.has(KEY_ACME_ALIAS_TOKEN)) setAcmeAliasToken(json.optString(KEY_ACME_ALIAS_TOKEN, ""));
        if (json.has(KEY_ACME_ACCOUNT_KEY)) setAcmeAccountKey(json.optString(KEY_ACME_ACCOUNT_KEY, null));
        if (json.has(KEY_ACME_CERT) && json.has(KEY_ACME_KEY)) {
            setAcmeKey(json.optString(KEY_ACME_KEY, null));
            setAcmeCert(json.optString(KEY_ACME_CERT, null));
        }

        if (json.has(KEY_ALLOWED_NETWORK_INTERFACES)) {
            JSONArray arr = json.optJSONArray(KEY_ALLOWED_NETWORK_INTERFACES);
            if (arr != null && arr.length() > 0) {
                String[] interfaces = new String[arr.length()];
                for (int i = 0; i < arr.length(); i++) interfaces[i] = arr.optString(i, "");
                setAllowedNetworkInterfaces(interfaces);
            } else {
                setAllowedNetworkInterfaces(null);
            }
        }

        if (json.has(KEY_WHITE_LIST_MODE)) {
            int mode = json.optInt(KEY_WHITE_LIST_MODE, 0);
            setWhiteListMode(WhiteListMode.fromInt(mode));
        }
        if (json.has(KEY_WHITE_LIST_OF_IPS)) {
            JSONArray arr = json.optJSONArray(KEY_WHITE_LIST_OF_IPS);
            HashSet<String> set = new HashSet<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String s = arr.optString(i, null);
                    if (s != null && !s.isEmpty()) set.add(s);
                }
            }
            setWhiteList(set);
        }
        if (json.has(KEY_CUSTOM_HEADERS)) {
            setCustomHeaders(json.optString(KEY_CUSTOM_HEADERS, null));
        }

        if (json.has(KEY_DATABASE_ENABLED)) setDatabaseEnabled(json.optBoolean(KEY_DATABASE_ENABLED, false));
        if (json.has(KEY_DATABASE_PATH)) setDatabasePath(json.optString(KEY_DATABASE_PATH, null));
        if (json.has(KEY_ALLOW_DATABASE_TABLE_DATA_EDITING_API)) {
            setAllowDatabaseTableDataEditingApi(json.optBoolean(KEY_ALLOW_DATABASE_TABLE_DATA_EDITING_API, false));
        }
        if (json.has(KEY_DB_TRANSACTION_MAX_LIFETIME_MS)) {
            setDBTransactionMaxLifetimeMillis(json.optInt(KEY_DB_TRANSACTION_MAX_LIFETIME_MS, 5000));
        }
        if (json.has(KEY_DB_TRANSACTION_INACTIVITY_TIMEOUT_MS)) {
            setDBTransactionInactivityTimeoutMillis(json.optInt(KEY_DB_TRANSACTION_INACTIVITY_TIMEOUT_MS, 2000));
        }
        if (json.has(KEY_ALLOW_DATABASE_CUSTOM_SQL_REMOTE_API)) {
            setAllowDatabaseCustomSqlRemoteApi(json.optBoolean(KEY_ALLOW_DATABASE_CUSTOM_SQL_REMOTE_API, false));
        }

        if (json.has(KEY_REDIRECT_RULES)) {
            JSONArray arr = json.optJSONArray(KEY_REDIRECT_RULES);
            if (arr != null) {
                List<RedirectsMiddleware.RedirectRule> rules = new ArrayList<>(arr.length());
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.optJSONObject(i);
                    if (obj != null) rules.add(HandlersUtils.ruleFromJson(obj));
                }
                setRedirectRules(rules);
            } else {
                setRedirectRules(null);
            }
        }

        if (json.has(KEY_AUTH_MODE)) {
            String mode = json.optString(KEY_AUTH_MODE, AuthMode.NONE.name());
            try {
                setAuthMode(AuthMode.valueOf(mode));
            } catch (IllegalArgumentException ignored) {
                setAuthMode(AuthMode.NONE);
            }
        }

        if (json.has(KEY_USERS)) {
            JSONArray arr = json.optJSONArray(KEY_USERS);
            List<User> users = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.optJSONObject(i);
                    if (obj != null) {
                        try {
                            users.add(User.deserialize(obj));
                        } catch (JSONException ignored) {
                            // skip malformed user
                        }
                    }
                }
            }
            setUsers(users);
        }

        if (json.has(KEY_STORE_USERS_IN_DATABASE)) setStoreUsersInDatabase(json.optBoolean(KEY_STORE_USERS_IN_DATABASE, false));
        if (json.has(KEY_HOST)) setHost(json.optString(KEY_HOST, null));
        if (json.has(KEY_VERIFY_HOST)) setVerifyHost(json.optBoolean(KEY_VERIFY_HOST, false));
        if (json.has(KEY_EXTERNAL_HOST)) setExternalHost(json.optString(KEY_EXTERNAL_HOST, ""));
        if (json.has(KEY_EXTERNAL_PORT)) setExternalPort(json.optInt(KEY_EXTERNAL_PORT, 0));
        if (json.has(KEY_UPNP_ENABLED)) setUpnpEnabled(json.optBoolean(KEY_UPNP_ENABLED, false));
        if (json.has(KEY_LAN_NAME)) {
            String lanName = LanName.normalize(json.optString(KEY_LAN_NAME, ""));
            if (lanName != null) setLanName(lanName);
        }
        if (json.has(KEY_DDNS_ENABLED)) setDdnsEnabled(json.optBoolean(KEY_DDNS_ENABLED, false));
        if (json.has(KEY_DDNS_PROVIDER)) {
            setDdnsProvider(DdnsProvider.fromId(json.optString(KEY_DDNS_PROVIDER, "")));
        }
        if (json.has(KEY_DDNS_SERVER)) setDdnsServer(json.optString(KEY_DDNS_SERVER, ""));
        if (json.has(KEY_DDNS_USERNAME)) setDdnsUsername(json.optString(KEY_DDNS_USERNAME, ""));
        if (json.has(KEY_DDNS_SECRET)) setDdnsSecret(json.optString(KEY_DDNS_SECRET, ""));
        if (json.has(KEY_DDNS_URL)) setDdnsUrl(json.optString(KEY_DDNS_URL, ""));
        if (json.has(KEY_DDNS_WIFI_ONLY)) setDdnsWifiOnly(json.optBoolean(KEY_DDNS_WIFI_ONLY, true));
        if (json.has(KEY_ALLOW_USER_REGISTRATION)) setAllowedUserRegistration(json.optBoolean(KEY_ALLOW_USER_REGISTRATION, false));
        if (json.has(KEY_DEFAULT_ROLE_FOR_NEW_USER)) setDefaultRoleForNewUser(json.optString(KEY_DEFAULT_ROLE_FOR_NEW_USER, ""));
        if (json.has(KEY_GLOBAL_RATE_LIMIT)) setGlobalRateLimit(json.optInt(KEY_GLOBAL_RATE_LIMIT, 0));
        if (json.has(KEY_RATE_LIMITER_TRUST_IP_HEADERS)) setRateLimiterTrustToIPHeaders(json.optBoolean(KEY_RATE_LIMITER_TRUST_IP_HEADERS, false));
        if (json.has(KEY_NEW_USER_DIR_PATTERN)) setNewUserDirPattern(json.optString(KEY_NEW_USER_DIR_PATTERN, ""));

        if (json.has(KEY_ENABLE_CGI)) setCGIEnabled(json.optBoolean(KEY_ENABLE_CGI, false));
        if (json.has(KEY_CGI_FOLDER)) setCGIFolder(json.optString(KEY_CGI_FOLDER, null));
        if (json.has(KEY_CGI_PATH_PREFIX)) setCGIPathPrefix(json.optString(KEY_CGI_PATH_PREFIX, "/cgi-bin"));

        if (json.has(KEY_CGI_TYPES)) {
            JSONArray arr = json.optJSONArray(KEY_CGI_TYPES);
            setJSONArray(KEY_CGI_TYPES, arr != null ? arr : new JSONArray());
        }
        if (json.has(KEY_CORS_RULES)) {
            JSONArray arr = json.optJSONArray(KEY_CORS_RULES);
            setJSONArray(KEY_CORS_RULES, arr != null ? arr : new JSONArray());
        }
        if (json.has(KEY_HEADERS_OVERRIDES)) {
            JSONArray arr = json.optJSONArray(KEY_HEADERS_OVERRIDES);
            setJSONArray(KEY_HEADERS_OVERRIDES, arr != null ? arr : new JSONArray());
        }
        if (json.has(KEY_DEFAULT_TEXT_CHARSET)) setDefaultTextCharset(json.optString(KEY_DEFAULT_TEXT_CHARSET, null));
        if (json.has(KEY_COMPRESSION)) setCompressionEnabled(json.optBoolean(KEY_COMPRESSION, true));
        if (json.has(KEY_FILE_CACHE_MAX_AGE)) {
            setFileCacheMaxAgeSeconds(json.optInt(KEY_FILE_CACHE_MAX_AGE, FILE_CACHE_UNSPECIFIED));
        }
        if (json.has(KEY_FILE_CACHE_PRIVATE)) setFileCachePrivate(json.optBoolean(KEY_FILE_CACHE_PRIVATE, false));
        for (ServerLimit limit : ServerLimit.values()) {
            if (json.has(limit.key)) setLimit(limit, json.optInt(limit.key, limit.defaultValue));
        }

        if (json.has(KEY_CHANNELS_ENABLED)) setChannelsEnabled(json.optBoolean(KEY_CHANNELS_ENABLED, false));
        if (json.has(KEY_ALLOW_DYNAMIC_CHANNEL_CREATION)) {
            setAllowDynamicChannelCreation(json.optBoolean(KEY_ALLOW_DYNAMIC_CHANNEL_CREATION, false));
        }
        if (json.has(KEY_MAX_DYNAMIC_CHANNELS)) setMaxDynamicChannels(json.optInt(KEY_MAX_DYNAMIC_CHANNELS, 20));
        if (json.has(KEY_MAX_PARTICIPANTS_PER_CHANNEL)) {
            setMaxParticipantsPerChannel(json.optInt(KEY_MAX_PARTICIPANTS_PER_CHANNEL, 50));
        }
        if (json.has(KEY_CHANNEL_IDLE_TIMEOUT_MS)) {
            setChannelIdleTimeoutMillis(json.optInt(KEY_CHANNEL_IDLE_TIMEOUT_MS, 600_000));
        }
        if (json.has(KEY_CHANNEL_MAX_MESSAGE_BYTES)) {
            setChannelMaxMessageBytes(json.optInt(KEY_CHANNEL_MAX_MESSAGE_BYTES, 1024 * 1024));
        }
        if (json.has(KEY_CHANNEL_MESSAGE_RATE_LIMIT_PER_SECOND)) {
            setChannelMessageRateLimitPerSecond(json.optInt(KEY_CHANNEL_MESSAGE_RATE_LIMIT_PER_SECOND, 20));
        }
        if (json.has(KEY_PREDEFINED_CHANNELS)) {
            JSONArray arr = json.optJSONArray(KEY_PREDEFINED_CHANNELS);
            setJSONArray(KEY_PREDEFINED_CHANNELS, arr != null ? arr : new JSONArray());
        }

        if (json.has(KEY_WEBDAV_SUPPORT)) setWebDavSupport(json.optBoolean(KEY_WEBDAV_SUPPORT, false));
        if (json.has(KEY_ATOMIC_UPLOADS)) setAtomicUploadsEnabled(json.optBoolean(KEY_ATOMIC_UPLOADS, false));
        if (json.has(KEY_SCREEN_SHARE)) setScreenShareEnabled(json.optBoolean(KEY_SCREEN_SHARE, false));
        if (json.has(KEY_SCREEN_MONITOR)) {
            setScreenMonitor(json.optInt(KEY_SCREEN_MONITOR, SCREEN_MONITOR_PRIMARY));
        }
        if (json.has(KEY_ALLOW_REMOTE_CONTROL)) {
            setRemoteControlEnabled(json.optBoolean(KEY_ALLOW_REMOTE_CONTROL, false));
        }
        if (json.has(KEY_SCREEN_SHARE_CONFIRM)) {
            setScreenShareConfirmationEnabled(json.optBoolean(KEY_SCREEN_SHARE_CONFIRM, true));
        }
        if (json.has(KEY_SCREEN_SHARE_MAX_QUALITY)) {
            ScreenStreamQuality maxQuality = ScreenStreamQuality.fromWireName(
                    json.optString(KEY_SCREEN_SHARE_MAX_QUALITY, null));
            if (maxQuality != null) {
                setScreenShareMaxQuality(maxQuality);
            }
        }

        // Apply config version last so any incompatible/old field shapes were already accepted with their
        // documented semantics. The caller is responsible for invoking runMigrations() afterwards if needed.
        if (json.has(KEY_CONFIG_VERSION)) setConfigVersion(json.optInt(KEY_CONFIG_VERSION, CONFIG_VERSION));
    }


    @Keep
    enum AuthMode {
        NONE, WEB, BASIC_AUTH
    }

    enum WhiteListMode {
        ASK_AT_RUNTIME(1),
        PREDEFINED(2);

        private final int value;

        WhiteListMode(int value) {
            this.value = value;
        }

        public int getValue() {
            return value;
        }

        public static Set<WhiteListMode> fromInt(int value) {
            Set<WhiteListMode> result = new HashSet<>();
            for (WhiteListMode mode : SHTTPSConfig.WhiteListMode.values()) {
                if ((mode.getValue() & value) != 0) {
                    result.add(mode);
                }
            }
            return result;
        }

        public static int toInt(Set<WhiteListMode> value) {
            int result = 0;
            for (WhiteListMode mode : value) {
                result |= mode.getValue();
            }
            return result;
        }
    }
}
