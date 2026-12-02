package com.example.flyff

import android.view.KeyEvent
import com.example.dualweb.DualLayoutMode
import com.example.model.KeyboardKeyCatalog
import com.example.model.WebViewTarget
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class SkillCategory(val displayLabel: String, val shortLabel: String) {
    HEAL("Heal", "Heal"),
    PARTY_BUFF("Party Buff", "Buff"),
    SELF_BUFF("Self Buff", "Self"),
    HP_POT("HP Food / Pot", "HP Pot"),
    MP_POT("MP Pot / Refresher", "MP Pot"),
    FP_POT("FP Vital Drink", "FP Pot"),
    ATTACK_AOE("Attack / AoE", "Attack"),
    COOLDOWN_SKILL("Timed Cooldown Skill", "CD Skill"),
    UTILITY("Utility / Other", "Util")
}

@Serializable
enum class VitalType(val displayLabel: String, val shortLabel: String) {
    HP("HP Bar", "HP"),
    MP("MP Bar", "MP"),
    FP("FP Bar", "FP")
}

@Serializable
enum class TaskbarGroupKey(
    val displayLabel: String,
    val shortLabel: String,
    val metaState: Int
) {
    MAIN_1_0("Main Bar (1–0)", "1–0", 0),
    ALT_1_0("2nd Bar (Alt+1–0)", "Alt+1–0", KeyEvent.META_ALT_ON),
    CTRL_1_0("3rd Bar (Ctrl+1–0)", "Ctrl+1–0", KeyEvent.META_CTRL_ON)
}

@Serializable
data class RectSpec(
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
    val normLeft: Float = 0f,
    val normTop: Float = 0f,
    val normRight: Float = 0f,
    val normBottom: Float = 0f
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val isValid: Boolean get() = width > 2 && height > 2

    fun toAndroidRect(screenW: Int, screenH: Int): android.graphics.Rect {
        if (normRight > normLeft && normBottom > normTop && screenW > 0 && screenH > 0) {
            return android.graphics.Rect(
                (normLeft * screenW).toInt().coerceIn(0, screenW - 1),
                (normTop * screenH).toInt().coerceIn(0, screenH - 1),
                (normRight * screenW).toInt().coerceIn(1, screenW),
                (normBottom * screenH).toInt().coerceIn(1, screenH)
            )
        }
        return android.graphics.Rect(
            left.coerceIn(0, (screenW - 1).coerceAtLeast(0)),
            top.coerceIn(0, (screenH - 1).coerceAtLeast(0)),
            right.coerceIn(1, screenW.coerceAtLeast(1)),
            bottom.coerceIn(1, screenH.coerceAtLeast(1))
        )
    }

    companion object {
        fun fromPixels(
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
            screenW: Int,
            screenH: Int
        ): RectSpec {
            val safeW = screenW.coerceAtLeast(1).toFloat()
            val safeH = screenH.coerceAtLeast(1).toFloat()
            val l = left.coerceIn(0, screenW)
            val t = top.coerceIn(0, screenH)
            val r = right.coerceIn(l, screenW)
            val b = bottom.coerceIn(t, screenH)
            return RectSpec(
                left = l,
                top = t,
                right = r,
                bottom = b,
                normLeft = l / safeW,
                normTop = t / safeH,
                normRight = r / safeW,
                normBottom = b / safeH
            )
        }
    }
}

@Serializable
data class PointSpec(
    val x: Int = 0,
    val y: Int = 0,
    val normX: Float = 0f,
    val normY: Float = 0f
) {
    val isValid: Boolean get() = (normX > 0f && normY > 0f) || (x > 0 && y > 0)

    fun toScreenPoint(screenW: Int, screenH: Int): Pair<Float, Float> {
        if (normX > 0f && normY > 0f && screenW > 0 && screenH > 0) {
            return (normX * screenW).coerceIn(0f, (screenW - 1).toFloat()) to
                (normY * screenH).coerceIn(0f, (screenH - 1).toFloat())
        }
        return x.toFloat().coerceIn(0f, (screenW - 1).coerceAtLeast(0).toFloat()) to
            y.toFloat().coerceIn(0f, (screenH - 1).coerceAtLeast(0).toFloat())
    }

    companion object {
        fun fromPixels(x: Int, y: Int, screenW: Int, screenH: Int): PointSpec {
            val safeW = screenW.coerceAtLeast(1)
            val safeH = screenH.coerceAtLeast(1)
            val cx = x.coerceIn(0, safeW - 1)
            val cy = y.coerceIn(0, safeH - 1)
            return PointSpec(
                x = cx,
                y = cy,
                normX = cx.toFloat() / safeW.toFloat(),
                normY = cy.toFloat() / safeH.toFloat()
            )
        }

        fun fromNormalized(normX: Float, normY: Float, screenW: Int, screenH: Int): PointSpec {
            val nx = normX.coerceIn(0.001f, 0.999f)
            val ny = normY.coerceIn(0.001f, 0.999f)
            val safeW = screenW.coerceAtLeast(1)
            val safeH = screenH.coerceAtLeast(1)
            return PointSpec(
                x = (nx * safeW).toInt().coerceIn(0, safeW - 1),
                y = (ny * safeH).toInt().coerceIn(0, safeH - 1),
                normX = nx,
                normY = ny
            )
        }
    }
}

