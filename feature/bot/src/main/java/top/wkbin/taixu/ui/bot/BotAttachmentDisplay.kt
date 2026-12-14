package top.wkbin.taixu.ui.bot

/** bot 侧写给模型的附件挂载说明 header；UI 展示时整段裁掉，只留用户真正输入的文字。 */
private const val BOT_ATTACHMENT_HEADER = "【用户随消息上传的附件（已挂载至沙箱）】"

internal fun botDisplayText(raw: String): String {
    val index = raw.indexOf(BOT_ATTACHMENT_HEADER)
    return if (index < 0) raw else raw.substring(0, index).trimEnd()
}
