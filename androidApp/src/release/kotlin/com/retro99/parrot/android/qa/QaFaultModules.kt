package com.retro99.parrot.android.qa

import android.content.Context
import org.koin.core.module.Module

/** Release builds carry no QA fault switch; the debug source set has the real one. */
@Suppress("UNUSED_PARAMETER")
fun qaFaultModules(context: Context): List<Module> = emptyList()
