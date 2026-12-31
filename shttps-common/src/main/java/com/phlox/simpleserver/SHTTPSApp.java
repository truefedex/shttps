package com.phlox.simpleserver;

import com.phlox.server.SimpleHttpServer;
import com.phlox.server.handlers.HttpsRedirectHandler;
import com.phlox.server.handlers.RequestHandler;
import com.phlox.server.handlers.router.middleware.Middleware;
import com.phlox.server.handlers.router.middleware.impl.CORSMiddleware;
import com.phlox.server.handlers.router.middleware.impl.CustomHeadersMiddleware;
import com.phlox.server.handlers.router.middleware.impl.RateLimitingMiddleware;
import com.phlox.server.handlers.router.middleware.impl.RedirectsMiddleware;
import com.phlox.server.handlers.router.Router;
import com.phlox.server.request.Request;
import com.phlox.server.request.RequestContext;
import com.phlox.server.responses.Response;
import com.phlox.server.utils.HTTPUtils;
import com.phlox.server.utils.MultiMap;
import com.phlox.server.utils.SHTTPSLoggerProxy;
import com.phlox.server.utils.docfile.DocumentFile;
import com.phlox.server.websocket.WebSocketCloseCodes;
import com.phlox.simpleserver.auth.AuthManager;
import com.phlox.simpleserver.auth.ConfigBasedUserStore;
import com.phlox.simpleserver.auth.DBBasedUserStore;
import com.phlox.simpleserver.auth.DummyAuthManager;
import com.phlox.simpleserver.auth.UserStore;
import com.phlox.simpleserver.auth.basic.BasicAuthManager;
import com.phlox.simpleserver.auth.basic.BasicAuthMiddleware;
import com.phlox.simpleserver.auth.web.CaptchaManager;
import com.phlox.simpleserver.auth.web.CaptchaRequestHandler;
import com.phlox.simpleserver.auth.web.InMemorySessionManager;
import com.phlox.simpleserver.auth.web.LoginRequestHandler;
import com.phlox.simpleserver.auth.web.LogoutRequestHandler;
import com.phlox.simpleserver.auth.web.SessionManager;
import com.phlox.simpleserver.auth.web.UserRegistrationRequestHandler;
import com.phlox.simpleserver.auth.web.WebAuthManager;
import com.phlox.simpleserver.auth.web.WebAuthMiddleware;
import com.phlox.simpleserver.channels.ChannelManager;
import com.phlox.simpleserver.database.Database;
import com.phlox.simpleserver.database.DatabaseMigrator;
import com.phlox.simpleserver.database.SHTTPSDatabaseFabric;
import com.phlox.simpleserver.acme.AcmeStatus;
import com.phlox.simpleserver.acme.AcmeUpdater;
import com.phlox.simpleserver.acme.AcmeValidation;
import com.phlox.simpleserver.ddns.DdnsStatus;
import com.phlox.simpleserver.ddns.DdnsUpdater;
import com.phlox.simpleserver.ddns.DomainNameSettings;
import com.phlox.simpleserver.ddns.ExternalHost;
import com.phlox.simpleserver.ddns.HostVerification;
import com.phlox.simpleserver.mdns.LanNameStatus;
import com.phlox.simpleserver.mdns.MdnsResponder;
import com.phlox.simpleserver.upnp.PortMapper;
import com.phlox.simpleserver.upnp.PortMappingStatus;
import com.phlox.simpleserver.exec.CgiMiddleware;
import com.phlox.simpleserver.handlers.channels.ChannelWebSocketHandler;
import com.phlox.simpleserver.handlers.channels.ChannelsCollectionRequestHandler;
import com.phlox.simpleserver.handlers.channels.ChannelsPathRequestHandler;
import com.phlox.simpleserver.handlers.database.DBCustomSQLRequestHandler;
import com.phlox.simpleserver.handlers.database.DBDeleteRequestHandler;
import com.phlox.simpleserver.handlers.database.DBInsertRequestHandler;
import com.phlox.simpleserver.handlers.database.DBSchemaRequestHandler;
import com.phlox.simpleserver.handlers.database.DBSingleCellDataRequestHandler;
import com.phlox.simpleserver.handlers.database.DBTableDataRequestHandler;
import com.phlox.simpleserver.handlers.database.DBTransactionWebSocketHandler;
import com.phlox.simpleserver.handlers.database.DBUpdateRequestHandler;
import com.phlox.simpleserver.handlers.files.DeleteFileRequestHandler;
import com.phlox.simpleserver.handlers.files.FileListRequestHandler;
import com.phlox.simpleserver.handlers.files.MoveFileRequestHandler;
import com.phlox.simpleserver.handlers.files.NewFolderRequestHandler;
import com.phlox.simpleserver.handlers.files.RenameFileRequestHandler;
import com.phlox.simpleserver.handlers.files.StaticAssetsRequestHandler;
import com.phlox.simpleserver.handlers.files.StaticFileRequestHandler;
import com.phlox.simpleserver.handlers.files.ThumbnailHandler;
import com.phlox.simpleserver.handlers.files.ZipDownloadRequestHandler;
import com.phlox.simpleserver.handlers.files.upload.UploadFileRequestHandler;
import com.phlox.simpleserver.handlers.files.webdav.LockManager;
import com.phlox.simpleserver.handlers.main.FilesRequestHandler;
import com.phlox.simpleserver.handlers.system.StatusRequestHandler;
import com.phlox.simpleserver.tls.GeneratedCertificate;
import com.phlox.simpleserver.tls.SelfSignedCertificate;
import com.phlox.simpleserver.tls.ServerKeyStore;
import com.phlox.simpleserver.utils.Holder;
import com.phlox.simpleserver.utils.SHTTPSPlatformUtils;
import com.phlox.simpleserver.utils.ServerLogsCollector;

