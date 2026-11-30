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

package io.nekohasekai.sagernet.fmt

import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.USER_AGENT
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import kotlinx.coroutines.delay
import libexclavecore.Libexclavecore
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.math.BigInteger
import java.net.InetAddress
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.InflaterInputStream

/**
 * sing-box rule sets used as route conditions: binary (.srs) or JSON source (.json), remote URLs or
 * local files ("local:<name>", copied into files/rule_sets/local/ from the route editor).
 *
 * The core is v2ray based and has no rule-set support, so the files are downloaded,
 * cached and converted into v2ray domain / ip lists when the config is built:
 * domain -> full:, domain_suffix -> domain:, ".suffix" -> regexp:, domain_keyword -> keyword:,
 * domain_regex -> regexp:, ip_cidr -> CIDR. Rules of the set that carry any other
 * condition (port, network, package, source ip, invert, logical ...) are skipped,
 * because they cannot be flattened without matching more than intended.
 */
object RuleSetManager {

    const val UPDATE_INTERVAL = 24 * 60 * 60 * 1000L
    private const val DOWNLOAD_TIMEOUT_SECONDS = 20L
    private const val REFRESH_CHECK_INTERVAL = 60 * 60 * 1000L

    /** @param skipped rules of the set that could not be converted (other conditions, invert, logical) */
    class RuleSet(val domains: List<String>, val ips: List<String>, val skipped: Int = 0)

    /** What the route editor shows per rule set; [entries] is -1 when there is no usable copy yet. */
    class Status(val entry: String, val entries: Int, val skipped: Int, val updated: Long, val error: String?)

    const val LOCAL_PREFIX = "local:"

    fun isLocal(entry: String) = entry.startsWith(LOCAL_PREFIX)

    private val executor = Executors.newCachedThreadPool()

    fun parseUrls(text: String): List<String> {
        return text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.distinct()
    }

    private fun cacheDir() = File(app.filesDir, "rule_sets").apply { mkdirs() }

    private fun localDir() = File(cacheDir(), "local").apply { mkdirs() }

    /** the local copy for "local:<name>" entries, else the download cache of the URL */
    fun fileOf(entry: String): File = if (isLocal(entry)) {
        File(localDir(), entry.removePrefix(LOCAL_PREFIX).replace('/', '_').replace('\\', '_'))
    } else {
        cacheFile(entry)
    }

    fun cacheFile(url: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        return File(cacheDir(), digest.joinToString("") { "%02x".format(it) } + ".srs")
    }

    private fun isStale(file: File) = !file.isFile || System.currentTimeMillis() - file.lastModified() > UPDATE_INTERVAL

