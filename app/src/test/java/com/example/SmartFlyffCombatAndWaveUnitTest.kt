package com.example

import android.view.KeyEvent
import com.example.dualweb.DualLayoutMode
import com.example.flyff.ActiveBuffDefinition
import com.example.flyff.BarCalibrationSpec
import com.example.flyff.BuffKeyLink
import com.example.flyff.BuffRuntimeStatus
import com.example.flyff.BuffScope
import com.example.flyff.CharacterHudRegions
import com.example.flyff.CombatRotationConfig
import com.example.flyff.CombatSkillRule
import com.example.flyff.FlyffMacroCompiler
import com.example.flyff.FlyffProfile
import com.example.flyff.HealRuleConfig
import com.example.flyff.LayoutHudCalibration
import com.example.flyff.PointSpec
import com.example.flyff.RectSpec
import com.example.flyff.ScannedSkillKey
import com.example.flyff.SkillCategory
import com.example.flyff.SmartFlyffDecisionLogic
import com.example.flyff.VitalType
import com.example.model.DelayStep
import com.example.model.WebViewTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartFlyffCombatAndWaveUnitTest {

    private fun buildSampleProfile(
        enableAttackerBuffing: Boolean = true,
        enableBufferBuffing: Boolean = true,
        attackSkills: List<CombatSkillRule> = emptyList(),
        buffLinks: List<BuffKeyLink> = emptyList(),
        activeBuffs: List<ActiveBuffDefinition> = emptyList(),
        extraSkills: List<ScannedSkillKey> = emptyList(),
        healRule: HealRuleConfig = HealRuleConfig(
            enabled = true,
            targetChar = WebViewTarget.ACCOUNT_1,
            healSkillKeyId = "k_normal_heal",
            attackHealSkillKeyId = "k_heal_rain"
        )
    ): FlyffProfile {
        val baseSkills = listOf(
            ScannedSkillKey(
                id = "k_normal_heal",
                owner = WebViewTarget.ACCOUNT_2,
                label = "Heal",
                category = SkillCategory.HEAL,
                keyCode = KeyEvent.KEYCODE_1,
                keyLabel = "1"
            ),
            ScannedSkillKey(
                id = "k_heal_rain",
                owner = WebViewTarget.ACCOUNT_2,
                label = "Heal Rain",
                category = SkillCategory.HEAL,
                keyCode = KeyEvent.KEYCODE_2,
                keyLabel = "2"
            ),
            ScannedSkillKey(
                id = "k_atk_targeted",
                owner = WebViewTarget.ACCOUNT_1,
                label = "Merkaba",
                category = SkillCategory.ATTACK_AOE,
                keyCode = KeyEvent.KEYCODE_3,
                keyLabel = "3"
            ),
            ScannedSkillKey(
                id = "k_atk_notarget",
                owner = WebViewTarget.ACCOUNT_1,
                label = "Psychic Square",
                category = SkillCategory.ATTACK_AOE,
                keyCode = KeyEvent.KEYCODE_4,
                keyLabel = "4"
            ),
            ScannedSkillKey(
                id = "k_atk_fast",
                owner = WebViewTarget.ACCOUNT_1,
                label = "Quick Hit",
                category = SkillCategory.ATTACK_AOE,
                keyCode = KeyEvent.KEYCODE_5,
                keyLabel = "5"
            ),
            ScannedSkillKey(
                id = "k_mental",
                owner = WebViewTarget.ACCOUNT_2,
                label = "Mental Sign",
                category = SkillCategory.PARTY_BUFF,
                keyCode = KeyEvent.KEYCODE_6,
                keyLabel = "6"
            ),
            ScannedSkillKey(
                id = "k_haste",
                owner = WebViewTarget.ACCOUNT_2,
                label = "Haste",
                category = SkillCategory.PARTY_BUFF,
                keyCode = KeyEvent.KEYCODE_7,
                keyLabel = "7"
            ),
            ScannedSkillKey(
                id = "k_rm_self",
                owner = WebViewTarget.ACCOUNT_2,
                label = "Holycross Aura",
                category = SkillCategory.SELF_BUFF,
                keyCode = KeyEvent.KEYCODE_8,
                keyLabel = "8"
            )
        ) + extraSkills

        return FlyffProfile(
            name = "Psy + RM",
            skillKeys = baseSkills,
            activeBuffs = activeBuffs,
            buffLinks = buffLinks,
            healRule = healRule,
            combatConfig = CombatRotationConfig(
                enabled = true,
                attackSkills = attackSkills
            ),
            enableAttackerBuffing = enableAttackerBuffing,
            enableBufferBuffing = enableBufferBuffing,
            bufferBuffsPerWave = 2
        )
    }

    @Test
    fun dualModeHeal_selectsHealRainWhenAttackingAndNormalHealWhenGathering() {
        val profile = buildSampleProfile()
        val atkHeal = SmartFlyffDecisionLogic.selectPrimaryHealSkill(profile, combatActive = true)
        val gatherHeal = SmartFlyffDecisionLogic.selectPrimaryHealSkill(profile, combatActive = false)

        assertEquals("k_heal_rain", atkHeal?.id)
        assertEquals("k_normal_heal", gatherHeal?.id)
    }

    @Test
    fun dualModeHeal_fallsBackGracefullyWhenOnlyOneHealConfigured() {
        val onlyNormal = buildSampleProfile(
            healRule = HealRuleConfig(
                enabled = true,
                healSkillKeyId = "k_normal_heal",
                attackHealSkillKeyId = ""
            )
        )
        assertEquals(
            "k_normal_heal",
            SmartFlyffDecisionLogic.selectPrimaryHealSkill(onlyNormal, combatActive = true)?.id
        )

        val onlyRain = buildSampleProfile(
            healRule = HealRuleConfig(
                enabled = true,
                healSkillKeyId = "",
                attackHealSkillKeyId = "k_heal_rain"
            )
        )
        assertEquals(
            "k_heal_rain",
            SmartFlyffDecisionLogic.selectPrimaryHealSkill(onlyRain, combatActive = false)?.id
        )
    }

    @Test
    fun attackRotation_respectsPriorityCooldownPerSkillCastDelayAndTargetSelection() {
        val ruleHighTarget = CombatSkillRule(
            id = "r1",
            skillKeyId = "k_atk_targeted",
            priority = 0,
            cooldownMs = 5_000L,
            castDelayMs = 1_100L,
            requiresTarget = true
        )
        val ruleNoTarget = CombatSkillRule(
            id = "r2",
            skillKeyId = "k_atk_notarget",
            priority = 1,
            cooldownMs = 2_000L,
            castDelayMs = 300L,
            requiresTarget = false
        )
        val ruleLowTarget = CombatSkillRule(
            id = "r3",
            skillKeyId = "k_atk_fast",
            priority = 2,
            cooldownMs = 0L,
            castDelayMs = 500L,
            requiresTarget = true
        )
        val profile = buildSampleProfile(
            attackSkills = listOf(ruleLowTarget, ruleHighTarget, ruleNoTarget) // unsorted order
        )

        // 1. With target selected, highest priority (r1) runs first.
        val firstPick = SmartFlyffDecisionLogic.selectNextAttackSkill(
            profile = profile,
            targetSelected = true,
            lastAttackSkillMs = emptyMap(),
            nextAttackAllowedMs = 0L,
            nowMs = 10_000L
        )
        assertEquals("r1", firstPick?.first?.id)
        assertEquals(1_100L, firstPick?.first?.castDelayMs)

        // 2. While r1's per-skill 1100ms animation delay is still active, nothing else fires.
        val blockedDuringCast = SmartFlyffDecisionLogic.selectNextAttackSkill(
            profile = profile,
            targetSelected = true,
            lastAttackSkillMs = mapOf("r1" to 10_000L),
            nextAttackAllowedMs = 11_100L,
            nowMs = 10_900L
        )
        assertNull(blockedDuringCast)

        // 3. After r1's animation delay passes, r1 is on 5s cooldown, so r2 (priority 1) fires next.
        val secondPick = SmartFlyffDecisionLogic.selectNextAttackSkill(
            profile = profile,
            targetSelected = true,
            lastAttackSkillMs = mapOf("r1" to 10_000L),
            nextAttackAllowedMs = 11_100L,
            nowMs = 11_100L
        )
        assertEquals("r2", secondPick?.first?.id)
        assertEquals(300L, secondPick?.first?.castDelayMs)

        // 4. With NO target selected, targeted skills (r1 & r3) are skipped; only r2 (No Target AoE) is picked.
        val noTargetPick = SmartFlyffDecisionLogic.selectNextAttackSkill(
            profile = profile,
            targetSelected = false,
            lastAttackSkillMs = emptyMap(),
            nextAttackAllowedMs = 0L,
            nowMs = 20_000L
        )
        assertEquals("r2", noTargetPick?.first?.id)

        // 5. With NO target selected and r2 on cooldown, nothing fires (won't waste targeted skills).
        val noTargetCooldown = SmartFlyffDecisionLogic.selectNextAttackSkill(
            profile = profile,
            targetSelected = false,
            lastAttackSkillMs = mapOf("r2" to 20_000L),
            nextAttackAllowedMs = 20_300L,
            nowMs = 20_500L
        )
        assertNull(noTargetCooldown)
    }

    @Test
    fun bufferWave_prioritizesMentalSignWithDoubleCastWhenExpiredAndSingleWhenActive() {
        val rmMentalBuff = ActiveBuffDefinition(
            id = "b_rm_mental",
            targetChar = WebViewTarget.ACCOUNT_2,
            label = "Mental Sign"
        )
        val rmHasteBuff = ActiveBuffDefinition(
            id = "b_rm_haste",
            targetChar = WebViewTarget.ACCOUNT_2,
            label = "Haste"
        )
        val rmSelfBuff = ActiveBuffDefinition(
            id = "b_rm_self",
            targetChar = WebViewTarget.ACCOUNT_2,
            label = "Holycross Aura"
        )
        val linkHaste = BuffKeyLink(
            id = "l_rm_haste",
            skillKeyId = "k_haste",
            activeBuffId = rmHasteBuff.id,
            priority = 0, // higher numeric priority than Mental Sign, yet Mental Sign must still go first!
            buffScope = BuffScope.PARTY_TARGETED
        )
        val linkMental = BuffKeyLink(
            id = "l_rm_mental",
            skillKeyId = "k_mental",
            activeBuffId = rmMentalBuff.id,
            priority = 5,
            buffScope = BuffScope.PARTY_TARGETED,
            doubleCastIfMissing = true
        )
        val linkSelfOnly = BuffKeyLink(
            id = "l_rm_self",
            skillKeyId = "k_rm_self",
            activeBuffId = rmSelfBuff.id,
            priority = 0,
            buffScope = BuffScope.SELF_ONLY
        )
        val profile = buildSampleProfile(
            activeBuffs = listOf(rmMentalBuff, rmHasteBuff, rmSelfBuff),
            buffLinks = listOf(linkHaste, linkMental, linkSelfOnly)
        )

        // Case A: Mental Sign is EXPIRED (detected = false) -> prioritized first & requiresDoubleCast = true
        val expiredStatuses = mapOf(
            linkHaste.id to BuffRuntimeStatus(linkHaste.id, "Haste", WebViewTarget.ACCOUNT_2, detected = false, remainingSeconds = null, needsRefresh = true),
            linkMental.id to BuffRuntimeStatus(linkMental.id, "Mental Sign", WebViewTarget.ACCOUNT_2, detected = false, remainingSeconds = null, needsRefresh = true),
            linkSelfOnly.id to BuffRuntimeStatus(linkSelfOnly.id, "Holycross Aura", WebViewTarget.ACCOUNT_2, detected = false, remainingSeconds = null, needsRefresh = true)
        )
        val pickExpired = SmartFlyffDecisionLogic.selectNextBufferTargetedWaveBuff(
            profile = profile,
            statuses = expiredStatuses,
            lastBuffCastMs = emptyMap(),
            minRecastMs = 60_000L,
            safeForBuff = true,
            nowMs = 100_000L
        )
        assertNotNull(pickExpired)
        assertEquals(linkMental.id, pickExpired?.link?.id)
        assertTrue(pickExpired!!.isMentalSign)
        assertTrue(pickExpired.requiresDoubleCast)

        // Case B: Mental Sign is STILL ACTIVE but expiring (detected = true, needsRefresh = true) -> single cast!
        val activeStatuses = mapOf(
            linkHaste.id to BuffRuntimeStatus(linkHaste.id, "Haste", WebViewTarget.ACCOUNT_2, detected = false, remainingSeconds = null, needsRefresh = true),
            linkMental.id to BuffRuntimeStatus(linkMental.id, "Mental Sign", WebViewTarget.ACCOUNT_2, detected = true, remainingSeconds = 40, needsRefresh = true)
        )
        val pickActive = SmartFlyffDecisionLogic.selectNextBufferTargetedWaveBuff(
            profile = profile,
            statuses = activeStatuses,
            lastBuffCastMs = emptyMap(),
            minRecastMs = 60_000L,
            safeForBuff = true,
            nowMs = 100_000L
        )
        assertNotNull(pickActive)
        assertEquals(linkMental.id, pickActive?.link?.id)
        assertFalse(pickActive!!.requiresDoubleCast)

        // Case C: After Mental Sign is cast, Haste is picked next (SELF_ONLY is never picked in targeted wave)
        val pickSecond = SmartFlyffDecisionLogic.selectNextBufferTargetedWaveBuff(
            profile = profile,
            statuses = expiredStatuses,
            lastBuffCastMs = mapOf(linkMental.id to 100_000L),
            minRecastMs = 60_000L,
            safeForBuff = true,
            nowMs = 101_000L
        )
        assertEquals(linkHaste.id, pickSecond?.link?.id)

        // Case D: Only SELF_ONLY remaining -> targeted wave returns null (no ESC needed!)
        val pickOnlySelf = SmartFlyffDecisionLogic.selectNextBufferTargetedWaveBuff(
            profile = profile,
            statuses = mapOf(
                linkSelfOnly.id to BuffRuntimeStatus(linkSelfOnly.id, "Holycross Aura", WebViewTarget.ACCOUNT_2, detected = false, remainingSeconds = null, needsRefresh = true)
            ),
            lastBuffCastMs = emptyMap(),
            minRecastMs = 60_000L,
            safeForBuff = true,
            nowMs = 100_000L
        )
        assertNull(pickOnlySelf)
    }

    @Test
    fun directBuffs_requireAtkOffAndRespectAttackerAndBufferToggles() {
        val atkHasteBuff = ActiveBuffDefinition(
            id = "b_atk_haste",
            targetChar = WebViewTarget.ACCOUNT_1,
            label = "Haste"
        )
        val rmSelfBuff = ActiveBuffDefinition(
            id = "b_rm_self",
            targetChar = WebViewTarget.ACCOUNT_2,
            label = "Holycross Aura"
        )
        val rmTargetedBuff = ActiveBuffDefinition(
            id = "b_rm_targeted",
            targetChar = WebViewTarget.ACCOUNT_2,
            label = "Haste"
        )
        val linkAtkHaste = BuffKeyLink(
            id = "l_atk_haste",
            skillKeyId = "k_haste",
            activeBuffId = atkHasteBuff.id,
            priority = 0,
            buffScope = BuffScope.PARTY_TARGETED
        )
        val linkRmSelf = BuffKeyLink(
            id = "l_rm_self",
            skillKeyId = "k_rm_self",
            activeBuffId = rmSelfBuff.id,
            priority = 1,
            buffScope = BuffScope.SELF_ONLY
        )
        val linkRmTargeted = BuffKeyLink(
            id = "l_rm_targeted",
            skillKeyId = "k_haste",
            activeBuffId = rmTargetedBuff.id,
            priority = 0,
            buffScope = BuffScope.PARTY_TARGETED
        )
        val statuses = mapOf(
            linkAtkHaste.id to BuffRuntimeStatus(linkAtkHaste.id, "Haste", WebViewTarget.ACCOUNT_1, detected = false, remainingSeconds = null, needsRefresh = true),
            linkRmSelf.id to BuffRuntimeStatus(linkRmSelf.id, "Holycross Aura", WebViewTarget.ACCOUNT_2, detected = false, remainingSeconds = null, needsRefresh = true),
            linkRmTargeted.id to BuffRuntimeStatus(linkRmTargeted.id, "Haste", WebViewTarget.ACCOUNT_2, detected = false, remainingSeconds = null, needsRefresh = true)
        )

        val bothOn = buildSampleProfile(
            enableAttackerBuffing = true,
            enableBufferBuffing = true,
            activeBuffs = listOf(atkHasteBuff, rmSelfBuff, rmTargetedBuff),
            buffLinks = listOf(linkAtkHaste, linkRmSelf, linkRmTargeted)
        )

        // ATK ON blocks all direct buffing
        assertNull(
            SmartFlyffDecisionLogic.selectNextDirectBuffToCast(
                profile = bothOn,
                statuses = statuses,
                lastBuffCastMs = emptyMap(),
                minRecastMs = 60_000L,
                combatActive = true,
                safeForBuff = true,
                nowMs = 100_000L
            )
        )

        // ATK OFF + safe HP picks attacker buff
        val pickAtk = SmartFlyffDecisionLogic.selectNextDirectBuffToCast(
            profile = bothOn,
            statuses = statuses,
            lastBuffCastMs = emptyMap(),
            minRecastMs = 60_000L,
            combatActive = false,
            safeForBuff = true,
            nowMs = 100_000L
        )
        assertEquals(linkAtkHaste.id, pickAtk?.first?.id)

        // With enableAttackerBuffing = false, skips attacker buff and picks buffer SELF_ONLY (never PARTY_TARGETED!)
        val attackerOff = bothOn.copy(enableAttackerBuffing = false)
        val pickRmSelf = SmartFlyffDecisionLogic.selectNextDirectBuffToCast(
            profile = attackerOff,
            statuses = statuses,
            lastBuffCastMs = emptyMap(),
            minRecastMs = 60_000L,
            combatActive = false,
            safeForBuff = true,
            nowMs = 100_000L
        )
        assertEquals(linkRmSelf.id, pickRmSelf?.first?.id)

        // With both toggles off, returns null
        val bothOff = bothOn.copy(enableAttackerBuffing = false, enableBufferBuffing = false)
        assertNull(
            SmartFlyffDecisionLogic.selectNextDirectBuffToCast(
                profile = bothOff,
                statuses = statuses,
                lastBuffCastMs = emptyMap(),
                minRecastMs = 60_000L,
                combatActive = false,
                safeForBuff = true,
                nowMs = 100_000L
            )
        )
    }

    @Test
    fun schemaV3Migration_upgradesLegacyAttackIdsAndMentalSignLinks() {
        val mentalBuff = ActiveBuffDefinition(
            id = "b_m",
            targetChar = WebViewTarget.ACCOUNT_2,
            label = "Mental Sign"
        )
        val legacyProfile = buildSampleProfile(
            activeBuffs = listOf(mentalBuff),
            buffLinks = listOf(
                BuffKeyLink(
                    id = "l_m",
                    skillKeyId = "k_mental",
                    activeBuffId = mentalBuff.id,
                    doubleCastIfMissing = false
                )
            )
        ).copy(
            schemaVersion = 2,
            combatConfig = CombatRotationConfig(
                enabled = true,
                attackSkillKeyIds = listOf("k_atk_targeted", "k_atk_notarget"),
                attackSkills = emptyList()
            )
        )

        val migrated = legacyProfile.migrateIfNeeded()
        assertEquals(FlyffProfile.CURRENT_SCHEMA_VERSION, migrated.schemaVersion)
        assertEquals(2, migrated.combatConfig.attackSkills.size)
        assertEquals("k_atk_targeted", migrated.combatConfig.attackSkills[0].skillKeyId)
        assertEquals(CombatSkillRule.DEFAULT_CAST_DELAY_MS, migrated.combatConfig.attackSkills[0].castDelayMs)
        assertEquals(10, migrated.combatConfig.attackSkills[0].priority)
        assertEquals(20, migrated.combatConfig.attackSkills[1].priority)
        assertTrue(migrated.buffLinks.first().doubleCastIfMissing)
    }

    @Test
    fun hudAnchorPointsAndCompilerPerSkillCastDelays_validateCorrectly() {
        val w = 1080
        val h = 960
        val buffToggle = PointSpec.fromPixels(60, 92, w, h)
        val partyLeader = PointSpec.fromPixels(185, 190, w, h)
        val targetBox = RectSpec.fromPixels(215, 16, 420, 62, w, h)

        assertTrue(buffToggle.isValid)
        assertTrue(partyLeader.isValid)
        assertTrue(targetBox.isValid)
        val (bx, by) = buffToggle.toScreenPoint(w, h)
        assertEquals(60f, bx, 1.0f)
        assertEquals(92f, by, 1.0f)

        val hud = CharacterHudRegions(
            owner = WebViewTarget.ACCOUNT_1,
            paneRect = RectSpec.fromPixels(0, 0, w, h, w, h),
            hpBar = BarCalibrationSpec(VitalType.HP, RectSpec.fromPixels(90, 26, 200, 38, w, h)),
            mpBar = BarCalibrationSpec(VitalType.MP, RectSpec.fromPixels(90, 40, 200, 52, w, h)),
            fpBar = BarCalibrationSpec(VitalType.FP, RectSpec.fromPixels(90, 54, 200, 66, w, h)),
            buffToggleTap = buffToggle,
            partyLeaderTap = partyLeader,
            targetBarRegion = targetBox
        )
        assertEquals(buffToggle, hud.buffToggleTap)
        assertEquals(partyLeader, hud.partyLeaderTap)
        assertEquals(targetBox, hud.targetBarRegion)

        // Verify FlyffMacroCompiler emits per-skill castDelayMs in priority order
        val profile = buildSampleProfile(
            attackSkills = listOf(
                CombatSkillRule(id = "r_slow", skillKeyId = "k_atk_targeted", priority = 1, castDelayMs = 950L),
                CombatSkillRule(id = "r_fast", skillKeyId = "k_atk_notarget", priority = 0, castDelayMs = 350L)
            )
        ).copy(
            layouts = mapOf(
                DualLayoutMode.SPLIT_50_50 to LayoutHudCalibration(
                    layoutMode = DualLayoutMode.SPLIT_50_50,
                    screenWidth = w,
                    screenHeight = h,
                    charHuds = mapOf(WebViewTarget.ACCOUNT_1 to hud)
                )
            )
        )
        val compiled = FlyffMacroCompiler.compileToMacro(profile, DualLayoutMode.SPLIT_50_50)
        val combatFn = compiled.functions.first { it.name == "combat_rotation" }
        val animDelays = combatFn.steps.filterIsInstance<DelayStep>()
            .filter { it.label.contains("anim delay") }
            .map { it.minMs }
        assertEquals(listOf(350L, 950L), animDelays)
    }
}
