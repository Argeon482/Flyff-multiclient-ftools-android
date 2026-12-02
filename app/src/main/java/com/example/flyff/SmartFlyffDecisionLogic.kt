package com.example.flyff

import com.example.model.WebViewTarget

data class BufferWavePick(
    val link: BuffKeyLink,
    val status: BuffRuntimeStatus,
    val skill: ScannedSkillKey,
    val isMentalSign: Boolean,
    val requiresDoubleCast: Boolean
)

/**
 * Pure, deterministic scheduling rules for SmartFlyffEngine:
 * - Dual-mode Healing selection (Attacking Heal when ATK ON vs General/Gathering Heal when ATK OFF)
 * - Priority + Cooldown + Per-Skill Cast Delay + Target-Selected Attack Rotation
 * - Safe Buffer Self-Buff wave ordering (Mental Sign priority & x2-when-expired rule)
 * - Direct (non-deselect) Buff selection (Attacker buffs & Self-Only buffer buffs when ATK OFF & HP safe)
 */
object SmartFlyffDecisionLogic {

    fun selectPrimaryHealSkill(
        profile: FlyffProfile,
        combatActive: Boolean
    ): ScannedSkillKey? {
        val desiredId = profile.healRule.effectiveHealSkillId(combatActive)
        return profile.skillById(desiredId)
            ?: profile.skillById(profile.healRule.healSkillKeyId)
            ?: profile.skillById(profile.healRule.attackHealSkillKeyId)
            ?: profile.skillKeys.firstOrNull { it.category == SkillCategory.HEAL }
    }

    fun selectNextAttackSkill(
        profile: FlyffProfile,
        targetSelected: Boolean,
        lastAttackSkillMs: Map<String, Long>,
        nextAttackAllowedMs: Long,
        nowMs: Long,
        a1ChatPaused: Boolean = false
    ): Pair<CombatSkillRule, ScannedSkillKey>? {
        if (nowMs < nextAttackAllowedMs) return null
        val orderedRules = profile.combatConfig.effectiveAttackRules(profile.skillKeys)
        for (rule in orderedRules) {
            if (!rule.enabled) continue
            if (!targetSelected && rule.requiresTarget) continue
            val skill = profile.skillById(rule.skillKeyId) ?: continue
            if (a1ChatPaused && skill.owner == WebViewTarget.ACCOUNT_1) continue
            val lastUsed = lastAttackSkillMs[rule.id] ?: 0L
            val cdMs = rule.cooldownMs.coerceAtLeast(0L)
            if (lastUsed > 0L && cdMs > 0L && (nowMs - lastUsed) < cdMs) continue
            return rule to skill
        }
        return null
    }

    fun isMentalSignBuffLink(link: BuffKeyLink, profile: FlyffProfile): Boolean {
        if (link.doubleCastIfMissing) return true
        val skill = profile.skillById(link.skillKeyId)
        val buff = profile.buffById(link.activeBuffId)
        return BuffKeyLink.isMentalSignName(skill?.label) || BuffKeyLink.isMentalSignName(buff?.label)
    }