    /**
     * Used while building the config: refreshes a missing or stale file (bounded wait), then parses the cache.
     * @param wait false when the caller must not block (导出配置 builds the config on the main thread): a
     *   missing set is then only downloaded in the background and left out of this config
     */
    fun load(url: String, wait: Boolean = true): RuleSet? {
        if (isLocal(url)) {
            val local = fileOf(url)
            if (!local.isFile) return null
            return try {
                parseFile(local)
            } catch (e: Exception) {
                Logs.w("rule set $url: parse failed", e)
                null
            }
        }
        val file = cacheFile(url)
        if (isStale(file) && (file.isFile || !wait)) {
            // a cached copy exists: start with it and refresh in the background, so that (re)connecting
            // never waits for the download (up to 20 s per set when the network is slow or not up yet);
            // the new copy is used from the next connect
            executor.execute {
                try {
                    download(url, file, false)
                } catch (e: Exception) {
                    Logs.w("rule set $url: refresh failed, keeping the cached copy", e)
                }
            }
        } else if (isStale(file)) {
            try {
                executor.submit(Callable { download(url, file, false) }).get(DOWNLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (e: Exception) {
                Logs.w("rule set $url: download failed, using cache if any", e)
            }
        }
        if (!file.isFile) return null
        return try {
            parseFile(file)
        } catch (e: Exception) {
            Logs.w("rule set $url: parse failed", e)
            null
        }
    }

    private val statusCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Status>>()

    /** Entry / skipped counts and update time of the current copy. Parses the file: call off the main thread. */
    fun status(entry: String): Status {
        val file = fileOf(entry)
        if (!file.isFile) return Status(entry, -1, 0, 0L, null)
        val stamp = "${file.lastModified()}/${file.length()}"
        statusCache[entry]?.let { (cachedStamp, status) -> if (cachedStamp == stamp) return status }
        val status = try {
            val set = parseFile(file)
            Status(entry, set.domains.size + set.ips.size, set.skipped, file.lastModified(), null)
        } catch (e: Exception) {
            Status(entry, -1, 0, file.lastModified(), e.message ?: e.javaClass.simpleName)
        }
        statusCache[entry] = stamp to status
        return status
    }

    /**
     * 立即更新: downloads a remote set now, regardless of its age (through the proxy while it runs).
     * @return true when the content changed; throws when the download or parse failed
     */
    fun updateNow(url: String): Boolean {
        if (isLocal(url)) return false
        return download(url, cacheFile(url), SagerNet.started && DataStore.startedProfile > 0)
    }

    /**
     * Copies a picked file into files/rule_sets/local/ after checking that it parses.
     * @return the entry to put in the rule ("local:<name>")
     */
    fun importLocal(input: InputStream, displayName: String): String {
        val name = displayName.trim().replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(100)
            .let { if (it.isEmpty() || it.all { c -> c == '.' }) "rule-set" else it }
        val dir = localDir()
        val tmp = File.createTempFile("import", ".tmp", dir)
        try {
            tmp.outputStream().use { input.copyTo(it) }
            parseFile(tmp) // throws when it is neither .srs nor JSON source
            val target = File(dir, name)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
            }
            return LOCAL_PREFIX + name
        } finally {
            tmp.delete()
        }
    }

    /** Downloads missing or stale rule sets in the background, e.g. right after a rule was saved. */
    fun prefetch(text: String) {
        val urls = parseUrls(text).filter { !isLocal(it) }
        if (urls.isEmpty()) return
        runOnDefaultDispatcher {
            for (url in urls) {
                val file = cacheFile(url)
                if (!isStale(file)) continue
                try {
                    download(url, file, SagerNet.started && DataStore.startedProfile > 0)
                } catch (e: Exception) {
                    Logs.w("rule set $url: prefetch failed", e)
                }
            }
        }
    }

    /**
     * Runs while the service is connected (the caller cancels it on stop): refreshes the rule sets of the
     * enabled rules once they are older than [UPDATE_INTERVAL]. It only sleeps in between (an hourly
     * file-age check, no alarms or wake locks of its own), so it costs nothing while idle.
     * A changed set is applied on the next connect / config reload instead of forcing a reload,
     * because a reload drops every open connection.
     */
    suspend fun refreshWhileRunning() {
        while (true) {
            // checked once an hour against the wall clock (a coroutine delay does not advance while the
            // device sleeps, so one long delay could overshoot by days); the first check is an hour after
            // connecting because load() already refreshed stale sets then, and a failed download is
            // retried an hour later instead of in a tight loop
            delay(REFRESH_CHECK_INTERVAL)
            val urls = try {
                SagerDatabase.rulesDao.enabledRules().flatMap { parseUrls(it.ruleSets) }.filter { !isLocal(it) }.distinct()
            } catch (e: Exception) {
                Logs.w(e)
                continue
            }
            for (url in urls) {
                val file = cacheFile(url)
                if (!isStale(file)) continue
                try {
                    if (download(url, file, true)) {
                        Logs.i("rule set $url updated, applies on the next connect or config reload")
                    }
                } catch (e: Exception) {
                    Logs.w("rule set $url: periodic refresh failed", e)
                }
            }
        }
    }

    /** @return true when the downloaded content differs from the cached copy */
    private fun download(url: String, file: File, throughProxy: Boolean): Boolean {
        val client = Libexclavecore.newHttpClient().apply {
            if (throughProxy) {
                useUDS(SagerNet.deviceStorage.noBackupFilesDir.toString() + "/ipc.sock")
            }
        }
        try {
            val response = client.newRequest().apply {
                setURL(url)
                setUserAgent(USER_AGENT)
            }.execute()
            val tmp = File.createTempFile("download", ".tmp", cacheDir())
            try {
                response.writeTo(tmp.canonicalPath)
                // validate before replacing the cached copy
                parseFile(tmp)
                val changed = !file.isFile || !sha256(file).contentEquals(sha256(tmp))
                if (!changed) {
                    // same content: only mark it fresh
                    file.setLastModified(System.currentTimeMillis())
                    return false
                }
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                }
                return true
            } finally {
                tmp.delete()
            }
        } finally {
            client.close()
        }
    }