@Serializable
enum class BuffScope(val displayLabel: String, val shortLabel: String) {
    PARTY_TARGETED("Party / Targeted", "Party"),
    SELF_ONLY("Self Only (No Deselect)", "Self")
}

@Serializable
data class BarCalibrationSpec(
    val vitalType: VitalType,
    val rect: RectSpec,
    val referenceHue: Float = when (vitalType) {
        VitalType.HP -> 4f
        VitalType.MP -> 212f
        VitalType.FP -> 115f
    },
    val minSaturation: Float = 0.28f,
    val minValue: Float = 0.24f
)

@Serializable
data class CharacterHudRegions(
    val owner: WebViewTarget = WebViewTarget.ACCOUNT_1,
    val paneRect: RectSpec = RectSpec(),
    val hpBar: BarCalibrationSpec? = null,
    val mpBar: BarCalibrationSpec? = null,
    val fpBar: BarCalibrationSpec? = null,
    val buffGridRegion: RectSpec = RectSpec(),
    val estimatedTileWidth: Int = 44,
    val estimatedTileHeight: Int = 44,
    val buffToggleTap: PointSpec? = null,
    val partyLeaderTap: PointSpec? = null,
    val targetBarRegion: RectSpec? = null
) {
    fun barFor(type: VitalType): BarCalibrationSpec? = when (type) {
        VitalType.HP -> hpBar
        VitalType.MP -> mpBar
        VitalType.FP -> fpBar
    }
}

@Serializable
data class LayoutHudCalibration(
    val layoutMode: DualLayoutMode = DualLayoutMode.SPLIT_50_50,
    val screenWidth: Int = 1080,
    val screenHeight: Int = 1920,
    val charHuds: Map<WebViewTarget, CharacterHudRegions> = emptyMap(),
    val attackToggleRegion: RectSpec? = null,
    val attackToggleTemplateId: String? = null,
    val capturedAt: Long = System.currentTimeMillis()
)

@Serializable
data class ScannedSkillKey(
    val id: String = UUID.randomUUID().toString(),
    val owner: WebViewTarget = WebViewTarget.ACCOUNT_2,
    val label: String = "Skill",
    val category: SkillCategory = SkillCategory.PARTY_BUFF,
    val keyCode: Int = KeyEvent.KEYCODE_1,
    val keyLabel: String = "1",
    val metaState: Int = 0,
    val barPage: Int? = null,
    val groupKey: TaskbarGroupKey = TaskbarGroupKey.MAIN_1_0,
    val slotIndex: Int = 0,
    val iconTemplateId: String? = null
) {
    fun formattedKeyBinding(): String {
        val pagePrefix = barPage?.let { "F$it→" } ?: ""
        val modPrefix = KeyboardKeyCatalog.formatMetaPrefix(metaState)
        val resolvedKey = keyLabel.ifBlank { KeyboardKeyCatalog.labelForKeyCode(keyCode) }
        return "$pagePrefix$modPrefix$resolvedKey"
    }

    fun shortBadge(): String = "${owner.shortLabel}·${formattedKeyBinding()}"

    companion object {
        fun keyCodeForSlotIndex(slotIndex: Int): Pair<Int, String> = when (slotIndex) {
            0 -> KeyEvent.KEYCODE_1 to "1"
            1 -> KeyEvent.KEYCODE_2 to "2"
            2 -> KeyEvent.KEYCODE_3 to "3"
            3 -> KeyEvent.KEYCODE_4 to "4"
            4 -> KeyEvent.KEYCODE_5 to "5"
            5 -> KeyEvent.KEYCODE_6 to "6"
            6 -> KeyEvent.KEYCODE_7 to "7"
            7 -> KeyEvent.KEYCODE_8 to "8"
            8 -> KeyEvent.KEYCODE_9 to "9"
            else -> KeyEvent.KEYCODE_0 to "0"
        }

        fun keyCodeForFPage(page: Int): Int =
            KeyEvent.KEYCODE_F1 + (page.coerceIn(1, 9) - 1)
    }
}

