package com.phlox.simpleserver

/**
 * What the command line of the desktop app says.
 *
 * @property configPath the config file to serve instead of the active profile, or null
 * @property startedWithSystem true when the login item started the app rather than the user. The
 * server is then started whatever state it was left in: that is what "Autostart on system startup"
 * promises, while a launch by hand only brings back a server that was running before.
 */
data class LaunchArguments(val configPath: String?, val startedWithSystem: Boolean) {
    companion object {
        /**
         * What the auto launch library puts on the command line of the login item it registers. It
         * must never be taken for the config path: that opens an empty config of this name in the
         * working directory, usually one that can not even be written, and serves that instead of
         * the user's own.
         */
        const val AUTOSTART_FLAG = "--autostart=true"

        fun parse(args: Array<String>) = LaunchArguments(
            configPath = args.firstOrNull { it != AUTOSTART_FLAG },
            startedWithSystem = AUTOSTART_FLAG in args
        )
    }
}
