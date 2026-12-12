package com.example.zanaservermonitor

import android.content.Context

object ServerSettings {

    private const val PREFERENCES_NAME =
        "zana_server_settings"

    private const val KEY_SERVER_HOST =
        "server_host"

    private const val KEY_SERVER_PORT =
        "server_port"

    /** Kein fester Server mehr: früher stand hier eine persönliche Tailscale-IP (falsches „online“ bei anderen Nutzern). */
    const val DEFAULT_SERVER_HOST =
        ""

    const val DEFAULT_SERVER_PORT =
        8765

    fun getHost(
        context: Context
    ): String {

        val preferences =
            context.getSharedPreferences(
                PREFERENCES_NAME,
                Context.MODE_PRIVATE
            )

        val storedHost =
            preferences.getString(
                KEY_SERVER_HOST,
                DEFAULT_SERVER_HOST
            )
                ?.trim()
                .orEmpty()

        return if (
            isValidHost(
                storedHost
            )
        ) {
            storedHost
        } else {
            DEFAULT_SERVER_HOST
        }
    }

    fun getPort(
        context: Context
    ): Int {

        val preferences =
            context.getSharedPreferences(
                PREFERENCES_NAME,
                Context.MODE_PRIVATE
            )

        val storedPort =
            preferences.getInt(
                KEY_SERVER_PORT,
                DEFAULT_SERVER_PORT
            )

        return if (
            isValidPort(
                storedPort
            )
        ) {
            storedPort
        } else {
            DEFAULT_SERVER_PORT
        }
    }

    fun getServerAddress(
        context: Context
    ): String {

        return "${getHost(context)}:${getPort(context)}"
    }

    fun getBaseUrl(
        context: Context
    ): String {

        return "http://${getServerAddress(context)}"
    }

    fun getStatusUrl(
        context: Context
    ): String {

        return "${getBaseUrl(context)}/status"
    }

    fun save(
        context: Context,
        host: String,
        port: Int
    ): SaveResult {

        val normalizedHost =
            normalizeHost(
                host
            )

        if (
            !isValidHost(
                normalizedHost
            )
        ) {

            return SaveResult(
                successful =
                    false,
                message =
                    "Bitte eine gültige Server-IP oder " +
                            "einen gültigen Hostnamen eingeben."
            )
        }

        if (
            !isValidPort(
                port
            )
        ) {

            return SaveResult(
                successful =
                    false,
                message =
                    "Der Port muss zwischen 1 und 65535 liegen."
            )
        }

        context.getSharedPreferences(
            PREFERENCES_NAME,
            Context.MODE_PRIVATE
        )
            .edit()
            .putString(
                KEY_SERVER_HOST,
                normalizedHost
            )
            .putInt(
                KEY_SERVER_PORT,
                port
            )
            .apply()

        return SaveResult(
            successful =
                true,
            message =
                "Serveradresse gespeichert: " +
                        "$normalizedHost:$port"
        )
    }

    fun restoreDefaults(
        context: Context
    ) {

        context.getSharedPreferences(
            PREFERENCES_NAME,
            Context.MODE_PRIVATE
        )
            .edit()
            .putString(
                KEY_SERVER_HOST,
                DEFAULT_SERVER_HOST
            )
            .putInt(
                KEY_SERVER_PORT,
                DEFAULT_SERVER_PORT
            )
            .apply()
    }

    fun isUsingDefaults(
        context: Context
    ): Boolean {

        return getHost(context) ==
                DEFAULT_SERVER_HOST &&
                getPort(context) ==
                DEFAULT_SERVER_PORT
    }

    fun normalizeHost(
        value: String
    ): String {

        var host =
            value.trim()

        host =
            host.removePrefix(
                "http://"
            )

        host =
            host.removePrefix(
                "https://"
            )

        host =
            host.substringBefore(
                "/"
            )

        /*
         * Falls aus Versehen IP:PORT im Host-Feld
         * eingegeben wurde, wird der Port entfernt.
         *
         * IPv6 ist in dieser ersten Version nicht
         * vorgesehen. Unterstützt werden IPv4 und
         * Hostnamen.
         */
        if (
            host.count {
                it == ':'
            } == 1
        ) {

            host =
                host.substringBefore(
                    ":"
                )
        }

        return host.trim()
    }

    fun isValidPort(
        port: Int
    ): Boolean {

        return port in 1..65535
    }

    fun isValidHost(
        host: String
    ): Boolean {

        val value =
            normalizeHost(
                host
            )

        if (
            value.isBlank() ||
            value.length > 253
        ) {
            return false
        }

        /*
         * IPv4 numerisch prüfen.
         */
        val ipv4Parts =
            value.split(
                "."
            )

        if (
            ipv4Parts.size == 4 &&
            ipv4Parts.all {
                    part ->

                part.isNotBlank() &&
                        part.length <= 3 &&
                        part.all {
                                character ->
                            character.isDigit()
                        }
            }
        ) {

            return ipv4Parts.all {
                    part ->

                val number =
                    part.toIntOrNull()

                number != null &&
                        number in 0..255
            }
        }

        /*
         * Hostname prüfen.
         *
         * Beispiele:
         * debian
         * debian.tailnet-name.ts.net
         */
        val hostnamePattern =
            Regex(
                pattern =
                    "^(?=.{1,253}$)" +
                            "(?:[A-Za-z0-9]" +
                            "(?:[A-Za-z0-9-]{0,61}" +
                            "[A-Za-z0-9])?\\.)*" +
                            "[A-Za-z0-9]" +
                            "(?:[A-Za-z0-9-]{0,61}" +
                            "[A-Za-z0-9])?$"
            )

        return hostnamePattern.matches(
            value
        )
    }

    data class SaveResult(
        val successful: Boolean,
        val message: String
    )
}