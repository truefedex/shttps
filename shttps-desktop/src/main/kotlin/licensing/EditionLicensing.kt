package com.phlox.simpleserver.licensing

import com.phlox.server.utils.SHTTPSLoggerProxy
import com.phlox.simpleserver.ext.ActivationResult
import com.phlox.simpleserver.ext.DesktopExtensions
import com.phlox.simpleserver.ext.EditionLicense
import com.phlox.simpleserver.ext.VerificationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** What the screens need to know about the edition's license, as one observable value. */
data class EditionLicenseState(
    /** False when this build has nothing to unlock - then none of the rest means anything. */
    val present: Boolean = false,
    val activated: Boolean = false,
    val licensedTo: String? = null,
    val purchaseUrl: String? = null,
    val supportEmail: String? = null,
) {
    /** Whether the features the edition adds may be used right now. */
    val unlocked: Boolean get() = !present || activated
}

/**
 * The one place the application talks to the [EditionLicense] an extension supplies.
 *
 * An object rather than part of a view model because two screens show the same license and must
 * agree - activating from the version info screen has to unlock the settings at once - and
 * because the answer outlives any profile switch: a license is the user's, not a configuration's.
 * Every change goes through [activate] and [verify], so [state] is refreshed after each without
 * the license having to report anything back on its own.
 */
object EditionLicensing {
    private val logger = SHTTPSLoggerProxy.getLogger("EditionLicensing")

    private val license: EditionLicense? by lazy { DesktopExtensions.editionLicense }

    private val _state = MutableStateFlow(snapshot())
    val state: StateFlow<EditionLicenseState> = _state.asStateFlow()

    /** Same as `state.value.unlocked`, but asked of the license itself rather than of the last snapshot. */
    val isUnlocked: Boolean get() = license?.isActivated ?: true

    suspend fun activate(email: String, key: String): ActivationResult {
        val license = license ?: return ActivationResult.ACTIVATED
        //not cancellable: the license may already have been stored by the time the dialog that
        //asked is gone, and the state everyone else observes must still catch up with it
        val result = withContext(Dispatchers.IO + NonCancellable) {
            try {
                license.activate(email, key)
            } catch (e: Exception) {
                logger.e("License activation failed", e)
                ActivationResult.ERROR
            }
        }
        refresh()
        return result
    }

    /** Asks for a pending confirmation; called once per start. */
    suspend fun verify(): VerificationResult {
        val license = license ?: return VerificationResult.NOT_NEEDED
        val result = withContext(Dispatchers.IO + NonCancellable) {
            try {
                license.verify()
            } catch (e: Exception) {
                logger.e("License verification failed", e)
                VerificationResult.UNREACHABLE
            }
        }
        if (result != VerificationResult.NOT_NEEDED) {
            logger.i("License verification: $result")
        }
        refresh()
        return result
    }

    private fun refresh() {
        _state.value = snapshot()
    }

    private fun snapshot(): EditionLicenseState {
        val license = license ?: return EditionLicenseState()
        return EditionLicenseState(
            present = true,
            activated = license.isActivated,
            licensedTo = license.licensedTo,
            purchaseUrl = license.purchaseUrl,
            supportEmail = license.supportEmail,
        )
    }
}
