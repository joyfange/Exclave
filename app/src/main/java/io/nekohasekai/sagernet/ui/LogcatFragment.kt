/******************************************************************************
 * Copyright (C) 2021 by nekohasekai <contact-git@sekai.icu>                  *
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

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.util.TypedValue
import android.os.Build
import android.os.Bundle
import android.view.*
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.Toolbar
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.databinding.LayoutLogcatBinding
import io.nekohasekai.sagernet.ktx.*
import io.nekohasekai.sagernet.utils.ColorUtils
import io.nekohasekai.sagernet.utils.CrashHandler
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader

class LogcatFragment : ToolbarFragment(R.layout.layout_logcat),
    Toolbar.OnMenuItemClickListener {

    lateinit var binding: LayoutLogcatBinding
    private val adapter = LogAdapter()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding = LayoutLogcatBinding.bind(view)
        toolbar.setTitle(R.string.menu_log)

        toolbar.inflateMenu(R.menu.logcat_menu)
        toolbar.setOnMenuItemClickListener(this)

        binding.logsList.layoutManager = LinearLayoutManager(view.context).apply { stackFromEnd = true }
        binding.logsList.itemAnimator = null
        binding.logsList.adapter = adapter

        ViewCompat.setOnApplyWindowInsetsListener(binding.logsList) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars()
                        or WindowInsetsCompat.Type.displayCutout()
            )
            v.updatePadding(
                top = dp2px(8),
                left = bars.left + dp2px(8),
                right = bars.right + dp2px(8),
                bottom = bars.bottom + dp2px(108),
            )
            insets
        }

        (requireActivity() as? MainActivity)?.onBackPressedCallback?.isEnabled = true
    }

    // The logcat reader runs only while this page is visible. It used to run from the first visit
    // until the app process died (one more reader per visit), waking up for every log line.
    @Volatile
    private var logcatProcess: Process? = null

    override fun onStart() {
        super.onStart()
        // Round 21: `logcat -T` replays the recent lines: the lines already shown stay on screen until
        // that replay arrives and replaces them (the page used to start empty every time)
        replaceOnNextBatch = true
        val context = requireContext()
        runOnIoDispatcher {
            streamingLog(context)
        }
    }

    override fun onStop() {
        logcatProcess?.destroy()
        logcatProcess = null
        super.onStop()
    }

    /** the first batch after (re)starting the reader is the replay and replaces the list */
    private var replaceOnNextBatch = true

    private suspend fun streamingLog(context: Context) = onIoDispatcher {
        val process: Process = try {
            ProcessBuilder(
                listOf("logcat",
                    "-T", MAX_LINES.toString(),
                    "-v", if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) "tag,color" else "tag",
                    "-s", arrayOf(
                        "AndroidRuntime:D",
                        "ProxyInstance:D",
                        "GuardedProcessPool:D",
                        "VpnService:D",
                        "Go:D",
                        "GoLog:D",
                        "exclave-core:D",
                        "libexclavecore:D",
                        "libnaive:D",
                        "Exclave:D",
                        "*:S",
                    ).joinToString(",")
                )
            ).start()
        } catch (_: Exception) {
            return@onIoDispatcher
        }
        logcatProcess?.destroy()
        logcatProcess = process
        if (!isStarted()) {
            // stopped before the process was up
            if (logcatProcess === process) logcatProcess = null
            process.destroy()
            return@onIoDispatcher
        }
        val stdout = BufferedReader(InputStreamReader(process.inputStream))
        val bufferedLogLines = arrayListOf<String>()
        var timeLastNotify = System.nanoTime()
        // The timeout is initially small so that the view gets populated immediately.
        var timeout = 1000000000L / 2
        try {
            while (true) {
                val line = stdout.readLine() ?: break
                if (logcatProcess !== process) break
                bufferedLogLines.add(line)
                val timeNow = System.nanoTime()
                if (
                    bufferedLogLines.size < (1 shl 14) - 1 &&
                    (timeNow - timeLastNotify) < timeout && stdout.ready()
                ) continue

                // Increase the timeout after the initial view has something in it.
                timeout = 1000000000L / 4
                timeLastNotify = timeNow

                // Build the (colored) lines here on the IO thread; the main thread only adds the rows.
                val lines = if (bufferedLogLines.size > MAX_LINES) {
                    bufferedLogLines.subList(bufferedLogLines.size - MAX_LINES, bufferedLogLines.size)
                } else {
                    bufferedLogLines
                }
                val rows: List<CharSequence> = lines.map { raw ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        ColorUtils.ansiEscapeToSpannable(context, raw)
                    } else {
                        raw
                    }
                }
                bufferedLogLines.clear()

                onMainDispatcher {
                    if (logcatProcess !== process || !isAdded) return@onMainDispatcher
                    val list = binding.logsList
                    // follow new lines only while the list is at its end (reading older lines stays put)
                    val follow = !list.canScrollVertically(1)
                    if (replaceOnNextBatch) {
                        replaceOnNextBatch = false
                        adapter.replace(rows)
                    } else {
                        adapter.append(rows)
                    }
                    if (follow && adapter.itemCount > 0) list.scrollToPosition(adapter.itemCount - 1)
                }
            }
        } catch (_: IOException) {
            // the stream is closed when the page stops
        } finally {
            process.destroy()
        }
    }

    private fun isStarted() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    /**
     * Round 21: the shown lines. Old lines are dropped from the top once there are [MAX_LINES] of
     * them; the whole log used to be cleared when the text view reached 2048 (wrapped) lines, which
     * made the log vanish every few seconds while the core logged a lot.
     */
    private class LogAdapter : RecyclerView.Adapter<LogAdapter.Holder>() {
        private val lines = ArrayList<CharSequence>()

        fun replace(rows: List<CharSequence>) {
            lines.clear()
            lines.addAll(rows)
            @Suppress("NotifyDataSetChanged")
            notifyDataSetChanged()
        }

        fun append(rows: List<CharSequence>) {
            if (rows.isEmpty()) return
            val overflow = lines.size + rows.size - MAX_LINES
            if (overflow > 0) {
                val drop = minOf(overflow, lines.size)
                lines.subList(0, drop).clear()
                notifyItemRangeRemoved(0, drop)
            }
            val start = lines.size
            lines.addAll(rows)
            notifyItemRangeInserted(start, rows.size)
        }

        fun clear() {
            val count = lines.size
            lines.clear()
            notifyItemRangeRemoved(0, count)
        }

        override fun getItemCount() = lines.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = TextView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
                typeface = Typeface.MONOSPACE
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f)
                textDirection = View.TEXT_DIRECTION_LTR
            }
            return Holder(view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.text.text = lines[position]
        }

        class Holder(val text: TextView) : RecyclerView.ViewHolder(text) {
            init {
                // a long press copies the line (the single selectable text view is gone)
                text.setOnLongClickListener {
                    val success = SagerNet.trySetPrimaryClip(text.text.toString())
                    Toast.makeText(
                        text.context,
                        if (success) R.string.copy_success else R.string.copy_failed,
                        Toast.LENGTH_SHORT
                    ).show()
                    true
                }
            }
        }
    }

    private companion object {
        const val MAX_LINES = 5000
    }

    override fun onMenuItemClick(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_clear_logcat -> {
                runOnIoDispatcher {
                    val command = listOf("logcat", "-c")
                    val process = ProcessBuilder(command).start()
                    process.waitFor()
                    onMainDispatcher {
                        if (isAdded) adapter.clear()
                    }
                }
            }
            R.id.action_send_logcat -> {
                val context = requireContext()
                runOnDefaultDispatcher {
                    val logFile = File.createTempFile("Exclave ",
                        ".log",
                        File(app.externalCacheDir, "log").also { it.mkdirs() })

                    var report = CrashHandler.buildReportHeader()

                    report += "Logcat: \n\n"

                    logFile.writeText(report)

                    try {
                        Runtime.getRuntime().exec(arrayOf("logcat", "-d")).inputStream.use(
                            FileOutputStream(
                                logFile, true
                            )
                        )
                    } catch (e: IOException) {
                        Logs.w(e)
                        logFile.appendText("Export logcat error: " + CrashHandler.formatThrowable(e))
                    }

                    context.startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("text/plain")
                                .setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                .putExtra(
                                    Intent.EXTRA_STREAM, FileProvider.getUriForFile(
                                        context, BuildConfig.APPLICATION_ID + ".cache", logFile
                                    )
                                ), context.getString(androidx.appcompat.R.string.abc_shareactionprovider_share_with)
                        )
                    )
                }
            }
        }
        return true
    }
}