package app.aaps.pump.virtual

import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.BS
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.PermissionGroup
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpPluginBase
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.elvin.ElvinBooleanKey
import app.aaps.core.keys.elvin.ElvinIntKey
import app.aaps.core.keys.elvin.ElvinCorrectionBufferPolicy
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.withEntries
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.icons.IcPluginVirtualPump
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.pump.virtual.extensions.toText
import app.aaps.pump.virtual.keys.VirtualBooleanNonPreferenceKey
import app.aaps.pump.virtual.keys.VirtualStringNonPreferenceKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.time.Clock

/*
 * Built AND registered by the graph, from common code.
 *
 * Every annotation here is Metro's, and Metro's are multiplatform, so this file compiles for iOS.
 * Nothing about this plugin lives in `:app`.
 *
 * No `@AllConfigs` qualifier on the map entry. `:app` merges the
 * unqualified Metro bucket unconditionally - see `MetroGraphs.allPlugins` - which is
 * exactly what `@AllConfigs` meant. Using the qualifier would have been worse than redundant: nothing
 * reads a Metro `@AllConfigs` map, so the plugin would have vanished from the list without an error.
 *
 * Key 1000 is virtual pump's own. Real pump drivers use the `@PumpDriver` map from 1010 up.
 */
@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@IntKey(1000)
@ContributesBinding(AppScope::class, binding = binding<VirtualPump>())
@SingleIn(AppScope::class)
@Inject
open class VirtualPumpPlugin(
    aapsLogger: AAPSLogger,
    private val rxBus: RxBus,
    override val rh: TextResolver,
    preferences: Preferences,
    commandQueue: CommandQueue,
    private val pumpSync: PumpSync,
    private val config: Config,
    private val dateUtil: DateUtil,
    private val persistenceLayer: PersistenceLayer,
    // A plain lambda, which is what Metro wants here: it reads a parameterless function type as its own
    // provider form, and warns that `Provider<T>` is the discouraged spelling. (The rule that a `() -> T`
    // is refused applies to graph FACTORY parameters, not to an injected constructor - a distinction
    // worth keeping straight, because it decides whether a class needs its signature changed at all.)
    private val pumpEnactResultProvider: () -> PumpEnactResult,
    private val ch: ConcentrationHelper,
    private val profileFunction: ProfileFunction,
    private val bolusProgressData: BolusProgressData,
    private val appScope: CoroutineScope,
    notificationManager: NotificationManager
) : PumpPluginBase(
    pluginDescription = PluginDescription()
        .mainType(PluginType.PUMP)
        .composeContent { plugin ->
            VirtualPumpComposeContent(
                virtualPumpPlugin = plugin as VirtualPumpPlugin,
                rh = rh,
                pumpSync = pumpSync,
                dateUtil = dateUtil,
                persistenceLayer = persistenceLayer,
                preferences = preferences,
                ch = ch,
                rxBus = rxBus,
                commandQueue = commandQueue
            )
        }
        .icon(IcPluginVirtualPump)
        .pluginName(CoreUiStrings.virtual_pump)
        .description(VirtualStrings.description_pump_virtual)
        .setDefault()
        .showInList { !config.AAPSCLIENT },
    // The two core-enum keys are claimed here on purpose. Ownership is what decides whether an
    // import's "keep pump settings" protects a key, and these are this pump's own configuration -
    // the type it emulates and whether it uploads status - even though they live in StringKey and
    // BooleanKey rather than in a driver enum. Without them an import replaced the virtual pump's
    // settings in the very mode that promises not to. `registerPreferences` takes a Set, so naming a
    // key the core list already seeds costs nothing.
    ownPreferences = VirtualBooleanNonPreferenceKey.entries +
        listOf(StringKey.VirtualPumpType, BooleanKey.VirtualPumpStatusUpload),
    aapsLogger, rh, preferences, commandQueue, notificationManager
), Pump, VirtualPump {

    private var scope: CoroutineScope? = null

    private val _batteryPercentFlow = MutableStateFlow(50)
    val batteryPercentFlow: StateFlow<Int> = _batteryPercentFlow.asStateFlow()

    private val _reservoirInUnitsFlow = MutableStateFlow(50)
    val reservoirInUnitsFlow: StateFlow<Int> = _reservoirInUnitsFlow.asStateFlow()

    private val _pumpTypeFlow = MutableStateFlow<PumpType?>(null)
    val pumpTypeFlow: StateFlow<PumpType?> = _pumpTypeFlow.asStateFlow()

    private val _lastDataTime = MutableStateFlow(0L)
    override val lastDataTime: StateFlow<Long> = _lastDataTime

    private val _lastBolusTime = MutableStateFlow<Long?>(null)
    override val lastBolusTime: StateFlow<Long?> = _lastBolusTime

    private val _lastBolusAmount = MutableStateFlow<PumpInsulin?>(null)
    override val lastBolusAmount: StateFlow<PumpInsulin?> = _lastBolusAmount

    /**
     * Filled for the emulated pump type in [refreshConfiguration] at start. Until then it is the generic
     * virtual pump. It used to be set by hand to percent AND absolute temp basals. The safety checks test
     * for exactly one style, so in that time no pump limit was applied to a temp basal.
     */
    override val pumpDescription = PumpDescription().fillFor(PumpType.GENERIC_AAPS)

    override fun requiredPermissions(): List<PermissionGroup> = emptyList()

    override suspend fun onStart() {
        super.onStart()
        val newScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        scope = newScope
        preferences.observe(StringKey.VirtualPumpType).drop(1).collectResilient(newScope, aapsLogger, LTag.PUMP) { refreshConfiguration() }
        batteryPercentFlow.collectResilient(newScope, aapsLogger, LTag.PUMP) { _batteryLevel.value = it }
        reservoirInUnitsFlow.collectResilient(newScope, aapsLogger, LTag.PUMP) { _reservoirLevel.value = PumpInsulin(it.toDouble()) }
        refreshConfiguration()
    }

    override suspend fun onStop() {
        scope?.cancel()
        scope = null
        super.onStop()
    }

    override val isFakingTempsByExtendedBoluses: Boolean
        get() = config.AAPSCLIENT && fakeDataDetected
    override var fakeDataDetected = false

    override suspend fun loadTDDs(): PumpEnactResult { //no result, could read DB in the future?
        return pumpEnactResultProvider()
    }

    override fun isInitialized(): Boolean = true
    override fun isSuspended(): Boolean = preferences.get(VirtualBooleanNonPreferenceKey.IsSuspended)
    override fun isBusy(): Boolean = false
    override fun isConnected(): Boolean = true
    override fun isConnecting(): Boolean = false
    override fun isHandshakeInProgress(): Boolean = false

    override fun connect(reason: String) {
        _lastDataTime.value = Clock.System.now().toEpochMilliseconds()
    }

    override fun waitForDisconnectionInSeconds(): Int = 0
    override fun disconnect(reason: String) {}
    override fun stopConnecting() {}
    override suspend fun getPumpStatus(reason: String) {
        _lastDataTime.value = Clock.System.now().toEpochMilliseconds()
    }

    override suspend fun setNewBasalProfile(profile: PumpProfile): PumpEnactResult {
        _lastDataTime.value = Clock.System.now().toEpochMilliseconds()
        // PROFILE_SET_OK is now posted centrally by CommandSetProfile on success && enacted (unified across pumps).
        // Do nothing here. we are using database profile
        return pumpEnactResultProvider().success(true).enacted(true)
    }

    override fun isThisProfileSet(profile: PumpProfile): Boolean = runBlocking { pumpSync.expectedPumpState() }.profile?.isEqual(profile) == true

    private val _reservoirLevel = MutableStateFlow(PumpInsulin(0.0))
    override val reservoirLevel: StateFlow<PumpInsulin> = _reservoirLevel

    private val _batteryLevel = MutableStateFlow<Int?>(null)
    override val batteryLevel: StateFlow<Int?> = _batteryLevel

    override val baseBasalRate: PumpRate
        get() = PumpRate(runBlocking { pumpSync.expectedPumpState() }.profile?.getBasal() ?: 0.0)

    /**
     * Applies Elvin correction attenuation only inside Virtual Pump, where no physical insulin is
     * delivered. The policy itself is pump-independent and can be exercised with any virtual pump
     * profile. Real pump drivers and the shared command queue are intentionally untouched.
     */
    private suspend fun elvinCorrectionDecision(
        action: ElvinCorrectionBufferPolicy.Action,
        requested: Double,
        baseline: Double = 0.0,
        glucoseMgdlOverride: Double? = null
    ): ElvinCorrectionBufferPolicy.Decision {
        val enabled = preferences.get(ElvinBooleanKey.Enabled) &&
            preferences.get(ElvinBooleanKey.VirtualCorrectionBufferEnabled)
        val lower = preferences.get(ElvinIntKey.ResearchCorrectionLower) / 10.0
        val upper = preferences.get(ElvinIntKey.ResearchCorrectionUpper) / 10.0
        val percent = preferences.get(ElvinIntKey.ResearchCorrectionPercent)
        val glucoseMgdl = glucoseMgdlOverride ?: persistenceLayer.getLastGlucoseValue()?.value
        // AAPS stores glucose readings and DetailedBolusInfo.mgdlGlucose in mg/dL,
        // regardless of display preference. Elvin correction range settings are always mmol/L.
        val glucoseMmol = glucoseMgdl?.let { it * Constants.MGDL_TO_MMOLL }
        return ElvinCorrectionBufferPolicy.evaluate(
            ElvinCorrectionBufferPolicy.Settings(enabled, lower, upper, percent),
            glucoseMmol, action, requested, baseline
        )
    }

    override suspend fun deliverTreatment(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        // Insulin value must be greater than 0
        require(detailedBolusInfo.carbs == 0.0) { detailedBolusInfo.toString() }
        require(detailedBolusInfo.insulin > 0) { detailedBolusInfo.toString() }

        val correctionDecision = if (detailedBolusInfo.bolusType == BS.Type.SMB)
            elvinCorrectionDecision(
                ElvinCorrectionBufferPolicy.Action.SMB_BOLUS,
                detailedBolusInfo.insulin,
                glucoseMgdlOverride = detailedBolusInfo.mgdlGlucose
            )
        else null
        val simulatedInsulin = correctionDecision?.simulated ?: detailedBolusInfo.insulin
        if (correctionDecision?.applies == true) {
            aapsLogger.info(LTag.PUMP, "Elvin Virtual Pump correction buffer: SMB ${detailedBolusInfo.insulin}U -> ${simulatedInsulin}U; ${correctionDecision.reason}")
        }
        if (simulatedInsulin <= 0.0) {
            val blocked = pumpEnactResultProvider()
                .success(true).enacted(true)
                .bolusDelivered(0.0)
                .comment("Elvin Virtual Pump correction buffer simulated 0U SMB; no physical pump is connected")
            aapsLogger.info(LTag.PUMP, "Elvin Virtual Pump simulated SMB attenuation to 0U")
            return blocked
        }

        val result = pumpEnactResultProvider()
            .success(true)
            .enacted(true)
            .comment(rh.gs(CoreUiStrings.virtualpump_resultok))

        var delivering = 0.0
        var stopped = false
        while (delivering < simulatedInsulin) {
            delay(200)
            delivering = (delivering + 0.1).coerceAtMost(simulatedInsulin)
            bolusProgressData.updateProgress(delivered = PumpInsulin(delivering))
            if (bolusProgressData.isStopPressed) {
                stopped = true
                break
            }
        }

        if (!stopped) {
            delay(200)
            bolusProgressData.updateProgress(100)
            delay(1000)
        } else {
            result.comment(rh.gs(CoreUiStrings.stop))
        }

        result.bolusDelivered(delivering)

        aapsLogger.debug(LTag.PUMP, "Virtual pump treatment insulin: " + delivering + "U carbs: " + detailedBolusInfo.carbs + "g " + result)
        _lastDataTime.value = Clock.System.now().toEpochMilliseconds()
        if (delivering > 0) {
            if (config.AAPSCLIENT) // do not store pump serial (record will not be marked PH)
                appScope.launch {
                    // Same rule as the master branch below (PumpSync): a pump bolus carries the insulin the
                    // profile was running at delivery time, and is not stored at all when none was running.
                    val iCfg = profileFunction.getProfile(detailedBolusInfo.timestamp)?.iCfg ?: run {
                        aapsLogger.debug(LTag.DATABASE, "Storing of bolus $delivering ${dateUtil.dateAndTimeAndSecondsString(detailedBolusInfo.timestamp)} ignored. No profile running.")
                        return@launch
                    }
                    val partialBolus = detailedBolusInfo.copy().apply { insulin = delivering }
                    persistenceLayer.insertOrUpdateBolus(
                        bolus = partialBolus.createBolus(iCfg),
                        action = Action.BOLUS,
                        source = Sources.Pump
                    )
                }
            else
                pumpSync.syncBolusWithPumpId(
                    timestamp = detailedBolusInfo.timestamp,
                    amount = PumpInsulin(delivering),
                    type = detailedBolusInfo.bolusType,
                    pumpId = dateUtil.now(),
                    pumpType = pumpTypeFlow.value ?: PumpType.GENERIC_AAPS,
                    pumpSerial = serialNumber()
                )
        }
        if (delivering > 0) {
            _lastBolusTime.value = detailedBolusInfo.timestamp
            _lastBolusAmount.value = PumpInsulin(delivering)
        }
        return result
    }

    override fun stopBolusDelivering() {}
    override suspend fun setTempBasalAbsolute(absoluteRate: Double, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult {
        val baseRate = baseBasalRate.cU
        val decision = if (tbrType == PumpSync.TemporaryBasalType.NORMAL)
            elvinCorrectionDecision(ElvinCorrectionBufferPolicy.Action.BASAL_INCREASE, absoluteRate, baseRate)
        else null
        val appliedRate = decision?.simulated ?: absoluteRate
        if (decision?.applies == true) aapsLogger.info(LTag.PUMP, "Elvin Virtual Pump correction buffer: temp basal $absoluteRate U/h -> $appliedRate U/h; ${decision.reason}")
        val result = pumpEnactResultProvider()
        result.success = true
        result.enacted = true
        result.isTempCancel = false
        result.absolute = appliedRate
        result.duration = durationInMinutes
        result.comment = rh.gs(CoreUiStrings.virtualpump_resultok)
        pumpSync.syncTemporaryBasalWithPumpId(
            timestamp = dateUtil.now(),
            rate = PumpRate(appliedRate),
            duration = T.mins(durationInMinutes.toLong()).msecs(),
            isAbsolute = true,
            type = tbrType,
            pumpId = dateUtil.now(),
            pumpType = pumpTypeFlow.value ?: PumpType.GENERIC_AAPS,
            pumpSerial = serialNumber()
        )
        aapsLogger.debug(LTag.PUMP, "Setting temp basal absolute: ${result.toText(rh)}")
        _lastDataTime.value = Clock.System.now().toEpochMilliseconds()
        return result
    }

    override suspend fun setTempBasalPercent(percent: Int, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult {
        val decision = if (tbrType == PumpSync.TemporaryBasalType.NORMAL)
            elvinCorrectionDecision(ElvinCorrectionBufferPolicy.Action.BASAL_INCREASE, percent.toDouble(), 100.0)
        else null
        val appliedPercent = (decision?.simulated ?: percent.toDouble()).toInt()
        if (decision?.applies == true) aapsLogger.info(LTag.PUMP, "Elvin Virtual Pump correction buffer: temp basal $percent% -> $appliedPercent%; ${decision.reason}")
        val result = pumpEnactResultProvider()
        result.success = true
        result.enacted = true
        result.percent = appliedPercent
        result.isPercent = true
        result.isTempCancel = false
        result.duration = durationInMinutes
        result.comment = rh.gs(CoreUiStrings.virtualpump_resultok)
        pumpSync.syncTemporaryBasalWithPumpId(
            timestamp = dateUtil.now(),
            rate = PumpRate(appliedPercent.toDouble()),
            duration = T.mins(durationInMinutes.toLong()).msecs(),
            isAbsolute = false,
            type = tbrType,
            pumpId = dateUtil.now(),
            pumpType = pumpTypeFlow.value ?: PumpType.GENERIC_AAPS,
            pumpSerial = serialNumber()
        )
        aapsLogger.debug(LTag.PUMP, "Settings temp basal percent: ${result.toText(rh)}")
        _lastDataTime.value = Clock.System.now().toEpochMilliseconds()
        return result
    }

    override suspend fun setExtendedBolus(insulin: Double, durationInMinutes: Int): PumpEnactResult {
        val result = cancelExtendedBolus()
        if (!result.success) return result
        result.success = true
        result.enacted = true
        result.bolusDelivered = insulin
        result.isTempCancel = false
        result.duration = durationInMinutes
        result.comment = rh.gs(CoreUiStrings.virtualpump_resultok)
        pumpSync.syncExtendedBolusWithPumpId(
            timestamp = dateUtil.now(),
            rate = PumpRate(insulin),
            duration = T.mins(durationInMinutes.toLong()).msecs(),
            isEmulatingTB = false,
            pumpId = dateUtil.now(),
            pumpType = pumpTypeFlow.value ?: PumpType.GENERIC_AAPS,
            pumpSerial = serialNumber()
        )
        aapsLogger.debug(LTag.PUMP, "Setting extended bolus: ${result.toText(rh)}")
        _lastDataTime.value = Clock.System.now().toEpochMilliseconds()
        return result
    }

    override suspend fun cancelTempBasal(enforceNew: Boolean): PumpEnactResult {
        val result = pumpEnactResultProvider()
        result.success = true
        result.isTempCancel = true
        result.comment = rh.gs(CoreUiStrings.virtualpump_resultok)
        if (pumpSync.expectedPumpState().temporaryBasal != null) {
            result.enacted = true
            pumpSync.syncStopTemporaryBasalWithPumpId(
                timestamp = dateUtil.now(),
                endPumpId = dateUtil.now(),
                pumpType = pumpTypeFlow.value ?: PumpType.GENERIC_AAPS,
                pumpSerial = serialNumber()
            )
            aapsLogger.debug(LTag.PUMP, "Canceling temp basal: ${result.toText(rh)}")
        }
        _lastDataTime.value = Clock.System.now().toEpochMilliseconds()
        return result
    }

    override suspend fun cancelExtendedBolus(): PumpEnactResult {
        val result = pumpEnactResultProvider()
        if (pumpSync.expectedPumpState().extendedBolus != null) {
            pumpSync.syncStopExtendedBolusWithPumpId(
                timestamp = dateUtil.now(),
                endPumpId = dateUtil.now(),
                pumpType = pumpTypeFlow.value ?: PumpType.GENERIC_AAPS,
                pumpSerial = serialNumber()
            )
        }
        result.success = true
        result.enacted = true
        result.isTempCancel = true
        result.comment = rh.gs(CoreUiStrings.virtualpump_resultok)
        aapsLogger.debug(LTag.PUMP, "Canceling extended bolus: ${result.toText(rh)}")
        _lastDataTime.value = Clock.System.now().toEpochMilliseconds()
        return result
    }

    override fun manufacturer(): ManufacturerType = pumpDescription.pumpType.manufacturer()
    override fun model(): PumpType = pumpDescription.pumpType
    /**
     * Generated on the first read and kept from then on.
     *
     * `by lazy` rather than a check in [serialNumber]: this is read on every `pumpSync` entry, and the
     * plugin is a singleton, so one synchronised initialisation is both cheaper and free of the race
     * where two callers each draw a code and one of them wins the write.
     */
    private val serial: String by lazy {
        preferences.get(VirtualStringNonPreferenceKey.SerialNumber).ifBlank {
            generateVirtualPumpSerial().also { preferences.put(VirtualStringNonPreferenceKey.SerialNumber, it) }
        }
    }

    override fun serialNumber(): String = serial
    override fun canHandleDST(): Boolean = true

    fun refreshConfiguration() {
        val pumpType = preferences.get(StringKey.VirtualPumpType)
        val pumpTypeNew = PumpType.getByDescription(pumpType)
        aapsLogger.debug(LTag.PUMP, "Pump in configuration: $pumpType, PumpType object: $pumpTypeNew")
        if (pumpTypeFlow.value == pumpTypeNew) return
        aapsLogger.debug(LTag.PUMP, "New pump configuration found ($pumpTypeNew), changing from previous (${pumpTypeFlow.value})")
        pumpDescription.fillFor(pumpTypeNew)
        _pumpTypeFlow.value = pumpTypeNew
    }

    override suspend fun timezoneOrDSTChanged(timeChangeType: TimeChangeType) {}

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "virtual_pump_settings",
        title = VirtualStrings.virtualpump_settings,
        items = listOf(
            StringKey.VirtualPumpType.withEntries(
                PumpType.entries
                    .filter { it !in PumpType.RECORD_TAGS }
                    .sortedBy { it.description }
                    .associate { it.description to TextRef.Literal(it.description) }
            ),
            BooleanKey.VirtualPumpStatusUpload
        ),
        icon = pluginDescription.icon
    )

}
