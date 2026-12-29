package com.smsagent

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.smsagent.data.SmsForwardStatus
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

        holder.senderText.text = item.sender.ifBlank { "未知号码" }
        holder.timeText.text = TimeFormatter.format(item.timestamp)
        holder.bodyText.text = item.body
        holder.checkbox.isChecked = item.isSelected
        holder.unreadDot.visibility = if (item.isRead) View.GONE else View.VISIBLE

        // 状态只显示成功 / 失败 / 忽略转发 / 未转发；点状态再看具体原因。
        when (item.forwardStatus) {
            SmsForwardStatus.SENT -> {
                holder.forwardBadge.text = "成功"
                holder.forwardBadge.setTextColor(
                    ContextCompat.getColor(context, R.color.aurora_emerald),
                )
                holder.forwardBadge.setBackgroundResource(R.drawable.pill_emerald)
            }
            SmsForwardStatus.FAILED -> {
                holder.forwardBadge.text = "失败"
                holder.forwardBadge.setTextColor(
                    ContextCompat.getColor(context, R.color.aurora_rose),
                )
                holder.forwardBadge.setBackgroundResource(R.drawable.status_pill_error)
            }
            SmsForwardStatus.SKIPPED -> {
                holder.forwardBadge.text = "忽略转发"
                holder.forwardBadge.setTextColor(
                    ContextCompat.getColor(context, R.color.aurora_amber),
                )
                holder.forwardBadge.setBackgroundResource(R.drawable.status_pill_warn)
            }
            else -> {
                holder.forwardBadge.text = "未转发"
                holder.forwardBadge.setTextColor(
                    ContextCompat.getColor(context, R.color.aurora_text_secondary),
                )
                holder.forwardBadge.setBackgroundResource(R.drawable.segmented_track_bg)
            }
        }
        holder.detailText.text = when (item.forwardStatus) {
            SmsForwardStatus.FAILED ->
                item.forwardError?.trim().orEmpty().ifBlank { "转发失败，未记录具体原因" }
            SmsForwardStatus.SKIPPED ->
                item.forwardError?.trim().orEmpty().ifBlank { "已忽略转发，不计入未转发数量" }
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
            Haptics.tick(context)
            item.isSelected = !item.isSelected
            holder.checkbox.isChecked = item.isSelected
            holder.rowRoot.setBackgroundResource(
                if (item.isSelected) R.drawable.glass_card_selected_bg else R.drawable.glass_card_bg,
            )
            onSelectionChanged(getSelectedItems().size)
        }

        holder.checkbox.setOnClickListener { toggleSelection() }
        holder.rowRoot.setOnClickListener { toggleSelection() }

        // 长按看全文：卡片只显示前 3 行，长按弹出窗口显示完整短信内容。
        holder.rowRoot.setOnLongClickListener {
            Haptics.confirm(context)
            showFullSmsDialog(context, item)
            true
        }
    }

    private fun showFullSmsDialog(context: Context, item: SmsHistoryItem) {
        SelectableTextDialog.show(
            context,
            title = item.sender.ifBlank { "未知号码" },
            subtitle = TimeFormatter.format(item.timestamp),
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
