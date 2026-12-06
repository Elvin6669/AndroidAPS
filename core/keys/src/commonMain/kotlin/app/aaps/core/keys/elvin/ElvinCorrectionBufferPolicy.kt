package app.aaps.core.keys.elvin

/**
 * Pump-independent policy for classifying a proposed corrective action.
 *
 * This policy is currently wired only to VirtualPumpPlugin for non-delivering simulation.
 * It does not alter APS calculations, scheduled basal, basal reductions or safety constraints.
 */
object ElvinCorrectionBufferPolicy {
    enum class Action { SMB_BOLUS, BASAL_INCREASE, OTHER }
    data class Settings(val enabled: Boolean, val lowerMmol: Double, val upperMmol: Double, val correctionPercent: Int)
    data class Decision(val applies: Boolean, val requested: Double, val simulated: Double, val reason: String)

    fun evaluate(settings: Settings, glucoseMmol: Double?, action: Action, requested: Double, baseline: Double = 0.0): Decision {
        val valid = settings.lowerMmol.isFinite() && settings.upperMmol.isFinite() &&
            settings.lowerMmol >= 3.5 && settings.upperMmol >= settings.lowerMmol &&
            settings.correctionPercent in 0..100
        if (!settings.enabled) return Decision(false, requested, requested, "Elvin virtual correction buffer disabled")
        if (!valid) return Decision(false, requested, requested, "Invalid Elvin correction settings; original virtual action preserved")
        if (glucoseMmol == null || !glucoseMmol.isFinite()) return Decision(false, requested, requested, "Glucose unavailable; original virtual action preserved")
        if (glucoseMmol < settings.lowerMmol || glucoseMmol > settings.upperMmol)
            return Decision(false, requested, requested, "Glucose outside Elvin correction range; original virtual action preserved")
        val factor = settings.correctionPercent / 100.0
        val simulated = when (action) {
            Action.SMB_BOLUS -> requested * factor
            Action.BASAL_INCREASE -> if (requested > baseline) baseline + (requested - baseline) * factor else requested
            Action.OTHER -> requested
        }
        val applies = action != Action.OTHER && simulated != requested
        return Decision(applies, requested, simulated, if (applies) "Virtual-pump correction buffer applied inside configured glucose range" else "No corrective increase to attenuate")
    }
}
