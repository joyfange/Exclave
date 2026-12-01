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
import androidx.activity.OnBackPressedCallback
import androidx.core.view.GravityCompat
import io.nekohasekai.sagernet.R

class SettingsFragment : ToolbarFragment(R.layout.layout_config_settings) {

    /**
     * Round 17: back from an appearance sub page (外观自定义 / 动态背景 / 界面缩放) returns to the
     * settings; added after MainActivity's callback, so it is asked first.
     */
    private val pageBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            closePage()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, pageBackCallback)

        // an appearance change recreates the activity: a sub page that was open is restored with it
        val restoredPage = if (savedInstanceState != null) {
            parentFragmentManager.findFragmentById(R.id.settings) as? AppearanceSettingsFragment
        } else null
        if (restoredPage != null) {
            showChrome(restoredPage.page)
        } else {
            showChrome(null)
            parentFragmentManager.beginTransaction()
                .replace(R.id.settings, SettingsPreferenceFragment())
                .commitAllowingStateLoss()
        }

        (requireActivity() as? MainActivity)?.onBackPressedCallback?.isEnabled = true
    }

    /** round 17: shows the sub page of an entry row of the settings */
    fun openPage(page: String) {
        if (!isAdded || view == null) return
        parentFragmentManager.beginTransaction()
            .replace(R.id.settings, AppearanceSettingsFragment.newInstance(page))
            .commitAllowingStateLoss()
        showChrome(page)
    }

    private fun closePage() {
        if (!isAdded || view == null) return
        parentFragmentManager.beginTransaction()
            .replace(R.id.settings, SettingsPreferenceFragment())
            .commitAllowingStateLoss()
        showChrome(null)
    }

    /** title and navigation button of the settings ([page] null) or of a sub page (back arrow) */
    private fun showChrome(page: String?) {
        pageBackCallback.isEnabled = page != null
        if (page == null) {
            toolbar.setTitle(R.string.settings)
            toolbar.setNavigationIcon(R.drawable.ic_navigation_menu)
            toolbar.setNavigationOnClickListener {
                (activity as MainActivity).binding.drawerLayout.openDrawer(GravityCompat.START)
            }
        } else {
            toolbar.setTitle(AppearanceSettingsFragment.titleRes(page))
            toolbar.setNavigationIcon(R.drawable.ic_round_arrow_back)
            toolbar.setNavigationOnClickListener { closePage() }
        }
    }

}
