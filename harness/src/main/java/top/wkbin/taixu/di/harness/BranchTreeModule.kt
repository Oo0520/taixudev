package top.wkbin.taixu.di.harness

import org.koin.dsl.module
import top.wkbin.taixu.harness.session.ConversationBranchTreeService
import top.wkbin.taixu.harness.session.MessageVariantService

/** 会话分支树与消息候选服务装配（独立文件，避免增大旧 KoinModule 基线行数）。 */
val branchTreeModule = module {
    single { ConversationBranchTreeService(repository = get(), treeStore = get()) }
    single { MessageVariantService(repository = get(), treeStore = get()) }
}
