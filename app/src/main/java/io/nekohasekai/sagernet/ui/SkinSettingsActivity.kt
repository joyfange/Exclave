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
            Key.SKIN_BLUR, Key.SKIN_DIM, Key.SKIN_CARD_ALPHA, Key.SKIN_BAR_ALPHA,
            Key.SKIN_DRAWER_ALPHA, Key.SKIN_TEXT_SHADOW, Key.SKIN_SCOPE,
        ).map {
            findPreference<Preference>(it)!!
        }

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

        // blur / dim (updated continuously while dragging): instant preview on this page, then the
        // full-quality bake in the background once the slider rests (other pages pick it up on resume)
        findPreference<Preference>(Key.SKIN_BLUR)!!.setOnPreferenceChangeListener { _, newValue ->
            (activity as? ThemedActivity)?.let { SkinManager.preview(it, newValue as Int, DataStore.skinDim) }
            SkinManager.scheduleRebuild()
            true
        }
        findPreference<Preference>(Key.SKIN_DIM)!!.setOnPreferenceChangeListener { _, newValue ->
            (activity as? ThemedActivity)?.let { SkinManager.preview(it, DataStore.skinBlur, newValue as Int) }
            SkinManager.scheduleRebuild()
            true
        }

        // toolbar opacity (continuous): applied to this page's toolbar at once, no re-processing
        findPreference<Preference>(Key.SKIN_BAR_ALPHA)!!.setOnPreferenceChangeListener { _, _ ->
            listView.post { // after the new value is saved
                SkinManager.bumpGeneration()
                (activity as? ThemedActivity)?.let { a ->
                    a.skinChangedHere()
                    a.findViewById<View>(android.R.id.content)?.let { a.styleSkinBars(it) }
                }
            }
            true
        }

        // card / drawer opacity, text shadow: only matter on other pages, they rebuild when resumed
        val other = Preference.OnPreferenceChangeListener { _, _ ->
            listView.post {
                SkinManager.bumpGeneration()
                (activity as? ThemedActivity)?.skinChangedHere()
            }
            true
        }
        findPreference<Preference>(Key.SKIN_CARD_ALPHA)!!.onPreferenceChangeListener = other
        findPreference<Preference>(Key.SKIN_DRAWER_ALPHA)!!.onPreferenceChangeListener = other
        findPreference<Preference>(Key.SKIN_TEXT_SHADOW)!!.onPreferenceChangeListener = other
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
