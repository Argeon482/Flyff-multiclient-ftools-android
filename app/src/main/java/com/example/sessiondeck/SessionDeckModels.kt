package com.example.sessiondeck

import android.content.Context
import android.content.SharedPreferences
import android.os.PowerManager
import com.example.dualweb.DualWebConstants

enum class CoolingPreset(
    val label: String,
    val shortLabel: String,
    val description: String,
    val tickIntervalMs: Long,
    val resScale: Float,
    val skipDraw: Boolean,
    val fullIpcFreeze: Boolean,
    val muteAllAudio: Boolean,
    val blockAudioDownloads: Boolean,
    val cssFreeze: Boolean,
    val clampSpinTimers: Boolean
) {
    DEEP_HIBERNATION(
        label = "Deep Hibernation (30s)",
        shortLabel = "30s Deep",
        description = "0 FPS (30s tick), 50% DPR, Full WebGL State/IPC Freeze, muted audio. Lowest heat & battery.",
        tickIntervalMs = 30_000L,
        resScale = 0.50f,
        skipDraw = true,
        fullIpcFreeze = true,
        muteAllAudio = true,
        blockAudioDownloads = true,
        cssFreeze = true,
        clampSpinTimers = true
    ),
    ARCTIC_PULSE(
        label = "Arctic Pulse (10s)",
        shortLabel = "10s Arctic",
        description = "10s background tick, 50% DPR, Full WebGL State/IPC Freeze.",
        tickIntervalMs = 10_000L,
        resScale = 0.50f,
        skipDraw = true,
        fullIpcFreeze = true,
        muteAllAudio = true,
        blockAudioDownloads = true,
        cssFreeze = true,
        clampSpinTimers = true
    ),
    DEEP_FREEZE(
        label = "Deep Freeze (5s)",
        shortLabel = "5s Freeze",
        description = "5s background tick, 50% DPR, Full WebGL State/IPC Freeze.",
        tickIntervalMs = 5_000L,
        resScale = 0.50f,
        skipDraw = true,
        fullIpcFreeze = true,
        muteAllAudio = true,
        blockAudioDownloads = true,
        cssFreeze = true,
        clampSpinTimers = true
    ),
    BALANCED(
        label = "Balanced (1s)",
        shortLabel = "1s Bal",
        description = "1 FPS background tick, 75% DPR, draw skip without full IPC freeze.",
        tickIntervalMs = 1_000L,
        resScale = 0.75f,
        skipDraw = true,
        fullIpcFreeze = false,
        muteAllAudio = true,
        blockAudioDownloads = true,
        cssFreeze = true,
        clampSpinTimers = false
    ),
    LIVE_60FPS(
        label = "Live (60 FPS)",
        shortLabel = "60 FPS",
        description = "Full-speed unthrottled background rendering (highest heat).",
        tickIntervalMs = 16L,
        resScale = 1.0f,
        skipDraw = false,
        fullIpcFreeze = false,
        muteAllAudio = false,
        blockAudioDownloads = false,
        cssFreeze = false,
        clampSpinTimers = false
    )
}

enum class SlotStatus(val label: String) {
    STOPPED("Stopped"),
    LOADING("Loading"),
    ACTIVE("Active"),
    RECOVERING("Recovering"),
    THERMAL_PAUSED("Thermal Pause")
}

data class CoolingConfig(
    val preset: CoolingPreset = CoolingPreset.DEEP_HIBERNATION,
    val tickIntervalMs: Long = preset.tickIntervalMs,
    val resScale: Float = preset.resScale,
    val skipDraw: Boolean = preset.skipDraw,
    val fullIpcFreeze: Boolean = preset.fullIpcFreeze,
    val muteAllAudio: Boolean = preset.muteAllAudio,
    val blockAudioDownloads: Boolean = preset.blockAudioDownloads,
    val cssFreeze: Boolean = preset.cssFreeze,
    val clampSpinTimers: Boolean = preset.clampSpinTimers
) {
    companion object {
        fun fromPreset(preset: CoolingPreset): CoolingConfig = CoolingConfig(
            preset = preset,
            tickIntervalMs = preset.tickIntervalMs,
            resScale = preset.resScale,
            skipDraw = preset.skipDraw,
            fullIpcFreeze = preset.fullIpcFreeze,
            muteAllAudio = preset.muteAllAudio,
            blockAudioDownloads = preset.blockAudioDownloads,
            cssFreeze = preset.cssFreeze,
            clampSpinTimers = preset.clampSpinTimers
        )
    }
}

