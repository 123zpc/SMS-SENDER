package com.smsagent.ui

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.Drawable
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.smsagent.R
import com.smsagent.state.AgentStateStore
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Multi-select dialog letting users pick which installed apps may forward notifications.
 */
object AppNotificationPickerDialog {

    private data class AppEntry(
        val packageName: String,
        val label: String,
        val icon: Drawable?,
    )

    fun show(activity: Activity, onSaved: (selectedCount: Int) -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return

        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_app_picker, null)
        val clearBtn = view.findViewById<TextView>(R.id.appPickerClearBtn)
        val countText = view.findViewById<TextView>(R.id.appPickerCountText)
        val searchInput = view.findViewById<EditText>(R.id.appPickerSearchInput)
        val recycler = view.findViewById<RecyclerView>(R.id.appPickerRecycler)
        val loading = view.findViewById<ProgressBar>(R.id.appPickerLoading)
        val emptyText = view.findViewById<TextView>(R.id.appPickerEmptyText)

        val selected = AgentStateStore.getNotificationAllowedPackages(activity).toMutableSet()
        var allApps: List<AppEntry> = emptyList()
        var filteredApps: List<AppEntry> = emptyList()

        fun updateCount() {
            countText.text = "已选 ${selected.size} 个应用"
        }

        val adapter = object : RecyclerView.Adapter<AppViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
                val row = LayoutInflater.from(parent.context)
                    .inflate(R.layout.item_app_picker, parent, false)
                return AppViewHolder(row)
            }

            override fun getItemCount(): Int = filteredApps.size

            override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
                val item = filteredApps[position]
                holder.name.text = item.label
                holder.pkg.text = item.packageName
                holder.icon.setImageDrawable(item.icon)
                holder.check.isChecked = item.packageName in selected
                holder.root.setOnClickListener {
                    Haptics.detent(activity)
                    if (!selected.add(item.packageName)) {
                        selected.remove(item.packageName)
                    }
                    holder.check.isChecked = item.packageName in selected
                    updateCount()
                }
            }
        }

        fun applyFilter() {
            val q = searchInput.text?.toString()?.trim()?.lowercase(Locale.getDefault()).orEmpty()
            filteredApps = if (q.isEmpty()) {
                allApps
            } else {
                allApps.filter {
                    it.label.lowercase(Locale.getDefault()).contains(q) ||
                        it.packageName.lowercase(Locale.getDefault()).contains(q)
                }
            }
            adapter.notifyDataSetChanged()
            emptyText.visibility = if (loading.visibility == View.GONE && filteredApps.isEmpty()) {
                View.VISIBLE
            } else {
                View.GONE
            }
        }

        recycler.layoutManager = LinearLayoutManager(activity)
        recycler.adapter = adapter
        updateCount()

        clearBtn.setOnClickListener {
            if (selected.isEmpty()) return@setOnClickListener
            Haptics.tick(activity)
            selected.clear()
            updateCount()
            adapter.notifyDataSetChanged()
        }
        MotionUtils.attachPressSpring(clearBtn, pressedScale = 0.94f)

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                applyFilter()
            }
        })

        val dialog = AuroraDialogs.builder(activity)
            .setView(view)
            .setPositiveButton("保存") { _, _ ->
                Haptics.confirm(activity)
                AgentStateStore.setNotificationAllowedPackages(activity, selected)
                onSaved(selected.size)
            }
            .setNegativeButton("取消") { _, _ ->
                Haptics.tick(activity)
            }
            .show()
        AuroraDialogs.style(dialog, activity)

        thread(name = "sms-load-apps") {
            val pm = activity.packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = runCatching { pm.queryIntentActivities(launcherIntent, 0) }.getOrDefault(emptyList())
            val map = LinkedHashMap<String, AppEntry>()
            val selfPkg = activity.packageName
            for (ri in resolved) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (pkg == selfPkg || pkg in map) continue
                val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg).ifBlank { pkg }
                val icon = runCatching { ri.loadIcon(pm) }.getOrNull()
                map[pkg] = AppEntry(pkg, label, icon)
            }
            val loaded = map.values.sortedWith(
                compareByDescending<AppEntry> { it.packageName in selected }
                    .thenBy { it.label.lowercase(Locale.getDefault()) },
            )
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed || !dialog.isShowing) return@runOnUiThread
                loading.visibility = View.GONE
                allApps = loaded
                applyFilter()
            }
        }
    }

    private class AppViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val root: View = view.findViewById(R.id.appPickerRowRoot)
        val icon: ImageView = view.findViewById(R.id.appPickerIcon)
        val name: TextView = view.findViewById(R.id.appPickerName)
        val pkg: TextView = view.findViewById(R.id.appPickerPackage)
        val check: CheckBox = view.findViewById(R.id.appPickerCheck)
    }
}
