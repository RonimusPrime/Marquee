package com.ronimus.marquee.data

import com.ronimus.marquee.model.Source
import com.ronimus.marquee.model.SourceType
import kotlinx.serialization.Serializable

/** One login per host, matching SmbPool's session scope. Passwords remain in SecretBox. */
@Serializable
data class NasConnection(val host: String, val username: String = "", val domain: String = "")

object NasConnections {
    fun key(host: String) = host.trim().lowercase()

    fun validHost(host: String): Boolean =
        host.isNotBlank() && host == host.trim() && host.none { it.isWhitespace() || it in "/\\|@?#" }

    fun folders(settings: AppSettings, host: String): List<Source> =
        settings.sources.filter { it.type == SourceType.SMB && key(it.host) == key(host) }

    /** Explicit connections override legacy folder logins; old installs require no conversion. */
    fun configured(settings: AppSettings): List<NasConnection> {
        val result = linkedMapOf<String, NasConnection>()
        settings.nasConnections.forEach { result[key(it.host)] = it }
        settings.sources.filter { it.type == SourceType.SMB && it.host.isNotBlank() }
            .groupBy { key(it.host) }.forEach { (host, sources) ->
                val source = sources.firstOrNull { it.username.isNotBlank() } ?: sources.first()
                result.putIfAbsent(host, NasConnection(source.host, source.username, source.domain))
            }
        return result.values.toList()
    }

    /** Recover otherwise invisible host names from legacy credential keys, without decrypting passwords. */
    fun visible(settings: AppSettings, credentialKeys: Set<String>): List<NasConnection> {
        val result = configured(settings).associateByTo(linkedMapOf()) { key(it.host) }
        credentialKeys.sorted().forEach { secret ->
            val host = secret.substringBefore('|')
            if ('|' in secret && validHost(host)) {
                result.putIfAbsent(key(host), NasConnection(host, secret.substringAfter('|')))
            }
        }
        return result.values.toList()
    }

    fun validate(settings: AppSettings, old: NasConnection?, next: NasConnection, visible: List<NasConnection> = configured(settings)) {
        require(validHost(next.host)) { "Enter a NAS IP address or hostname, without a share or folder." }
        require('|' !in next.username) { "Enter a valid NAS username." }
        if (old == null) {
            require(visible.none { key(it.host) == key(next.host) }) {
                "This address already has a saved connection. Remove it first if unused, or edit it instead."
            }
        }
    }

    fun affected(settings: AppSettings, old: NasConnection?, next: NasConnection): List<Source> =
        (folders(settings, next.host) + (old?.let { folders(settings, it.host) } ?: emptyList())).distinctBy { it.id }

    /** Preserve source IDs, share names, paths, media kind and all non-connection settings. */
    fun save(settings: AppSettings, old: NasConnection?, next: NasConnection): AppSettings {
        validate(settings, old, next)
        val registered = configured(settings).filterNot { key(it.host) == key(next.host) }.toMutableList()
        // Keep the previous address available for explicit removal after a successful replacement.
        if (old != null && key(old.host) != key(next.host) && registered.none { key(it.host) == key(old.host) }) registered.add(old)
        registered.add(next)
        val oldKey = old?.let { key(it.host) } ?: key(next.host)
        return settings.copy(
            nasConnections = registered,
            sources = settings.sources.map { src ->
                if (src.type == SourceType.SMB && key(src.host) in setOf(oldKey, key(next.host)))
                    src.copy(host = next.host, username = next.username, domain = next.domain)
                else src
            },
        )
    }

    fun remove(settings: AppSettings, host: String): AppSettings {
        require(folders(settings, host).isEmpty()) { "This connection still has media folders. Replace its address first." }
        return settings.copy(nasConnections = settings.nasConnections.filterNot { key(it.host) == key(host) })
    }

    /** Persist legacy connections before a folder is edited or detached, so they remain manageable. */
    fun withRegistered(settings: AppSettings): AppSettings = settings.copy(nasConnections = configured(settings))
}
