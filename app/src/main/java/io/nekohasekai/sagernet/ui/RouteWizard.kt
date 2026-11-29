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

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.TextViewCompat
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.radiobutton.MaterialRadioButton
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.aidl.ConnectionInfo
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.RuleEntity
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.utils.PackageCache

/**
 * "Create a rule" from the Traffic page: offers the domains / IPs the app actually
 * connected to as a checklist, plus the app itself, and an outbound.
 */
class RouteWizard(
    private val context: Context,
    private val uid: Int,
    private val packageName: String?,
    /** launches ProfileSelectActivity; the host passes the result to [onProfilePicked] */
    private val pickProfile: () -> Unit,
    /** called on the main thread after saving: rules created, entries skipped because identical ones exist */
    private val onCreated: (Int, Int) -> Unit,
    /** opens the route editor with the given intent */
    private val openEditor: (Intent) -> Unit,
    /** a host (domain or IP) to pre-check, e.g. from a long-pressed connection; the app is then left unchecked */
    private val presetHost: String? = null,
) {

    private class Candidate(val type: Int, val value: String, val label: String, var checked: Boolean)

    companion object {
        private const val TYPE_APP = 0
        private const val TYPE_DOMAIN = 1
        private const val TYPE_IP = 2

        private const val KEY_UID = "uid"
        private const val KEY_PACKAGE = "package"
        private const val KEY_APP_LABEL = "appLabel"
        private const val KEY_TYPES = "types"
        private const val KEY_VALUES = "values"
        private const val KEY_LABELS = "labels"
        private const val KEY_CHECKED = "checked"
        private const val KEY_NO_DATA = "noData"
        private const val KEY_OUTBOUND_INDEX = "outboundIndex"
        private const val KEY_OUTBOUND = "outbound"
        private const val KEY_OTHER_NAME = "otherName"
        private const val KEY_PICKING = "picking"
        private const val KEY_TOP = "top"

        /** Snackbar text after saving. */
        fun resultMessage(context: Context, created: Int, skipped: Int): String = when {
            created == 0 -> context.getString(R.string.route_wizard_all_exist)
            skipped > 0 -> context.getString(R.string.route_wizard_created_skipped, created, skipped)
            else -> context.getString(R.string.route_wizard_created, created)
        }

        /** Re-creates a wizard saved by [saveState], e.g. after a rotation; call [restore] on it. */
        fun fromState(
            context: Context, state: Bundle,
            pickProfile: () -> Unit, onCreated: (Int, Int) -> Unit, openEditor: (Intent) -> Unit,
        ) = RouteWizard(
            context, state.getInt(KEY_UID), state.getString(KEY_PACKAGE), pickProfile, onCreated, openEditor
        )
    }

    private var dialog: AlertDialog? = null
    private var appLabel = ""
    private var candidates: List<Candidate> = emptyList()
    private var noData = false
    private var outbound = 0L
    private var otherName: String? = null
    private var picking = false
    private var insertTop = true
    private var outboundButtons: List<MaterialRadioButton> = emptyList()

    fun start(service: ISagerNetService?) {
        runOnDefaultDispatcher {
            val connections = try {
                service?.getConnections(uid, true, true)?.data ?: emptyList()
            } catch (e: Exception) {
                Logs.w(e)
                emptyList()
            }
            PackageCache.awaitLoadSync()
            val appLabel = packageName?.let { PackageCache.loadLabel(it) } ?: "UID $uid"
            val candidates = buildCandidates(connections, appLabel)
            onMainDispatcher {
                // the page may have been left while the connections were collected
                val activity = context as? Activity
                if (activity != null && (activity.isFinishing || activity.isDestroyed)) return@onMainDispatcher
                this@RouteWizard.appLabel = appLabel
                this@RouteWizard.candidates = candidates
                noData = connections.isEmpty()
                show(0)
            }
        }
    }

    /** The open dialog's state (checked items, outbound, pending node pick), or null when it is not shown. */
    fun saveState(): Bundle? {
        if (dialog?.isShowing != true) return null
        return Bundle().apply {
            putInt(KEY_UID, uid)
            putString(KEY_PACKAGE, packageName)
            putString(KEY_APP_LABEL, appLabel)
            putIntArray(KEY_TYPES, candidates.map { it.type }.toIntArray())
            putStringArray(KEY_VALUES, candidates.map { it.value }.toTypedArray())
            putStringArray(KEY_LABELS, candidates.map { it.label }.toTypedArray())
            putBooleanArray(KEY_CHECKED, candidates.map { it.checked }.toBooleanArray())
            putBoolean(KEY_NO_DATA, noData)
            putInt(KEY_OUTBOUND_INDEX, outboundButtons.indexOfFirst { it.isChecked }.coerceAtLeast(0))
            putLong(KEY_OUTBOUND, outbound)
            putString(KEY_OTHER_NAME, otherName)
            putBoolean(KEY_PICKING, picking)
            putBoolean(KEY_TOP, insertTop)
        }
    }

    /** Shows the dialog again from [saveState], without querying the connections again. */
    fun restore(state: Bundle) {
        appLabel = state.getString(KEY_APP_LABEL) ?: "UID $uid"
        val types = state.getIntArray(KEY_TYPES) ?: IntArray(0)
        val values = state.getStringArray(KEY_VALUES) ?: emptyArray()
        val labels = state.getStringArray(KEY_LABELS) ?: emptyArray()
        val checked = state.getBooleanArray(KEY_CHECKED) ?: BooleanArray(0)
        val count = minOf(types.size, values.size, labels.size, checked.size)
        candidates = List(count) { Candidate(types[it], values[it], labels[it], checked[it]) }
        noData = state.getBoolean(KEY_NO_DATA)
        outbound = state.getLong(KEY_OUTBOUND)
        otherName = state.getString(KEY_OTHER_NAME)
        picking = state.getBoolean(KEY_PICKING)
        insertTop = state.getBoolean(KEY_TOP, true)
        show(state.getInt(KEY_OUTBOUND_INDEX))
    }

    /** Result of [pickProfile]; 0 when the pick was cancelled. */
    fun onProfilePicked(profileId: Long) {
        picking = false
        if (profileId <= 0L) return
        runOnDefaultDispatcher {
            val profile = ProfileManager.getProfile(profileId)
            onMainDispatcher {
                if (dialog?.isShowing != true) return@onMainDispatcher
                if (profile != null) {
                    outbound = profile.id
                    otherName = profile.displayName()
                    updateOtherLabel()
                } else {
                    outboundButtons.getOrNull(0)?.isChecked = true
                }
            }
        }
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }

    private fun launchPick() {
        picking = true
        pickProfile()
    }

    private fun updateOtherLabel() {
        val button = outboundButtons.getOrNull(3) ?: return
        val base = context.getString(R.string.route_wizard_other)
        button.text = otherName?.let { base.removeSuffix("…") + "：" + it } ?: base
    }

    private fun buildCandidates(connections: List<ConnectionInfo>, appLabel: String): List<Candidate> {
        val result = ArrayList<Candidate>()
        result.add(
            Candidate(
                TYPE_APP, packageName ?: uid.toString(),
                context.getString(R.string.route_wizard_app, if (packageName != null) "$appLabel ($packageName)" else appLabel),
                presetHost.isNullOrEmpty()
            )
        )
        val domainCount = LinkedHashMap<String, Int>()
        val ipCount = LinkedHashMap<String, Int>()
        for (connection in connections) {
            if (connection.inbound == "dns-in") continue
            val host = connection.host.lowercase()
            if (host.isEmpty()) continue
            if (ConnectionUtils.isIP(host)) {
                ipCount[host] = (ipCount[host] ?: 0) + 1
            } else {
                domainCount[host] = (domainCount[host] ?: 0) + 1
            }
        }
        // group full domains under their registrable domain, most used first
        val groups = domainCount.entries.groupBy { ConnectionUtils.baseDomain(it.key) }
            .entries.sortedByDescending { group -> group.value.sumOf { it.value } }
        for ((base, members) in groups) {
            result.add(
                Candidate(
                    TYPE_DOMAIN, "domain:$base",
                    context.getString(R.string.route_wizard_suffix, base, members.sumOf { it.value }),
                    false
                )
            )
            for ((domain, count) in members.sortedByDescending { it.value }) {
                if (domain == base) continue
                result.add(
                    Candidate(
                        TYPE_DOMAIN, "full:$domain",
                        context.getString(R.string.route_wizard_domain, domain, count),
                        false
                    )
                )
            }
        }
        for ((ip, count) in ipCount.entries.sortedByDescending { it.value }) {
            result.add(Candidate(TYPE_IP, ip, context.getString(R.string.route_wizard_ip, ip, count), false))
        }
        val capped = if (result.size > 101) ArrayList(result.subList(0, 101)) else result
        val preset = presetHost?.trim()?.lowercase()?.removePrefix("[")?.removeSuffix("]")
        if (!preset.isNullOrEmpty()) {
            val isIp = ConnectionUtils.isIP(preset)
            val value = when {
                isIp -> preset
                ConnectionUtils.baseDomain(preset) == preset -> "domain:$preset"
                else -> "full:$preset"
            }
            val existing = capped.firstOrNull { it.value == value }
            if (existing != null) {
                existing.checked = true
            } else {
                val label = when {
                    isIp -> context.getString(R.string.route_wizard_ip, preset, 1)
                    value.startsWith("domain:") -> context.getString(R.string.route_wizard_suffix, preset, 1)
                    else -> context.getString(R.string.route_wizard_domain, preset, 1)
                }
                capped.add(1, Candidate(if (isIp) TYPE_IP else TYPE_DOMAIN, value, label, true))
            }
        }
        return capped
    }

    private fun show(outboundIndex: Int) {
        val appLabel = appLabel
        val candidates = candidates
        val padding = dp2px(20)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, dp2px(8), padding, 0)
        }
        fun header(textId: Int) = TextView(context).apply {
            setText(textId)
            TextViewCompat.setTextAppearance(this, androidx.appcompat.R.style.TextAppearance_AppCompat_Body2)
            setPadding(0, dp2px(12), 0, dp2px(4))
        }
        root.addView(header(R.string.route_wizard_conditions))
        for (candidate in candidates) {
            root.addView(MaterialCheckBox(context).apply {
                text = candidate.label
                isChecked = candidate.checked
                setOnCheckedChangeListener { _, checked -> candidate.checked = checked }
            })
        }
        if (noData) {
            root.addView(TextView(context).apply {
                setText(R.string.route_wizard_no_data)
                TextViewCompat.setTextAppearance(this, androidx.appcompat.R.style.TextAppearance_AppCompat_Caption)
            })
        }
        root.addView(header(R.string.route_wizard_outbound))
        val outboundLabels = listOf(
            context.getString(R.string.connection_proxy),
            context.getString(R.string.connection_direct),
            context.getString(R.string.connection_block),
            context.getString(R.string.route_wizard_other),
        )
        val outboundValues = listOf(0L, -1L, -2L)
        val group = RadioGroup(context)
        val checkedIndex = outboundIndex.coerceIn(0, outboundLabels.size - 1)
        val buttons = outboundLabels.mapIndexed { index, label ->
            MaterialRadioButton(context).apply {
                id = android.view.View.generateViewId()
                text = label
                group.addView(this)
                if (index == checkedIndex) isChecked = true
            }
        }
        outboundButtons = buttons
        if (checkedIndex in 0..2) {
            outbound = outboundValues[checkedIndex]
            otherName = null
        } else {
            updateOtherLabel()
        }
        val otherButton = buttons[3]
        // set after the initial (restored) check, so restoring does not launch the picker again
        group.setOnCheckedChangeListener { _, checkedId ->
            val index = buttons.indexOfFirst { it.id == checkedId }
            if (index in 0..2) {
                outbound = outboundValues[index]
                otherName = null
                updateOtherLabel()
            } else if (index == 3) {
                outbound = 0L
                launchPick()
            }
        }
        otherButton.setOnClickListener {
            // re-pick when tapped again while already selected
            if (otherButton.isChecked && outbound > 0L) launchPick()
        }
        root.addView(group)
        root.addView(MaterialCheckBox(context).apply {
            setText(R.string.route_wizard_top)
            isChecked = insertTop
            setOnCheckedChangeListener { _, checked -> insertTop = checked }
        })
        root.addView(TextView(context).apply {
            setText(R.string.route_wizard_note)
            TextViewCompat.setTextAppearance(this, androidx.appcompat.R.style.TextAppearance_AppCompat_Caption)
            setPadding(0, dp2px(12), 0, dp2px(8))
        })

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.route_wizard_title, appLabel))
            .setView(ScrollView(context).apply { addView(root) })
            .setPositiveButton(R.string.route_wizard_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.route_wizard_open_editor, null)
            .show()
        this.dialog = dialog

        fun selected(type: Int) = candidates.filter { it.type == type && it.checked }.map { it.value }
        fun otherPending() = buttons[3].isChecked && outbound <= 0L

        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val app = selected(TYPE_APP).isNotEmpty()
            val domains = selected(TYPE_DOMAIN)
            val ips = selected(TYPE_IP)
            if (!app && domains.isEmpty() && ips.isEmpty()) {
                Toast.makeText(context, R.string.route_wizard_nothing, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (otherPending()) {
                launchPick()
                return@setOnClickListener
            }
            dismiss()
            save(appLabel, app, domains, ips, outbound, insertTop, false)
        }
        dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
            if (otherPending()) {
                launchPick()
                return@setOnClickListener
            }
            dismiss()
            val app = selected(TYPE_APP).isNotEmpty()
            openEditor(Intent(context, RouteSettingsActivity::class.java).apply {
                if (app && packageName != null) {
                    putExtra(RouteSettingsActivity.EXTRA_PACKAGE_NAME, packageName)
                } else if (app) {
                    putExtra(RouteSettingsActivity.EXTRA_CUSTOM_PACKAGE_NAME_OR_UID, uid.toString())
                }
                putExtra(RouteSettingsActivity.EXTRA_DOMAINS, selected(TYPE_DOMAIN).joinToString("\n"))
                putExtra(RouteSettingsActivity.EXTRA_IPS, selected(TYPE_IP).joinToString("\n"))
                putExtra(RouteSettingsActivity.EXTRA_OUTBOUND, outbound)
            })
        }
    }

    private fun save(
        appLabel: String, app: Boolean, domains: List<String>, ips: List<String>, outbound: Long,
        top: Boolean, shadowConfirmed: Boolean,
    ) {
        runOnDefaultDispatcher {
            val appPackages = if (app && packageName != null) setOf(packageName) else emptySet()
            val appCustom = if (app && packageName == null) setOf(uid.toString()) else emptySet()
            val existing = try {
                SagerDatabase.rulesDao.enabledRules()
            } catch (e: Exception) {
                Logs.w(e)
                emptyList()
            }

            // identical entries: an enabled rule for the same app(s) and outbound without other conditions
            // already lists them, so adding them again would change nothing
            val same = existing.filter {
                it.outbound == outbound && it.packages.toSet() == appPackages &&
                        it.customPackageNames.toSet() == appCustom && RouteShadow.isPlain(it)
            }
            val knownDomains = same.filter { it.ip.isBlank() }.flatMapTo(HashSet()) { RouteShadow.lines(it.domains) }
            val knownIps = same.filter { it.domains.isBlank() }.flatMapTo(HashSet()) { RouteShadow.lines(it.ip) }
            val newDomains = domains.filter { it !in knownDomains }
            val newIps = ips.filter { it !in knownIps }
            var skipped = (domains.size - newDomains.size) + (ips.size - newIps.size)
            val appOnly = domains.isEmpty() && ips.isEmpty()
            if (appOnly && same.any { it.domains.isBlank() && it.ip.isBlank() && it.ruleSets.isBlank() }) {
                skipped = 1
            }

            fun RuleEntity.applyApp() {
                if (!app) return
                if (packageName != null) {
                    packages = listOf(packageName)
                } else {
                    customPackageNames = listOf(uid.toString())
                }
            }
            val rules = ArrayList<RuleEntity>()
            if (newDomains.isNotEmpty()) {
                rules.add(RuleEntity(
                    name = context.getString(R.string.route_bypass_domain, appLabel),
                    domains = newDomains.joinToString("\n"),
                    outbound = outbound,
                    enabled = true,
                ).apply { applyApp() })
            }
            if (newIps.isNotEmpty()) {
                rules.add(RuleEntity(
                    name = context.getString(R.string.route_bypass_ip, appLabel),
                    ip = newIps.joinToString("\n"),
                    outbound = outbound,
                    enabled = true,
                ).apply { applyApp() })
            }
            if (appOnly && skipped == 0) {
                rules.add(RuleEntity(
                    name = context.getString(R.string.route_for, appLabel),
                    outbound = outbound,
                    enabled = true,
                ).apply { applyApp() })
            }
            if (rules.isEmpty()) {
                onMainDispatcher { onCreated(0, skipped) }
                return@runOnDefaultDispatcher
            }

            if (!top && !shadowConfirmed) {
                // appended at the end: warn when an earlier enabled rule with another outbound already
                // catches everything the new rule would match
                val shadowing = existing.filter { rule ->
                    rule.outbound != outbound && rules.any { RouteShadow.covers(rule, it) }
                }.map { it.displayName() }.distinct()
                if (shadowing.isNotEmpty()) {
                    onMainDispatcher {
                        val activity = context as? Activity
                        if (activity != null && (activity.isFinishing || activity.isDestroyed)) return@onMainDispatcher
                        val names = shadowing.take(3).joinToString("、") + if (shadowing.size > 3) "…" else ""
                        MaterialAlertDialogBuilder(context)
                            .setTitle(R.string.route_wizard_shadow_title)
                            .setMessage(context.getString(R.string.route_wizard_shadow_message, names))
                            .setPositiveButton(R.string.route_wizard_top_short) { _, _ ->
                                save(appLabel, app, domains, ips, outbound, true, true)
                            }
                            .setNeutralButton(R.string.route_wizard_save_anyway) { _, _ ->
                                save(appLabel, app, domains, ips, outbound, false, true)
                            }
                            .setNegativeButton(android.R.string.cancel, null)
                            .show()
                    }
                    return@runOnDefaultDispatcher
                }
            }

            // inserted at the top in reverse, so the domain rule still comes before the IP rule
            for (rule in if (top) rules.asReversed() else rules) {
                ProfileManager.createRule(rule, top = top)
            }
            onMainDispatcher {
                onCreated(rules.size, skipped)
            }
        }
    }
}
