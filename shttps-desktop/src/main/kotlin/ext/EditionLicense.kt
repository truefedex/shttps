package com.phlox.simpleserver.ext

/**
 * A paid edition that has to be unlocked with a license before the features it adds may be used.
 *
 * Supplied by a [DesktopExtension] through [DesktopExtension.editionLicense]; this application
 * knows nothing about what a license looks like or how it is checked, only whether it is in force
 * and how to ask for one to be entered. What is locked is what the extension brings along: the
 * screen capture and remote input providers. While [isActivated] is false the application behaves
 * as if they were not there at all - it offers the user to activate instead of the settings.
 *
 * A build with no such extension, the open source one included, has nothing to unlock.
 */
interface EditionLicense {
    /**
     * Whether the edition's features may be used. Read on the server's hot paths and while the
     * settings screen composes, so it must answer from memory and never block.
     */
    val isActivated: Boolean

    /** Whom the active license belongs to, typically an e-mail address; null when not activated. */
    val licensedTo: String?

    /** Where a license is bought. Null hides the "buy" button. */
    val purchaseUrl: String? get() = null

    /** Where to write about a license that will not activate. Null hides the hint. */
    val supportEmail: String? get() = null

    /**
     * Checks and stores a license. May reach the network, so it blocks: never call it on the UI
     * thread. On anything but [ActivationResult.ACTIVATED] and [ActivationResult.ACTIVATED_UNVERIFIED]
     * the edition is left locked.
     */
    fun activate(email: String, key: String): ActivationResult

    /**
     * Re-checks a stored license that has not been confirmed yet - called once at every start.
     * Blocks like [activate].
     */
    fun verify(): VerificationResult
}

enum class ActivationResult {
    /** Accepted and confirmed. */
    ACTIVATED,

    /** Accepted, but the confirmation could not be obtained yet; it is retried on later starts. */
    ACTIVATED_UNVERIFIED,

    /** The e-mail or the key was left empty. */
    INCOMPLETE,

    /** The key has the wrong number of characters. */
    WRONG_LENGTH,

    /** The key does not belong to the e-mail. */
    INVALID_PAIR,

    /** The pair has the right shape but the license authority does not know it. */
    REJECTED,

    /** Something went wrong on this side, such as the license failing to be stored. */
    ERROR,
}

enum class VerificationResult {
    /** There is no license to check, or it was confirmed earlier. */
    NOT_NEEDED,

    /** Confirmed just now. */
    CONFIRMED,

    /** The license authority no longer knows the stored license, and it has been removed. */
    REVOKED,

    /** Could not be asked; the license stays in force and is checked again on the next start. */
    UNREACHABLE,
}
