package dev.waylon.weft.tv.di

import org.koin.core.context.GlobalContext

/** 在 Compose 里取依赖：集中一处，避免每个页面都写 GlobalContext。 */
inline fun <reified T> koinGet(): T = GlobalContext.get().get()
