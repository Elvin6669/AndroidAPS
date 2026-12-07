package app.aaps.core.interfaces.elvin

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ElvinLiveBufferReadinessTest {
    @Test
    fun `not requested remains inactive`() {
        assertThat(assessElvinLiveBufferReadiness(false, ElvinPumpContext(driverId = "omnipod_dash")))
            .isEqualTo(ElvinLiveBufferReadiness.NOT_REQUESTED)
    }

    @Test
    fun `request on another driver is blocked`() {
        assertThat(assessElvinLiveBufferReadiness(true, ElvinPumpContext(driverId = "other")))
            .isEqualTo(ElvinLiveBufferReadiness.WRONG_DRIVER)
    }

    @Test
    fun `DASH is explicitly unsupported`() {
        assertThat(assessElvinLiveBufferReadiness(true, ElvinPumpContext(
            driverId = "omnipod_dash", liveCorrectionBufferSupported = false
        ))).isEqualTo(ElvinLiveBufferReadiness.DRIVER_UNSUPPORTED)
    }

    @Test
    fun `driver capability alone never marks delivery integration implemented`() {
        assertThat(assessElvinLiveBufferReadiness(true, ElvinPumpContext(
            driverId = "omnipod_dash", liveCorrectionBufferSupported = true
        ))).isEqualTo(ElvinLiveBufferReadiness.NOT_IMPLEMENTED)
    }
}