    /**
     * Picks the highest-priority PARTY_TARGETED buff due on the buffer character during an
     * ATK de-toggle self-buff wave.
     *
     * Rules:
     * - Mental Sign is ALWAYS prioritized first when due because all buffs scale on INT.
     * - If Mental Sign is expired/missing (`!status.detected`), `requiresDoubleCast = true`
     *   (uses both slots of the 2-cast wave). If Mental Sign is still active (`status.detected`),
     *   `requiresDoubleCast = false` (1 cast, leaving room for 1 more buff in the wave).
     */
    fun selectNextBufferTargetedWaveBuff(
        profile: FlyffProfile,
        statuses: Map<String, BuffRuntimeStatus>,
        lastBuffCastMs: Map<String, Long>,
        minRecastMs: Long,
        safeForBuff: Boolean,
        nowMs: Long,
        a1ChatPaused: Boolean = false
    ): BufferWavePick? {
        if (!profile.enableBufferBuffing) return null
        val bufferTarget = profile.bufferChar()
        val candidates = mutableListOf<BufferWavePick>()

        for (link in profile.buffLinks) {
            if (!link.enabled) continue
            if (link.buffScope != BuffScope.PARTY_TARGETED) continue
            if (link.requiresSafeHp && !safeForBuff) continue
            val buffDef = profile.buffById(link.activeBuffId) ?: continue
            if (buffDef.targetChar != bufferTarget) continue
            val lastCast = lastBuffCastMs[link.id] ?: 0L
            if (lastCast > 0L && (nowMs - lastCast) < minRecastMs) continue
            val status = statuses[link.id] ?: continue
            if (!status.needsRefresh) continue
            val skill = profile.skillById(link.skillKeyId) ?: continue
            if (a1ChatPaused && skill.owner == WebViewTarget.ACCOUNT_1) continue
            val isMental = isMentalSignBuffLink(link, profile)
            candidates.add(
                BufferWavePick(
                    link = link,
                    status = status,
                    skill = skill,
                    isMentalSign = isMental,
                    requiresDoubleCast = isMental && !status.detected
                )
            )
        }
        if (candidates.isEmpty()) return null

        return candidates.sortedWith(
            compareBy<BufferWavePick>(
                { !it.isMentalSign }, // Mental Sign ALWAYS first
                { it.status.detected }, // Missing before expiring
                { it.status.remainingSeconds ?: Int.MAX_VALUE },
                { it.link.priority }
            )
        ).first()
    }

    /**
     * Picks the next direct buff that does NOT require deselecting the party leader:
     * - Attacker buffs (when [FlyffProfile.enableAttackerBuffing] is ON, ATK is OFF, and HP is safe)
     * - Buffer SELF_ONLY buffs (when [FlyffProfile.enableBufferBuffing] is ON, ATK is OFF, and HP is safe)
     *
     * Targeted buffer buffs (`PARTY_TARGETED` on `bufferChar`) are excluded here because they
     * execute exclusively via the ATK de-toggle wave.
     */
    fun selectNextDirectBuffToCast(
        profile: FlyffProfile,
        statuses: Map<String, BuffRuntimeStatus>,
        lastBuffCastMs: Map<String, Long>,
        minRecastMs: Long,
        combatActive: Boolean,
        safeForBuff: Boolean,
        nowMs: Long,
        a1ChatPaused: Boolean = false
    ): Triple<BuffKeyLink, BuffRuntimeStatus, ScannedSkillKey>? {
        if (combatActive) return null
        val attackerTarget = profile.attackerChar()
        val bufferTarget = profile.bufferChar()
        val candidates = mutableListOf<Triple<BuffKeyLink, BuffRuntimeStatus, ScannedSkillKey>>()

        for (link in profile.buffLinks) {
            if (!link.enabled) continue
            if (link.requiresSafeHp && !safeForBuff) continue
            val buffDef = profile.buffById(link.activeBuffId) ?: continue

            val allowed = when (buffDef.targetChar) {
                attackerTarget -> profile.enableAttackerBuffing
                bufferTarget -> profile.enableBufferBuffing && link.buffScope == BuffScope.SELF_ONLY
                else -> profile.enableAttackerBuffing
            }
            if (!allowed) continue

            val lastCast = lastBuffCastMs[link.id] ?: 0L
            if (lastCast > 0L && (nowMs - lastCast) < minRecastMs) continue
            val status = statuses[link.id] ?: continue
            if (!status.needsRefresh) continue
            val skill = profile.skillById(link.skillKeyId) ?: continue
            if (a1ChatPaused && skill.owner == WebViewTarget.ACCOUNT_1) continue
            candidates.add(Triple(link, status, skill))
        }
        if (candidates.isEmpty()) return null

        // Missing buffs first, then lowest remaining seconds, then priority
        return candidates.sortedWith(
            compareBy<Triple<BuffKeyLink, BuffRuntimeStatus, ScannedSkillKey>>(
                { it.second.detected },
                { it.second.remainingSeconds ?: Int.MAX_VALUE },
                { it.first.priority }
            )
        ).first()
    }
}
