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
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.fmt.internal.BalancerBean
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

    /** Readable outbound name for the detail sheet: the node / profile name, 直连, 拦截, DNS. */
    fun nameOf(outbound: Outbound): String = when (outbound.kind) {
        Kind.PROXY -> outbound.node?.displayName() ?: outbound.label.substringAfter(" · ")
        else -> outbound.label
    }

    /** Outbound type: the protocol of the node (VLESS, Hysteria 2, 链式代理 name …) or 直连 / 拦截 / DNS. */
    fun typeOf(outbound: Outbound): String = when (outbound.kind) {
        Kind.PROXY -> outbound.node?.let {
            if (it.type == ProxyEntity.TYPE_CHAIN) app.getString(R.string.connection_chain_proxy) else it.displayType()
        } ?: app.getString(R.string.connection_proxy)
        Kind.UNKNOWN -> ""
        else -> outbound.label
    }

    /**
     * The 链 row, as far as the app can tell from the outbound tag (the core reports no matched
     * rule or balancer): the hops of a chain profile, or the node followed by the balancers in use
     * (the started profile and balancers used by enabled rules) that contain it.
     * Hits the database: call off the main thread.
     */
    fun chainOf(outbound: Outbound): String {
        val node = outbound.node ?: return nameOf(outbound)
        if (node.type == ProxyEntity.TYPE_CHAIN) {
            val hops = try {
                SagerDatabase.proxyDao.getEntities(node.chainBean!!.proxies)
                    .associateBy { it.id }
                    .let { byId -> node.chainBean!!.proxies.mapNotNull { byId[it]?.displayName() } }
            } catch (_: Exception) {
                emptyList()
            }
            return (listOf(node.displayName()) + hops).joinToString(" → ")
        }
        val balancers = try {
            balancersInUse().filter { (_, members) -> node.id in members }.map { it.first.displayName() }
        } catch (_: Exception) {
            emptyList()
        }
        return (listOf(node.displayName()) + balancers.distinct().let {
            if (it.isEmpty()) emptyList() else listOf(it.joinToString(" / "))
        }).joinToString(" → ")
    }

    private var balancers: List<Pair<ProxyEntity, Set<Long>>>? = null

    private fun balancersInUse(): List<Pair<ProxyEntity, Set<Long>>> = balancers ?: run {
        val ids = LinkedHashSet<Long>()
        (DataStore.startedProfile.takeIf { it > 0L } ?: DataStore.selectedProxy).takeIf { it > 0L }?.let { ids.add(it) }
        SagerDatabase.rulesDao.enabledRules().forEach { if (it.outbound > 0L) ids.add(it.outbound) }
        SagerDatabase.proxyDao.getEntities(ids.toList())
            .filter { it.type == ProxyEntity.TYPE_BALANCER && it.balancerBean != null }
            .map { it to membersOf(it.balancerBean!!) }
    }.also { balancers = it }

    // same member selection as ConfigBuilder's balancer
    private fun membersOf(bean: BalancerBean): Set<Long> {
        if (bean.type == BalancerBean.TYPE_LIST) return bean.proxies.toSet()
        val exclude = bean.nameFilter.takeIf { it.isNotEmpty() }?.let { runCatching { Regex(it) }.getOrNull() }
        val include = bean.nameFilter1.takeIf { it.isNotEmpty() }?.let { runCatching { Regex(it) }.getOrNull() }
        return SagerDatabase.proxyDao.getByGroup(bean.groupId).filter {
            val name = it.requireBean().name ?: ""
            (exclude == null || !exclude.containsMatchIn(name)) && (include == null || include.containsMatchIn(name))
        }.map { it.id }.toSet()
    }

    private fun proxy(node: ProxyEntity?, tag: String): Outbound {
        val name = node?.displayName() ?: tag
        return Outbound(Kind.PROXY, node, app.getString(R.string.connection_proxy) + " · " + name)
    }

    /**
     * Per-app split counts, e.g. "代理 5（🇯🇵日本•移联02）· 直连 2": connections per outbound kind,
     * with the most used proxy nodes (at most two) in brackets.
     */
    fun summarize(connections: List<ConnectionInfo>): String {
        val kindCounts = HashMap<Kind, Int>()
        val kindLabels = HashMap<Kind, String>()
        val nodeCounts = LinkedHashMap<String, Int>()
        for (connection in connections) {
            if (connection.inbound == "dns-in") continue
            val outbound = resolve(connection.outbound)
            kindCounts[outbound.kind] = (kindCounts[outbound.kind] ?: 0) + 1
            if (outbound.kind == Kind.PROXY) {
                val name = outbound.node?.displayName() ?: outbound.label.substringAfter(" · ")
                nodeCounts[name] = (nodeCounts[name] ?: 0) + 1
            } else if (outbound.kind !in kindLabels) {
                kindLabels[outbound.kind] = outbound.label
            }
        }
        val parts = ArrayList<String>()
        kindCounts[Kind.PROXY]?.let { count ->
            val nodes = nodeCounts.entries.sortedByDescending { it.value }.map { it.key }
            val names = nodes.take(2).joinToString(" / ") + if (nodes.size > 2) " / …" else ""
            parts.add(
                if (names.isNotEmpty()) app.getString(R.string.connection_summary_proxy, count, names)
                else app.getString(R.string.connection_summary_count, app.getString(R.string.connection_proxy), count)
            )
        }
        for (kind in listOf(Kind.DIRECT, Kind.BLOCK, Kind.UNKNOWN, Kind.DNS)) {
            val count = kindCounts[kind] ?: continue
            parts.add(app.getString(R.string.connection_summary_count, kindLabels[kind] ?: "", count))
        }
        return parts.joinToString(" · ")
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
