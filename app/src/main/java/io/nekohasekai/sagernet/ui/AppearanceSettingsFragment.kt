/******************************************************************************
 *                                                                            *
 * Copyright (C) 2021 by nekohasekai <contact-sagernet@sekai.icu>             *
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

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreference
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.FixedLinearLayoutManager
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ui.appearance.Appearance
import io.nekohasekai.sagernet.ui.appearance.AppearanceDialogs
import io.nekohasekai.sagernet.ui.appearance.ColorExtraction
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.widget.ColorPickerPreference
import io.nekohasekai.sagernet.widget.applySegmentedStyle

/**
 * Round 17: Re-NekoBox's 外观自定义 / 动态背景 / 界面缩放 groups as their own pages, opened from the
 * entry rows of the settings (SettingsFragment.openPage). The rows, keys and behavior are the round 16
 * ones: each change is saved to DataStore and applied by recreating the activity (ThemedActivity
 * applies it), and the page is restored after the recreation.
 */
class AppearanceSettingsFragment : PreferenceFragmentCompat() {

    companion object {
        private const val ARG_PAGE = "page"

        fun newInstance(page: String) = AppearanceSettingsFragment().apply {
            arguments = bundleOf(ARG_PAGE to page)
        }

        fun titleRes(page: String) = when (page) {
            Key.UI_PAGE_BACKGROUND -> R.string.ui_animated_background
            Key.UI_PAGE_SCALE -> R.string.ui_scale_group
            else -> R.string.ui_customization
        }
    }

    val page: String get() = arguments?.getString(ARG_PAGE) ?: Key.UI_PAGE_CUSTOMIZATION

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        applySegmentedStyle() // round 14: Re-NekoBox grouped rows

