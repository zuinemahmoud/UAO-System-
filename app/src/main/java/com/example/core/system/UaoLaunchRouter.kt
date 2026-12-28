package com.example.core.system

import android.content.Context
import android.content.Intent
import com.example.MainActivity
import com.example.core.models.ModuleType

enum class UaoLaunchTarget(val wireValue: String) {
    PLAYER("player"),
    AUTOPILOT("autopilot"),
    LIVE_CONSOLE("live"),
    QUICK_ACTIONS("quick_actions"),
    LIBRARY("library"),
    PRESETS("presets");

    fun toModuleOrNull(): ModuleType? = when (this) {
        LIVE_CONSOLE -> ModuleType.LIVE_CONSOLE
        QUICK_ACTIONS -> ModuleType.QUICK_ACTIONS
        PRESETS -> ModuleType.PRESETS
        else -> null
    }

    companion object {
        fun fromWireValue(raw: String?): UaoLaunchTarget? {
            if (raw.isNullOrBlank()) return null
            val norm = raw.trim().lowercase()
            return entries.firstOrNull { it.wireValue == norm }
        }
    }
}

object UaoLaunchRouter {
    const val ACTION_SHORTCUT = "com.example.uao.ACTION_SHORTCUT"
    const val EXTRA_SHORTCUT_TARGET = "extra_shortcut_target"

    fun resolveTarget(intent: Intent?): UaoLaunchTarget? {
        if (intent == null) return null
        val direct = intent.getStringExtra(EXTRA_SHORTCUT_TARGET)
        if (!direct.isNullOrBlank()) {
            return UaoLaunchTarget.fromWireValue(direct)
        }
        return when (intent.action) {
            ACTION_SHORTCUT -> UaoLaunchTarget.QUICK_ACTIONS
            else -> null
        }
    }

    fun buildLaunchIntent(context: Context, target: UaoLaunchTarget): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = ACTION_SHORTCUT
            putExtra(EXTRA_SHORTCUT_TARGET, target.wireValue)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
}
