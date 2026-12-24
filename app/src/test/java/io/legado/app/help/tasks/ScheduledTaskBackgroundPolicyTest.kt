package io.legado.app.help.tasks

import org.junit.Assert.*
import org.junit.Test

class ScheduledTaskBackgroundPolicyTest {
    @Test fun namedVendorClassificationDoesNotInferPermission() {
        assertEquals(BackgroundVendor.ZTE, classifyBackgroundVendor("NUBIA", "RedMagic"))
        assertEquals(BackgroundVendor.ZTE, classifyBackgroundVendor("ZTE", "unknown"))
        assertEquals(BackgroundVendor.CUSTOM_ANDROID, classifyBackgroundVendor("Xiaomi", "Redmi"))
        assertEquals(BackgroundVendor.OTHER, classifyBackgroundVendor("Google", "Pixel"))
        assertEquals(BackgroundVendor.OTHER, classifyBackgroundVendor("Unknown", ""))
    }

    @Test fun ordinaryDefaultOptimizationDoesNotInterruptFirstEnable() {
        val state = ScheduledTaskBackgroundState(false, false, BackgroundVendor.OTHER)
        assertFalse(state.shouldShowFirstGuide)
        assertTrue(state.primaryIsBatteryRequest)
    }

    @Test fun standardRestrictionGuidesToAppSettingsEvenIfExempt() {
        val state = ScheduledTaskBackgroundState(true, true, BackgroundVendor.OTHER)
        assertTrue(state.shouldShowFirstGuide)
        assertFalse(state.primaryIsBatteryRequest)
    }

    @Test fun vendorRequiresManualGuidanceEvenWhenStandardSettingsLookFine() {
        val state = ScheduledTaskBackgroundState(true, false, BackgroundVendor.ZTE)
        assertTrue(state.shouldShowFirstGuide)
        assertFalse(state.primaryIsBatteryRequest)
        assertFalse(state.backgroundRestricted!!)
    }

    @Test fun unavailableStateIsNotAutomaticallyGrantedOrRequested() {
        val state = ScheduledTaskBackgroundState(null, null, BackgroundVendor.OTHER)
        assertFalse(state.shouldShowFirstGuide)
        assertFalse(state.primaryIsBatteryRequest)
    }

    @Test fun knownVendorPrefersItsSettingsEvenWithoutStandardExemption() {
        val state = ScheduledTaskBackgroundState(false, false, BackgroundVendor.CUSTOM_ANDROID)
        assertTrue(state.shouldShowFirstGuide)
        assertFalse(state.primaryIsBatteryRequest)
    }
}
