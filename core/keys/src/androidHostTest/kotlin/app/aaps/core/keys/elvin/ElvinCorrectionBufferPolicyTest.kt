package app.aaps.core.keys.elvin

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ElvinCorrectionBufferPolicyTest {

    private val settings = ElvinCorrectionBufferPolicy.Settings(
        enabled = true, lowerMmol = 4.0, upperMmol = 4.5, correctionPercent = 25
    )

    @Test fun `SMB is attenuated only inside custom glucose range`() {
        val inside = ElvinCorrectionBufferPolicy.evaluate(settings, 4.25, ElvinCorrectionBufferPolicy.Action.SMB_BOLUS, 1.0)
        val outside = ElvinCorrectionBufferPolicy.evaluate(settings, 4.8, ElvinCorrectionBufferPolicy.Action.SMB_BOLUS, 1.0)
        assertThat(inside.simulated).isWithin(1e-9).of(0.25)
        assertThat(inside.applies).isTrue()
        assertThat(outside.simulated).isWithin(1e-9).of(1.0)
        assertThat(outside.applies).isFalse()
    }

    @Test fun `basal increase attenuates increase above baseline while preserving baseline`() {
        val result = ElvinCorrectionBufferPolicy.evaluate(settings, 4.25, ElvinCorrectionBufferPolicy.Action.BASAL_INCREASE, 1.5, 1.0)
        assertThat(result.simulated).isWithin(1e-9).of(1.125)
        val decrease = ElvinCorrectionBufferPolicy.evaluate(settings, 4.25, ElvinCorrectionBufferPolicy.Action.BASAL_INCREASE, 0.5, 1.0)
        assertThat(decrease.simulated).isWithin(1e-9).of(0.5)
    }

    @Test fun `zero percent removes only corrective increment`() {
        val zero = settings.copy(correctionPercent = 0)
        val smb = ElvinCorrectionBufferPolicy.evaluate(zero, 4.25, ElvinCorrectionBufferPolicy.Action.SMB_BOLUS, 0.8)
        val basal = ElvinCorrectionBufferPolicy.evaluate(zero, 4.25, ElvinCorrectionBufferPolicy.Action.BASAL_INCREASE, 1.6, 1.0)
        assertThat(smb.simulated).isEqualTo(0.0)
        assertThat(basal.simulated).isEqualTo(1.0)
    }

    @Test fun `disabled or missing glucose leaves requested action unchanged`() {
        val disabled = ElvinCorrectionBufferPolicy.evaluate(settings.copy(enabled = false), 4.25, ElvinCorrectionBufferPolicy.Action.SMB_BOLUS, 1.0)
        val unknown = ElvinCorrectionBufferPolicy.evaluate(settings, null, ElvinCorrectionBufferPolicy.Action.SMB_BOLUS, 1.0)
        assertThat(disabled.simulated).isEqualTo(1.0)
        assertThat(unknown.simulated).isEqualTo(1.0)
    }
}
