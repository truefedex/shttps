package com.phlox.simpleserver.screens.home

import androidx.compose.runtime.MutableState
import androidx.compose.ui.window.ApplicationScope
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.phlox.server.SimpleHttpServer
import com.phlox.server.handlers.router.Router
import com.phlox.server.database.DatabaseFabricImpl
import com.phlox.server.utils.HTTPUtils.parseHttpHeaders
import com.phlox.server.utils.PlatformUtilsImpl
import com.phlox.simpleserver.profiles.ConfigProfiles
import com.phlox.simpleserver.profiles.DesktopStorageLayout
import com.phlox.server.utils.SHTTPSLoggerProxy
import com.phlox.server.utils.docfile.DocumentFile
import com.phlox.simpleserver.AppConfig
import com.phlox.simpleserver.MainWindowEvents
import com.phlox.simpleserver.SHTTPSApp
import com.phlox.simpleserver.SHTTPSConfig
import com.phlox.simpleserver.ServerLimit
import com.phlox.simpleserver.auth.User
import com.phlox.simpleserver.backup.DataExporter
import com.phlox.simpleserver.backup.DataImporter
import com.phlox.simpleserver.auth.User.DBRights
import com.phlox.simpleserver.auth.User.FileSystemRights
import com.phlox.simpleserver.auth.UserStore
import com.phlox.simpleserver.buildconfig.BuildConfig
import com.phlox.simpleserver.database.Database
import com.phlox.simpleserver.database.DatabaseMigrator
import com.phlox.simpleserver.dialogs.DialogButton
import com.phlox.simpleserver.dialogs.MessageDialogData
import com.phlox.server.handlers.router.middleware.Middleware
import com.phlox.simpleserver.remotecontrol.RemoteInputProvider
import com.phlox.simpleserver.remotecontrol.RemoteInputProviders
import com.phlox.simpleserver.screenshare.ScreenCaptureProvider
import com.phlox.simpleserver.screenshare.ScreenCaptureProviders
import com.phlox.simpleserver.screenshare.ScreenStreamWebSocketHandler
import com.phlox.simpleserver.security.ClientApprovalController
import com.phlox.simpleserver.security.ScreenAccessApprovalController
import com.phlox.simpleserver.updates.GitHubUpdateChecker
import com.phlox.simpleserver.updates.LatestRelease
import com.phlox.simpleserver.shttps_desktop.generated.resources.Res
import com.phlox.simpleserver.shttps_desktop.generated.resources.database_connected_status
import com.phlox.simpleserver.shttps_desktop.generated.resources.error
import com.phlox.simpleserver.shttps_desktop.generated.resources.failed_to_create_database
import com.phlox.simpleserver.shttps_desktop.generated.resources.failed_to_create_directory
import com.phlox.simpleserver.shttps_desktop.generated.resources.failed_to_disable_autostart
import com.phlox.simpleserver.shttps_desktop.generated.resources.failed_to_enable_autostart
import com.phlox.simpleserver.shttps_desktop.generated.resources.failed_to_switch_profile
import com.phlox.simpleserver.shttps_desktop.generated.resources.folder_not_allowed_app_storage
import com.phlox.simpleserver.shttps_desktop.generated.resources.failed_to_generate_certificate
import com.phlox.simpleserver.shttps_desktop.generated.resources.certificate_error_key_mismatch
import com.phlox.simpleserver.shttps_desktop.generated.resources.certificate_error_unreadable
import com.phlox.simpleserver.shttps_desktop.generated.resources.certificate_error_unsupported_key
import com.phlox.simpleserver.shttps_desktop.generated.resources.failed_to_load_tls_certificate
import com.phlox.simpleserver.shttps_desktop.generated.resources.failed_to_open_database
import com.phlox.simpleserver.shttps_desktop.generated.resources.failed_to_start_server
import com.phlox.simpleserver.shttps_desktop.generated.resources.port_already_in_use
import org.jetbrains.compose.resources.getString
import com.phlox.simpleserver.ext.DesktopExtension
import com.phlox.simpleserver.ext.DesktopExtensions
import com.phlox.simpleserver.ext.VerificationResult
import com.phlox.simpleserver.licensing.EditionLicenseState
import com.phlox.simpleserver.acme.AcmeSettings
import com.phlox.simpleserver.acme.AcmeStatus
import com.phlox.simpleserver.ddns.DdnsStatus
import com.phlox.simpleserver.ddns.DomainNameSettings
import com.phlox.simpleserver.ddns.HostVerification
import com.phlox.simpleserver.mdns.LanNameStatus
import com.phlox.simpleserver.upnp.PortMappingStatus
import com.phlox.simpleserver.licensing.EditionLicensing
import com.phlox.simpleserver.screens.home.dialogs.CertificateImportStep
import com.phlox.simpleserver.tls.CertificateFiles
import com.phlox.simpleserver.tls.GeneratedCertificate
import com.phlox.simpleserver.tls.ServerCertificate
import com.phlox.simpleserver.tls.ServerKeyStore
import com.phlox.simpleserver.utils.SHTTPSPlatformUtils
import com.phlox.simpleserver.utils.Utils
import com.phlox.simpleserver.utils.openSystemSettings
import io.github.vinceglb.autolaunch.AutoLaunch
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.absolutePath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.BindException
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL
import java.text.DateFormat
import java.util.EnumSet
import java.util.Objects

data class HomeState(
    val serverRunning: Boolean = false,
    val usableNetworkInterfaces: List<NetworkInterface> = emptyList(),
    val selectedNetworkInterface: NetworkInterface? = null,
    val selectedIPVersion: Int = 4, // 4 - IPv4, 6 - IPv6
    val ipAddressToDisplay: String? = null,
    val port: Int = 8080,
    val url: URL? = null,
    val rootDirectory: DocumentFile? = null,
    val renderFolderContent: Boolean = true,
    val allowFileModification: Boolean = false,
    val webDavEnabled: Boolean = false,
    val useTlsEncryption: Boolean = false,
    val tlsCertPath: String? = null,
    /** Let's Encrypt is chosen, though a certificate from a file comes first. */
    val acmeEnabled: Boolean = false,
    val acmeTermsAccepted: Boolean = false,
    val isDatabaseEnabled: Boolean = false,
    val databasePath: String = "",
    val enabledDatabaseEditingApi: Boolean = false,
    val enabledDatabaseCustomSQLApi: Boolean = false,
    val dbTransactionMaxLifetimeMs: Int = 5000,
    val dbTransactionInactivityTimeoutMs: Int = 2000,
    val databaseConnectionStatus: String = "",
    val isCGIEnabled: Boolean = false,
    val isChannelsEnabled: Boolean = false,
    val isScreenShareEnabled: Boolean = false,
    val isRemoteControlEnabled: Boolean = false,
    val isScreenShareConfirmationEnabled: Boolean = true,
    val redirectsDefined: Boolean = false,
    val corsRulesDefined: Boolean = false,
    val closeAppToTray: Boolean = false,
    val autostartOnSystemStartup: Boolean = false,

    //whether this build ships a screen capture implementation at all, see ScreenCaptureProvider
    val screenShareSupported: Boolean = false,
    //and likewise an input injection one, see RemoteInputProvider - the two are separate because
    //watching a screen and driving it are separate abilities a platform may have one of
    val remoteControlSupported: Boolean = false,
    //the build ships one of the two above, but they belong to a paid edition that has not been
    //activated - the settings then offer activation in their place, see EditionLicense
    val editionLocked: Boolean = false,
    val autostartManagedBySystem: Boolean = false,
    val shutdownTimeout: Int = 15 * 60, // in seconds
    val customHeaders: String = "",
    val defaultTextCharset: String? = null,
    val compressionEnabled: Boolean = true,
    //see SHTTPSConfig.getFileCacheMaxAgeSeconds() for what zero and less stand for
    val fileCacheMaxAgeSeconds: Int = SHTTPSConfig.FILE_CACHE_UNSPECIFIED,
    val fileCachePrivate: Boolean = false,
    val serverLimits: Map<ServerLimit, Int> = emptyMap(),
    val atomicUploads: Boolean = false,
    // null - all interfaces, otherwise the indices of the interfaces the persisted allow-list
    // resolves to right now. Config entries naming interfaces that are absent at the moment
    // resolve to nothing and are not listed here, but are still kept in the config.
    val allowedNetworkInterfaces: Array<Int>? = null,
    val verifyHost: Boolean = false,
    val authMode: SHTTPSConfig.AuthMode = SHTTPSConfig.AuthMode.NONE,
    val globalRateLimitPerMinute: Int = 0,
    val rateLimiterTrustToIPHeaders: Boolean = false,

    //empty means no client filtering at all; the addresses only count when the mode contains
    //PREDEFINED, see SHTTPSApp.startServer()
    val whiteListMode: Set<SHTTPSConfig.WhiteListMode> = emptySet(),
    val whiteList: Set<String> = emptySet(),

    //tags of the settings sections the user collapsed; everything not listed here is expanded
    val collapsedSections: Set<String> = emptySet(),

    val showInitialUserCredentialsDialog: Boolean = false,
    val showMessageDialog: Boolean = false,
    val messageDialogData: MessageDialogData = MessageDialogData(),
    val showRateLimitDialog: Boolean = false,

    //set when the startup update check found a newer release than this build, and the user has
    //neither skipped that version nor dismissed the prompt yet
    val availableUpdate: LatestRelease? = null,
    //set when the startup check found the stored license revoked; cleared once the user has seen it
    val licenseRevoked: Boolean = false,
    /**
     * Name of the config profile being served, or null while there is only one - switching is
     * otherwise invisible, and a single profile install should look exactly as it did.
     */
    val activeProfileName: String? = null,
)

