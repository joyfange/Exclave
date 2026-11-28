/******************************************************************************
 *                                                                            *
 * This program is free software: you can redistribute it and/or modify       *
 * it under the terms of the GNU General Public License as published by       *
 * the Free Software Foundation, either version 3 of the License, or          *
 *  (at your option) any later version.                                       *
 *                                                                            *
 * This program is distributed in the hope that it will be useful,            *
 * but WITHOUT ANY WARRANTY; without even the implied warranty of             *
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the              *
 * GNU General Public License for more details.                               *
 *                                                                            *
 * You should have received a copy of the GNU General Public License          *
 * along with this program. If not, see <http://www.gnu.org/licenses/>.       *
 *                                                                            *
 ******************************************************************************/

package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.aidl.ConnectionInfo
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.fmt.TAG_AGENT
import io.nekohasekai.sagernet.fmt.TAG_BLOCK
import io.nekohasekai.sagernet.fmt.TAG_BYPASS
import io.nekohasekai.sagernet.fmt.TAG_DIRECT
import io.nekohasekai.sagernet.fmt.TAG_DNS_OUT
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.utils.PackageCache

/**
 * Turns the outbound tag recorded by the core into something readable:
 * "代理 · <node name>", "直连", "阻断" ...
 * Must be used off the main thread (profile lookups hit the database).
 */
class OutboundNameResolver {

    enum class Kind { PROXY, DIRECT, BLOCK, DNS, UNKNOWN }

    class Outbound(val kind: Kind, val node: ProxyEntity?, val label: String)

    private val cache = HashMap<String, Outbound>()

    private val profileTag = Regex("^$TAG_AGENT-(?:global-)?(\\d+)$")

    fun resolve(tag: String): Outbound = cache.getOrPut(tag) {
        when {
            tag.isEmpty() -> Outbound(Kind.UNKNOWN, null, app.getString(R.string.connection_routing))
            tag == TAG_DIRECT || tag == TAG_BYPASS -> Outbound(Kind.DIRECT, null, app.getString(R.string.connection_direct))
            tag == TAG_BLOCK -> Outbound(Kind.BLOCK, null, app.getString(R.string.connection_block))
            tag == TAG_DNS_OUT -> Outbound(Kind.DNS, null, "DNS")
            tag == TAG_AGENT -> proxy(ProfileManager.getProfile(DataStore.startedProfile.takeIf { it > 0L } ?: DataStore.selectedProxy), tag)
            else -> profileTag.find(tag)?.let { proxy(ProfileManager.getProfile(it.groupValues[1].toLong()), tag) }
                ?: if (tag.startsWith(TAG_AGENT)) proxy(null, tag) else Outbound(Kind.UNKNOWN, null, tag)
        }
    }

    private fun proxy(node: ProxyEntity?, tag: String): Outbound {
        val name = node?.displayName() ?: tag
        return Outbound(Kind.PROXY, node, app.getString(R.string.connection_proxy) + " · " + name)
    }

    /** e.g. "代理 · 🇯🇵日本•移联02 / 直连", most used first. */
    fun summarize(connections: List<ConnectionInfo>): String {
        val counts = LinkedHashMap<String, Int>()
        for (connection in connections) {
            if (connection.inbound == "dns-in") continue
            val label = resolve(connection.outbound).label
            counts[label] = (counts[label] ?: 0) + 1
        }
        val labels = counts.entries.sortedByDescending { it.value }.map { it.key }
        return if (labels.size > 3) {
            labels.take(3).joinToString(" / ") + " / …"
        } else {
            labels.joinToString(" / ")
        }
    }
}

object ConnectionUtils {

    private val ipv4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

    fun isIP(host: String) = host.contains(':') || ipv4.matches(host)

    // second-level public suffixes that are common for the user's traffic
    private val multiPartSuffixes = setOf(
        "com.cn", "net.cn", "org.cn", "gov.cn", "edu.cn", "ac.cn",
        "com.hk", "net.hk", "org.hk", "com.tw", "net.tw", "org.tw", "com.mo",
        "co.jp", "ne.jp", "or.jp", "ac.jp", "co.kr", "or.kr",
        "co.uk", "org.uk", "ac.uk", "com.au", "net.au", "com.sg", "com.my",
        "co.id", "co.in", "co.th", "com.br", "com.tr", "com.vn", "co.nz",
    )

    /** Registrable domain guess: android.googleapis.com -> googleapis.com */
    fun baseDomain(host: String): String {
        val labels = host.trimEnd('.').split('.')
        if (labels.size <= 2) return host
        val lastTwo = labels.takeLast(2).joinToString(".")
        return if (lastTwo in multiPartSuffixes) labels.takeLast(3).joinToString(".") else lastTwo
    }

    fun packageNameOf(uid: Int): String? {
        return when (uid) {
            1000 -> "android"
            else -> PackageCache.uidMap[uid]?.iterator()?.next()
        }
    }

    fun labelOf(uid: Int): String {
        return packageNameOf(uid)?.let { PackageCache.loadLabel(it) } ?: "UID $uid"
    }
}
