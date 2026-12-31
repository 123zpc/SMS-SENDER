package com.smsagent

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.smsagent.data.SmsForwardStatus
import com.smsagent.sms.SimSlotHelper
import com.smsagent.ui.AuroraBadges
import com.smsagent.ui.Haptics
import com.smsagent.ui.MotionUtils
import com.smsagent.ui.SelectableTextDialog
import com.smsagent.util.TimeFormatter

data class SmsHistoryItem(
    val id: Long,
    val sender: String,
    val body: String,
    val timestamp: Long,
    val isRead: Boolean,
    var isSelected: Boolean = false,
    var isForwarded: Boolean = false,
    var isIgnored: Boolean = false,
    /** 最近一条转发记录的状态：SENT / FAILED / SKIPPED / null（无记录）。 */
    var forwardStatus: String? = null,
    /** 最近一条转发记录的失败或忽略原因。 */
    var forwardError: String? = null,
    var isDetailExpanded: Boolean = false,
    val simSlot: Int? = null,
    val isNotification: Boolean = false,
    val appPackage: String? = null,
    val dbRowId: Long? = null,
)

class SmsHistoryAdapter(
    private var items: List<SmsHistoryItem>,
    private val onSelectionChanged: (selectedCount: Int) -> Unit,
) : RecyclerView.Adapter<SmsHistoryAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val rowRoot: View = view.findViewById(R.id.smsRowRoot)
        val checkbox: CheckBox = view.findViewById(R.id.smsCheckbox)
        val senderText: TextView = view.findViewById(R.id.smsSenderText)
        val timeText: TextView = view.findViewById(R.id.smsTimeText)
        val bodyText: TextView = view.findViewById(R.id.smsBodyText)
        val unreadDot: View = view.findViewById(R.id.unreadDot)
        val tagRow: View = view.findViewById(R.id.smsTagRow)
        val forwardBadge: TextView = view.findViewById(R.id.smsForwardBadge)
        val metaBadge: TextView = view.findViewById(R.id.smsMetaBadge)
        val detailText: TextView = view.findViewById(R.id.smsDetailText)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_sms_history, parent, false)
        return ViewHolder(view).also { holder ->
            MotionUtils.attachPressSpring(holder.rowRoot, pressedScale = 0.985f)
            MotionUtils.attachPressSpring(holder.forwardBadge, pressedScale = 0.94f)
        }
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        val context = holder.itemView.context

        MotionUtils.resetPressScale(holder.rowRoot)
        MotionUtils.resetPressScale(holder.forwardBadge)

        holder.senderText.text = item.sender.ifBlank { if (item.isNotification) "未知应用" else "未知号码" }
        holder.timeText.text = TimeFormatter.format(item.timestamp)
        holder.bodyText.text = item.body
        holder.checkbox.isChecked = item.isSelected
        holder.unreadDot.visibility = if (item.isRead) View.GONE else View.VISIBLE

        // 状态只显示成功 / 失败 / 忽略转发 / 未转发；点状态再看具体原因。
        when (item.forwardStatus) {
            SmsForwardStatus.SENT ->
                AuroraBadges.apply(holder.forwardBadge, "成功", AuroraBadges.Tone.SUCCESS)
            SmsForwardStatus.FAILED ->
                AuroraBadges.apply(holder.forwardBadge, "失败", AuroraBadges.Tone.DANGER)
            SmsForwardStatus.SKIPPED ->
                AuroraBadges.apply(holder.forwardBadge, "忽略转发", AuroraBadges.Tone.WARN)
            else ->
                AuroraBadges.apply(holder.forwardBadge, "未转发", AuroraBadges.Tone.NEUTRAL)
        }

        when {
            item.isNotification -> {
                holder.metaBadge.visibility = View.VISIBLE
                AuroraBadges.apply(holder.metaBadge, "应用通知", AuroraBadges.Tone.NEUTRAL)
            }
            item.simSlot != null && item.simSlot > 0 -> {
                holder.metaBadge.visibility = View.VISIBLE
                AuroraBadges.apply(
                    holder.metaBadge,
                    SimSlotHelper.formatLabel(item.simSlot),
                    AuroraBadges.Tone.NEUTRAL,
                )
            }
            else -> {
                holder.metaBadge.visibility = View.GONE
            }
        }

        holder.detailText.text = when (item.forwardStatus) {
            SmsForwardStatus.FAILED ->
                item.forwardError?.trim().orEmpty().ifBlank { "转发失败，未记录具体原因" }
            SmsForwardStatus.SKIPPED ->
                item.forwardError?.trim().orEmpty().ifBlank {
                    if (item.isNotification) "已被脚本忽略转发" else "已忽略转发，不计入未转发数量"
                }
            SmsForwardStatus.SENT -> "转发成功"
            else -> "尚未转发，可勾选后转发或忽略"
        }
        holder.detailText.visibility = if (item.isDetailExpanded) View.VISIBLE else View.GONE
        holder.forwardBadge.setOnClickListener {
            Haptics.tick(context)
            item.isDetailExpanded = !item.isDetailExpanded
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                notifyItemChanged(pos)
            }
        }
        holder.tagRow.visibility = View.VISIBLE

        holder.rowRoot.setBackgroundResource(
            if (item.isSelected) R.drawable.glass_card_selected_bg else R.drawable.glass_card_bg,
        )

        val toggleSelection = {
            Haptics.detent(context)
            item.isSelected = !item.isSelected
            holder.checkbox.isChecked = item.isSelected
            holder.rowRoot.setBackgroundResource(
                if (item.isSelected) R.drawable.glass_card_selected_bg else R.drawable.glass_card_bg,
            )
            onSelectionChanged(getSelectedItems().size)
        }

        holder.checkbox.setOnClickListener { toggleSelection() }
        holder.rowRoot.setOnClickListener { toggleSelection() }

        // 长按看全文：卡片只显示前 3 行，长按弹出窗口显示完整内容。
        holder.rowRoot.setOnLongClickListener {
            Haptics.confirm(context)
            showFullSmsDialog(context, item)
            true
        }
    }

    private fun showFullSmsDialog(context: Context, item: SmsHistoryItem) {
        val baseTime = TimeFormatter.format(item.timestamp)
        val subtitle = when {
            item.isNotification -> {
                val pkg = item.appPackage?.trim().orEmpty()
                if (pkg.isNotEmpty()) "$baseTime · 应用通知 ($pkg)" else "$baseTime · 应用通知"
            }
            item.simSlot != null && item.simSlot > 0 ->
                "$baseTime · ${SimSlotHelper.formatLabel(item.simSlot)}"
            else -> baseTime
        }
        SelectableTextDialog.show(
            context,
            title = item.sender.ifBlank { if (item.isNotification) "未知应用" else "未知号码" },
            subtitle = subtitle,
            body = item.body,
        )
    }

    override fun getItemCount(): Int = items.size

    fun getSelectedItems(): List<SmsHistoryItem> = items.filter { it.isSelected }

    fun selectAll(select: Boolean) {
        items.forEach { it.isSelected = select }
        notifyDataSetChanged()
        onSelectionChanged(getSelectedItems().size)
    }

    fun updateItems(newItems: List<SmsHistoryItem>) {
        items = newItems
        notifyDataSetChanged()
        onSelectionChanged(getSelectedItems().size)
    }
}