/** What the settings show of the certificate the server uses. */
data class CertificateInfo(
    val fingerprint: String,
    val validUntil: String,
    val source: ServerKeyStore.Source,
    /** The domain name of the server, if the certificate is not valid for it. */
    val missingDomainName: String?,
)

/** A chain takes a few kilobytes; whatever is larger than this is something else. */
private const val MAX_CERTIFICATE_FILE_SIZE = 1024 * 1024

class HomeViewModel(
    val appScope: ApplicationScope,
    var config: AppConfig,
    val appSettingsDir: File,
    val mainWindowEvents: MutableSharedFlow<MainWindowEvents>,
    val serverRunning: MutableState<Boolean>,
    val autoLaunch: AutoLaunch,
    val approvalController: ClientApprovalController,
    val screenAccessController: ScreenAccessApprovalController,
    //null when the app was started with an explicit config path: that mode is one file by
    //definition, so there is nothing to switch between and no manager to offer
    val profiles: ConfigProfiles? = null,
    //only a constructor parameter: it is about this launch, so a later profile switch must not see it
    startedWithSystem: Boolean = false,
): ViewModel(), SHTTPSApp.Callback {
    private val logger = SHTTPSLoggerProxy.getLogger("HomeViewModel")
    private val _uiState = MutableStateFlow(HomeState())
    val uiState: StateFlow<HomeState> = _uiState.asStateFlow()
    //a flow of its own rather than a field of HomeState: it is written by the DDNS thread, and
    //_uiState is updated by copying it, which would lose a change made at the same moment
    private val _ddnsStatus = MutableStateFlow<DdnsStatus?>(null)
    val ddnsStatus: StateFlow<DdnsStatus?> = _ddnsStatus.asStateFlow()
    private val _portMappingStatus = MutableStateFlow<PortMappingStatus?>(null)
    val portMappingStatus: StateFlow<PortMappingStatus?> = _portMappingStatus.asStateFlow()
    private val _lanNameStatus = MutableStateFlow<LanNameStatus?>(null)
    val lanNameStatus: StateFlow<LanNameStatus?> = _lanNameStatus.asStateFlow()
    private val _certificate = MutableStateFlow<CertificateInfo?>(null)
    /** What has been chosen so far of a certificate that is not in a key store. */
    private var certificateFiles = CertificateFiles()
    private val _certificateImportStep = MutableStateFlow<CertificateImportStep?>(null)
    val certificateImportStep: StateFlow<CertificateImportStep?> = _certificateImportStep.asStateFlow()
    /** Null while TLS is off. */
    val certificate: StateFlow<CertificateInfo?> = _certificate.asStateFlow()
    private val _acmeStatus = MutableStateFlow<AcmeStatus?>(null)
    val acmeStatus: StateFlow<AcmeStatus?> = _acmeStatus.asStateFlow()
    private val _acmeSettings = MutableStateFlow<AcmeSettings?>(null)
    /** What is stored about proving the domain name; null until it has been read. */
    val acmeSettings: StateFlow<AcmeSettings?> = _acmeSettings.asStateFlow()
    private var shttpsApp: SHTTPSApp
    /**
     * Where a database created from this screen goes: the active profile's own folder, so that two
     * profiles never end up sharing one SQLite file, one WAL and one users table. For the profile
     * that came before profiles this is the `~/.shttps/databases` it always was.
     */
    private val newDatabasesPath: String
        get() = (profiles?.activeDatabasesDir()
            ?: File(appSettingsDir, DesktopStorageLayout.DATABASES_DIR_NAME)).absolutePath

    /**
     * The screen capture implementation this build ships, or null if it ships none - which is the
     * case for the open source build, where screen sharing is hidden entirely rather than offered
     * and then unable to serve. Resolved once: finding it loads native libraries.
     */
    private val screenCaptureProvider: ScreenCaptureProvider? = ScreenCaptureProviders.get()

    /**
     * The input injection implementation this build ships, or null if it ships none. Resolved once,
     * for the same reason as [screenCaptureProvider], and separately from it: a platform may be
     * able to show its screen without being able to accept input for it.
     */
    private val remoteInputProvider: RemoteInputProvider? = RemoteInputProviders.get()

    /**
     * Whether screen sharing may be used: shipped by this build *and* not locked behind an edition
     * license that has not been activated. The provider itself stays resolved either way, so that
     * activating needs no restart - only this answer changes.
     */
    private val screenShareAvailable: Boolean
        get() = screenCaptureProvider != null && EditionLicensing.isUnlocked

    /** Same as [screenShareAvailable], for remote control. */
    private val remoteControlAvailable: Boolean
        get() = remoteInputProvider != null && EditionLicensing.isUnlocked

    /** Whether the edition was unlocked the last time the license state was seen; null before that. */
    private var editionWasUnlocked: Boolean? = null

    /**
     * The allowed-interfaces entries exactly as they are persisted in the config: each one is
     * either a numeric interface index or an interface name — the server accepts both, see
     * [PlatformUtilsImpl.findInterfaces]. Kept around so [updateAllowedNetworkInterfaces] can
     * write back the spelling the user chose and preserve entries for interfaces that are not
     * present right now (those have no checkbox in the dialog) instead of dropping them.
     */
    private var allowedNetworkInterfaceEntries: Array<String>? = null

    init {
        val platformUtils: SHTTPSPlatformUtils = PlatformUtilsImpl()
        //the fabric decides where an imported database lands, so it gets the live profile's
        //folder rather than a path fixed for the whole process
        val databaseFabric = DatabaseFabricImpl(File(newDatabasesPath))
        shttpsApp = SHTTPSApp.init(config, platformUtils, databaseFabric)
        shttpsApp.serverVersionInfo = SHTTPSApp.ServerVersionInfo(
            "SHTTPS Desktop",
            BuildConfig.VERSION_NAME,
        )
        shttpsApp.setShutdownTimeout(config.shutdownTimeout)//TODO: move this setting to SHTTPSConfig?
        shttpsApp.callback = this
        approvalController.attach(shttpsApp, viewModelScope)
        approvalController.onWhiteListPersisted = { refreshWhiteListFromConfig() }
        _uiState.value = _uiState.value.copy(
            serverRunning = shttpsApp.isServerRunning,
            activeProfileName = activeProfileNameOrNull(),
            usableNetworkInterfaces = getUsableNetworkInterfaces(),
            port = config.port,
            rootDirectory = config.rootDir,
            renderFolderContent = config.renderFolders,
            allowFileModification = config.allowEditing,
            webDavEnabled = config.webDavSupport,
            isDatabaseEnabled = config.isDatabaseEnabled,
            databasePath = config.databasePath ?: "",
            databaseConnectionStatus = "",
            enabledDatabaseEditingApi = config.isAllowDatabaseTableDataEditingApi,
            enabledDatabaseCustomSQLApi = config.isAllowDatabaseCustomSqlRemoteApi,
            dbTransactionMaxLifetimeMs = config.getDBTransactionMaxLifetimeMillis(),
            dbTransactionInactivityTimeoutMs = config.getDBTransactionInactivityTimeoutMillis(),
            isCGIEnabled = config.isCGIEnabled(),
            isChannelsEnabled = config.isChannelsEnabled(),
            isScreenShareEnabled = config.isScreenShareEnabled(),
            isRemoteControlEnabled = config.isRemoteControlEnabled(),
            isScreenShareConfirmationEnabled = config.isScreenShareConfirmationEnabled(),
            screenShareSupported = screenCaptureProvider != null,
            remoteControlSupported = remoteInputProvider != null,
            editionLocked = isEditionLocked(EditionLicensing.state.value),
            autostartManagedBySystem = DesktopExtensions.autostartManagedBySystem,
            closeAppToTray = config.closeToTray,
            redirectsDefined = config.redirectRules?.isNotEmpty() == true,
            corsRulesDefined = config.corsRules?.isNotEmpty() == true,
            autostartOnSystemStartup = config.autostart,
            shutdownTimeout = config.shutdownTimeout,
            customHeaders = config.customHeaders,
            defaultTextCharset = config.defaultTextCharset,
            compressionEnabled = config.isCompressionEnabled(),
            fileCacheMaxAgeSeconds = config.getFileCacheMaxAgeSeconds(),
            fileCachePrivate = config.isFileCachePrivate(),
            serverLimits = ServerLimit.entries.associateWith { config.getLimit(it) },
            atomicUploads = config.isAtomicUploadsEnabled,
            selectedIPVersion = config.ipVersionToShow,
            selectedNetworkInterface = if (config.networkInterfaceToShowIpFrom != -1) NetworkInterface.getByIndex(config.networkInterfaceToShowIpFrom) else null,
            allowedNetworkInterfaces = loadAllowedNetworkInterfacesFromConfig(),
            verifyHost = config.verifyHost,
            useTlsEncryption = config.useTLS,
            tlsCertPath = config.tlsCertPath,
            acmeEnabled = config.isAcmeEnabled,
            acmeTermsAccepted = config.isAcmeTermsAccepted,
            authMode = config.authMode,
            globalRateLimitPerMinute = config.globalRateLimit,
            rateLimiterTrustToIPHeaders = config.getRateLimiterTrustToIPHeaders(),
            whiteListMode = config.getWhiteListMode(),
            whiteList = config.getWhiteList(),
            collapsedSections = config.collapsedSections,
        )
        updateCertificate()
        viewModelScope.launch(Dispatchers.IO) {
            shttpsApp.initIO()
            if (config.isDatabaseEnabled) {
                _uiState.value = _uiState.value.copy(
                    databaseConnectionStatus = shttpsApp.database?.let {
                        formatDatabaseConnectionStatus(it.status)
                    } ?: "Error"
                )
            }
            //a login item is there to have the server up, whatever state it was left in - the idle
            //shutdown timeout alone leaves it stopped after a quiet evening
            if ((startedWithSystem || config.runningState) && !shttpsApp.isServerRunning) {
                startServerSafely()
            }

            if (config.networkInterfaceToShowIpFrom == -1) {
                // Select the first available interface by default
                val interfaces = getUsableNetworkInterfaces()
                if (interfaces.isNotEmpty()) {
                    val firstInterface = interfaces[0]
                    config.networkInterfaceToShowIpFrom = firstInterface.index
                    _uiState.value = _uiState.value.copy(
                        selectedNetworkInterface = firstInterface,
                    )
                }
            }
            updateDisplayedIpAddressAndUrl()

            withContext(Dispatchers.Main) {
                mainWindowEvents.collect {
                    when (it) {
                        is MainWindowEvents.ToggleServerRunning -> {
                            toggleServer()
                        }
                    }
                }
            }
        }

        //Its own launch, deliberately: the block above ends on a collect that never returns, so
        //anything appended to it would never run.
        viewModelScope.launch(Dispatchers.IO) { checkForUpdatesIfNeeded() }

        //activation happens on another screen as well, and a revocation found by the check below
        //has to take the features away again - both arrive here
        viewModelScope.launch {
            EditionLicensing.state.collect { onEditionLicenseChanged(it) }
        }
        viewModelScope.launch {
            if (EditionLicensing.verify() == VerificationResult.REVOKED) {
                _uiState.value = _uiState.value.copy(licenseRevoked = true)
            }
        }
    }

    private fun isEditionLocked(license: EditionLicenseState): Boolean =
        (screenCaptureProvider != null || remoteInputProvider != null) && !license.unlocked

    /**
     * Follows the license: shows or hides the activation offer, and when the edition goes from
     * unlocked to locked (a revoked license) takes away what it had allowed, the same way
     * [enforceDisabledFeatures] does for a build that never had it.
     */
    private fun onEditionLicenseChanged(license: EditionLicenseState) {
        _uiState.value = _uiState.value.copy(editionLocked = isEditionLocked(license))
        val wasUnlocked = editionWasUnlocked
        editionWasUnlocked = license.unlocked
        if (wasUnlocked != true || license.unlocked) return
        logger.i("The edition license is no longer in force, switching its features off")
        val screenWasShared = config.isScreenShareEnabled()
        remoteInputProvider?.shutdown()
        enforceDisabledFeatures()
        //the stream route was registered when the server started, so only a restart removes it
        if (screenWasShared) restartServerIfRunning()
    }

    /** The user has read the message about a revoked license. */
    fun dismissLicenseRevoked() {
        _uiState.value = _uiState.value.copy(licenseRevoked = false)
    }

    /**
     * Asks GitHub about newer releases, at most once a day, and publishes the answer to the UI.
     *
     * Silent about everything except a version the user has not seen yet: this runs unasked at
     * every launch, so a failure is a log line and nothing more.
     */
    private suspend fun checkForUpdatesIfNeeded() {
        //a build delivered by an application store is updated by that store
        if (!DesktopExtensions.updateChecksSupported) return
        if (!config.updateCheckEnabled) return

        val sinceLastCheck = System.currentTimeMillis() - config.lastUpdateCheckTime
        //note the direction: this skips the check while the last one is still *fresh*. The Android
        //app has it inverted, which makes it check on every launch and then stop forever the first
        //time the app goes a day unopened
        if (config.lastUpdateCheckTime > 0 && sinceLastCheck < GitHubUpdateChecker.UPDATE_CHECK_INTERVAL_MS) return

        val release = GitHubUpdateChecker.fetchLatestRelease() ?: return
        //only a successful check consumes the daily slot - otherwise one failed request would buy
        //a day of silence, which is how a broken update check stays unnoticed
        config.lastUpdateCheckTime = System.currentTimeMillis()

        if (!GitHubUpdateChecker.isNewerThan(release.versionName, BuildConfig.VERSION_NAME)) return
        if (release.versionName == config.skippedUpdateVersion) return

        logger.i("Update available: ${release.versionName} (running ${BuildConfig.VERSION_NAME})")
        _uiState.value = _uiState.value.copy(availableUpdate = release)
    }

    /** "Later" - say nothing more this run; the next check will offer it again. */
    fun dismissUpdate() {
        _uiState.value = _uiState.value.copy(availableUpdate = null)
    }

    /** "Skip this version" - stay quiet about this one release only, not about every future one. */
    fun skipUpdateVersion(versionName: String) {
        config.skippedUpdateVersion = versionName
        dismissUpdate()
    }

    fun showMessageDialog(title: String, message: String, buttons: List<DialogButton>? = null) {
        _uiState.value = _uiState.value.copy(
            showMessageDialog = true,
            messageDialogData = MessageDialogData(
                title = title,
                message = message,
                onDismiss = {
                    _uiState.value = _uiState.value.copy(showMessageDialog = false)
                },
                buttons = buttons
            ),
        )
    }

    fun toggleServer() {
        if (shttpsApp.isServerRunning) {
            shttpsApp.stopServer()
        } else {
            startServerSafely()
        }
    }

    /**
     * Starts the server, reporting a failed start (a port already taken by another application
     * being the usual one) in a dialog. Every start goes through here: an exception escaping into
     * the Compose application scope would take the whole app down instead of just leaving the
     * server stopped.
     *
     * @return true if the server is listening afterwards
     */
    private fun startServerSafely(): Boolean {
        return try {
            enforceDisabledFeatures()
            shttpsApp.startServer()
            true
        } catch (e: Exception) {
            logger.e("Failed to start server", e)
            //startServer already released a failed start; stopServer is what leaves a server that
            //did come up, and then died on the way back here, in the stopped state the UI shows
            shttpsApp.stopServer()
            config.runningState = false
            serverRunning.value = false
            _uiState.value = _uiState.value.copy(serverRunning = false)
            viewModelScope.launch {
                val message = if (e is BindException) {
                    getString(Res.string.port_already_in_use, config.port)
                } else {
                    getString(Res.string.failed_to_start_server, e.toString())
                }
                showMessageDialog(getString(Res.string.error), message)
            }
            false
        }
    }


    /**
     * Makes another config profile the one being served.
     *
     * The order matters at both ends. The new [AppConfig] is built and validated *before* anything
     * is torn down, because a hand-edited config file throws and an exception after
     * [SHTTPSApp.destroy] would leave every later `getInstance()` crashing with no config at all.
     * And the active id is recorded only once the switch has gone through, so a profile that fails
     * to open is not the one the next launch tries.
     *
     * The capture and input providers are shut down on the way: both cache a source or a target
     * built from the config they first saw, so without this the new profile would stream with the
     * previous one's monitor and quality settings.
     *
     * @param onResult called on the main dispatcher with null on success or a message to show
     */
    fun switchProfile(profileId: String, onResult: (String?) -> Unit) {
        val registry = profiles
        if (registry == null) {
            onResult("Config profiles are not available for an explicitly given config file")
            return
        }
        val profile = registry.byId(profileId)
        if (profile == null) {
            onResult("No such profile: $profileId")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val newConfig = try {
                registry.openConfig(profile)
            } catch (e: Exception) {
                e.printStackTrace()
                val message = getString(
                    Res.string.failed_to_switch_profile, e.message ?: e::class.java.simpleName)
                withContext(Dispatchers.Main) { onResult(message) }
                return@launch
            }

            approvalController.detach()
            screenCaptureProvider?.shutdown()
            remoteInputProvider?.shutdown()
            if (shttpsApp.isServerRunning) shttpsApp.stopServer()
            shttpsApp.callback = null
            SHTTPSApp.destroy()

            //may contain a token of the previous profile
            _acmeSettings.value = null
            config = newConfig
            //newDatabasesPath follows the registry, which is updated below, so the directory is
            //resolved from the profile being switched to
            shttpsApp = SHTTPSApp.init(
                newConfig,
                PlatformUtilsImpl(),
                DatabaseFabricImpl(registry.databasesDir(profileId)))
            shttpsApp.serverVersionInfo = SHTTPSApp.ServerVersionInfo(
                "SHTTPS Desktop",
                BuildConfig.VERSION_NAME,
            )
            shttpsApp.setShutdownTimeout(newConfig.shutdownTimeout)
            shttpsApp.callback = this@HomeViewModel
            approvalController.attach(shttpsApp, viewModelScope)
            //detach() clears this, so it has to be set again rather than relying on the init block
            approvalController.onWhiteListPersisted = { refreshWhiteListFromConfig() }
            try {
                newConfig.runMigrations()
            } catch (e: Exception) {
                e.printStackTrace()
            }
            shttpsApp.initIO()

            registry.setActiveProfile(profileId)
            serverRunning.value = false
            reloadUiStateFromConfig()
            withContext(Dispatchers.Main) { onResult(null) }
        }
    }


    /**
     * Re-reads the name shown on the home screen. A rename or a new profile changes it - and
     * whether it is shown at all - without any switch having happened.
     */
    fun refreshActiveProfileName() {
        _uiState.value = _uiState.value.copy(activeProfileName = activeProfileNameOrNull())
    }

    /** See [HomeState.activeProfileName]. */
    private fun activeProfileNameOrNull(): String? {
        val registry = profiles ?: return null
        if (registry.count <= 1) return null
        return registry.active().name
    }

    override fun onCleared() {
        super.onCleared()
        approvalController.detach()
        shttpsApp.callback = null
        if (shttpsApp.isServerRunning) {
            shttpsApp.stopServer()
        }
    }

    // SHTTPSApp.Callback implementations
    /**
     * Called on the server accept loop thread for every connection the whitelist dropped.
     * Only ASK_AT_RUNTIME turns that into a question - with just PREDEFINED configured the user
     * has already said which clients are welcome and does not want to be asked about the rest.
     */
    override fun onConnectionRejected(socket: Socket?, reason: Int) {
        if (reason != SimpleHttpServer.REASON_CLIENT_ADDRESS_NOT_ALLOWED) return
        if (!config.getWhiteListMode().contains(SHTTPSConfig.WhiteListMode.ASK_AT_RUNTIME)) return
        val ip = socket?.inetAddress?.hostAddress ?: return
        approvalController.onClientRejected(ip)
    }

    override fun onNewConnection(socket: Socket?) {

    }

    override fun onDdnsStatusChanged() {
        _ddnsStatus.value = shttpsApp.ddnsStatus
    }

    override fun onPortMappingStatusChanged() {
        _portMappingStatus.value = shttpsApp.portMappingStatus
    }

    override fun onLanNameStatusChanged() {
        _lanNameStatus.value = shttpsApp.lanNameStatus
    }

    override fun onAcmeStatusChanged() {
        _acmeStatus.value = shttpsApp.acmeStatus
    }

    override fun onCertificateChanged() {
        updateCertificate()
    }

    /** To be called when the settings of the domain name screen have been stored. */
    fun applyDomainNameSettings(changes: Set<DomainNameSettings.Change>) {
        viewModelScope.launch(Dispatchers.IO) { shttpsApp.onDomainNameSettingsChanged(changes) }
        updateCertificate()//whether it is valid for the domain name
    }

    fun updateDdnsNow() {
        shttpsApp.ddnsUpdater?.updateNow()
    }

    override fun onServerStarted() {
        _uiState.value = _uiState.value.copy(serverRunning = true)
        config.runningState = true
        serverRunning.value = true
        updateCertificate()//a start replaces an expired one
    }

    override fun onServerStopped() {
        _uiState.value = _uiState.value.copy(serverRunning = false)
        config.runningState = false
        serverRunning.value = false
        _ddnsStatus.value = null
        _portMappingStatus.value = null
        _lanNameStatus.value = null
        _acmeStatus.value = null
        //an open prompt would let a client onto a server that is not listening any more
        approvalController.onServerStopped()
        screenAccessController.onServerStopped()
        //a stopped server must not still be holding the framebuffer open
        screenCaptureProvider?.shutdown()
        //nor a mouse button or a modifier that a client was pressing as it went away
        remoteInputProvider?.shutdown()
    }

    fun updateRenderFolderContent(checked: Boolean) {
        config.renderFolders = checked
        _uiState.value = _uiState.value.copy(renderFolderContent = checked)
    }

    fun updateAllowFileModification(checked: Boolean) {
        config.allowEditing = checked
        _uiState.value = _uiState.value.copy(allowFileModification = checked)
    }

    fun updateWebDavEnabled(checked: Boolean) {
        config.webDavSupport = checked
        _uiState.value = _uiState.value.copy(webDavEnabled = checked)
    }

    fun refreshRedirects() {
        _uiState.value = _uiState.value.copy(
            redirectsDefined = config.redirectRules?.isNotEmpty() == true,
            corsRulesDefined = config.corsRules?.isNotEmpty() == true
        )
    }

    fun refreshCorsRules() {
        _uiState.value = _uiState.value.copy(
            corsRulesDefined = config.corsRules?.isNotEmpty() == true
        )
    }
    
    fun getSHTTPSApp(): SHTTPSApp {
        return shttpsApp
    }

    /**
     * Exports the current server state into a ZIP file produced by {@link DataExporter}.
     * Runs on Dispatchers.IO; invokes [onResult] back on the Main dispatcher with either
     * a null error (success) or the exception message (failure).
     */
    fun exportBackup(target: File, includeRoot: Boolean, onResult: (String?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val errorMessage: String? = try {
                FileOutputStream(target).use { out ->
                    DataExporter(shttpsApp).export(out, includeRoot)
                }
                null
            } catch (t: Throwable) {
                t.printStackTrace()
                t.message ?: t::class.java.simpleName
            }
            withContext(Dispatchers.Main) {
                onResult(errorMessage)
            }
        }
    }

    /**
     * Result of an [importBackup] call. [error] is null on success.
     */
    data class ImportResult(val error: String?, val archiveContainedCgi: Boolean)

    /**
     * Restores a backup written by [DataExporter]. Always overrides existing data.
     * Caller is responsible for stopping the server before invoking this method.
     *
     * Runs on Dispatchers.IO; invokes [onResult] back on the Main dispatcher with the
     * [ImportResult]. When [ImportResult.archiveContainedCgi] is true the UI should warn
     * the user that the CGI folder embedded in the archive was deliberately skipped.
     */
    fun importBackup(source: File, onResult: (ImportResult) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val importer = DataImporter(shttpsApp)
            val errorMessage: String? = try {
                FileInputStream(source).use { input ->
                    importer.importData(input, true)
                }
                // Re-run config migrations in case the imported archive was older.
                try { config.runMigrations() } catch (e: Exception) { e.printStackTrace() }
                null
            } catch (t: Throwable) {
                t.printStackTrace()
                t.message ?: t::class.java.simpleName
            }

            if (errorMessage == null) {
                // Refresh the entire UI state from the (now-mutated) config.
                reloadUiStateFromConfig()
            }
            val result = ImportResult(errorMessage, importer.archiveContainedCgi)
            withContext(Dispatchers.Main) {
                onResult(result)
            }
        }
    }

    /**
     * Reloads the StateFlow with values read straight from [config]. Called after an
     * import so every settings widget on HomeScreen reflects the freshly applied state.
     * Keeps networking-derived fields (URL, ipAddressToDisplay, selectedNetworkInterface,
     * selectedIPVersion) intact since those are device-local.
     */
    private suspend fun reloadUiStateFromConfig() {
        val current = _uiState.value
        _uiState.value = current.copy(
            serverRunning = shttpsApp.isServerRunning,
            activeProfileName = activeProfileNameOrNull(),
            port = config.port,
            rootDirectory = config.rootDir,
            renderFolderContent = config.renderFolders,
            allowFileModification = config.allowEditing,
            webDavEnabled = config.webDavSupport,
            isDatabaseEnabled = config.isDatabaseEnabled,
            databasePath = config.databasePath ?: "",
            databaseConnectionStatus = if (config.isDatabaseEnabled)
                shttpsApp.database?.let { runCatching { formatDatabaseConnectionStatus(it.status) }.getOrNull() } ?: ""
            else "",
            enabledDatabaseEditingApi = config.isAllowDatabaseTableDataEditingApi,
            enabledDatabaseCustomSQLApi = config.isAllowDatabaseCustomSqlRemoteApi,
            dbTransactionMaxLifetimeMs = config.getDBTransactionMaxLifetimeMillis(),
            dbTransactionInactivityTimeoutMs = config.getDBTransactionInactivityTimeoutMillis(),
            isCGIEnabled = config.isCGIEnabled(),
            isChannelsEnabled = config.isChannelsEnabled(),
            isScreenShareEnabled = config.isScreenShareEnabled(),
            isRemoteControlEnabled = config.isRemoteControlEnabled(),
            isScreenShareConfirmationEnabled = config.isScreenShareConfirmationEnabled(),
            redirectsDefined = config.redirectRules?.isNotEmpty() == true,
            corsRulesDefined = config.corsRules?.isNotEmpty() == true,
            customHeaders = config.customHeaders,
            defaultTextCharset = config.defaultTextCharset,
            compressionEnabled = config.isCompressionEnabled(),
            fileCacheMaxAgeSeconds = config.getFileCacheMaxAgeSeconds(),
            fileCachePrivate = config.isFileCachePrivate(),
            serverLimits = ServerLimit.entries.associateWith { config.getLimit(it) },
            atomicUploads = config.isAtomicUploadsEnabled,
            allowedNetworkInterfaces = loadAllowedNetworkInterfacesFromConfig(),
            verifyHost = config.verifyHost,
            useTlsEncryption = config.useTLS,
            tlsCertPath = config.tlsCertPath,
            acmeEnabled = config.isAcmeEnabled,
            acmeTermsAccepted = config.isAcmeTermsAccepted,
            authMode = config.authMode,
            globalRateLimitPerMinute = config.globalRateLimit,
            rateLimiterTrustToIPHeaders = config.getRateLimiterTrustToIPHeaders(),
            whiteListMode = config.getWhiteListMode(),
            whiteList = config.getWhiteList(),
            //a per-profile server setting, unlike the app-level ones around it, so it has to be
            //re-read here - a switch or an import would otherwise leave the old value on screen
            shutdownTimeout = config.shutdownTimeout,
        )
        updateDisplayedIpAddressAndUrl()
        updateCertificate()
    }

    fun refreshNetworkInterfaces() {
        _uiState.value = _uiState.value.copy(usableNetworkInterfaces = getUsableNetworkInterfaces())
    }

    /**
     * The interfaces worth offering in the "Show address for" picker and in the allowed-interfaces
     * dialog: those that are up and carry at least one address a client could actually be pointed
     * at, see [isDialableAddress].
     */
    private fun getUsableNetworkInterfaces(): List<NetworkInterface> {
        val usableInterfaces = mutableListOf<NetworkInterface>()

        try {
            val networkInterfaces = NetworkInterface.getNetworkInterfaces()
            while (networkInterfaces.hasMoreElements()) {
                val networkInterface = networkInterfaces.nextElement()

                // Skip loopback interfaces
                //if (networkInterface.isLoopback) continue

                // Skip interfaces that are down
                if (!networkInterface.isUp) continue

                // Skip virtual interfaces (like Docker, VMware, etc.)
                if (networkInterface.name.startsWith("docker") || 
                    networkInterface.name.startsWith("veth") ||
                    networkInterface.name.startsWith("br-") ||
                    networkInterface.name.startsWith("vmnet") ||
                    networkInterface.name.startsWith("vboxnet")) {
                    continue
                }

                val hasDialableAddress = networkInterface.inetAddresses.asSequence().any {
                    isDialableAddress(it)
                }

                if (hasDialableAddress) {
                    usableInterfaces.add(networkInterface)
                }
            }
        } catch (e: Exception) {
            // Log error but don't crash the app
            println("Error getting network interfaces: ${e.message}")
        }
        
        // Sort interfaces by name for consistent ordering
        return usableInterfaces.sortedBy { it.name }
    }

    fun updateSelectedNetworkInterface(selectedInterface: NetworkInterface?) {
        config.networkInterfaceToShowIpFrom = selectedInterface?.index ?: -1
        _uiState.value = _uiState.value.copy(
            selectedNetworkInterface = selectedInterface,
        )
        updateDisplayedIpAddressAndUrl()
    }

    fun updateIpVersion(version: Int) {
        _uiState.value = _uiState.value.copy(selectedIPVersion = version)
        updateDisplayedIpAddressAndUrl()
    }

    private fun updateDisplayedIpAddressAndUrl() {
        val selectedInterface = _uiState.value.selectedNetworkInterface
        val ipVersion = _uiState.value.selectedIPVersion
        if (selectedInterface != null) {
            val displayAddress =
                selectDisplayAddress(selectedInterface.inetAddresses.toList(), ipVersion)?.hostAddress
            val port = _uiState.value.port
            val useTlsEncryption = _uiState.value.useTlsEncryption
            val url = if (displayAddress != null) {
                val protocol = if (useTlsEncryption) "https" else "http"
                val urlIP = if (ipVersion == 6) {
                    val scopeIdIndex = displayAddress.indexOf('%')
                    val unscopedIP = if (scopeIdIndex != -1) {
                        displayAddress.substring(0, scopeIdIndex)
                    } else displayAddress
                    "[$unscopedIP]" // IPv6 addresses in URLs must be enclosed in brackets
                } else {
                    if (displayAddress == "127.0.0.1") "localhost" else displayAddress
                }
                URL("$protocol://$urlIP:$port/")
            } else {
                null
            }
            _uiState.value = _uiState.value.copy(
                ipAddressToDisplay = displayAddress,
                url = url,
            )
        } else {
            _uiState.value = _uiState.value.copy()
        }
    }

    fun updatePort(newPort: Int) {
        if (newPort in 1..65535) {
            config.port = newPort
            _uiState.value = _uiState.value.copy(port = newPort)
        }
    }

    fun updateRootDirectory(directory: PlatformFile) {
        val path = directory.absolutePath()
        //The profile layout only holds while no profile directory sits inside the served root, and
        //the user picks this folder freely - so it is checked here. See ServedFolderGuard.
        if (profiles?.isFolderAllowedToServe(File(path)) == false) {
            viewModelScope.launch {
                showMessageDialog(
                    getString(Res.string.error),
                    getString(Res.string.folder_not_allowed_app_storage))
            }
            return
        }
        config.setRootDir(path)
        _uiState.value = _uiState.value.copy(rootDirectory = config.rootDir)
    }

    fun updateEnableDatabaseEditingApi(checked: Boolean) {
        config.isAllowDatabaseTableDataEditingApi = checked
        _uiState.value = _uiState.value.copy(enabledDatabaseEditingApi = checked)
    }

    fun updateEnableDatabaseCustomSQLApi(checked: Boolean) {
        config.isAllowDatabaseCustomSqlRemoteApi = checked
        _uiState.value = _uiState.value.copy(enabledDatabaseCustomSQLApi = checked)
    }

    /**
     * Clamps once more on the way in so the state the dialog shows is the state the server reads -
     * the config getters clamp too, and a value stored outside the range would read back as a
     * different number. No restart: the transaction handler reads both per transaction.
     */
    fun updateDBTransactionTimeouts(maxLifetimeMs: Int, inactivityMs: Int) {
        val maxLifetime = SHTTPSConfig.clampDBTransactionTimeout(maxLifetimeMs)
        val inactivity = SHTTPSConfig.clampDBTransactionTimeout(inactivityMs)
        config.setDBTransactionMaxLifetimeMillis(maxLifetime)
        config.setDBTransactionInactivityTimeoutMillis(inactivity)
        _uiState.value = _uiState.value.copy(
            dbTransactionMaxLifetimeMs = maxLifetime,
            dbTransactionInactivityTimeoutMs = inactivity
        )
    }

    fun updateEnableDatabase(checked: Boolean) {
        if (checked) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val db: Database = shttpsApp.databaseFabric.openDatabase(config.databasePath)
                    onDatabaseAttached(db)
                } catch (e: java.lang.Exception) {
                    e.printStackTrace()
                    config.isDatabaseEnabled = false
                    showMessageDialog(getString(Res.string.error), getString(Res.string.failed_to_open_database, e.message ?: ""))
                }
            }
        } else {
            config.isDatabaseEnabled = false
            config.databasePath = ""
            _uiState.value = _uiState.value.copy(
                isDatabaseEnabled = false,
                databasePath = "",
            )
        }
    }

    fun updateDatabasePath(databaseFile: PlatformFile) {
        config.databasePath = databaseFile.absolutePath()
        updateEnableDatabase(true)
    }

    private suspend fun onDatabaseAttached(db: Database) {
        try {
            val status = withContext(Dispatchers.IO) {
                DatabaseMigrator.runMigrations(db, config.isStoreUsersInDatabase)
                db.getStatus()
            }
            shttpsApp.database = db
            config.setDatabaseEnabled(true)
            _uiState.value = _uiState.value.copy(
                isDatabaseEnabled = true,
                databasePath = config.databasePath ?: "",
                databaseConnectionStatus = formatDatabaseConnectionStatus(status)
            )
        } catch (e: Exception) {
            e.printStackTrace()
            config.isDatabaseEnabled = false
            config.databasePath = ""
            showMessageDialog(getString(Res.string.error), getString(Res.string.failed_to_open_database, e.message ?: ""))
            _uiState.value = _uiState.value.copy(
                isDatabaseEnabled = false,
                databasePath = "",
                databaseConnectionStatus = "",
            )
        }
    }

    private suspend fun formatDatabaseConnectionStatus(status: MutableMap<String, Any>): String {
        return getString(
            Res.string.database_connected_status,
            Utils.formatFileSize(Objects.requireNonNull(status["size"]) as Long),
            status["tablesCount"].toString()
        )
    }

    fun createDatabase() = viewModelScope.launch(Dispatchers.IO) {
        try {
            newDatabasesPath.let {
                val dir = File(it)
                if (!dir.exists() && !dir.mkdirs()) {
                    throw Exception(getString(Res.string.failed_to_create_directory, it))
                }
            }
            val uniqueDatabaseName = "database" + System.currentTimeMillis() + ".db"
            val db: Database = shttpsApp.databaseFabric.createDatabase(
                File(
                    newDatabasesPath,
                    uniqueDatabaseName
                ).absolutePath
            )
            config.databasePath = db.path
            onDatabaseAttached(db)
        } catch (e: Exception) {
            e.printStackTrace()
            config.isDatabaseEnabled = false
            showMessageDialog(getString(Res.string.error), getString(Res.string.failed_to_create_database, e.message ?: ""))
        }
    }

    fun setSectionExpanded(sectionTag: String, expanded: Boolean) {
        //a new set instance is required: MutableStateFlow conflates by equals(), so mutating the
        //stored one in place would not trigger a recomposition
        val collapsedSections = _uiState.value.collapsedSections.toMutableSet()
        if (expanded) {
            collapsedSections.remove(sectionTag)
        } else {
            collapsedSections.add(sectionTag)
        }
        config.collapsedSections = collapsedSections
        _uiState.value = _uiState.value.copy(collapsedSections = collapsedSections)
    }

    fun updateCloseAppToTray(checked: Boolean) {
        config.closeToTray = checked
        _uiState.value = _uiState.value.copy(closeAppToTray = checked)
    }

    /**
     * Sends the user to the system page where autostart is turned on, for builds that can not do
     * it themselves - see [DesktopExtension.autostartManagedBySystem].
     */
    fun openAutostartSystemSettings() {
        openSystemSettings(DesktopExtensions.autostartSettingsUri)
    }

    fun updateAutostart(checked: Boolean) {
        if (DesktopExtensions.autostartManagedBySystem) {
            //nothing this process can write would take effect; the UI offers the settings link
            //instead of a switch, so this should not be reachable
            logger.w("Ignoring autostart change: autostart is managed by the system in this build")
            return
        }
        config.autostart = checked
        _uiState.value = _uiState.value.copy(autostartOnSystemStartup = checked)
        viewModelScope.launch(Dispatchers.IO) {
            if (checked) {
                try {
                    if (!autoLaunch.isEnabled()) {
                        autoLaunch.enable()
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    showMessageDialog(getString(Res.string.error), getString(Res.string.failed_to_enable_autostart, e.message ?: ""))
                }
            } else {
                try {
                    if (autoLaunch.isEnabled()) {
                        autoLaunch.disable()
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    showMessageDialog(getString(Res.string.error), getString(Res.string.failed_to_disable_autostart, e.message ?: ""))
                }
            }
        }
    }

    fun updateShutdownTimeout(timeout: Int) {
        config.shutdownTimeout = timeout
        _uiState.value = _uiState.value.copy(shutdownTimeout = timeout)
        shttpsApp.setShutdownTimeout(timeout)
    }

    fun updateCustomHeaders(headers: String) {
        config.customHeaders = headers
        _uiState.value = _uiState.value.copy(customHeaders = headers)
        
        // Update server headers if running
        if (shttpsApp.isServerRunning) {
            val server = shttpsApp.server
            if (server != null) {
                if (headers.isBlank()) {
                    server.additionalResponseHeaders = null
                } else {
                    val headersMap = parseHttpHeaders(headers)
                    server.additionalResponseHeaders = headersMap
                }
            }
        }
    }

    fun clearCustomHeaders() {
        updateCustomHeaders("")
    }

    /**
     * Resolves one persisted allow-list entry through the very same code path the server uses
     * when it applies this setting, so the UI can never disagree with it about what an entry
     * means. Returns null when no interface currently matches.
     */
    private fun resolveAllowedNetworkInterfaceEntry(entry: String): NetworkInterface? =
        shttpsApp.platformUtils.findInterfaces(arrayOf(entry))?.firstOrNull()

    /**
     * Re-reads the persisted allow-list into [allowedNetworkInterfaceEntries] and maps it to the
     * interface indices the UI works with. Returns null when no restriction is configured.
     */
    private fun loadAllowedNetworkInterfacesFromConfig(): Array<Int>? {
        val entries = config.allowedNetworkInterfaces
        allowedNetworkInterfaceEntries = entries
        return entries?.mapNotNull { resolveAllowedNetworkInterfaceEntry(it)?.index }?.toTypedArray()
    }

    /**
     * Builds the entries to persist for the interfaces the user checked. Entries that already
     * allowed a checked interface are reused verbatim, so an allow-list written by hand as
     * "eth0" is not silently rewritten into an index; entries that resolve to no interface at
     * the moment are carried over untouched, since the dialog never had a chance to show them.
     */
    private fun mergeAllowedNetworkInterfaceEntries(checkedIndices: Array<Int>): List<String> {
        val previousEntries = allowedNetworkInterfaceEntries ?: emptyArray()
        val resolvedIndices = previousEntries.associateWith { resolveAllowedNetworkInterfaceEntry(it)?.index }
        val checked = checkedIndices.map { index ->
            resolvedIndices.entries.firstOrNull { it.value == index }?.key ?: index.toString()
        }
        val unresolved = previousEntries.filter { resolvedIndices[it] == null }
        return (checked + unresolved).distinct()
    }

    fun updateAllowedNetworkInterfaces(allowedInterfaces: Array<Int>?) {
        // An empty allow-list reads back as "no restriction", so collapse it to null here to keep
        // the config and the UI telling the same story.
        val entries = if (allowedInterfaces == null) null else
            mergeAllowedNetworkInterfaceEntries(allowedInterfaces).takeIf { it.isNotEmpty() }?.toTypedArray()
        allowedNetworkInterfaceEntries = entries
        config.allowedNetworkInterfaces = entries
        _uiState.value = _uiState.value.copy(
            allowedNetworkInterfaces = if (entries == null) null else allowedInterfaces
        )
        restartServerIfRunning()
    }

    /**
     * Persists the client whitelist and pushes it into the running server right away. Unlike the
     * network interface restriction this needs no restart: the server keeps the allowed addresses
     * in a field that stays writable while it is listening.
     */
    /**
     * Re-reads the whitelist the settings editor works with. Needed because "Allow and save to
     * whitelist" on a connection prompt writes it behind this screen's back.
     */
    fun refreshWhiteListFromConfig() {
        _uiState.value = _uiState.value.copy(
            whiteListMode = config.getWhiteListMode(),
            whiteList = config.getWhiteList()
        )
    }

    fun updateWhiteList(mode: Set<SHTTPSConfig.WhiteListMode>, whiteList: Set<String>) {
        config.setWhiteListMode(mode)
        config.setWhiteList(whiteList)
        _uiState.value = _uiState.value.copy(whiteListMode = mode, whiteList = whiteList)
        approvalController.applyWhiteList(mode, whiteList)
    }

    fun updateHostVerification(enabled: Boolean, names: String?) {
        HostVerification.save(config, enabled, names)
        _uiState.value = _uiState.value.copy(verifyHost = enabled)
        viewModelScope.launch(Dispatchers.IO) { shttpsApp.onHostVerificationChanged() }
    }

    fun updateDefaultTextCharset(charset: String?) {
        config.setDefaultTextCharset(charset)
        _uiState.value = _uiState.value.copy(defaultTextCharset = charset)
        restartServerIfRunning()
    }

    fun updateCompressionEnabled(checked: Boolean) {
        config.setCompressionEnabled(checked)
        _uiState.value = _uiState.value.copy(compressionEnabled = checked)
        restartServerIfRunning()
    }

    /** Needs no restart: the file handler reads it per request. */
    fun updateFileCaching(maxAgeSeconds: Int, onlyInBrowser: Boolean) {
        config.setFileCacheMaxAgeSeconds(maxAgeSeconds)
        config.setFileCachePrivate(onlyInBrowser)
        _uiState.value = _uiState.value.copy(
            fileCacheMaxAgeSeconds = config.getFileCacheMaxAgeSeconds(),
            fileCachePrivate = onlyInBrowser
        )
    }

    fun updateServerLimits(limits: Map<ServerLimit, Int>, atomicUploads: Boolean) {
        val state = _uiState.value
        if (limits == state.serverLimits && atomicUploads == state.atomicUploads) return
        for ((limit, value) in limits) config.setLimit(limit, value)
        config.isAtomicUploadsEnabled = atomicUploads
        _uiState.value = _uiState.value.copy(serverLimits = limits, atomicUploads = atomicUploads)
        restartServerIfRunning()
    }

    fun updateUseTlsEncryption(checked: Boolean) {
        config.useTLS = checked
        if (!checked) {
            config.setTLSCert(null)
            config.tlsKeystorePassword = null
            config.tlsKeyPassword = null
            _uiState.value = _uiState.value.copy(tlsCertPath = null)
        }
        _uiState.value = _uiState.value.copy(useTlsEncryption = checked)
        updateDisplayedIpAddressAndUrl()
        updateCertificate()
        restartServerIfRunning()
    }

    /** Shows the certificate the server uses, making it first if none is installed and there is none yet. */
    private fun updateCertificate() {
        val config = config
        viewModelScope.launch(Dispatchers.IO) {
            val info = if (!config.useTLS) null else try {
                findCertificate(config)?.let {
                    CertificateInfo(
                        fingerprint = it.fingerprint,
                        validUntil = DateFormat.getDateInstance().format(it.certificate.notAfter),
                        source = it.source,
                        missingDomainName = it.getMissingDomainName(config)
                    )
                }
            } catch (e: Exception) {
                logger.e("Failed to get the certificate of the server", e)
                null
            }
            //the profile may have been switched in the meantime
            if (config === this@HomeViewModel.config) {
                _certificate.value = info
                val settings = AcmeSettings.load(config)
                val shown = _acmeSettings.value
                //a new object discards what the user is entering
                if (shown == null || !settings.isSameAs(shown)) _acmeSettings.value = settings
            }
        }
    }

    /** Looking replaces an expired one, and then a running server must not go on with the old one. */
    private fun findCertificate(config: AppConfig): ServerCertificate? {
        val before = config.generatedTLSCert
        val certificate = ServerCertificate.of(config)
        if (!before.isNullOrEmpty() && before != config.generatedTLSCert && config === this.config) {
            restartServerIfRunning()
        }
        return certificate
    }

    /** Writes the public part of the certificate, for clients that are to trust it. */
    fun saveCertificate(target: File, onResult: (String?) -> Unit) {
        val config = config
        viewModelScope.launch(Dispatchers.IO) {
            val errorMessage: String? = try {
                target.writeText(checkNotNull(findCertificate(config)) { "No certificate" }.toPem())
                null
            } catch (e: Exception) {
                logger.e("Failed to save the certificate", e)
                e.message ?: e::class.java.simpleName
            }
            withContext(Dispatchers.Main) { onResult(errorMessage) }
        }
    }

    /**
     * Uses the certificate this app looks after itself, instead of one from a file.
     *
     * @param acme the one of Let's Encrypt rather than the self-signed one. This alone does not
     * request anything, see [requestAcmeCertificate].
     */
    fun useOwnCertificate(acme: Boolean) {
        val state = _uiState.value
        if (state.tlsCertPath == null && state.acmeEnabled == acme) return
        config.isAcmeEnabled = acme
        if (state.tlsCertPath != null) {
            config.setTLSCert(null)
            config.tlsKeystorePassword = null
            config.tlsKeyPassword = null
        }
        _uiState.value = _uiState.value.copy(tlsCertPath = null, acmeEnabled = acme)
        //ends with onCertificateChanged(); a running server does not have to be restarted for this
        val app = shttpsApp
        viewModelScope.launch(Dispatchers.IO) { app.onCertificateSettingsChanged() }
    }

    /**
     * Only to be called by someone who has agreed to the terms of Let's Encrypt.
     *
     * @param settings how to prove the domain name, if that is another way than before; checked
     */
    fun requestAcmeCertificate(settings: AcmeSettings?) {
        val config = config
        val app = shttpsApp
        val firstTime = !config.isAcmeTermsAccepted
        if (firstTime) {
            config.isAcmeTermsAccepted = true
            _uiState.value = _uiState.value.copy(acmeTermsAccepted = true)
        }
        viewModelScope.launch(Dispatchers.IO) {
            if (settings != null) {
                settings.save(config)
                if (config === this@HomeViewModel.config) _acmeSettings.value = AcmeSettings.load(config)
                app.onAcmeSettingsChanged()
                return@launch
            }
            val updater = app.acmeUpdater
            //a new updater looks for itself whether a certificate is needed
            if (updater == null || firstTime) app.onCertificateSettingsChanged() else updater.renewNow()
        }
    }

    fun generateNewCertificate() {
        val config = config
        viewModelScope.launch(Dispatchers.IO) {
            try {
                GeneratedCertificate.regenerate(config)
            } catch (e: Exception) {
                logger.e("Failed to create a self-signed certificate", e)
                showMessageDialog(
                    getString(Res.string.error),
                    getString(Res.string.failed_to_generate_certificate, e.toString())
                )
                return@launch
            }
            updateCertificate()
            if (config === this@HomeViewModel.config) restartServerIfRunning()
        }
    }

    fun restartServerIfRunning() {
        if (shttpsApp.isServerRunning) {
            shttpsApp.stopServer()
            startServerSafely()
        }
    }

    fun hasHeadersOverridesDefined(): Boolean {
        return try {
            val rules = config.getHeadersOverrides()
            rules != null && rules.isNotEmpty()
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Looks into a file the user has chosen, and goes on with it unless it is a key store.
     *
     * @param continued the certificate or the key is in a file chosen before
     * @return false for a key store, which is opened with [updateTlsCertPathAndPasswords]
     */
    suspend fun addCertificateFile(file: File, continued: Boolean): Boolean {
        _certificateImportStep.value = null
        if (!continued) certificateFiles = CertificateFiles()
        val files = certificateFiles
        try {
            val isKeyStore = withContext(Dispatchers.IO) {
                if (file.length() > MAX_CERTIFICATE_FILE_SIZE) throw IOException("${file.length()} B")
                val content = file.readBytes()
                if (!continued && !CertificateFiles.isSupported(content)) return@withContext true
                files.add(content)
                false
            }
            if (isKeyStore) return false
        } catch (e: CertificateFiles.ImportException) {
            showCertificateProblem(e.problem)
            return true
        } catch (e: IOException) {
            logger.e("Failed to read the certificate file", e)
            showCertificateProblem(CertificateFiles.Problem.UNREADABLE)
            return true
        }
        when {
            files.needsKey() -> _certificateImportStep.value = CertificateImportStep.KEY_FILE
            files.needsCertificate() -> _certificateImportStep.value = CertificateImportStep.CERTIFICATE_FILE
            files.needsPassword() -> _certificateImportStep.value = CertificateImportStep.KEY_PASSWORD
            else -> finishCertificateImport(null)
        }
        return true
    }

    fun cancelCertificateImport() {
        _certificateImportStep.value = null
        certificateFiles = CertificateFiles()
    }

    /** @param keyPassword null if the key has none */
    fun finishCertificateImport(keyPassword: String?) {
        _certificateImportStep.value = null
        val files = certificateFiles
        val config = config
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val storePassword = CertificateFiles.createStorePassword()
                    config.installConvertedTLSCert(files.toKeyStore(keyPassword, storePassword), storePassword)
                }
            } catch (e: CertificateFiles.ImportException) {
                if (e.problem == CertificateFiles.Problem.WRONG_PASSWORD) {
                    _certificateImportStep.value = CertificateImportStep.KEY_PASSWORD_AGAIN
                } else {
                    showCertificateProblem(e.problem)
                }
                return@launch
            } catch (e: Exception) {
                logger.e("Failed to install the certificate", e)
                showMessageDialog(getString(Res.string.error), e.message ?: e::class.java.simpleName)
                return@launch
            }
            cancelCertificateImport()//the key has no business in memory any longer
            config.isAcmeEnabled = false//or it would come back when this one is removed
            if (config !== this@HomeViewModel.config) return@launch
            _uiState.value = _uiState.value.copy(tlsCertPath = config.tlsCertPath, acmeEnabled = false)
            restartServerIfRunning()
            updateCertificate()
        }
    }

    private suspend fun showCertificateProblem(problem: CertificateFiles.Problem) {
        showMessageDialog(getString(Res.string.error), getString(when (problem) {
            CertificateFiles.Problem.UNSUPPORTED_KEY -> Res.string.certificate_error_unsupported_key
            CertificateFiles.Problem.KEY_MISMATCH -> Res.string.certificate_error_key_mismatch
            else -> Res.string.certificate_error_unreadable
        }))
    }

    fun updateTlsCertPathAndPasswords(file: PlatformFile, keystorePassword: String?, keyPassword: String?) {
        config.setTLSCert(file.absolutePath().toByteArray())
        config.tlsKeystorePassword = keystorePassword
        config.tlsKeyPassword = keyPassword
        val certValid = config.tlsCert != null

        if (!certValid) {
            config.setTLSCert(null)
            config.tlsKeystorePassword = null
            config.tlsKeyPassword = null
            //a certificate installed before is gone as well, so the server must not go on with it
            _uiState.value = _uiState.value.copy(tlsCertPath = null)
            restartServerIfRunning()
            viewModelScope.launch {
                showMessageDialog(getString(Res.string.error), getString(Res.string.failed_to_load_tls_certificate))
            }
        } else {
            config.isAcmeEnabled = false//or it would come back when this one is removed
            _uiState.value = _uiState.value.copy(tlsCertPath = file.absolutePath(), acmeEnabled = false)
            restartServerIfRunning()
        }
        updateCertificate()
    }

    fun updateAuthMode(mode: SHTTPSConfig.AuthMode) {
        config.authMode = mode
        _uiState.value = _uiState.value.copy(authMode = mode)
        restartServerIfRunning()
        val userStore: UserStore = shttpsApp.provideUserStore()
        if (mode != SHTTPSConfig.AuthMode.NONE && userStore.count() == 0L) {
            setShowInitialUserCredentialsDialog(true)
        }
    }

    fun createFirstUser(username: String, password: String) {
        _uiState.value = _uiState.value.copy(showInitialUserCredentialsDialog = false)
        viewModelScope.launch(Dispatchers.IO) {
            val passwordHash = Utils.sha256(Utils.hashFNV1a32(password))

            val userStore: UserStore = shttpsApp.provideUserStore()
            userStore.create(
                User(
                    username, passwordHash!!, null, 
                    EnumSet.allOf(FileSystemRights::class.java),
                    EnumSet.allOf(DBRights::class.java), null,
                    System.currentTimeMillis(), null, null,
                    EnumSet.allOf(User.SystemRights::class.java),
                    0
                )
            )
        }
    }

    fun setShowInitialUserCredentialsDialog(bool: Boolean) {
        _uiState.value = _uiState.value.copy(showInitialUserCredentialsDialog = bool)
    }

    fun showRateLimitDialog() {
        _uiState.value = _uiState.value.copy(showRateLimitDialog = true)
    }

    fun hideRateLimitDialog() {
        _uiState.value = _uiState.value.copy(showRateLimitDialog = false)
    }

    fun updateRateLimit(rateLimit: Int, trustToIPHeaders: Boolean) {
        config.globalRateLimit = rateLimit
        config.setRateLimiterTrustToIPHeaders(trustToIPHeaders)
        _uiState.value = _uiState.value.copy(
            globalRateLimitPerMinute = rateLimit,
            rateLimiterTrustToIPHeaders = trustToIPHeaders,
            showRateLimitDialog = false
        )
        restartServerIfRunning()
    }

    fun disableRateLimit() {
        config.globalRateLimit = 0
        _uiState.value = _uiState.value.copy(
            globalRateLimitPerMinute = 0,
            showRateLimitDialog = false
        )
        restartServerIfRunning()
    }

    fun updateCGIEnabled(checked: Boolean) {
        config.setCGIEnabled(checked)
        _uiState.value = _uiState.value.copy(isCGIEnabled = checked)
        restartServerIfRunning()
    }

    /**
     * Turns off whatever this build is not allowed to run, immediately before every server start.
     *
     * Hiding the switch in the settings is not enough on its own: the config file lives in the
     * user's home directory and is shared with any other build of the app installed alongside this
     * one, and importing a configuration can set the flag as well - so the value has to be forced
     * where it is actually read rather than only where it is edited.
     */
    private fun enforceDisabledFeatures() {
        if (!screenShareAvailable && config.isScreenShareEnabled()) {
            //without this the file browser would offer a "Remote screen" entry leading to a
            //page that can never connect - the flag also arrives through an imported config
            //and the same for a build whose edition license is not activated, or was revoked
            logger.i("Screen sharing is not available in this build or edition, disabling it")
            config.setScreenShareEnabled(false)
            _uiState.value = _uiState.value.copy(isScreenShareEnabled = false)
        }
        if (!remoteControlAvailable && config.isRemoteControlEnabled()) {
            //arrives the same two ways the screen sharing flag does - a config file shared with
            //another build installed alongside, or an imported configuration - and left alone it
            //would have the page offer a mouse and a keyboard nothing here can carry out
            logger.i("Remote control is not available in this build or edition, disabling it")
            config.setRemoteControlEnabled(false)
            _uiState.value = _uiState.value.copy(isRemoteControlEnabled = false)
        }
    }

    fun updateScreenShareEnabled(checked: Boolean) {
        config.setScreenShareEnabled(checked)
        _uiState.value = _uiState.value.copy(isScreenShareEnabled = checked)
        if (!checked && config.isRemoteControlEnabled()) {
            //switching sharing off takes remote control with it, rather than leaving the flag set
            //for whenever sharing comes back: handing over the mouse and keyboard has to be a
            //deliberate act every time, which is what the warning under the checkbox promises
            logger.i("Screen sharing was switched off, so remote control goes with it")
            config.setRemoteControlEnabled(false)
            _uiState.value = _uiState.value.copy(isRemoteControlEnabled = false)
            remoteInputProvider?.shutdown()
        }
        //the route is registered once, while the server is starting, so this only takes effect
        //on a restart - and switching it off has to actually let go of the screen
        restartServerIfRunning()
    }

    fun updateRemoteControlEnabled(checked: Boolean) {
        config.setRemoteControlEnabled(checked)
        _uiState.value = _uiState.value.copy(isRemoteControlEnabled = checked)
        //no restart needed either way, unlike screen sharing: the input target is looked up for
        //every message rather than captured when the route is registered
        if (!checked) {
            //let go of anything held at this instant rather than leaving it to the watchdog
            remoteInputProvider?.shutdown()
        }
    }

    fun updateScreenShareConfirmationEnabled(checked: Boolean) {
        config.setScreenShareConfirmationEnabled(checked)
        _uiState.value = _uiState.value.copy(isScreenShareConfirmationEnabled = checked)
        //no restart needed: the screen stream endpoint reads this for every new viewer
    }

    /**
     * Adds the screen stream endpoint, if this build can capture the screen and the user has
     * asked for it. Everything else the server offers is registered by [SHTTPSApp] itself; this
     * is the one route that depends on code the open source build does not necessarily have.
     */
    override fun onRouterPrepared(router: Router, filesRequestHandlerMiddlewares: MutableList<Middleware>) {
        if (!config.isScreenShareEnabled() || !screenShareAvailable) return
        val source = screenCaptureProvider?.getOrCreate(config) ?: return
        //registered with the middlewares every route gets - authentication first of all - and
        //before that list is extended, because the router snapshots it at registration time
        router.addRoute(
            ScreenStreamWebSocketHandler.PATH, setOf("GET"),
            ScreenStreamWebSocketHandler(
                config, shttpsApp.authManager, { source },
                //resolved per message rather than captured here, mirroring what ServerService
                //does on Android: the user can switch remote control off while a client is
                //connected, and the handler is expected to notice within one event
                {
                    if (config.isRemoteControlEnabled() && remoteControlAvailable) {
                        remoteInputProvider?.getOrCreate(config)
                    } else {
                        null
                    }
                },
                //asks about each new viewer while "Ask before anyone sees the screen" is on
                screenAccessController,
            ),
            filesRequestHandlerMiddlewares,
        )
    }

    fun updateChannelsEnabled(checked: Boolean) {
        config.setChannelsEnabled(checked)
        _uiState.value = _uiState.value.copy(isChannelsEnabled = checked)
        //the channel routes read this per request, but the idle sweep is only scheduled at startup
        restartServerIfRunning()
    }
}

