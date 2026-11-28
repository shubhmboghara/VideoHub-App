package com.videhub.ui.theme

import android.content.Context
import com.videhub.data.SettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

enum class AppThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    companion object {
        fun fromString(value: String): AppThemeMode {
            return try {
                valueOf(value.uppercase())
            } catch (_: Exception) {
                SYSTEM
            }
        }
    }
}

object ThemeManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initialized = AtomicBoolean(false)

    private val _themeMode = MutableStateFlow(AppThemeMode.SYSTEM)
    val themeMode: StateFlow<AppThemeMode> = _themeMode.asStateFlow()

    private val _isDarkMode = MutableStateFlow(false)
    val isDarkMode: StateFlow<Boolean> = _isDarkMode.asStateFlow()

    private val _isAmoledMode = MutableStateFlow(false)
    val isAmoledMode: StateFlow<Boolean> = _isAmoledMode.asStateFlow()

    private fun isSystemDark(context: Context): Boolean {
        val uiMode = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        return uiMode == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    fun resolveIsDark(mode: AppThemeMode, systemInDark: Boolean): Boolean = when (mode) {
        AppThemeMode.SYSTEM -> systemInDark
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }

    fun init(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        scope.launch {
            SettingsManager.getThemeMode(appCtx).collect { modeStr ->
                val mode = AppThemeMode.fromString(modeStr)
                _themeMode.value = mode
                _isDarkMode.value = resolveIsDark(mode, isSystemDark(appCtx))
            }
        }
        scope.launch {
            SettingsManager.getIsAmoledMode(appCtx).collect { isAmoled ->
                _isAmoledMode.value = isAmoled
            }
        }
    }

    fun setThemeMode(context: Context, mode: AppThemeMode) {
        val appCtx = context.applicationContext
        _themeMode.value = mode
        _isDarkMode.value = resolveIsDark(mode, isSystemDark(appCtx))
        scope.launch {
            SettingsManager.setThemeMode(appCtx, mode.name)
        }
    }

    fun setDarkMode(context: Context, isDark: Boolean) {
        setThemeMode(context, if (isDark) AppThemeMode.DARK else AppThemeMode.LIGHT)
    }

    fun setAmoledMode(context: Context, isAmoled: Boolean) {
        val appCtx = context.applicationContext
        _isAmoledMode.value = isAmoled
        scope.launch {
            SettingsManager.setIsAmoledMode(appCtx, isAmoled)
        }
    }
}
