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

import io.nekohasekai.sagernet.database.RuleEntity
import java.math.BigInteger
import java.net.InetAddress

/**
 * Conservative check whether an earlier rule already catches everything a new 创建路由 rule matches.
 * Only clear cases count (full:/domain:/keyword:/plain domain entries, exact IPs and CIDRs, app-only rules);
 * geosite:, geoip:, regexp: and rule sets are not evaluated, so a warning is never shown by mistake.
 */
object RouteShadow {

    private val ipv4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

    fun lines(text: String) = text.lines().map { it.trim() }.filter { it.isNotEmpty() }

    /** no condition besides apps, domains, IPs and rule sets */
    fun isPlain(rule: RuleEntity) = rule.port.isBlank() && rule.sourcePort.isBlank() && rule.network.isBlank() &&
            rule.source.isBlank() && rule.protocol.isBlank() && rule.attrs.isBlank() && rule.ssid.isBlank() &&
            rule.networkType.isEmpty()

    /** @return true when [earlier] matches every connection [new] matches */
    fun covers(earlier: RuleEntity, new: RuleEntity): Boolean {
        if (!isPlain(earlier)) return false
        // app condition: the earlier rule must apply to all apps, or to every app of the new rule
        val earlierApps = earlier.packages.toSet() + earlier.customPackageNames.toSet()
        val newApps = new.packages.toSet() + new.customPackageNames.toSet()
        if (earlierApps.isNotEmpty() && (newApps.isEmpty() || !earlierApps.containsAll(newApps))) return false
        val earlierDomains = lines(earlier.domains)
        val earlierIps = lines(earlier.ip)
        if (earlierDomains.isEmpty() && earlierIps.isEmpty()) {
            // app-only rule (a rule set would narrow it, which is not evaluated)
            return earlier.ruleSets.isBlank()
        }
        // v2ray ANDs the domain and IP lists of one rule, so only one-sided rules can be judged
        val newDomains = lines(new.domains)
        val newIps = lines(new.ip)
        if (newDomains.isNotEmpty() && newIps.isEmpty()) {
            if (earlierIps.isNotEmpty()) return false
            return newDomains.all { domain -> earlierDomains.any { domainCovers(it, domain) } }
        }
        if (newIps.isNotEmpty() && newDomains.isEmpty()) {
            if (earlierDomains.isNotEmpty()) return false
            return newIps.all { ip -> earlierIps.any { ipCovers(it, ip) } }
        }
        return false
    }

    /** [entry] of an earlier rule against a wizard value ("full:x" or "domain:x") */
    private fun domainCovers(entry: String, value: String): Boolean {
        val exact = value.startsWith("full:")
        val host = value.substringAfter(':').lowercase()
        val e = entry.lowercase()
        return when {
            e.startsWith("full:") -> exact && e.removePrefix("full:") == host
            e.startsWith("domain:") -> {
                val suffix = e.removePrefix("domain:")
                host == suffix || host.endsWith(".$suffix")
            }
            e.startsWith("keyword:") -> host.contains(e.removePrefix("keyword:"))
            // geosite:, regexp:, ext: ... are not evaluated
            e.contains(':') -> false
            // a plain entry is a substring match in v2ray
            else -> e.isNotEmpty() && host.contains(e)
        }
    }

    private fun parseLiteral(text: String): InetAddress? {
        val t = text.removePrefix("[").removeSuffix("]")
        // literals only, never a DNS lookup
        val isV4 = ipv4.matches(t) && t.split('.').all { (it.toIntOrNull() ?: 256) <= 255 }
        val isV6 = t.count { it == ':' } >= 2 && t.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
        if (!isV4 && !isV6) return null
        return try {
            InetAddress.getByName(t)
        } catch (_: Exception) {
            null
        }
    }

    private fun ipCovers(entry: String, value: String): Boolean {
        val address = parseLiteral(value) ?: return false
        if (entry.contains("geoip:", ignoreCase = true) || entry.contains("ext:", ignoreCase = true)) return false
        val network = parseLiteral(entry.substringBefore('/')) ?: return false
        val networkBytes = network.address
        val addressBytes = address.address
        if (networkBytes.size != addressBytes.size) return false
        val bits = networkBytes.size * 8
        val prefix = if (entry.contains('/')) entry.substringAfter('/').toIntOrNull() ?: return false else bits
        if (prefix !in 0..bits) return false
        if (prefix == 0) return true
        val shift = bits - prefix
        return BigInteger(1, networkBytes).shiftRight(shift) == BigInteger(1, addressBytes).shiftRight(shift)
    }
}