@Serializable
data class ActiveBuffDefinition(
    val id: String = UUID.randomUUID().toString(),
    val targetChar: WebViewTarget = WebViewTarget.ACCOUNT_1,
    val label: String = "Buff",
    val perLayoutTemplateIds: Map<DualLayoutMode, String> = emptyMap(),
    val previewTemplateId: String? = null,
    val lastDetectedSeconds: Int? = null
) {
    fun templateIdForLayout(layout: DualLayoutMode): String? =
        perLayoutTemplateIds[layout] ?: perLayoutTemplateIds.values.firstOrNull() ?: previewTemplateId
}

@Serializable
data class BuffKeyLink(
    val id: String = UUID.randomUUID().toString(),
    val skillKeyId: String,
    val activeBuffId: String,
    val refreshBelowSec: Int = 90,
    val priority: Int = 10,
    val castGuardMs: Long = 180L,
    val requiresSafeHp: Boolean = true,
    val minConfidencePct: Int = 74,
    val buffScope: BuffScope = BuffScope.PARTY_TARGETED,
    val doubleCastIfMissing: Boolean = false,
    val enabled: Boolean = true
) {
    companion object {
        fun isMentalSignName(label: String?): Boolean {
            if (label.isNullOrBlank()) return false
            val norm = label.lowercase().replace(Regex("[^a-z0-9]"), "")
            return norm.contains("mentalsign")
        }

        fun defaultScopeForSkill(skill: ScannedSkillKey?): BuffScope =
            if (skill?.category == SkillCategory.SELF_BUFF) BuffScope.SELF_ONLY else BuffScope.PARTY_TARGETED
    }
}

@Serializable
data class HealRuleConfig(
    val enabled: Boolean = true,
    val targetChar: WebViewTarget = WebViewTarget.ACCOUNT_1,
    val healSkillKeyId: String? = null, // General / Gathering heal (ATK OFF, e.g. Normal Heal)
    val attackHealSkillKeyId: String? = null, // Attacking heal (ATK ON, e.g. Heal Rain)
    val triggerBelowPct: Int = 85,
    val safeBuffMinHpPct: Int = 92,
    val healCadenceMs: Long = 60L,
    val postHealStabilizeChecks: Int = 2,
    val secondaryEnabled: Boolean = false,
    val secondaryTargetChar: WebViewTarget = WebViewTarget.ACCOUNT_2,
    val secondaryHealSkillKeyId: String? = null,
    val secondaryTriggerBelowPct: Int = 78
) {
    fun effectiveHealSkillId(combatActive: Boolean): String? = if (combatActive) {
        attackHealSkillKeyId ?: healSkillKeyId
    } else {
        healSkillKeyId ?: attackHealSkillKeyId
    }
}

@Serializable
data class VitalTriggerRule(
    val id: String = UUID.randomUUID().toString(),
    val targetChar: WebViewTarget = WebViewTarget.ACCOUNT_1,
    val vitalType: VitalType = VitalType.MP,
    val triggerBelowPct: Int = 40,
    val skillKeyId: String? = null,
    val cooldownMs: Long = 350L,
    val enabled: Boolean = true
)

@Serializable
data class CooldownSkillRule(
    val id: String = UUID.randomUUID().toString(),
    val skillKeyId: String,
    val cooldownMs: Long = 8000L,
    val onlyWhenCombatActive: Boolean = true,
    val onlyWhenSafeHp: Boolean = true,
    val enabled: Boolean = true
)

@Serializable
data class CombatSkillRule(
    val id: String = UUID.randomUUID().toString(),
    val skillKeyId: String,
    val priority: Int = 10,
    val cooldownMs: Long = 0L,
    val castDelayMs: Long = DEFAULT_CAST_DELAY_MS,
    val requiresTarget: Boolean = true,
    val enabled: Boolean = true
) {
    companion object {
        const val DEFAULT_CAST_DELAY_MS = 500L
        const val MIN_CAST_DELAY_MS = 50L
        const val MAX_CAST_DELAY_MS = 10_000L
    }
}