data class DeckSlotState(
    val slotIndex: Int, // 1..6
    val label: String = "Party $slotIndex",
    val status: SlotStatus = SlotStatus.STOPPED,
    val desktopUa: Boolean = false,
    val wsOpenCount: Int = 0,
    val everConnected: Boolean = false,
    val wsDisconnectedSinceMs: Long = 0L,
    val lastMessageMs: Long = 0L,
    val lastHeartbeatMs: Long = 0L,
    val lastReloadMs: Long = 0L,
    val renderCrashCount: Int = 0,
    val currentUrl: String = DualWebConstants.FLYFF_UNIVERSE_URL,
    val pageTitle: String = "",
    val pausedByThermal: Boolean = false
) {
    val isRunning: Boolean
        get() = status == SlotStatus.ACTIVE || status == SlotStatus.LOADING || status == SlotStatus.RECOVERING

    val isOnline: Boolean
        get() = status == SlotStatus.ACTIVE && wsOpenCount > 0
}

data class ThermalGovernorState(
    val autoGovernorEnabled: Boolean = true,
    val targetTempC: Float = 39.0f,
    val stage3AutoShedEnabled: Boolean = false,
    val batteryTempC: Float = 0f,
    val osThermalStatus: Int = PowerManager.THERMAL_STATUS_NONE,
    val activeStage: Int = 0, // 0 = Normal, 1 = Cool (5s), 2 = Deep (30s), 3 = Shed slots 6/5
    val pausedByThermalSlots: Set<Int> = emptySet(),
    val lastStage3ActionMs: Long = 0L
) {
    val stageLabel: String
        get() = when (activeStage) {
            1 -> "Stage 1 · Cool"
            2 -> "Stage 2 · Deep"
            3 -> "Stage 3 · Shed"
            else -> "Normal"
        }
}

data class SessionDeckState(
    val slots: List<DeckSlotState> = (1..SessionDeckConstants.SLOT_COUNT).map { DeckSlotState(slotIndex = it) },
    val viewedSlotIndex: Int? = null,
    val cooling: CoolingConfig = CoolingConfig.fromPreset(CoolingPreset.DEEP_HIBERNATION),
    val effectiveCooling: CoolingConfig = CoolingConfig.fromPreset(CoolingPreset.DEEP_HIBERNATION),
    val thermal: ThermalGovernorState = ThermalGovernorState(),
    val stealthModeActive: Boolean = false,
    val keepAliveServiceRunning: Boolean = false,
    val multiProfileSupported: Boolean = true,
    val isStaggerLaunching: Boolean = false,
    val lastStatusBanner: String? = null
) {
    val activeCount: Int get() = slots.count { it.isRunning }
    val onlineCount: Int get() = slots.count { it.isOnline }
}

object SessionDeckConstants {
    const val SLOT_COUNT = 6
    const val STAGGER_LAUNCH_DELAY_MS = 550L
    const val WATCHDOG_INTERVAL_MS = 1_000L
    const val WATCHDOG_OFFLINE_THRESHOLD_MS = 12_000L
    const val WATCHDOG_RELOAD_COOLDOWN_MS = 45_000L
    const val RENDER_CRASH_RESTART_DELAY_MS = 1_500L
    const val KEEP_ALIVE_PUMP_INTERVAL_MS = 5_000L
    const val THERMAL_HYSTERESIS_C = 1.0f
    const val STAGE_3_SHED_INTERVAL_MS = 30_000L
    const val DESKTOP_CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    val BLOCKED_AUDIO_EXTENSIONS = setOf(".mp3", ".ogg", ".wav", ".m4a", ".flac", ".aac")

    fun profileNameForSlot(slotIndex: Int): String = "slot_$slotIndex"
}

/**
 * Pure deterministic 3-stage thermal hysteresis calculator used by [SessionDeckPool]
 * and unit-tested directly.
 *
 * Hysteresis band = 1.0°C so thermal stages never flap around thresholds:
 * - Stage 1 enters at >= target°C (or OS THERMAL_STATUS_MODERATE), exits below target - 1.0°C
 * - Stage 2 enters at >= target + 2.0°C (or OS THERMAL_STATUS_SEVERE+), exits below target + 1.0°C
 * - Stage 3 (opt-in) enters at >= target + 3.5°C (or OS THERMAL_STATUS_CRITICAL+), exits at <= target + 1.0°C
 */
object ThermalGovernorCalculator {

    fun computeNextStage(
        currentStage: Int,
        batteryTempC: Float,
        osThermalStatus: Int,
        targetTempC: Float,
        autoEnabled: Boolean,
        stage3OptIn: Boolean
    ): Int {
        if (!autoEnabled) return 0
        val hasTemp = batteryTempC > 5f

        val stage3Enter = stage3OptIn && (
            (hasTemp && batteryTempC >= targetTempC + 3.5f) ||
                osThermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL
            )
        val stage2Enter = (hasTemp && batteryTempC >= targetTempC + 2.0f) ||
            osThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        val stage1Enter = (hasTemp && batteryTempC >= targetTempC) ||
            osThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE

        return when {
            stage3Enter -> 3
            currentStage == 3 && stage3OptIn && hasTemp && batteryTempC > targetTempC + SessionDeckConstants.THERMAL_HYSTERESIS_C -> 3
            stage2Enter -> 2
            currentStage >= 2 && hasTemp && batteryTempC > targetTempC + SessionDeckConstants.THERMAL_HYSTERESIS_C -> 2
            stage1Enter -> 1
            currentStage >= 1 && hasTemp && batteryTempC > targetTempC - SessionDeckConstants.THERMAL_HYSTERESIS_C -> 1
            else -> 0
        }
    }

