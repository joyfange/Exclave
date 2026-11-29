package io.nekohasekai.sagernet.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.utils.SkinManager

/** 背景皮肤 settings. Always previews the skin (whatever 应用范围 says) so changes are visible at once. */
class SkinSettingsActivity : ThemedActivity() {

    override val skinAlways = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.layout_settings_activity)
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.apply {
            setTitle(R.string.skin_settings)
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(R.drawable.ic_navigation_close)
        }
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.settings, SkinSettingsFragment())
                .commit()
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

}

class SkinSettingsFragment : PreferenceFragmentCompat() {

    private lateinit var pick: Preference
    private lateinit var clear: Preference
    private lateinit var dependents: List<Preference>

    private val pickMedia = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) startImport(uri)
    }
    private val getContent = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) startImport(uri)
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceManager.preferenceDataStore = DataStore.configurationStore
        addPreferencesFromResource(R.xml.skin_preferences)

        pick = findPreference(Key.SKIN_PICK)!!
        clear = findPreference(Key.SKIN_CLEAR)!!
        dependents = listOf(
            Key.SKIN_CARD_STYLE, Key.SKIN_CARD_TINT_DAY, Key.SKIN_CARD_TINT_NIGHT, Key.SKIN_DIM_DAY,
            Key.SKIN_DIM_NIGHT, Key.SKIN_BLUR, Key.SKIN_BAR_ALPHA, Key.SKIN_DRAWER_ALPHA, Key.SKIN_SCOPE,
        ).map {
            findPreference<Preference>(it)!!
        }
        // 卡片透明度 / 背景暗度 are stored per mode; show the sliders of the mode in use
        val night = SkinManager.isNight(requireContext())
        findPreference<Preference>(Key.SKIN_CARD_TINT_DAY)!!.isVisible = !night
        findPreference<Preference>(Key.SKIN_DIM_DAY)!!.isVisible = !night
        findPreference<Preference>(Key.SKIN_CARD_TINT_NIGHT)!!.isVisible = night
        findPreference<Preference>(Key.SKIN_DIM_NIGHT)!!.isVisible = night

        pick.setOnPreferenceClickListener {
            try {
                if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(requireContext())) {
                    pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                } else {
                    getContent.launch("image/*")
                }
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(requireContext(), R.string.skin_no_picker, Toast.LENGTH_SHORT).show()
            }
            true
        }
        clear.setOnPreferenceClickListener {
            SkinManager.busy = true
            updateState()
            SkinManager.clear()
            true
        }

        // 背景模糊 / 背景暗度 (updated continuously while dragging): instant preview on this page, then the
        // full-quality bake in the background once the slider rests (other pages pick it up on resume)
        findPreference<Preference>(Key.SKIN_BLUR)!!.setOnPreferenceChangeListener { _, newValue ->
            (activity as? ThemedActivity)?.let { SkinManager.preview(it, newValue as Int, SkinManager.dimFor(night)) }
            SkinManager.scheduleRebuild()
            true
        }
        val dimChanged = Preference.OnPreferenceChangeListener { _, newValue ->
            (activity as? ThemedActivity)?.let { SkinManager.preview(it, DataStore.skinBlur, newValue as Int) }
            SkinManager.scheduleRebuild()
            refreshLook() // the frosted panel carries the veil too
            true
        }
        findPreference<Preference>(Key.SKIN_DIM_DAY)!!.onPreferenceChangeListener = dimChanged
        findPreference<Preference>(Key.SKIN_DIM_NIGHT)!!.onPreferenceChangeListener = dimChanged

        // card style / transparency and toolbar opacity: applied to this page's panel and toolbar at once
        val lookChanged = Preference.OnPreferenceChangeListener { _, _ ->
            refreshLook()
            true
        }
        findPreference<Preference>(Key.SKIN_CARD_STYLE)!!.onPreferenceChangeListener = lookChanged
        findPreference<Preference>(Key.SKIN_CARD_TINT_DAY)!!.onPreferenceChangeListener = lookChanged
        findPreference<Preference>(Key.SKIN_CARD_TINT_NIGHT)!!.onPreferenceChangeListener = lookChanged
        findPreference<Preference>(Key.SKIN_BAR_ALPHA)!!.onPreferenceChangeListener = lookChanged

        // drawer opacity, scope: only matter on other pages, they rebuild when resumed
        val other = Preference.OnPreferenceChangeListener { _, _ ->
            listView.post {
                SkinManager.bumpGeneration()
                (activity as? ThemedActivity)?.skinChangedHere()
            }
            true
        }
        findPreference<Preference>(Key.SKIN_DRAWER_ALPHA)!!.onPreferenceChangeListener = other
        findPreference<Preference>(Key.SKIN_SCOPE)!!.onPreferenceChangeListener = other

        // font size: recreate this page too (posted, so the new value is saved first)
        findPreference<Preference>(Key.FONT_SCALE)!!.setOnPreferenceChangeListener { _, _ ->
            listView.post {
                SkinManager.bumpGeneration()
                (activity as? ThemedActivity)?.refreshSkin(recreateNeeded = true)
            }
            true
        }

        updateState()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        ViewCompat.setOnApplyWindowInsetsListener(listView) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.updatePadding(left = bars.left, right = bars.right, bottom = bars.bottom)
            insets
        }
    }

    override fun onStart() {
        super.onStart()
        SkinManager.startPreviewSession()
        SkinManager.listener = { error ->
            if (error != null && isAdded) {
                Toast.makeText(requireContext(), getString(R.string.skin_import_failed, error), Toast.LENGTH_LONG).show()
            }
            if (isAdded) {
                updateState()
                (activity as? ThemedActivity)?.refreshSkin()
            }
        }
        updateState()
    }

    override fun onStop() {
        SkinManager.listener = null
        SkinManager.endPreviewSession()
        super.onStop()
    }

    /** After the new value is saved: recompute cards/bars for this page; other pages rebuild on resume. */
    private fun refreshLook() {
        listView.post {
            SkinManager.bumpGeneration()
            (activity as? ThemedActivity)?.let { a ->
                a.skinChangedHere()
                a.refreshSkinLook()
            }
        }
    }

    private fun startImport(uri: Uri) {
        SkinManager.busy = true
        updateState()
        SkinManager.importImage(uri)
    }

    private fun updateState() {
        if (!::pick.isInitialized) return
        val has = SkinManager.hasImage()
        val busy = SkinManager.busy
        pick.isEnabled = !busy
        pick.setSummary(
            when {
                busy -> R.string.skin_processing
                has -> R.string.skin_pick_set
                else -> R.string.skin_pick_summary
            }
        )
        clear.isEnabled = has && !busy
        dependents.forEach { it.isEnabled = has }
    }

}
