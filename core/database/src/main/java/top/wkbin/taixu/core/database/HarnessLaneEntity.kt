package top.wkbin.taixu.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/** Named cursor over a shared session entry tree. */
@Entity(
    tableName = "harness_lanes",
    primaryKeys = ["sessionId", "name"],
    indices = [Index(value = ["sessionId", "currentOperationId"])],
)
data class HarnessLaneEntity(
    val sessionId: String,
    val name: String,
    val leafId: String?,
    val currentOperationId: String? = null,
    val modelId: String? = null,
    val thinkingLevel: String = "off",
    val faulted: Boolean = false,
    val updatedAt: Long,
    /** 用户可见的对话名（保留原始中文/符号）；空串表示旧数据，投影时回退解析 name。 */
    @ColumnInfo(defaultValue = "") val displayName: String = "",
    /** 父分支 lane 名（分支树父节点）；main 为 null，旧数据缺省时回退 main。 */
    val parentName: String? = null,
)

/** Last terminal result; completed operations leave no live program-state row behind. */
@Entity(tableName = "harness_lane_results", primaryKeys = ["sessionId", "laneName"])
data class HarnessLaneResultEntity(
    val sessionId: String,
    val laneName: String,
    val operationId: String,
    val outcome: String,
    val finalEntryId: String?,
    val detailsJson: String? = null,
    val completedAt: Long,
)