        listView.layoutManager = FixedLinearLayoutManager(listView)
        listView.setPadding(0, 0, 0, dp2px(64))
        ViewCompat.setOnApplyWindowInsetsListener(listView) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars()
                        or WindowInsetsCompat.Type.displayCutout()
            )
            v.updatePadding(
                left = bars.left,
                right = bars.right,
                bottom = bars.bottom + dp2px(108),
            )
            insets
        }
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        Appearance.haptic(view) // round 16: 触感反馈
        return super.onPreferenceTreeClick(preference)
    }

    /** applies an appearance change by recreating the screen (round 17: crossfading, no flash) */
    private fun recreateActivity() {
        val activity = activity ?: return
        if (activity is ThemedActivity) activity.recreateSmoothly() else ActivityCompat.recreate(activity)
    }

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        val context = requireContext()
        Toast.makeText(context, R.string.ui_reading_image, Toast.LENGTH_SHORT).show()
        runOnDefaultDispatcher {
            val colors = try {
                ColorExtraction.extract(context, uri)
            } catch (e: Exception) {
                Logs.w(e)
                null
            }
            onMainDispatcher {
                if (!isAdded) return@onMainDispatcher
                when {
                    colors == null -> Toast.makeText(context, R.string.ui_failed_read_image, Toast.LENGTH_SHORT).show()
                    colors.isEmpty() -> Toast.makeText(context, R.string.ui_extracted_colors_none, Toast.LENGTH_SHORT).show()
                    else -> AppearanceDialogs.showExtractedColors(requireContext(), colors) { color ->
                        DataStore.uiCustomColor = color
                        recreateActivity()
                    }
                }
            }
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceManager.preferenceDataStore = DataStore.configurationStore
        when (page) {
            Key.UI_PAGE_BACKGROUND -> {
                addPreferencesFromResource(R.xml.appearance_background_preferences)
                setupBackground()
            }
            Key.UI_PAGE_SCALE -> {
                addPreferencesFromResource(R.xml.appearance_scale_preferences)
                setupScale()
            }
            else -> {
                addPreferencesFromResource(R.xml.appearance_customization_preferences)
                setupCustomization()
            }
        }
    }

    /** 外观自定义 */
    private fun setupCustomization() {
        val context = requireContext()
        val schemeSupported = Appearance.schemeSupported
        val dynamic = findPreference<SwitchPreference>(Key.UI_DYNAMIC_COLOR)!!
        val colorScheme = findPreference<ColorPickerPreference>(Key.APP_THEME)!!
        val customColor = findPreference<Preference>(Key.UI_CUSTOM_COLOR)!!
        val paletteStyle = findPreference<ListPreference>(Key.UI_PALETTE_STYLE)!!
        val contrast = findPreference<ListPreference>(Key.UI_CONTRAST)!!

        dynamic.isChecked = DataStore.uiDynamicColor && schemeSupported
        if (!schemeSupported) {
            for (preference in listOf(dynamic, customColor, paletteStyle, contrast)) {
                preference.isEnabled = false
                preference.summaryProvider = null
                preference.setSummary(R.string.ui_requires_android_12)
            }
        } else {
            val custom = DataStore.uiCustomColor
            if (custom != 0) {
                customColor.summary = getString(
                    R.string.ui_custom_color_active, String.format("#%06X", custom and 0xFFFFFF)
                )
            }
        }

        colorScheme.setOnPreferenceChangeListener { _, _ ->
            recreateActivity()
            true
        }
        dynamic.setOnPreferenceChangeListener { _, _ ->
            Appearance.haptic(view)
            recreateActivity()
            true
        }
        customColor.setOnPreferenceClickListener {
            if (Appearance.dynamicColor) {
                Toast.makeText(context, R.string.ui_custom_color_disable_dynamic_toast, Toast.LENGTH_SHORT).show()
                return@setOnPreferenceClickListener true
            }
            val current = DataStore.uiCustomColor
            val initial = if (current != 0) current else {
                Appearance.presetSeed(context, DataStore.appTheme) ?: context.getColorAttr(androidx.appcompat.R.attr.colorPrimary)
            }
            AppearanceDialogs.showCustomColorDialog(
                requireContext(),
                initial,
                onSave = { color ->
                    DataStore.uiCustomColor = color or 0xFF000000.toInt()
                    recreateActivity()
                },
                onUsePreset = if (current != 0) {
                    {
                        DataStore.uiCustomColor = 0
                        Toast.makeText(context, R.string.ui_reverted_preset_toast, Toast.LENGTH_SHORT).show()
                        recreateActivity()
                    }
                } else null,
                onExtract = { pickImage.launch("image/*") },
            )
            true
        }
        paletteStyle.setOnPreferenceChangeListener { _, _ ->
            recreateActivity()
            true
        }
        contrast.setOnPreferenceChangeListener { _, _ ->
            recreateActivity()
            true
        }
        findPreference<SwitchPreference>(Key.UI_AMOLED)!!.setOnPreferenceChangeListener { _, _ ->
            if (Theme.usingNightMode()) recreateActivity()
            true
        }
        findPreference<SwitchPreference>(Key.UI_HAPTICS)!!.setOnPreferenceChangeListener { _, newValue ->
            if (newValue == true) view?.let { it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY) }
            true
        }
    }

    /** 动态背景 */
    private fun setupBackground() {
        val background = findPreference<Preference>(Key.UI_BACKGROUND)!!
        val randomInterval = findPreference<ListPreference>(Key.UI_RANDOM_INTERVAL)!!
        val parallax = findPreference<SwitchPreference>(Key.UI_BACKGROUND_PARALLAX)!!
        val seasonal = findPreference<SwitchPreference>(Key.UI_SEASONAL_THEMES)!!
        val cardOpacity = findPreference<Preference>(Key.UI_CARD_OPACITY)!!
        val type = Appearance.backgroundType
        val none = type == Appearance.BackgroundType.NONE
        background.summary = "${getString(type.labelRes)}: ${getString(type.descriptionRes)}"
        randomInterval.isVisible = type == Appearance.BackgroundType.RANDOM
        parallax.isEnabled = !none
        seasonal.isEnabled = !none
        // round 17: 卡片不透明度 only does something over a dynamic background
        cardOpacity.isEnabled = !none
        if (none) {
            parallax.setSummary(R.string.ui_background_pick_first)
            seasonal.setSummary(R.string.ui_background_pick_first)
            cardOpacity.setSummary(R.string.ui_background_pick_first)
        } else {
            Appearance.SeasonalEvent.on()?.let { event ->
                seasonal.summary = getString(R.string.ui_seasonal_themes_active, getString(event.labelRes), event.endLabel)
            }
            cardOpacity.summary = getString(R.string.ui_card_opacity_desc, Appearance.cardOpacityPercent)
        }
        background.setOnPreferenceClickListener {
            AppearanceDialogs.showBackgroundPicker(requireContext()) { picked ->
                if (picked != Appearance.backgroundType) {
                    DataStore.uiBackground = picked.name
                    Appearance.resetRandomPick()
                    recreateActivity()
                }
            }
            true
        }
        randomInterval.setOnPreferenceChangeListener { _, _ ->
            Appearance.resetRandomPick()
            recreateActivity()
            true
        }
        parallax.setOnPreferenceChangeListener { _, _ ->
            recreateActivity()
            true
        }
        seasonal.setOnPreferenceChangeListener { _, _ ->
            recreateActivity()
            true
        }
        cardOpacity.setOnPreferenceClickListener {
            AppearanceDialogs.showScaleDialog(
                requireContext(), R.drawable.ic_round_layers, R.string.ui_card_opacity,
                R.string.ui_card_opacity_dialog_desc, Appearance.cardOpacityPercent,
                Appearance.CARD_OPACITY_MIN, Appearance.CARD_OPACITY_MAX,
            ) {
                DataStore.uiCardOpacity = it
                recreateActivity()
            }
            true
        }
    }

    /** 界面缩放 */
    private fun setupScale() {
        val autoScale = findPreference<SwitchPreference>(Key.UI_AUTO_SCALE)!!
        val displayScale = findPreference<Preference>(Key.UI_DISPLAY_SCALE)!!
        val fontScale = findPreference<Preference>(Key.UI_FONT_SCALE)!!
        fun updateScaleRows(auto: Boolean) {
            displayScale.isEnabled = !auto
            fontScale.isEnabled = !auto
            if (auto) {
                displayScale.setSummary(R.string.ui_scale_disabled_auto)
                fontScale.setSummary(R.string.ui_scale_disabled_auto)
            } else {
                displayScale.summary = getString(R.string.ui_display_scale_desc, Appearance.displayScalePercent)
                fontScale.summary = getString(R.string.ui_font_size_desc, Appearance.fontScalePercent)
            }
        }
        updateScaleRows(DataStore.uiAutoScale)
        autoScale.setOnPreferenceChangeListener { _, newValue ->
            updateScaleRows(newValue == true)
            recreateActivity()
            true
        }
        displayScale.setOnPreferenceClickListener {
            AppearanceDialogs.showScaleDialog(
                requireContext(), R.drawable.ic_round_zoom_out_map, R.string.ui_display_scale,
                R.string.ui_display_scale_dialog_desc, Appearance.displayScalePercent,
                Appearance.UI_SCALE_MIN, Appearance.UI_SCALE_MAX,
            ) {
                DataStore.uiDisplayScale = it
                recreateActivity()
            }
            true
        }
        fontScale.setOnPreferenceClickListener {
            AppearanceDialogs.showScaleDialog(
                requireContext(), R.drawable.ic_round_format_size, R.string.ui_font_size,
                R.string.ui_font_size_dialog_desc, Appearance.fontScalePercent,
                Appearance.FONT_SCALE_MIN, Appearance.FONT_SCALE_MAX,
            ) {
                DataStore.uiFontScale = it
                recreateActivity()
            }
            true
        }
    }
}