@Serializable
data class CombatRotationConfig(
    val enabled: Boolean = false,
    val useScreenToggleMatch: Boolean = false,
    val manualCombatEnabled: Boolean = false,
    val toggleMinConfidencePct: Int = 85,
    val attackSkillKeyIds: List<String> = emptyList(),
    val attackSkills: List<CombatSkillRule> = emptyList(),
    val defaultCastDelayMs: Long = CombatSkillRule.DEFAULT_CAST_DELAY_MS,
    val attackIntervalMs: Long = 80L,
    val cooldownSkills: List<CooldownSkillRule> = emptyList()
) {
    /**
     * Resolves ordered per-skill attack rules. Uses explicit [attackSkills] when configured,
     * falling back gracefully to legacy [attackSkillKeyIds] or ATTACK_AOE keys with the
     * profile's [defaultCastDelayMs] so older saved profiles work seamlessly.
     */
    fun effectiveAttackRules(allSkillKeys: List<ScannedSkillKey>): List<CombatSkillRule> {
        if (attackSkills.isNotEmpty()) {
            return attackSkills.sortedBy { it.priority }
        }
        val legacyIds = attackSkillKeyIds.ifEmpty {
            allSkillKeys.filter { it.category == SkillCategory.ATTACK_AOE }.map { it.id }
        }
        return legacyIds.mapIndexed { idx, keyId ->
            CombatSkillRule(
                id = "legacy_$keyId",
                skillKeyId = keyId,
                priority = (idx + 1) * 10,
                cooldownMs = 0L,
                castDelayMs = defaultCastDelayMs.coerceIn(
                    CombatSkillRule.MIN_CAST_DELAY_MS,
                    CombatSkillRule.MAX_CAST_DELAY_MS
                ),
                requiresTarget = true,
                enabled = true
            )
        }
    }
}