    private fun sha256(file: File): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest()
    }

    // ---- .srs reader, see sing-box common/srs/binary.go ----

    private class Reader(input: InputStream) {
        private val data = DataInputStream(BufferedInputStream(input))

        fun byte(): Int {
            val b = data.read()
            if (b < 0) throw EOFException()
            return b
        }

        fun uvarint(): Long {
            var x = 0L
            var s = 0
            while (true) {
                val b = byte()
                if (b < 0x80) {
                    if (s >= 63 && b > 1) throw IOException("uvarint overflow")
                    return x or (b.toLong() shl s)
                }
                x = x or ((b and 0x7f).toLong() shl s)
                s += 7
                if (s > 63) throw IOException("uvarint overflow")
            }
        }

        fun length(): Int {
            val n = uvarint()
            if (n < 0 || n > Int.MAX_VALUE) throw IOException("invalid length")
            return n.toInt()
        }

        fun bytes(n: Int): ByteArray {
            val b = ByteArray(n)
            data.readFully(b)
            return b
        }

        fun long(): Long = data.readLong()

        fun skip(n: Long) {
            var left = n
            while (left > 0) {
                val skipped = data.skip(left)
                if (skipped <= 0) {
                    byte()
                    left--
                } else {
                    left -= skipped
                }
            }
        }

        fun stringList(): List<String> {
            val n = length()
            return List(n) { String(bytes(length()), Charsets.UTF_8) }
        }
    }

    private class Collector {
        val domains = LinkedHashSet<String>()
        val ips = LinkedHashSet<String>()
        var skipped = 0
    }

    /** Binary .srs or JSON source rule set, told apart by the content. */
    fun parseFile(file: File): RuleSet {
        val first = file.inputStream().use { input ->
            var b: Int
            do {
                b = input.read()
            } while (b == ' '.code || b == '\n'.code || b == '\r'.code || b == '\t'.code || b == 0xEF || b == 0xBB || b == 0xBF)
            b
        }
        return if (first == '{'.code) {
            file.reader(Charsets.UTF_8).use { parseJsonSource(it) }
        } else {
            file.inputStream().use { parse(it) }
        }
    }

    private val supportedJsonKeys = setOf("domain", "domain_suffix", "domain_keyword", "domain_regex", "ip_cidr")

    /**
     * sing-box source format: {"version": n, "rules": [ {...}, ... ]}. Default rules made only of
     * domain, domain_suffix, domain_keyword, domain_regex and ip_cidr are converted like the binary
     * ones; rules with any other field, invert or type "logical" are skipped.
     */
    private fun parseJsonSource(reader: java.io.Reader): RuleSet {
        val root = com.google.gson.JsonParser.parseReader(reader)
        if (!root.isJsonObject) throw IOException("not a sing-box rule-set")
        val rules = root.asJsonObject.get("rules")
        if (rules == null || !rules.isJsonArray) throw IOException("not a sing-box rule-set (no rules)")
        val collector = Collector()
        fun values(element: com.google.gson.JsonElement?): List<String> = when {
            element == null || element.isJsonNull -> emptyList()
            element.isJsonArray -> element.asJsonArray.mapNotNull {
                if (it.isJsonPrimitive) it.asString.trim().takeIf { v -> v.isNotEmpty() } else null
            }
            element.isJsonPrimitive -> listOfNotNull(element.asString.trim().takeIf { it.isNotEmpty() })
            else -> emptyList()
        }
        for (element in rules.asJsonArray) {
            if (!element.isJsonObject) {
                collector.skipped++
                continue
            }
            val rule = element.asJsonObject
            val type = rule.get("type")?.takeIf { it.isJsonPrimitive }?.asString ?: "default"
            val invert = rule.get("invert")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
            val keys = rule.keySet() - setOf("type", "invert")
            if (type != "default" || invert || keys.any { it !in supportedJsonKeys } || keys.isEmpty()) {
                collector.skipped++
                continue
            }
            values(rule.get("domain")).forEach { collector.domains.add("full:$it") }
            values(rule.get("domain_suffix")).forEach {
                if (it.startsWith(".")) {
                    // subdomains only
                    collector.domains.add("regexp:" + escapeRegex(it) + "$")
                } else {
                    collector.domains.add("domain:$it")
                }
            }
            values(rule.get("domain_keyword")).forEach { collector.domains.add("keyword:$it") }
            values(rule.get("domain_regex")).forEach { collector.domains.add("regexp:$it") }
            values(rule.get("ip_cidr")).forEach { collector.ips.add(it) }
        }
        return RuleSet(collector.domains.toList(), collector.ips.toList(), collector.skipped)
    }

    fun parse(input: InputStream): RuleSet {
        val head = ByteArray(4)
        var read = 0
        while (read < 4) {
            val n = input.read(head, read, 4 - read)
            if (n < 0) throw IOException("not a sing-box rule-set file")
            read += n
        }
        if (head[0] != 'S'.code.toByte() || head[1] != 'R'.code.toByte() || head[2] != 'S'.code.toByte()) {
            throw IOException("not a sing-box binary rule-set (.srs) file")
        }
        val reader = Reader(InflaterInputStream(input))
        val collector = Collector()
        val count = reader.uvarint()
        for (i in 0 until count) {
            readRule(reader, collector, 0)
        }
        return RuleSet(collector.domains.toList(), collector.ips.toList(), collector.skipped)
    }

    private class RuleItems {
        val domains = ArrayList<String>()
        val ips = ArrayList<String>()
        var unsupported = false
    }

    private fun readRule(reader: Reader, collector: Collector, depth: Int) {
        if (depth > 100) throw IOException("logical rule nested too deep")
        when (val type = reader.byte()) {
            0 -> {
                val items = RuleItems()
                val invert = readDefaultRule(reader, items)
                if (!invert && !items.unsupported) {
                    collector.domains.addAll(items.domains)
                    collector.ips.addAll(items.ips)
                } else {
                    collector.skipped++
                }
            }
            1 -> {
                // logical rules can not be flattened, read and drop
                reader.byte() // mode
                val n = reader.uvarint()
                val ignored = Collector()
                for (i in 0 until n) readRule(reader, ignored, depth + 1)
                reader.byte() // invert
                collector.skipped++
            }
            else -> throw IOException("unknown rule type $type")
        }
    }

    private fun readDefaultRule(reader: Reader, items: RuleItems): Boolean {
        while (true) {
            when (val itemType = reader.byte()) {
                // query_type, source_port, port: []uint16
                0, 7, 9 -> {
                    reader.skip(reader.uvarint() * 2)
                    items.unsupported = true
                }
                // network, source_port_range, port_range, process_name, process_path, package_name,
                // wifi_ssid, wifi_bssid, process_path_regex, package_name_regex: []string
                1, 8, 10, 11, 12, 13, 14, 15, 17, 23 -> {
                    reader.stringList()
                    items.unsupported = true
                }
                2 -> readDomainMatcher(reader, items.domains)
                3 -> reader.stringList().forEach { items.domains.add("keyword:$it") }
                4 -> reader.stringList().forEach { items.domains.add("regexp:$it") }
                5 -> {
                    readIPSet(reader, ArrayList())
                    items.unsupported = true
                }
                6 -> readIPSet(reader, items.ips)
                // network_type: []uint8
                18 -> {
                    reader.skip(reader.uvarint())
                    items.unsupported = true
                }
                // network_is_expensive, network_is_constrained
                19, 20 -> items.unsupported = true
                0xFF -> return reader.byte() != 0
                else -> throw IOException("unsupported rule item type $itemType")
            }
        }
    }

    private fun readLongs(reader: Reader): LongArray {
        val n = reader.length()
        return LongArray(n) { reader.long() }
    }

    private fun bit(words: LongArray, index: Int): Boolean {
        val word = index ushr 6
        if (word >= words.size) return false
        return (words[word] ushr (index and 63)) and 1L != 0L
    }

    private fun escapeRegex(text: String): String {
        val sb = StringBuilder()
        for (c in text) {
            if ("\\.^$|?*+()[]{}".indexOf(c) >= 0) sb.append('\\')
            sb.append(c)
        }
        return sb.toString()
    }

    /** sing common/domain: a succinct (LOUDS) trie of reversed domains. */
    private fun readDomainMatcher(reader: Reader, out: MutableList<String>) {
        reader.byte() // version
        val leaves = readLongs(reader)
        val labelBitmap = readLongs(reader)
        val labels = reader.bytes(reader.length())

        var ones = 0
        for (word in labelBitmap) ones += java.lang.Long.bitCount(word)
        val nodeCount = labels.size + 1
        val parent = IntArray(nodeCount)
        val label = ByteArray(nodeCount)
        parent[0] = -1
        // every 0 bit is an edge to the next node in BFS order, every 1 bit ends the current node's children
        var node = 0
        var zeros = 0
        var seenOnes = 0
        var index = 0
        while (seenOnes < ones) {
            if (bit(labelBitmap, index)) {
                node++
                seenOnes++
            } else {
                if (zeros >= labels.size) throw IOException("malformed domain set")
                parent[zeros + 1] = node
                label[zeros + 1] = labels[zeros]
                zeros++
            }
            index++
        }

        val exact = LinkedHashSet<String>()
        val prefixes = LinkedHashSet<String>()
        val suffixes = ArrayList<String>()
        val buffer = ByteArray(1024)
        for (id in 1 until nodeCount) {
            if (!bit(leaves, id)) continue
            var length = 0
            var current = id
            while (current > 0 && length < buffer.size) {
                buffer[length++] = label[current]
                current = parent[current]
            }
            // buffer holds the stored (reversed) key from its end to its start, which is the domain itself
            // as bytes, except that multi-byte characters were reversed rune by rune when stored
            val stored = ByteArray(length) { buffer[length - 1 - it] }
            val key = StringBuilder(String(stored, Charsets.UTF_8)).reverse().toString()
            if (key.isEmpty()) continue
            when (key[0]) {
                '\r' -> prefixes.add(key.substring(1))
                '\n' -> suffixes.add(key.substring(1))
                else -> exact.add(key)
            }
        }
        for (prefix in prefixes) {
            if (prefix.startsWith(".")) {
                val root = prefix.substring(1)
                if (exact.remove(root)) {
                    suffixes.add(root)
                } else {
                    // subdomains only
                    out.add("regexp:" + escapeRegex(prefix) + "$")
                }
            } else {
                suffixes.add(prefix)
            }
        }
        suffixes.forEach { out.add("domain:$it") }
        exact.forEach { out.add("full:$it") }
    }

    private fun readIPSet(reader: Reader, out: MutableList<String>) {
        val version = reader.byte()
        if (version != 1) throw IOException("unsupported ip set version $version")
        val count = reader.long()
        for (i in 0 until count) {
            val fromLength = reader.length()
            val from = reader.bytes(fromLength)
            val toLength = reader.length()
            val to = reader.bytes(toLength)
            if (fromLength != toLength || (fromLength != 4 && fromLength != 16)) throw IOException("malformed ip set")
            rangeToCidrs(from, to, out)
        }
    }

    private fun rangeToCidrs(fromBytes: ByteArray, toBytes: ByteArray, out: MutableList<String>) {
        val bits = fromBytes.size * 8
        var start = BigInteger(1, fromBytes)
        val end = BigInteger(1, toBytes)
        while (start <= end) {
            // largest block aligned at start
            var prefix = bits - (if (start.signum() == 0) bits else start.lowestSetBit.coerceAtMost(bits))
            while (prefix < bits) {
                val last = start.add(BigInteger.ONE.shiftLeft(bits - prefix)).subtract(BigInteger.ONE)
                if (last <= end) break
                prefix++
            }
            val address = start.toByteArray().let { raw ->
                val fixed = ByteArray(fromBytes.size)
                val copy = minOf(raw.size, fixed.size)
                System.arraycopy(raw, raw.size - copy, fixed, fixed.size - copy, copy)
                fixed
            }
            out.add(InetAddress.getByAddress(address).hostAddress + "/" + prefix)
            start = start.add(BigInteger.ONE.shiftLeft(bits - prefix))
        }
    }
}