/**
 * Whether [address] is one that a client could actually be pointed at, which is what decides
 * whether the interface carrying it is offered in the UI at all.
 *
 * Everything except a link-local address qualifies - loopback included, since 127.0.0.1 is a
 * legitimate choice for local-only testing and the picker has always offered it.
 *
 * The exclusion is what keeps the macOS list honest. A Mac is permanently full of interfaces the
 * user never configured: awdl0 and llw0 (Apple Wireless Direct Link and its low-latency companion,
 * the peer-to-peer radios behind AirDrop, Sidecar, AirPlay and Handoff) and the system's own utunN
 * tunnels (iCloud Private Relay, Personal Hotspot, content filters). All of them are up, and all of
 * them carry nothing but an IPv6 fe80:: address. Such an address cannot be handed to a browser: it
 * is only meaningful together with the scope id of the *client's* own interface
 * (`http://[fe80::1%en0]:8080/`), which no ordinary user will type and which is wrong the moment it
 * is copied to another machine. Windows has the same thing in its Teredo/ISATAP pseudo-interfaces
 * and Linux in a freshly-up NIC that has not got a lease yet (IPv4 169.254/16 is link-local too,
 * and is caught by the same check).
 *
 * Filtering on the address rather than on a name blacklist is deliberate: a utunN brought up by a
 * real VPN (WireGuard, IKEv2, Tailscale) carries a routable address and stays in the list, where a
 * name-based rule would have hidden exactly the interface a VPN user wants to serve on.
 */
internal fun isDialableAddress(address: java.net.InetAddress): Boolean = !address.isLinkLocalAddress

/**
 * The address to put on the status screen for [ipVersion] (4 or 6), out of everything the selected
 * interface carries, or null when that interface has none of that version a client could be pointed
 * at - which the screen renders as "not available".
 *
 * Link-local addresses are skipped here for the same reason they keep an interface out of the
 * picker entirely: everything on that screen - the URL, the QR code, "Open in browser", the copy
 * buttons - derives from this one address, and en0 carrying an fe80:: address is not the same as
 * this machine being reachable over IPv6. Saying so plainly beats offering a QR code that encodes
 * an address whose scope id was stripped to make it fit in a URL.
 */
internal fun selectDisplayAddress(
    addresses: List<java.net.InetAddress>,
    ipVersion: Int,
): java.net.InetAddress? = addresses.firstOrNull { address ->
    ((ipVersion == 4 && address is java.net.Inet4Address) ||
            (ipVersion == 6 && address is java.net.Inet6Address)) && isDialableAddress(address)
}