@Serializable
data class FlyffProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Flyff Smart Profile",
    val char1Label: String = "Fighter (A1)",
    val char2Label: String = "Buffer / RM (A2)",
    val pollingIntervalMs: Long = 45L,
    val buffScanIntervalMs: Long = 1500L,
    val minBuffRecastSec: Int = 480,
    val enableAttackerBuffing: Boolean = true,
    val enableBufferBuffing: Boolean = true,
    val bufferBuffsPerWave: Int = 2,
    val schemaVersion: Int = 1,
    val skillKeys: List<ScannedSkillKey> = emptyList(),
    val activeBuffs: List<ActiveBuffDefinition> = emptyList(),
    val buffLinks: List<BuffKeyLink> = emptyList(),
    val layouts: Map<DualLayoutMode, LayoutHudCalibration> = emptyMap(),
    val healRule: HealRuleConfig = HealRuleConfig(),
    val vitalTriggers: List<VitalTriggerRule> = emptyList(),
    val combatConfig: CombatRotationConfig = CombatRotationConfig(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun skillById(id: String?): ScannedSkillKey? =
        if (id == null) null else skillKeys.firstOrNull { it.id == id }

    fun buffById(id: String?): ActiveBuffDefinition? =
        if (id == null) null else activeBuffs.firstOrNull { it.id == id }

    fun attackerChar(): WebViewTarget = healRule.targetChar

    fun bufferChar(): WebViewTarget =
        if (healRule.targetChar == WebViewTarget.ACCOUNT_1) WebViewTarget.ACCOUNT_2 else WebViewTarget.ACCOUNT_1

    fun calibratedLayoutsSummary(): String {
        if (layouts.isEmpty()) return "No HUD calibrated"
        return layouts.keys.joinToString(" · ") { it.shortLabel }
    }

    /**
     * Upgrades older schema profiles while preserving any user-customized timings and rules.
     */
    fun migrateIfNeeded(): FlyffProfile {
        if (schemaVersion >= CURRENT_SCHEMA_VERSION) return this
        var p = this
        if (p.schemaVersion < 2) {
            p = p.copy(
                pollingIntervalMs = if (p.pollingIntervalMs == 160L) 45L else p.pollingIntervalMs,
                buffScanIntervalMs = if (p.buffScanIntervalMs == 1000L) 1500L else p.buffScanIntervalMs,
                healRule = p.healRule.copy(
                    healCadenceMs = if (p.healRule.healCadenceMs == 220L) 60L else p.healRule.healCadenceMs
                ),
                vitalTriggers = p.vitalTriggers.map { rule ->
                    if (rule.cooldownMs == 1500L) rule.copy(cooldownMs = 350L) else rule
                },
                buffLinks = p.buffLinks.map { link ->
                    link.copy(
                        castGuardMs = if (link.castGuardMs == 950L) 180L else link.castGuardMs,
                        minConfidencePct = if (link.minConfidencePct == 82) 74 else link.minConfidencePct
                    )
                },
                combatConfig = p.combatConfig.copy(
                    attackIntervalMs = if (p.combatConfig.attackIntervalMs == 350L) 80L else p.combatConfig.attackIntervalMs
                )
            )
        }
        if (p.schemaVersion < 3) {
            val migratedBuffLinks = p.buffLinks.map { link ->
                val skill = p.skillById(link.skillKeyId)
                val buff = p.buffById(link.activeBuffId)
                val isMental = link.doubleCastIfMissing ||
                    BuffKeyLink.isMentalSignName(skill?.label) ||
                    BuffKeyLink.isMentalSignName(buff?.label)
                val inferredScope = if (skill?.category == SkillCategory.SELF_BUFF) {
                    BuffScope.SELF_ONLY
                } else {
                    link.buffScope
                }
                link.copy(
                    buffScope = inferredScope,
                    doubleCastIfMissing = isMental
                )
            }
            val migratedCombat = if (p.combatConfig.attackSkills.isEmpty() && p.combatConfig.attackSkillKeyIds.isNotEmpty()) {
                val rules = p.combatConfig.attackSkillKeyIds.mapIndexed { idx, keyId ->
                    CombatSkillRule(
                        skillKeyId = keyId,
                        priority = (idx + 1) * 10,
                        cooldownMs = 0L,
                        castDelayMs = p.combatConfig.defaultCastDelayMs.coerceIn(
                            CombatSkillRule.MIN_CAST_DELAY_MS,
                            CombatSkillRule.MAX_CAST_DELAY_MS
                        ),
                        requiresTarget = true,
                        enabled = true
                    )
                }
                p.combatConfig.copy(attackSkills = rules)
            } else {
                p.combatConfig
            }
            p = p.copy(
                buffLinks = migratedBuffLinks,
                combatConfig = migratedCombat
            )
        }
        return p.copy(schemaVersion = CURRENT_SCHEMA_VERSION)
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 3
    }
}

object FlyffLabelPresets {
    val quickSkillLabels: List<Pair<String, SkillCategory>> = listOf(
        "Heal" to SkillCategory.HEAL,
        "Heal Rain" to SkillCategory.HEAL,
        "Haste" to SkillCategory.PARTY_BUFF,
        "Patience" to SkillCategory.PARTY_BUFF,
        "Quick Step" to SkillCategory.PARTY_BUFF,
        "Mental Sign" to SkillCategory.PARTY_BUFF,
        "Heap Up" to SkillCategory.PARTY_BUFF,
        "Cat's Reflex" to SkillCategory.PARTY_BUFF,
        "Protect" to SkillCategory.PARTY_BUFF,
        "Cannon Ball" to SkillCategory.PARTY_BUFF,
        "Spirit Fortune" to SkillCategory.PARTY_BUFF,
        "Beef Up" to SkillCategory.PARTY_BUFF,
        "Accuracy" to SkillCategory.PARTY_BUFF,
        "Holycross" to SkillCategory.COOLDOWN_SKILL,
        "Crucio" to SkillCategory.SELF_BUFF,
        "Prevention" to SkillCategory.PARTY_BUFF,
        "HP Food" to SkillCategory.HP_POT,
        "MP Pot" to SkillCategory.MP_POT,
        "FP Pot" to SkillCategory.FP_POT,
        "AoE Attack" to SkillCategory.ATTACK_AOE,
        "Single Attack" to SkillCategory.ATTACK_AOE
    )

    val quickBuffLabels: List<String> = listOf(
        "Haste",
        "Patience",
        "Quick Step",
        "Mental Sign",
        "Heap Up",
        "Cat's Reflex",
        "Protect",
        "Cannon Ball",
        "Spirit Fortune",
        "Beef Up",
        "Accuracy",
        "Crucio",
        "Prevention",
        "Stonehand",
        "GT"
    )
}
