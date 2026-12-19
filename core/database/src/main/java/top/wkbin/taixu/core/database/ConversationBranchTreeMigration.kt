/**
 * v97：会话分支树与消息候选所需列。
 *
 * - `harness_sessions.activeLaneName` / `mainParkedLeafId`：活动分支游标与主线寄存叶；
 * - `harness_lanes.displayName` / `parentName`：对话名（保留原始中文）与分支树父节点。
 *
 * 默认值必须与实体 `@ColumnInfo(defaultValue = ...)` 一致，否则迁移后 schema 校验失败。
 */
package top.wkbin.taixu.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_96_97 = object : Migration(96, 97) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `harness_sessions` ADD COLUMN `activeLaneName` TEXT NOT NULL DEFAULT 'main'")
        db.execSQL("ALTER TABLE `harness_sessions` ADD COLUMN `mainParkedLeafId` TEXT")
        db.execSQL("ALTER TABLE `harness_lanes` ADD COLUMN `displayName` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `harness_lanes` ADD COLUMN `parentName` TEXT")
    }
}

/** v98：会话分支改为独立会话——会话保存父会话、起点与旧 lane 迁移来源。 */
val MIGRATION_97_98 = object : Migration(97, 98) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `harness_sessions` ADD COLUMN `parentSessionId` TEXT")
        db.execSQL("ALTER TABLE `harness_sessions` ADD COLUMN `branchOriginEntryId` TEXT")
        db.execSQL("ALTER TABLE `harness_sessions` ADD COLUMN `branchSourceLane` TEXT")
    }
}