    fun applyThermalOverride(base: CoolingConfig, activeStage: Int): CoolingConfig = when (activeStage) {
        1 -> base.copy(
            tickIntervalMs = maxOf(base.tickIntervalMs, 5_000L),
            resScale = minOf(base.resScale, 0.50f),
            skipDraw = true,
            fullIpcFreeze = true,
            muteAllAudio = true,
            cssFreeze = true
        )
        2, 3 -> base.copy(
            tickIntervalMs = maxOf(base.tickIntervalMs, 30_000L),
            resScale = minOf(base.resScale, 0.50f),
            skipDraw = true,
            fullIpcFreeze = true,
            muteAllAudio = true,
            blockAudioDownloads = true,
            cssFreeze = true,
            clampSpinTimers = true
        )
        else -> base
    }
}

class SessionDeckPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadSlotLabel(slotIndex: Int): String =
        prefs.getString("slot_label_$slotIndex", null)?.takeIf { it.isNotBlank() } ?: "Party $slotIndex"

    fun saveSlotLabel(slotIndex: Int, label: String) {
        prefs.edit().putString("slot_label_$slotIndex", label.trim().ifBlank { "Party $slotIndex" }).apply()
    }

    fun loadSlotDesktopUa(slotIndex: Int): Boolean =
        prefs.getBoolean("slot_desktop_ua_$slotIndex", false)

    fun saveSlotDesktopUa(slotIndex: Int, desktopUa: Boolean) {
        prefs.edit().putBoolean("slot_desktop_ua_$slotIndex", desktopUa).apply()
    }

    fun loadCoolingConfig(): CoolingConfig {
        val presetName = prefs.getString("cooling_preset", CoolingPreset.DEEP_HIBERNATION.name)
        val preset = runCatching { CoolingPreset.valueOf(presetName ?: "") }
            .getOrDefault(CoolingPreset.DEEP_HIBERNATION)
        return CoolingConfig(
            preset = preset,
            tickIntervalMs = prefs.getLong("tick_interval_ms", preset.tickIntervalMs),
            resScale = prefs.getFloat("res_scale", preset.resScale),
            skipDraw = prefs.getBoolean("skip_draw", preset.skipDraw),
            fullIpcFreeze = prefs.getBoolean("full_ipc_freeze", preset.fullIpcFreeze),
            muteAllAudio = prefs.getBoolean("mute_all_audio", preset.muteAllAudio),
            blockAudioDownloads = prefs.getBoolean("block_audio_downloads", preset.blockAudioDownloads),
            cssFreeze = prefs.getBoolean("css_freeze", preset.cssFreeze),
            clampSpinTimers = prefs.getBoolean("clamp_spin_timers", preset.clampSpinTimers)
        )
    }

    fun saveCoolingConfig(config: CoolingConfig) {
        prefs.edit()
            .putString("cooling_preset", config.preset.name)
            .putLong("tick_interval_ms", config.tickIntervalMs)
            .putFloat("res_scale", config.resScale)
            .putBoolean("skip_draw", config.skipDraw)
            .putBoolean("full_ipc_freeze", config.fullIpcFreeze)
            .putBoolean("mute_all_audio", config.muteAllAudio)
            .putBoolean("block_audio_downloads", config.blockAudioDownloads)
            .putBoolean("css_freeze", config.cssFreeze)
            .putBoolean("clamp_spin_timers", config.clampSpinTimers)
            .apply()
    }

    fun loadThermalAutoEnabled(): Boolean = prefs.getBoolean("thermal_auto_enabled", true)
    fun loadThermalTargetTemp(): Float = prefs.getFloat("thermal_target_temp", 39.0f).coerceIn(34.0f, 46.0f)
    fun loadStage3AutoShed(): Boolean = prefs.getBoolean("thermal_stage3_shed", false)

    fun saveThermalSettings(autoEnabled: Boolean, targetTempC: Float, stage3AutoShed: Boolean) {
        prefs.edit()
            .putBoolean("thermal_auto_enabled", autoEnabled)
            .putFloat("thermal_target_temp", targetTempC.coerceIn(34.0f, 46.0f))
            .putBoolean("thermal_stage3_shed", stage3AutoShed)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "flyff_session_deck_prefs_v1"
    }
}
