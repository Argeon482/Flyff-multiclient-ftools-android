package com.example.sessiondeck

import android.os.Build
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Web
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.example.R
import com.example.ui.theme.AmberLogic
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldRun
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RoseAlert
import com.example.ui.theme.SlateElevated
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SlateWell
import com.example.ui.theme.TextDim
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.VioletVar
import java.util.Locale

private val ViewerTopBarHeight = 56.dp

@Composable
fun SessionDeckScreen(
    pool: SessionDeckPool,
    state: SessionDeckState,
    isInPipMode: Boolean,
    onEnterPip: () -> Unit,
    onJumpToDualFlyff: () -> Unit,
    onExitToHome: () -> Unit
) {
    var showThermalSheet by remember { mutableStateOf(false) }
    var slotToRename by remember { mutableStateOf<DeckSlotState?>(null) }
    var slotToClear by remember { mutableStateOf<DeckSlotState?>(null) }

    BackHandler {
        when {
            state.stealthModeActive -> pool.setStealthMode(false)
            state.viewedSlotIndex != null -> pool.setViewedSlot(null)
            else -> onExitToHome()
        }
    }

    val isViewingSlot = state.viewedSlotIndex != null && !state.stealthModeActive && !isInPipMode
    val lifecycleOwner = LocalLifecycleOwner.current
    var hostWrapper by remember { mutableStateOf<FrameLayout?>(null) }

    DisposableEffect(lifecycleOwner, hostWrapper) {
        val wrapper = hostWrapper
        if (wrapper != null) {
            pool.attachHostTo(wrapper)
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hostWrapper?.let { pool.attachHostTo(it) }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        // Permanent full-MATCH_PARENT WebView host container.
        // Gives exact top padding while viewing a slot so the Viewer toolbar NEVER overlaps login/game UI.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isViewingSlot) {
                        Modifier
                            .statusBarsPadding()
                            .padding(top = ViewerTopBarHeight)
                            .navigationBarsPadding()
                    } else {
                        Modifier
                    }
                )
                .zIndex(if (isViewingSlot) 2f else 0f)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    FrameLayout(ctx).also { wrapper ->
                        hostWrapper = wrapper
                        pool.attachHostTo(wrapper)
                    }
                },
                update = { wrapper ->
                    if (hostWrapper !== wrapper) {
                        hostWrapper = wrapper
                    }
                    pool.hostContainer.isViewerInteractive = isViewingSlot
                }
            )
        }

        // 1. PiP Mini-Deck Overlay
        if (isInPipMode) {
            PipMiniDeckOverlay(
                state = state,
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(20f)
            )
            return@Box
        }

        // 2. OLED Stealth Blackout Overlay
        if (state.stealthModeActive) {
            OledStealthOverlay(
                state = state,
                onWake = { pool.setStealthMode(false) },
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(20f)
            )
            return@Box
        }

        // 3. Full-Speed Slot Viewer Top Bar
        if (isViewingSlot) {
            val activeSlot = state.slots.firstOrNull { it.slotIndex == state.viewedSlotIndex }
            ViewerTopBar(
                state = state,
                activeSlot = activeSlot,
                onBackToDeck = { pool.setViewedSlot(null) },
                onSelectSlot = { pool.setViewedSlot(it) },
                onToggleUa = { idx -> pool.toggleSlotDesktopUa(idx) },
                onReload = { idx -> pool.reloadSlot(idx) },
                onJumpToDualFlyff = onJumpToDualFlyff,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(10f)
            )
            return@Box
        }

        // 4. Main Party Deck Management Grid (rendered above the opaque backdrop while all 6 slots cool)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianBg)
                .statusBarsPadding()
                .navigationBarsPadding()
                .zIndex(5f)
        ) {
            DeckHeaderBar(
                state = state,
                onBack = onExitToHome,
                onOpenThermalSheet = { showThermalSheet = true },
                onToggleStealth = { pool.setStealthMode(true) },
                onJumpToDualFlyff = onJumpToDualFlyff
            )

            // Cooling preset chips
            CoolingPresetStrip(
                activePreset = state.cooling.preset,
                effectiveCooling = state.effectiveCooling,
                thermalStage = state.thermal.activeStage,
                onSelectPreset = { pool.selectCoolingPreset(it) }
            )

            // Action strip: Start All (Staggered), Stop All, PiP
            DeckQuickActionsBar(
                state = state,
                onStartAll = { pool.startAllStaggered() },
                onStopAll = { pool.stopAllSlots() },
                onEnterPip = onEnterPip
            )

            if (!state.multiProfileSupported) {
                Surface(
                    color = AmberLogic.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, AmberLogic.copy(alpha = 0.55f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "WebView Multi-Profile is unavailable on this Android WebView version. Update Android System WebView from Play Store for isolated per-slot cookies.",
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberLogic,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            }

            if (!state.lastStatusBanner.isNullOrBlank()) {
                Surface(
                    color = ElectricCyan.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .clickable { pool.clearStatusBanner() }
                ) {
                    Text(
                        text = state.lastStatusBanner,
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricCyan,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            // Responsive 2-column (portrait) / 3-column (landscape or tablet) grid of 6 Party Slots
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                val cols = if (maxWidth >= 600.dp) 3 else 2
                LazyVerticalGrid(
                    columns = GridCells.Fixed(cols),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(state.slots, key = { it.slotIndex }) { slot ->
                        PartySlotCard(
                            slot = slot,
                            effectiveCooling = state.effectiveCooling,
                            onViewSlot = { pool.setViewedSlot(slot.slotIndex) },
                            onStartOrStop = {
                                if (slot.isRunning) pool.stopSlot(slot.slotIndex)
                                else pool.startSlot(slot.slotIndex)
                            },
                            onReload = { pool.reloadSlot(slot.slotIndex) },
                            onToggleUa = { pool.toggleSlotDesktopUa(slot.slotIndex) },
                            onRename = { slotToRename = slot },
                            onClearSession = { slotToClear = slot }
                        )
                    }
                }
            }
        }
    }

    if (showThermalSheet) {
        ThermalCoolingSettingsSheet(
            state = state,
            onDismiss = { showThermalSheet = false },
            onUpdateThermal = { auto, temp, stage3 ->
                pool.updateThermalSettings(auto, temp, stage3)
            },
            onUpdateCooling = { fn -> pool.updateCoolingConfig(fn) }
        )
    }

    slotToRename?.let { target ->
        RenameSlotDialog(
            slot = target,
            onDismiss = { slotToRename = null },
            onSave = { label ->
                pool.renameSlot(target.slotIndex, label)
                slotToRename = null
            }
        )
    }

    slotToClear?.let { target ->
        AlertDialog(
            onDismissRequest = { slotToClear = null },
            containerColor = SlateSurface,
            title = { Text(stringResource(R.string.party_deck_confirm_clear_title), color = TextPrimary) },
            text = {
                Text(
                    text = stringResource(R.string.party_deck_confirm_clear_body, "${target.label} (Slot ${target.slotIndex})"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pool.clearSlotSession(target.slotIndex)
                        slotToClear = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RoseAlert, contentColor = Color.White),
                    modifier = Modifier.testTag("confirm_wipe_slot_${target.slotIndex}")
                ) {
                    Text("Sign Out & Wipe", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { slotToClear = null }) {
                    Text(stringResource(R.string.dual_cancel), color = TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun DeckHeaderBar(
    state: SessionDeckState,
    onBack: () -> Unit,
    onOpenThermalSheet: () -> Unit,
    onToggleStealth: () -> Unit,
    onJumpToDualFlyff: () -> Unit
) {
    val tempAccent = when (state.thermal.activeStage) {
        3 -> RoseAlert
        2 -> AmberLogic
        1 -> ElectricCyan
        else -> EmeraldRun
    }
    val tempLabel = if (state.thermal.batteryTempC > 5f) {
        String.format(Locale.US, "%.1f°C", state.thermal.batteryTempC)
    } else {
        "--°C"
    }

    Surface(
        color = SlateSurface,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(VioletVar.copy(alpha = 0.14f), ElectricCyan.copy(alpha = 0.06f), Color.Transparent)
                    )
                )
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("party_deck_back_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Studio Home", tint = TextPrimary)
                    }
                    Column {
                        Text(
                            text = stringResource(R.string.party_deck_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${state.onlineCount} WS online · ${state.activeCount}/6 active · ${state.thermal.stageLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.onlineCount > 0) EmeraldRun else TextSecondary,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Jump straight to Dual Flyff (all 6 slots stay mounted behind A1+A2)
                Button(
                    onClick = onJumpToDualFlyff,
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBg),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(44.dp)
                        .testTag("party_deck_open_dual_btn")
                ) {
                    Icon(Icons.Default.Web, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.party_deck_back_to_dual), fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }

            // Live Thermal Telemetry + OLED Stealth + Cooling Settings row
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
            ) {
                Surface(
                    onClick = onOpenThermalSheet,
                    color = SlateWell,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, tempAccent.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .testTag("party_deck_thermal_chip")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 10.dp)
                    ) {
                        Icon(Icons.Default.Thermostat, contentDescription = "Thermal Governor", tint = tempAccent, modifier = Modifier.size(16.dp))
                        Text(
                            text = "$tempLabel / ${state.thermal.targetTempC.toInt()}°C",
                            style = MaterialTheme.typography.labelMedium,
                            color = tempAccent,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Spacer(Modifier.weight(1f))
                        Icon(Icons.Default.Tune, contentDescription = "Cooling Settings", tint = TextSecondary, modifier = Modifier.size(16.dp))
                    }
                }

                OutlinedButton(
                    onClick = onToggleStealth,
                    border = BorderStroke(1.dp, VioletVar.copy(alpha = 0.65f)),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(44.dp)
                        .testTag("party_deck_oled_stealth_btn")
                ) {
                    Icon(Icons.Default.Bedtime, contentDescription = null, tint = VioletVar, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.party_deck_stealth_action), color = VioletVar, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun CoolingPresetStrip(
    activePreset: CoolingPreset,
    effectiveCooling: CoolingConfig,
    thermalStage: Int,
    onSelectPreset: (CoolingPreset) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        CoolingPreset.entries.forEach { preset ->
            val selected = activePreset == preset
            FilterChip(
                selected = selected,
                onClick = { onSelectPreset(preset) },
                label = {
                    Text(
                        text = if (selected && thermalStage >= 1) "${preset.shortLabel} (Gov)" else preset.shortLabel,
                        maxLines = 1
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = if (preset == CoolingPreset.DEEP_HIBERNATION) VioletVar.copy(alpha = 0.24f) else ElectricCyan.copy(alpha = 0.2f),
                    selectedLabelColor = if (preset == CoolingPreset.DEEP_HIBERNATION) VioletVar else ElectricCyan
                ),
                modifier = Modifier
                    .height(44.dp)
                    .testTag("cooling_preset_${preset.name.lowercase()}")
            )
        }
    }
}

@Composable
private fun DeckQuickActionsBar(
    state: SessionDeckState,
    onStartAll: () -> Unit,
    onStopAll: () -> Unit,
    onEnterPip: () -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
    ) {
        Button(
            onClick = onStartAll,
            enabled = !state.isStaggerLaunching,
            colors = ButtonDefaults.buttonColors(containerColor = EmeraldRun, contentColor = Color(0xFF031911)),
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(horizontal = 12.dp),
            modifier = Modifier
                .weight(1.3f)
                .height(48.dp)
                .testTag("party_deck_start_all_btn")
        ) {
            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                text = if (state.isStaggerLaunching) "Launching..." else stringResource(R.string.party_deck_start_all),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        OutlinedButton(
            onClick = onStopAll,
            enabled = state.activeCount > 0 || state.thermal.pausedByThermalSlots.isNotEmpty(),
            border = BorderStroke(1.dp, RoseAlert.copy(alpha = 0.6f)),
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(horizontal = 10.dp),
            modifier = Modifier
                .weight(0.85f)
                .height(48.dp)
                .testTag("party_deck_stop_all_btn")
        ) {
            Icon(Icons.Default.Stop, contentDescription = null, tint = RoseAlert, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.party_deck_stop_all), color = RoseAlert, maxLines = 1)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            OutlinedButton(
                onClick = onEnterPip,
                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f)),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("party_deck_pip_btn")
            ) {
                Icon(Icons.Default.PictureInPictureAlt, contentDescription = "Picture-in-Picture Mini-Deck", tint = ElectricCyan, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun PartySlotCard(
    slot: DeckSlotState,
    effectiveCooling: CoolingConfig,
    onViewSlot: () -> Unit,
    onStartOrStop: () -> Unit,
    onReload: () -> Unit,
    onToggleUa: () -> Unit,
    onRename: () -> Unit,
    onClearSession: () -> Unit
) {
    val accent = when {
        slot.isOnline -> EmeraldRun
        slot.status == SlotStatus.LOADING || slot.status == SlotStatus.RECOVERING -> AmberLogic
        slot.status == SlotStatus.THERMAL_PAUSED -> RoseAlert
        slot.status == SlotStatus.ACTIVE -> ElectricCyan
        else -> TextDim
    }
    val statusText = when {
        slot.isOnline -> "WS LIVE (${slot.wsOpenCount}) · ${effectiveCooling.tickIntervalMs / 1000}s"
        slot.status == SlotStatus.ACTIVE && slot.everConnected -> "WS DROPPED"
        slot.status == SlotStatus.ACTIVE -> "COOLED · LOGIN"
        else -> slot.status.label.uppercase(Locale.US)
    }

    Surface(
        color = SlateSurface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (slot.isRunning) accent.copy(alpha = 0.65f) else HairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("party_slot_card_${slot.slotIndex}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onRename)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                    Column {
                        Text(
                            text = slot.label,
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "slot_${slot.slotIndex} · ${if (slot.desktopUa) "DESK" else "MOB"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextDim,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
                IconButton(
                    onClick = onRename,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(Icons.Default.Edit, contentDescription = "Rename ${slot.label}", tint = TextSecondary, modifier = Modifier.size(16.dp))
                }
            }

            // Status pill
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(accent.copy(alpha = 0.14f))
                    .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Primary View / Login button (full-speed 60 FPS browser mode)
            Button(
                onClick = onViewSlot,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (slot.isRunning) ElectricCyan else SlateElevated,
                    contentColor = if (slot.isRunning) ObsidianBg else TextPrimary
                ),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .testTag("party_slot_view_${slot.slotIndex}")
            ) {
                Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    text = if (slot.isRunning) "View / Login" else "Launch & View",
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }

            // Secondary icon actions row (Start/Stop, Reload, Desktop UA, Wipe Cookies)
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(
                    onClick = onStartOrStop,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("party_slot_power_${slot.slotIndex}")
                ) {
                    Icon(
                        imageVector = Icons.Default.PowerSettingsNew,
                        contentDescription = if (slot.isRunning) "Stop Slot ${slot.slotIndex}" else "Start Slot ${slot.slotIndex}",
                        tint = if (slot.isRunning) EmeraldRun else TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onReload,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("party_slot_reload_${slot.slotIndex}")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reload Slot ${slot.slotIndex}", tint = TextPrimary, modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = onToggleUa,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("party_slot_ua_${slot.slotIndex}")
                ) {
                    Icon(
                        imageVector = if (slot.desktopUa) Icons.Default.Computer else Icons.Default.PhoneAndroid,
                        contentDescription = "Toggle Desktop UA for Slot ${slot.slotIndex}",
                        tint = if (slot.desktopUa) ElectricCyan else TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onClearSession,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("party_slot_clear_${slot.slotIndex}")
                ) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = "Clear cookies for Slot ${slot.slotIndex}", tint = RoseAlert, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun ViewerTopBar(
    state: SessionDeckState,
    activeSlot: DeckSlotState?,
    onBackToDeck: () -> Unit,
    onSelectSlot: (Int) -> Unit,
    onToggleUa: (Int) -> Unit,
    onReload: (Int) -> Unit,
    onJumpToDualFlyff: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = SlateSurface,
        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(ViewerTopBarHeight)
            .testTag("party_viewer_top_bar")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp)
        ) {
            IconButton(
                onClick = onBackToDeck,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("party_viewer_back_to_deck")
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Party Deck (Cool Slot)", tint = ElectricCyan)
            }

            // Quick 1-6 slot switcher chips
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
            ) {
                state.slots.forEach { slot ->
                    val selected = slot.slotIndex == state.viewedSlotIndex
                    val dotColor = if (slot.isOnline) EmeraldRun else if (slot.isRunning) ElectricCyan else TextDim
                    Surface(
                        onClick = { onSelectSlot(slot.slotIndex) },
                        color = if (selected) ElectricCyan.copy(alpha = 0.22f) else SlateWell,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (selected) ElectricCyan else HairlineBorder),
                        modifier = Modifier
                            .height(40.dp)
                            .testTag("viewer_switch_slot_${slot.slotIndex}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Text(
                                text = "P${slot.slotIndex}",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) ElectricCyan else TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            if (activeSlot != null) {
                IconButton(
                    onClick = { onToggleUa(activeSlot.slotIndex) },
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = if (activeSlot.desktopUa) Icons.Default.Computer else Icons.Default.PhoneAndroid,
                        contentDescription = "Toggle Desktop UA",
                        tint = if (activeSlot.desktopUa) ElectricCyan else TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = { onReload(activeSlot.slotIndex) },
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reload slot", tint = TextPrimary, modifier = Modifier.size(18.dp))
                }
            }

            OutlinedButton(
                onClick = onJumpToDualFlyff,
                border = BorderStroke(1.dp, EmeraldRun.copy(alpha = 0.65f)),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier
                    .height(40.dp)
                    .testTag("viewer_jump_dual_btn")
            ) {
                Text("Dual", color = EmeraldRun, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun OledStealthOverlay(
    state: SessionDeckState,
    onWake: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tempLabel = if (state.thermal.batteryTempC > 5f) {
        String.format(Locale.US, "%.1f°C", state.thermal.batteryTempC)
    } else {
        "--°C"
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .background(Color.Black)
            .clickable(onClick = onWake)
            .testTag("oled_stealth_overlay")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Text(
                text = "OLED STEALTH · ALL 6 SLOTS COOLED",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF475569),
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "${state.onlineCount}/${state.activeCount} WS LIVE · $tempLabel · ${state.thermal.stageLabel}",
                style = MaterialTheme.typography.titleMedium,
                color = Color(0xFF64748B),
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "Tap anywhere to wake Party Deck",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF334155)
            )
        }
    }
}

@Composable
private fun PipMiniDeckOverlay(
    state: SessionDeckState,
    modifier: Modifier = Modifier
) {
    val tempLabel = if (state.thermal.batteryTempC > 5f) {
        String.format(Locale.US, "%.1f°C", state.thermal.batteryTempC)
    } else {
        "--°C"
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .background(Color(0xFF070A0F))
            .padding(8.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "PARTY DECK · ${state.onlineCount}/${state.activeCount} LIVE",
                style = MaterialTheme.typography.labelSmall,
                color = ElectricCyan,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                state.slots.forEach { slot ->
                    val dotColor = when {
                        slot.isOnline -> EmeraldRun
                        slot.isRunning -> AmberLogic
                        else -> Color(0xFF334155)
                    }
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
            }
            Text(
                text = "$tempLabel · ${state.effectiveCooling.preset.shortLabel}",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                fontFamily = FontFamily.Monospace,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThermalCoolingSettingsSheet(
    state: SessionDeckState,
    onDismiss: () -> Unit,
    onUpdateThermal: (autoEnabled: Boolean, targetTempC: Float, stage3OptIn: Boolean) -> Unit,
    onUpdateCooling: ((CoolingConfig) -> CoolingConfig) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SlateSurface,
        contentColor = TextPrimary
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .navigationBarsPadding()
        ) {
            Text(
                text = "Thermal Governor & Zero-IPC Cooling",
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary,
                fontWeight = FontWeight.Bold
            )

            // 3-Stage Auto Thermal Governor
            Surface(
                color = SlateWell,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("3-Stage Auto Thermal Governor", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            Text(
                                text = "1.0°C hysteresis · Current: ${String.format(Locale.US, "%.1f°C", state.thermal.batteryTempC)} (${state.thermal.stageLabel})",
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Switch(
                            checked = state.thermal.autoGovernorEnabled,
                            onCheckedChange = { onUpdateThermal(it, state.thermal.targetTempC, state.thermal.stage3AutoShedEnabled) },
                            colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = EmeraldRun)
                        )
                    }

                    Text(
                        text = "Target Threshold: ${String.format(Locale.US, "%.1f°C", state.thermal.targetTempC)} (Stage 1 ≥ ${state.thermal.targetTempC.toInt()}°C · Stage 2 ≥ ${(state.thermal.targetTempC + 2f).toInt()}°C · Stage 3 ≥ ${(state.thermal.targetTempC + 3.5f)}°C)",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                    Slider(
                        value = state.thermal.targetTempC,
                        onValueChange = { onUpdateThermal(state.thermal.autoGovernorEnabled, it, state.thermal.stage3AutoShedEnabled) },
                        valueRange = 35f..45f,
                        steps = 19,
                        colors = SliderDefaults.colors(thumbColor = ElectricCyan, activeTrackColor = ElectricCyan)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Stage 3 Auto-Shed (Opt-In)", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                            Text(
                                text = "Temporarily pauses Slot 6 then Slot 5 above target + 3.5°C and resumes once cooled.",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextDim
                            )
                        }
                        Switch(
                            checked = state.thermal.stage3AutoShedEnabled,
                            onCheckedChange = { onUpdateThermal(state.thermal.autoGovernorEnabled, state.thermal.targetTempC, it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = AmberLogic)
                        )
                    }
                }
            }

            HorizontalDivider(color = HairlineBorder)

            Text("GRANULAR POWER-SAVING LAYERS", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            CoolingSwitchRow(
                title = "Skip WebGL Draw Calls (16 GPU draws)",
                checked = state.cooling.skipDraw,
                onCheckedChange = { v -> onUpdateCooling { it.copy(skipDraw = v) } }
            )
            CoolingSwitchRow(
                title = "Full WebGL State/IPC Freeze (~55 calls + Wake Replay)",
                checked = state.cooling.fullIpcFreeze,
                onCheckedChange = { v -> onUpdateCooling { it.copy(fullIpcFreeze = v) } }
            )
            CoolingSwitchRow(
                title = "Mute All Audio (Native + JS AudioContext)",
                checked = state.cooling.muteAllAudio,
                onCheckedChange = { v -> onUpdateCooling { it.copy(muteAllAudio = v) } }
            )
            CoolingSwitchRow(
                title = "Block Audio Downloads (.mp3/.ogg/.wav HTTP 204)",
                checked = state.cooling.blockAudioDownloads,
                onCheckedChange = { v -> onUpdateCooling { it.copy(blockAudioDownloads = v) } }
            )
            CoolingSwitchRow(
                title = "CSS Animation Freeze (Background Only)",
                checked = state.cooling.cssFreeze,
                onCheckedChange = { v -> onUpdateCooling { it.copy(cssFreeze = v) } }
            )
            CoolingSwitchRow(
                title = "Clamp Spin Timers (<50ms → 250ms)",
                checked = state.cooling.clampSpinTimers,
                onCheckedChange = { v -> onUpdateCooling { it.copy(clampSpinTimers = v) } }
            )

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun CoolingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = TextPrimary,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = ElectricCyan)
        )
    }
}

@Composable
private fun RenameSlotDialog(
    slot: DeckSlotState,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var text by remember(slot.slotIndex) { mutableStateOf(slot.label) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        title = { Text("Rename Party Slot ${slot.slotIndex}", color = TextPrimary) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text("Character Name") },
                placeholder = { Text("e.g. Leech 1 / FS RM") },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onSave(text) },
                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBg)
            ) {
                Text("Save", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}