import org.jetbrains.annotations.Nullable;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.UnknownHostException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.KeyManagementException;
import java.security.KeyStoreException;
import java.security.NoSuchAlgorithmException;
import java.security.UnrecoverableKeyException;
import java.security.cert.CertificateException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class SHTTPSApp {
    private static SHTTPSApp instance;
    public final SHTTPSConfig config;
    public final SHTTPSPlatformUtils platformUtils;
    public final SHTTPSDatabaseFabric databaseFabric;
    private final SHTTPSLoggerProxy.Logger logger = SHTTPSLoggerProxy.getLogger(getClass());

    private final Holder<Database> database = new Holder<>(null);
    /** Every live WebSocket channel; handed to the channel handlers when the routes are built. */
    private final ChannelManager channelManager = new ChannelManager();
    public final ServerLogsCollector logsCollector = new ServerLogsCollector(ServerLimit.LOG_ENTRIES.defaultValue);
    /** For an application that has nowhere to show the log. Read when the server starts. */
    public volatile boolean requestLogEnabled = true;
    public RateLimitingMiddleware rateLimitingMiddleware;
    /**
     * Limits how often one client may open a database transaction session. Separate from the global
     * limiter because it applies to that one route whether or not the global limit is switched on -
     * a transaction holds the database's single writer, so a reconnect loop is a denial of service
     * on every other database request.
     */
    public RateLimitingMiddleware dbTransactionRateLimitingMiddleware;
    /**
     * In the same spirit as the login route's ten per minute: generous for a client that opens a
     * session per batch of work, tight enough to stop one that reconnects in a loop.
     */
    public static final int DB_TRANSACTION_HANDSHAKES_PER_MINUTE = 10;
    private UserStore userStore;
    private SessionManager sessionManager;
    //built for the configured auth mode when the server starts; handlers registered from outside
    //(see Callback.onRouterPrepared) need it to evaluate user rights
    private volatile AuthManager authManager;
    public Callback callback;
    private volatile SimpleHttpServer server = null;
    private volatile int shutdownTimeout = 0;
    private final ScheduledExecutorService scheduledThreadPool = Executors.newScheduledThreadPool(1);
    private volatile ScheduledFuture<?> shutdownFuture = null;
    /** The repeating sweep that collects dynamic channels nobody has used for a while. */
    private volatile ScheduledFuture<?> channelIdleSweepFuture = null;
    /** Keeps the domain name up to date while the server runs; null when that is switched off. */
    private volatile DdnsUpdater ddnsUpdater = null;
    /** Keeps the port of the router open while the server runs; null when that is switched off. */
    private volatile PortMapper portMapper = null;
    /** Answers to the name in the local network while the server runs; null when there is none. */
    private volatile MdnsResponder lanNameResponder = null;
    /** Keeps the certificate of Let's Encrypt valid while the server runs; null when none is wanted. */
    private volatile AcmeUpdater acmeUpdater = null;
    private static final long PORT_MAPPING_DELAY_MS = 10_000L;
    public ServerVersionInfo serverVersionInfo = new ServerVersionInfo("SHTTPS", "unknown");
    public long serverStartTimeMillis;
    /** @see #getWebAssetsVersion() */
    private volatile String webAssetsVersion = null;

    /** Where the bundled web UI lives, both on the classpath and in the URLs that reach it. */
    public static final String WEB_ASSETS_PATH = "shttps-static-public";

    public static SHTTPSApp init(SHTTPSConfig config, SHTTPSPlatformUtils platformUtils, SHTTPSDatabaseFabric databaseFabric) {
        if (instance != null) {
            throw new IllegalStateException("App already initialized");
        }
        instance = new SHTTPSApp(config, platformUtils, databaseFabric);
        config.runMigrations();
        return instance;
    }

    /**
     * The token every URL of the bundled web UI carries as {@code ?v=...}, and with it the one
     * thing a browser goes by when deciding whether it may answer a request out of its own cache:
     * the URL. Validators tell a browser how to check a file it already has; they do nothing for
     * one it was told it need not check, and anyone upgrading from a build that shipped before
     * those validators existed has exactly that - the old scripts, kept against the new markup,
     * which looks like a UI that has quietly died rather than a stale file. A new token moves the
     * whole web UI to URLs that browser has never seen.
     * <p>
     * It is the application's own version, which is what changes when the assets do. A build that
     * never says what version it is - the default {@code unknown} - falls back to the date of the
     * assets themselves, so that such a build is not pinned to one token forever.
     */
    public String getWebAssetsVersion() {
        String known = webAssetsVersion;
        if (known != null) {
            return known;
        }
        ServerVersionInfo info = serverVersionInfo;
        String computed = sanitizeVersionToken(info == null ? null : info.version);
        if (computed.isEmpty() || computed.equals("unknown")) {
            long assetsDate = platformUtils.getAssetLastModified(WEB_ASSETS_PATH + "/common.js");
            computed = assetsDate > 0 ? Long.toHexString(assetsDate) : "0";
        }
        webAssetsVersion = computed;
        return computed;
    }

    /** Keeps the token to what goes into a URL query untouched, whatever a host app reports. */
    private static String sanitizeVersionToken(String version) {
        if (version == null) {
            return "";
        }
        StringBuilder result = new StringBuilder(version.length());
        for (int i = 0; i < version.length() && result.length() < 32; i++) {
            char c = version.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '-' || c == '_') {
                result.append(c);
            }
        }
        return result.toString();
    }

    public static SHTTPSApp getInstance() {
        if (instance == null) {
            throw new IllegalStateException("App not initialized");
        }
        return instance;
    }

    public static void destroy() {
        SHTTPSApp instance = SHTTPSApp.instance;
        if (instance == null) {
            throw new IllegalStateException("App not initialized");
        }
        instance.stopServer();
        Database db = instance.database.get();
        if (db != null) {
            try {
                db.close();
            } catch (Exception e) {
                instance.logger.e("Failed to close database", e);
            }
            instance.database.set(null);
        }
        instance.scheduledThreadPool.shutdownNow();
        SHTTPSApp.instance = null;
    }

    private SHTTPSApp(SHTTPSConfig config, SHTTPSPlatformUtils platformUtils, SHTTPSDatabaseFabric databaseFabric) {
        instance = this;
        this.config = config;
        this.platformUtils = platformUtils;
        this.databaseFabric = databaseFabric;

        DocumentFile www = config.getRootDir();
        if (www == null) {
            www = platformUtils.getDefaultRootDir();
            config.setRootDir(www.getUri());
        }
    }

    public synchronized void initIO() {
        if (config.isDatabaseEnabled()) {
            String path = resolveDatabasePath();
            if (path == null) {
                logger.e("Database is enabled but \"" + SHTTPSConfig.KEY_DATABASE_PATH + "\" is not set" +
                        " in the config, and this platform offers no default location. Set \"" +
                        SHTTPSConfig.KEY_DATABASE_PATH + "\" to the SQLite file to use, or turn \"" +
                        SHTTPSConfig.KEY_DATABASE_ENABLED + "\" off. Starting without a database.");
                return;
            }
            try {
                Database database = databaseFabric.openDatabase(path);
                Map<String, Object> bdStatus = database.getStatus();
                logger.i("Database opened: " + bdStatus);
                DatabaseMigrator.runMigrations(database, config.isStoreUsersInDatabase());
                setDatabase(database);
            } catch (Exception e) {
                logger.e("Failed to open database: " + path, e);
            }
        }
    }

    /**
     * The database file to open, filling in the platform default for a config that switched the
     * feature on without naming one - the way the constructor fills in a missing root dir. That is
     * the normal state of a hand-written command line config: {@link SHTTPSConfig#getDatabasePath()}
     * defaults to null, and a config file written by the desktop build stores it as an empty string,
     * so both count as "not set" here.
     * <p>
     * A resolved default is written back to the config, so the file is named in one place and
     * everything else reading the path afterwards - the status page, backup export - sees the same
     * one. Null only when the platform has no default either; that is the caller's to report.
     */
    private @Nullable String resolveDatabasePath() {
        String path = config.getDatabasePath();
        if (path != null && !path.isEmpty()) return path;
        String defaultPath = config.getDefaultDatabasePath();
        if (defaultPath == null || defaultPath.isEmpty()) return null;
        logger.i("Database is enabled without a \"" + SHTTPSConfig.KEY_DATABASE_PATH + "\"; using " +
                defaultPath);
        config.setDatabasePath(defaultPath);
        return defaultPath;
    }

    public synchronized void startServer() throws UnrecoverableKeyException, CertificateException, IOException, KeyStoreException, NoSuchAlgorithmException, KeyManagementException {
        //a bind that fails, or anything else before the accept thread is up, has already created
        //the limiters, the idle sweep and the auth manager. Those have to go with the exception,
        //the same way a server that later dies on its own is cleaned up from onServerStopped.
        SimpleHttpServer running = this.server;
        if (running != null && running.isListenThreadRunning()) {
            //two restarts racing each other both end in a start. The second one must not build a
            //server that fails to bind and then tear down the resources of the one that did
            logger.w("startServer: the server is already running");
            return;
        }
        boolean listening = false;
        SimpleHttpServer created = null;
        try {
        List<Middleware> globalMiddlewares = new ArrayList<>();
        //Setup middlewares
        List<Middleware> authMiddlewares = new ArrayList<>();

        final String loginFormPath = "/shttps-static-public/auth/";
        AuthManager authManager;

        switch (config.getAuthMode()) {
            case BASIC_AUTH:
                authManager = new BasicAuthManager(provideUserStore());
                BasicAuthMiddleware authMiddleware = new BasicAuthMiddleware(authManager);
                authMiddlewares.add(authMiddleware);
                break;
            case WEB:
                authManager = new WebAuthManager(provideUserStore(),
                        provideSessionManager(false));
                WebAuthMiddleware authMiddleware1 = new WebAuthMiddleware(authManager,
                        loginFormPath, config.isAllowedUserRegistration());
                authMiddlewares.add(authMiddleware1);
                break;
            default:
                authManager = new DummyAuthManager();
                break;
        }
        this.authManager = authManager;

        rateLimitingMiddleware = new RateLimitingMiddleware(
                config.getGlobalRateLimit(),
                1000 * 60,//minute
                config.getRateLimiterTrustToIPHeaders()
        );
        if (config.getGlobalRateLimit() > 0) {
            globalMiddlewares.add(rateLimitingMiddleware);
        }

        List<CORSMiddleware.CORSRule> corsRules = config.getCORSRules();
        if (corsRules != null) {
            globalMiddlewares.add(new CORSMiddleware(corsRules));
        }


        List<RedirectsMiddleware.RedirectRule> redirectRules = config.getRedirectRules();
        if (redirectRules != null) {
            RedirectsMiddleware redirectsMiddleware = new RedirectsMiddleware();
            redirectsMiddleware.setRedirectRules(Collections.emptyList());
            for (RedirectsMiddleware.RedirectRule rule : redirectRules) {
                if (rule.enabled) {
                    redirectsMiddleware.addRedirectRule(rule);
                }
            }
            globalMiddlewares.add(redirectsMiddleware);
        }

        List<CustomHeadersMiddleware.Rule> customHeadersRules = config.getHeadersOverrides();
        if (customHeadersRules != null) {
            globalMiddlewares.add(new CustomHeadersMiddleware(customHeadersRules));
        }

        LockManager lockManager = new LockManager();

        //Setup routes
        logsCollector.setLimits(config.getLimit(ServerLimit.LOG_ENTRIES),
                config.getLimit(ServerLimit.LOG_BODY_KB) * 1024);
        ServerLogsCollector requestLog = requestLogEnabled ? logsCollector : null;
        Router router = new Router(requestLog, globalMiddlewares);
        //file handlers
        router.addRoute("/api/file/download", Set.of("GET", "HEAD"), new StaticFileRequestHandler(config, authManager, userStore, lockManager), authMiddlewares);
        router.addRoute("/api/file/new-folder", Set.of("POST"), new NewFolderRequestHandler(config, authManager, userStore, lockManager), authMiddlewares);
        router.addRoute("/api/file/rename", Set.of("POST"), new RenameFileRequestHandler(config, authManager, userStore, lockManager), authMiddlewares);
        router.addRoute("/api/file/upload", Set.of("PUT"), new UploadFileRequestHandler(config, authManager, userStore, lockManager), authMiddlewares);
        router.addRoute("/api/file/delete", Set.of("DELETE"), new DeleteFileRequestHandler(config, authManager, userStore, lockManager), authMiddlewares);
        router.addRoute("/api/file/move", Set.of("POST"), new MoveFileRequestHandler(config, authManager, userStore, lockManager), authMiddlewares);
        router.addRoute("/api/file/list", Set.of("GET"), new FileListRequestHandler(config, authManager, userStore, lockManager), authMiddlewares);
        router.addRoute("/api/file/thumbnail", Set.of("GET"), new ThumbnailHandler(config, authManager, userStore, lockManager), authMiddlewares);
        router.addRoute("/api/file/zip", Set.of("POST"), new ZipDownloadRequestHandler(config, authManager, userStore, lockManager), authMiddlewares);

        //database handlers
        router.addRoute("/api/db/schema", Set.of("GET"), new DBSchemaRequestHandler(database, config, authManager), authMiddlewares);
        router.addRoute("/api/db/table", Set.of("GET", "POST"), new DBTableDataRequestHandler(database, config, authManager), authMiddlewares);
        router.addRoute("/api/db/insert", Set.of("POST"), new DBInsertRequestHandler(database, config, authManager), authMiddlewares);
        router.addRoute("/api/db/update", Set.of("PUT"), new DBUpdateRequestHandler(database, config, authManager), authMiddlewares);
        router.addRoute("/api/db/delete", Set.of("DELETE"), new DBDeleteRequestHandler(database, config, authManager), authMiddlewares);
        router.addRoute("/api/db/query", Set.of("POST"), new DBCustomSQLRequestHandler(database, config, authManager), authMiddlewares);
        router.addRoute("/api/db/cell-data", Set.of("GET", "POST"), new DBSingleCellDataRequestHandler(database, config, authManager), authMiddlewares);
        //a WebSocket handshake is an ordinary GET, so it goes through the same middlewares as the
        //rest - plus one of its own: an open transaction holds the single database writer, so the
        //rate at which sessions may be started is limited whether or not the global limit is on
        dbTransactionRateLimitingMiddleware = new RateLimitingMiddleware(
                DB_TRANSACTION_HANDSHAKES_PER_MINUTE,
                1000 * 60,//minute
                config.getRateLimiterTrustToIPHeaders()
        );
        List<Middleware> dbTransactionMiddlewares = new ArrayList<>(authMiddlewares);
        dbTransactionMiddlewares.add(dbTransactionRateLimitingMiddleware);
        router.addRoute(DBTransactionWebSocketHandler.PATH, Set.of("GET"), new DBTransactionWebSocketHandler(database, config, authManager), dbTransactionMiddlewares);

        //channel handlers
        //the predefined channels are rebuilt here rather than kept across restarts: they are a
        //configuration setting, and this is the moment the configuration is read
        channelManager.applyPredefinedChannels(config);
        startChannelIdleSweep();
        ChannelWebSocketHandler channelWebSocketHandler =
                new ChannelWebSocketHandler(channelManager, config, authManager);
        router.addRoute(ChannelsCollectionRequestHandler.PATH, Set.of("GET", "POST"),
                new ChannelsCollectionRequestHandler(channelManager, config, authManager), authMiddlewares);
        //{id} and its sub-paths are parsed by the handler itself - the router has no path parameters
        router.addRouteByPathPrefix(ChannelsPathRequestHandler.PATH_PREFIX,
                new ChannelsPathRequestHandler(channelManager, config, authManager, channelWebSocketHandler),
                authMiddlewares);

        //system handlers
        router.addRoute("/api/system/status", Set.of("GET"), new StatusRequestHandler(this, authManager), authMiddlewares);

        //auth handlers (if any)
        if (config.getAuthMode().equals(SHTTPSConfig.AuthMode.WEB)) {
            assert authManager instanceof WebAuthManager;
            List<Middleware> loginMiddlewares = new ArrayList<>();
            loginMiddlewares.add(new RateLimitingMiddleware(10, 1000 * 60, config.getRateLimiterTrustToIPHeaders()));
            router.addRoute("/api/user/login", Set.of("POST"), new LoginRequestHandler(authManager), loginMiddlewares);

            router.addRoute("/api/user/logout", Set.of("POST"), new LogoutRequestHandler(authManager), authMiddlewares);

            if (config.isAllowedUserRegistration()) {
                CaptchaManager captchaManager = new CaptchaManager(platformUtils);
                List<Middleware> captchaMiddlewares = new ArrayList<>();
                captchaMiddlewares.add(new RateLimitingMiddleware(5, 1000 * 60, config.getRateLimiterTrustToIPHeaders()));
                router.addRoute("/api/captcha", Set.of("GET"), new CaptchaRequestHandler(captchaManager), captchaMiddlewares);

                List<Middleware> userRegMiddlewares = new ArrayList<>();
                userRegMiddlewares.add(new RateLimitingMiddleware(3, 1000 * 60, config.getRateLimiterTrustToIPHeaders()));
                router.addRoute("/api/user/register", Set.of("POST"),
                        new UserRegistrationRequestHandler((WebAuthManager) authManager, captchaManager), userRegMiddlewares);
            }
        }


        //build-in pages
        router.addRouteByPathPrefix("/" + WEB_ASSETS_PATH,
                new StaticAssetsRequestHandler(WEB_ASSETS_PATH, "/" + WEB_ASSETS_PATH, config), authMiddlewares);


        List<Middleware> filesRequestHandlerMiddlewares = new ArrayList<>(authMiddlewares);
        if (config.isCGIEnabled()) {
            //CGI middleware will be added behind auth middleware
            //but before any static file processing (except built-in assets files)
            //Is it ideal place? Time will show
            filesRequestHandlerMiddlewares.add(new CgiMiddleware(config, authManager));
        }

        Callback callback = SHTTPSApp.this.callback;
        if (callback != null) {
            callback.onRouterPrepared(router, filesRequestHandlerMiddlewares);
        }

        FilesRequestHandler filesRequestHandler = new FilesRequestHandler(config, authManager, userStore, lockManager);
        router.addRouteByPathPrefix("/", filesRequestHandler, filesRequestHandlerMiddlewares);

        //handle OPTIONS * HTTP/1.1 request
        RequestHandler optionsHandler = (context, request) ->
                FilesRequestHandler.prepareOptionsResponse(null, config);
        router.addRoute("*", Set.of("OPTIONS"), optionsHandler, authMiddlewares);

        //filled in once the server object exists; the accept thread reads it from onServerStopped
        final SimpleHttpServer[] listenServer = new SimpleHttpServer[1];
        SimpleHttpServer.Callback serverCallback = new SimpleHttpServer.Callback() {
            @Override
            public void onServerStarted() {
                logger.i("Server started");
                Callback callback = SHTTPSApp.this.callback;
                if (callback != null) {
                    callback.onServerStarted();
                }
            }
            @Override
            public void onServerStopped() {
                //a server that gave up on a full heap may run out of memory in here again, hence
                //the finally blocks: the host has to hear about it whatever fails before that
                boolean stoppedByItself = false;
                try {
                    //the accept thread is the one calling this. Take the app lock only for the bookkeeping
                    //and let go of it before the host callback: that callback is allowed to start or stop
                    //the server, and stop joins this thread.
                    synchronized (SHTTPSApp.this) {
                        if (server == listenServer[0]) {
                            //stopServer() clears the field before it wakes the accept thread, so
                            //nobody has asked this server to stop
                            stoppedByItself = true;
                            server = null;
                            releaseServerResources();
                        }
                    }
                } finally {
                    Callback callback = SHTTPSApp.this.callback;
                    if (callback != null) {
                        try {
                            callback.onServerStopped();
                        } finally {
                            if (stoppedByItself) {
                                callback.onServerStoppedByItself();
                            }
                        }
                    }
                }
                logger.i(stoppedByItself ? "Server stopped by itself" : "Server stopped");
            }
            @Override
            public void onNewConnection(Socket socket, long connectionId) {
                SocketAddress address = socket.getRemoteSocketAddress();
                logger.i("New connection #" + connectionId + " from " + (address != null ? address.toString() : "unknown address"));
                Callback callback = SHTTPSApp.this.callback;
                if (callback != null) {
                    callback.onNewConnection(socket);
                }
                setupShutdownTimeout();
            }

            @Override
            public void onConnectionTracked(Socket socket, long connectionId) {
                Callback callback = SHTTPSApp.this.callback;
                if (callback != null) {
                    callback.onConnectionTracked(socket);
                }
            }

            @Override
            public void onConnectionClosed(Socket socket, String reason, long connectionId) {
                if (reason == null) {
                    logger.i("Connection #" + connectionId + " closed normally");
                } else {
                    logger.i("Connection #" + connectionId + " closed by reason: " + reason);
                }
                Callback callback = SHTTPSApp.this.callback;
                if (callback != null) {
                    callback.onConnectionClosed(socket, reason);
                }
            }
            @Override
            public void onConnectionError(Socket socket, Exception e, long connectionId) {
                logger.e("Connection #" + connectionId + " error: " + e.toString());
            }
            @Override
            public void onConnectionRequest(RequestContext context, Request request) {
                logger.d("cn#" + request.connectionId + " >" + request.method + " " + request.path);
            }
            @Override
            public void onConnectionResponse(RequestContext context, Request request, Response response) {
                logger.d("cn#" + request.connectionId + " <" + response.code + " " + response.phrase);
                if (requestLog != null) requestLog.onResponseReady(context, request, response);
            }

            @Override
            public void onConnectionRejected(Socket socket, int reason, long connectionId) {
                Callback callback = SHTTPSApp.this.callback;
                if (callback != null) {
                    callback.onConnectionRejected(socket, reason);
                    logger.w("Connection #" + connectionId + " rejected reason: " + reason);
                }
            }
        };

        SimpleHttpServer srv = new SimpleHttpServer(router, serverCallback);
        listenServer[0] = srv;
        created = srv;
        srv.protocolNegotiator = platformUtils.getProtocolNegotiator();
        srv.plainHttpDetector = platformUtils.getPlainHttpDetector();
        srv.plainHttpHandler = new HttpsRedirectHandler(host ->
                host.equalsIgnoreCase(config.getExternalHost()) ? ExternalHost.getPort(config) : 80);
        srv.compressionEnabled = config.isCompressionEnabled();
        srv.maxConnections = config.getLimit(ServerLimit.MAX_CONNECTIONS);
        srv.connectionKeepAliveTimeoutSeconds = config.getLimit(ServerLimit.KEEP_ALIVE_SECONDS);
        srv.maxInMemoryBodySize = config.getLimit(ServerLimit.MEMORY_BODY_MB) * 1024 * 1024;
        srv.transferBufferSize = config.getLimit(ServerLimit.TRANSFER_BUFFER_KB) * 1024;
        srv.hostVerifier = HostVerification.of(config);

        String[] allowedInterfaces = config.getAllowedNetworkInterfaces();
        if (allowedInterfaces != null && allowedInterfaces.length > 0) {
            srv.allowedNetworkInterfaces = platformUtils.findInterfaces(allowedInterfaces);
        }

        if (!config.getWhiteListMode().isEmpty()) {
            HashSet<InetAddress> allowedClientAddressesParsed = new HashSet<>();
            if (config.getWhiteListMode().contains(SHTTPSConfig.WhiteListMode.PREDEFINED)) {
                HashSet<String> allowedClientAddresses = config.getWhiteList();
                for (String address : allowedClientAddresses) {
                    try {
                        allowedClientAddressesParsed.add(InetAddress.getByName(address));
                    } catch (UnknownHostException e) {
                        logger.e("Error while processing whitelist", e);
                    }
                }
            }
            srv.allowedClientAddresses = allowedClientAddressesParsed;
        }

        String customResponseHeadersStr = config.getCustomHeaders();
        if (!customResponseHeadersStr.isEmpty()) {
            MultiMap<String, String> customResponseHeadersMap = HTTPUtils.parseHttpHeaders(customResponseHeadersStr);
            if (!customResponseHeadersMap.isEmpty()) {
                srv.additionalResponseHeaders = customResponseHeadersMap;
            }
        }

        if (config.getUseTLS()) {
            ServerKeyStore keys;
            try {
                keys = ServerKeyStore.of(config);
                if (keys.source == ServerKeyStore.Source.SELF_SIGNED) {
                    //the only place to look it up for the command line server
                    logger.i("Self-signed certificate, SHA-256 fingerprint: " +
                            SelfSignedCertificate.getFingerprint(GeneratedCertificate.getOrCreate(config).certificate));
                }
            } catch (Exception e) {
                throw new IllegalStateException("Failed to prepare the certificate", e);
            }
            if (keys.keyPassword == null) {
                throw new IllegalStateException("Certificate password not set!");
            }
            this.server = srv;
            srv.startListen(config.getPort(), keys.keyStore, keys.keyPassword);
        } else {
            this.server = srv;
            srv.startListen(config.getPort());
        }
        listening = true;
        this.serverStartTimeMillis = System.currentTimeMillis();
        setupShutdownTimeout();
        startPortMapping();
        startLanName();
        startDdns();
        //for the router to open the port that may be needed
        startAcme(config.isUpnpEnabled() && AcmeValidation.of(config) == AcmeValidation.PORT_443 ?
                PORT_MAPPING_DELAY_MS : 0);
        } finally {
            if (!listening) {
                //only the server this call created; anything else in the field is not ours to drop
                if (created != null && this.server == created) {
                    this.server = null;
                }
                releaseServerResources();
            }
        }
    }

    /**
     * Starts the repeating collection of dynamic channels that have been empty for longer than
     * {@code getChannelIdleTimeoutMillis()}. Runs on the app's scheduler, like the shutdown timer;
     * {@link #stopServer()} cancels it, so a restart replaces it rather than adding a second one.
     */
    private void startChannelIdleSweep() {
        ScheduledFuture<?> previous = this.channelIdleSweepFuture;
        if (previous != null) {
            previous.cancel(false);
            this.channelIdleSweepFuture = null;
        }
        if (!config.isChannelsEnabled()) return;
        int timeout = config.getChannelIdleTimeoutMillis();
        if (timeout <= 0) return;//the sweep is switched off
        //often enough that a collected channel is gone soon after it has earned it, rarely enough
        //that a ten minute timeout does not mean a wake-up every second
        long period = Math.max(1000, Math.min(timeout / 2, 60000));
        this.channelIdleSweepFuture = scheduledThreadPool.scheduleWithFixedDelay(() -> {
            try {
                channelManager.collectIdleChannels(config);
            } catch (Throwable t) {
                //anything escaping here would cancel the repeating task for the rest of the run
                logger.e("Channel idle sweep failed", t);
            }
        }, period, period, TimeUnit.MILLISECONDS);
    }

    /**
     * Drops everything {@link #startServer()} created besides the accept thread itself: limiters,
     * the channel sweep, the channels, the inactivity timer and the auth manager. Idempotent.
     * The sweep goes first so it cannot be inside {@link ChannelManager#collectIdleChannels} while
     * {@link ChannelManager#closeAll} takes the channels out.
     */
    private void releaseServerResources() {
        stopAcme();
        stopDdns();
        stopPortMapping();
        stopLanName();

        ScheduledFuture<?> sweep = this.channelIdleSweepFuture;
        if (sweep != null) {
            sweep.cancel(false);
            this.channelIdleSweepFuture = null;
        }

        channelManager.closeAll(WebSocketCloseCodes.GOING_AWAY, "Server stopped");

        RateLimitingMiddleware rateLimitingMiddleware = this.rateLimitingMiddleware;
        if (rateLimitingMiddleware != null) {
            rateLimitingMiddleware.shutdown();
            this.rateLimitingMiddleware = null;
        }

        RateLimitingMiddleware dbTransactionRateLimiter = this.dbTransactionRateLimitingMiddleware;
        if (dbTransactionRateLimiter != null) {
            dbTransactionRateLimiter.shutdown();
            this.dbTransactionRateLimitingMiddleware = null;
        }

        ScheduledFuture<?> future = this.shutdownFuture;
        if (future != null) {
            future.cancel(false);
            this.shutdownFuture = null;
        }

        //belongs to the server that just stopped: the next start builds one for whatever auth mode
        //is configured then
        this.authManager = null;
    }

    private void startDdns() {
        stopDdns();
        if (!config.isDdnsEnabled()) return;
        ServerVersionInfo version = serverVersionInfo;
        DdnsUpdater updater = new DdnsUpdater(config, new DdnsUpdater.Host() {
            @Override
            public boolean isNetworkSuitable() {
                Callback callback = SHTTPSApp.this.callback;
                return callback == null || callback.isNetworkSuitableForDdns();
            }

            @Override
            public void onStatusChanged() {
                notifyDdnsStatusChanged();
            }
        }, version == null ? "unknown" : version.version);
        this.ddnsUpdater = updater;
        updater.start();
    }

    private void stopDdns() {
        DdnsUpdater updater = this.ddnsUpdater;
        if (updater != null) {
            updater.stop();
            this.ddnsUpdater = null;
        }
    }

    private void notifyDdnsStatusChanged() {
        Callback callback = SHTTPSApp.this.callback;
        if (callback != null) callback.onDdnsStatusChanged();
    }

    private void startAcme(long delayMs) {
        stopAcme();
        if (!config.getUseTLS() || !config.isAcmeEnabled() || !config.isAcmeTermsAccepted()) return;
        if (config.getTLSCert() != null) return;//that of the user is in use
        ServerVersionInfo version = serverVersionInfo;
        AcmeUpdater updater = new AcmeUpdater(config, new AcmeUpdater.Host() {
            @Override
            public void onStatusChanged() {
                notifyAcmeStatusChanged();
            }

            @Override
            public void onCertificateChanged() {
                reloadCertificate();
            }

            @Override
            public @Nullable Closeable answerProtocol(String protocol, KeyStore keyStore, String keyPassword)
                    throws GeneralSecurityException {
                SimpleHttpServer srv = SHTTPSApp.this.server;
                return srv == null ? null : srv.answerProtocol(protocol, keyStore, keyPassword);
            }
        }, version == null ? "unknown" : version.version);
        this.acmeUpdater = updater;
        updater.start(delayMs);
    }

    private void stopAcme() {
        AcmeUpdater updater = this.acmeUpdater;
        if (updater != null) {
            updater.stop();
            this.acmeUpdater = null;
        }
    }

    private void notifyAcmeStatusChanged() {
        Callback callback = SHTTPSApp.this.callback;
        if (callback != null) callback.onAcmeStatusChanged();
    }

    /** Has the running server use the certificate the settings lead to now, without a restart. */
    private void reloadCertificate() {
        synchronized (this) {
            SimpleHttpServer srv = this.server;
            if (srv != null && config.getUseTLS()) {
                try {
                    ServerKeyStore keys = ServerKeyStore.of(config);
                    if (keys.keyPassword != null && srv.replaceCertificate(keys.keyStore, keys.keyPassword)) {
                        logger.i("The server uses another certificate now: " + keys.source);
                    }
                } catch (GeneralSecurityException | IOException e) {
                    logger.e("Failed to replace the certificate, going on with the old one", e);
                }
            }
        }
        Callback callback = SHTTPSApp.this.callback;
        if (callback != null) callback.onCertificateChanged();
    }

    /**
     * To be called when the user has chosen another source for the certificate or has agreed to the
     * terms of Let's Encrypt. The server goes on undisturbed. May take a while, so not on a UI thread.
     */
    public void onCertificateSettingsChanged() {
        synchronized (this) {
            stopAcme();
            reloadCertificate();
            if (isServerRunning()) startAcme(0);
        }
        notifyAcmeStatusChanged();
    }

    /**
     * To be called after {@link com.phlox.simpleserver.acme.AcmeSettings#save}: what has failed
     * before may work now. Like {@link #onCertificateSettingsChanged()} not on a UI thread.
     */
    public void onAcmeSettingsChanged() {
        synchronized (this) {
            stopAcme();
            config.setAcmeState(null);
            if (isServerRunning()) startAcme(0);
        }
        notifyAcmeStatusChanged();
    }

    /** @return the one of the running server, or null; like {@link #getDdnsUpdater()}. */
    public @Nullable AcmeUpdater getAcmeUpdater() {
        return acmeUpdater;
    }

    /** @return how the certificate of Let's Encrypt is doing, or null while nobody looks after it. */
    public @Nullable AcmeStatus getAcmeStatus() {
        AcmeUpdater updater = acmeUpdater;
        return updater == null ? null : updater.getStatus();
    }

    private void startPortMapping() {
        stopPortMapping();
        if (!config.isUpnpEnabled()) return;
        int port = config.getPort();
        int externalPort = config.getExternalPort() > 0 ? config.getExternalPort() : port;
        PortMapper mapper = new PortMapper(externalPort, port, this::notifyPortMappingStatusChanged);
        this.portMapper = mapper;
        mapper.start();
    }

    private void stopPortMapping() {
        PortMapper mapper = this.portMapper;
        if (mapper != null) {
            mapper.stop();
            this.portMapper = null;
        }
    }

    private void notifyPortMappingStatusChanged() {
        Callback callback = SHTTPSApp.this.callback;
        if (callback != null) callback.onPortMappingStatusChanged();
    }

    private void startLanName() {
        stopLanName();
        SimpleHttpServer server = this.server;
        String name = config.getLanName();
        if (name.isEmpty() || server == null) return;
        MdnsResponder responder = new MdnsResponder(name, () -> server.allowedNetworkInterfaces,
                this::notifyLanNameStatusChanged);
        this.lanNameResponder = responder;
        responder.start();
    }

    private void stopLanName() {
        MdnsResponder responder = this.lanNameResponder;
        if (responder != null) {
            responder.stop();
            this.lanNameResponder = null;
        }
    }

    private void notifyLanNameStatusChanged() {
        Callback callback = SHTTPSApp.this.callback;
        if (callback != null) callback.onLanNameStatusChanged();
    }

    /** To be called after {@link HostVerification#save}. A running server goes on undisturbed. */
    public synchronized void onHostVerificationChanged() {
        SimpleHttpServer server = this.server;
        if (server != null) server.hostVerifier = HostVerification.of(config);
    }

    /**
     * To be called with what {@link DomainNameSettings#save} has returned. The server itself goes on
     * undisturbed. The name is sent to the provider again even if the address is still the same, so
     * that the user learns whether the new settings work.
     */
    public void onDomainNameSettingsChanged(Set<DomainNameSettings.Change> changes) {
        boolean ddns = changes.contains(DomainNameSettings.Change.DDNS);
        boolean portMapping = changes.contains(DomainNameSettings.Change.PORT_MAPPING);
        boolean lanName = changes.contains(DomainNameSettings.Change.LAN_NAME);
        onHostVerificationChanged();//the name may be another one
        synchronized (this) {
            boolean running = isServerRunning();
            if (portMapping) {
                stopPortMapping();
                if (running) startPortMapping();
            }
            if (lanName) {
                stopLanName();
                if (running) startLanName();
            }
            if (ddns) {
                stopDdns();
                config.setDdnsState(null);
                if (running) startDdns();
                //the name or the token may be another one, so what has failed before may work now
                stopAcme();
                config.setAcmeState(null);
                if (running) startAcme(0);
            }
        }
        if (portMapping) notifyPortMappingStatusChanged();
        if (lanName) notifyLanNameStatusChanged();
        if (ddns) {
            notifyDdnsStatusChanged();
            notifyAcmeStatusChanged();
        }
    }

    /** @return the one of the running server, or null; like {@link #getDdnsUpdater()}. */
    public @Nullable PortMapper getPortMapper() {
        return portMapper;
    }

    /** @return the one of the running server, or null; like {@link #getDdnsUpdater()}. */
    public @Nullable MdnsResponder getLanNameResponder() {
        return lanNameResponder;
    }

    /** @return how the name in the local network is doing, or null while nobody looks after it. */
    public @Nullable LanNameStatus getLanNameStatus() {
        MdnsResponder responder = lanNameResponder;
        return responder == null ? null : responder.getStatus();
    }

    /** @return how the port on the router is doing, or null while nobody looks after it. */
    public @Nullable PortMappingStatus getPortMappingStatus() {
        PortMapper mapper = portMapper;
        return mapper == null ? null : mapper.getStatus();
    }

    /**
     * @return the updater of the running server, or null while the server is stopped or DDNS is
     * off. Replaced on every start, so it must not be held on to.
     */
    public @Nullable DdnsUpdater getDdnsUpdater() {
        return ddnsUpdater;
    }

    /** @return how the domain name is doing, or null while nobody looks after it. */
    public @Nullable DdnsStatus getDdnsStatus() {
        DdnsUpdater updater = ddnsUpdater;
        return updater == null ? null : updater.getStatus();
    }

    public void stopServer() {
        SimpleHttpServer srv;
        synchronized (this) {
            srv = this.server;
            this.server = null;
            releaseServerResources();
        }
        //join outside the app monitor. The accept thread calls onServerStopped, and that callback
        //is allowed to start or stop the server again; holding the monitor across the join is what
        //deadlocks that re-entry. Resources were already released above, so the callback's start
        //builds its own and this method does not touch them after the join.
        if (srv != null) {
            srv.signalStop();
            srv.joinListenThread();
        }
    }

    public UserStore provideUserStore() {
        return provideUserStore(false);
    }

    public UserStore provideUserStore(boolean invalidate) {
        UserStore userStore = this.userStore;
        if (invalidate || userStore == null) {
            userStore = config.isStoreUsersInDatabase() ?
                    new DBBasedUserStore(database, config) :
                    new ConfigBasedUserStore(config);
            this.userStore = userStore;
        }
        return userStore;
    }

    public SessionManager provideSessionManager(boolean invalidate) {
        SessionManager sessionManager = this.sessionManager;
        if (invalidate || sessionManager == null) {
            sessionManager = new InMemorySessionManager();
            this.sessionManager = sessionManager;
        }
        return sessionManager;
    }

    public boolean isServerRunning() {
        SimpleHttpServer srv = this.server;
        return srv != null && srv.isListenThreadRunning();
    }

    public void restartServerIfRunning() {
        if (!isServerRunning()) return;
        stopServer();
        //onServerStopped may have started the server again while stopServer was joining
        if (isServerRunning()) return;
        try {
            startServer();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public void notifyConfigChanged() {
        if (isServerRunning()) {
            throw new IllegalStateException("Server is running, cannot change config");
        }
        //just reinit the app for now
        instance = new SHTTPSApp(config, platformUtils, databaseFabric);
    }

    /**
     * Replaces the database the handlers read. A running server is stopped first and started again
     * afterwards: its request threads and an open transaction still hold the previous instance, and
     * closing that instance under them fails the transaction and the file.
     */
    public void setDatabase(Database db) {
        boolean restart = isServerRunning();
        if (restart) {
            stopServer();
        }
        synchronized (this) {
            Database oldDb = this.database.get();
            if (oldDb != db) {
                this.database.set(db);
                if (oldDb != null) {
                    try {
                        oldDb.close();
                    } catch (Exception e) {
                        logger.e("Failed to close old database", e);
                    }
                }
            }
        }
        if (restart && !isServerRunning()) {
            try {
                startServer();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }

    public Database getDatabase() {
        return database.get();
    }

    public ChannelManager getChannelManager() {
        return channelManager;
    }

    /**
     * @return the auth manager of the running server, or null while it is not running. It is
     * replaced on every start, so it must not be held on to across a restart.
     */
    public @Nullable AuthManager getAuthManager() {
        return authManager;
    }

    public SimpleHttpServer getServer() {
        return server;
    }

    public void setShutdownTimeout(int shutdownTimeout) {
        this.shutdownTimeout = shutdownTimeout;
        if (isServerRunning()) setupShutdownTimeout();
    }

    private void setupShutdownTimeout() {
        ScheduledFuture<?> future = this.shutdownFuture;
        if (future != null) {
            future.cancel(false);
            this.shutdownFuture = null;
        }
        if (shutdownTimeout > 0) {
            this.shutdownFuture = scheduledThreadPool.schedule(autoShutdownHandler, shutdownTimeout, TimeUnit.SECONDS);
        }
    }

    private final Runnable autoShutdownHandler = () -> {
        SimpleHttpServer server = SHTTPSApp.this.server;
        if (server != null) {
            if (server.hasOpenConnections()) {
                setupShutdownTimeout();
            } else {
                stopServer();
            }
        }
    };

    public interface Callback {
        default void onConnectionRejected(Socket socket, int reason) {}

        default void onNewConnection(Socket socket) {}
        default void onConnectionTracked(Socket socket) {}
        default void onConnectionClosed(Socket socket, String reason) {}

        default void onServerStarted() {}

        /** After every stop, including the first half of a restart. */
        default void onServerStopped() {}

        /**
         * Right after {@link #onServerStopped()}, but only when nobody called {@link #stopServer()}:
         * accepting connections failed for good. Runs on the accept thread. The server may have been
         * started again by the time a host acts on this, so check {@link #isServerRunning()} then.
         */
        default void onServerStoppedByItself() {}

        /** The answer of {@link #getDdnsStatus()} is another one now. May come on any thread. */
        default void onDdnsStatusChanged() {}

        /** The same for {@link #getPortMappingStatus()}. */
        default void onPortMappingStatusChanged() {}

        /** The same for {@link #getLanNameStatus()}. */
        default void onLanNameStatusChanged() {}

        /** The same for {@link #getAcmeStatus()}. */
        default void onAcmeStatusChanged() {}

        /** The server uses another certificate now, without having been restarted. */
        default void onCertificateChanged() {}

        /**
         * Asked before every look at the external address. A mobile device says no while it is on a
         * network the user does not want the domain name to lead to.
         */
        default boolean isNetworkSuitableForDdns() { return true; }

        default void onRouterPrepared(Router router, List<Middleware> filesRequestHandlerMiddlewares) {}
    }

    public static class ServerVersionInfo {
        public String name;
        public String version;
        public ServerVersionInfo(String name, String version) {
            this.name = name;
            this.version = version;
        }
    }
}
