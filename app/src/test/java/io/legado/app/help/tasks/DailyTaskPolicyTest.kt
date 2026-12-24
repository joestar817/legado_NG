package io.legado.app.help.tasks

import org.junit.Assert.*
import com.google.gson.Gson
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class DailyTaskPolicyTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val enabled = DailyTaskConfig(enabled = true)
    private fun now(hour: Int, minute: Int = 0, day: Int = 24) =
        ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone)
    private fun run(at: ZonedDateTime, outcome: TaskOutcome, automatic: Boolean = true) =
        TaskRunRecord(at.toInstant().toEpochMilli(), at.toLocalDate().toString(), automatic, outcome)

    @Test fun defaultIsOptIn() {
        assertFalse(DailyTaskPolicy.isDue(DailyTaskConfig(), emptyList(), now(9)))
    }

    @Test fun beforeTimeNeverRunsAndAtTimeRuns() {
        assertFalse(DailyTaskPolicy.isDue(enabled, emptyList(), now(7, 59)))
        assertTrue(DailyTaskPolicy.isDue(enabled, emptyList(), now(8)))
    }

    @Test fun catchUpOnlySameDayAndCanBeDisabled() {
        assertTrue(DailyTaskPolicy.isDue(enabled, emptyList(), now(22)))
        val exactWindow = enabled.copy(catchUp = false)
        assertTrue(DailyTaskPolicy.isDue(exactWindow, emptyList(), now(8, 59)))
        assertFalse(DailyTaskPolicy.isDue(exactWindow, emptyList(), now(9)))
        assertFalse(DailyTaskPolicy.isDue(enabled, emptyList(), now(0, day = 25)))
    }

    @Test fun manualOrServerAlreadyClaimedSuppressesAutoForDay() {
        for (kind in listOf(TaskOutcome.SUCCESS)) {
            assertFalse(DailyTaskPolicy.isDue(enabled, listOf(run(now(7), kind, false)), now(8)))
            assertTrue(DailyTaskPolicy.isDue(enabled, listOf(run(now(7), kind, false)), now(8, day = 25)))
        }
    }

    @Test fun retryIsBoundedAndSpaced() {
        val retry = TaskOutcome.RETRYABLE_FAILURE
        val first = run(now(8), retry)
        assertFalse(DailyTaskPolicy.isDue(enabled, listOf(first), now(8).plusSeconds(59)))
        assertTrue(DailyTaskPolicy.isDue(enabled, listOf(first), now(8, 1)))
        val three = listOf(first, run(now(8, 1), retry), run(now(8, 2), retry))
        assertTrue(DailyTaskPolicy.isDue(enabled, three, now(8, 3)))
        val four = three + run(now(8, 3), retry)
        assertFalse(DailyTaskPolicy.isDue(enabled, four, now(22)))
        assertTrue(DailyTaskPolicy.isDue(enabled, four, now(8, day = 25)))
    }

    @Test fun businessFailureOrAuthorizationStopsDailyRetries() {
        for (kind in listOf(TaskOutcome.FAILURE)) {
            assertFalse(DailyTaskPolicy.isDue(enabled, listOf(run(now(8), kind)), now(12)))
        }
    }

    @Test fun disablingOrChangingTimeDoesNotResetCompletedDay() {
        val record = run(now(8), TaskOutcome.SUCCESS)
        assertFalse(DailyTaskPolicy.isDue(enabled.copy(enabled = false), listOf(record), now(9)))
        assertFalse(DailyTaskPolicy.isDue(enabled.copy(minuteOfDay = 9 * 60), listOf(record), now(10)))
    }

    @Test fun manualIsIndependentOfAutomaticHistory() {
        val done = listOf(run(now(8), TaskOutcome.SUCCESS))
        assertFalse(DailyTaskPolicy.isDue(enabled, done, now(9)))
        assertTrue(DailyTaskPolicy.canRunManually(available = true, running = false))
        assertFalse(DailyTaskPolicy.canRunManually(available = false, running = false))
        assertFalse(DailyTaskPolicy.canRunManually(available = true, running = true))
    }

    @Test fun legacyBusinessSpecificResultsMigrateToGenericOutcomes() {
        val gson = Gson()
        val aliases = mapOf("completed" to TaskOutcome.SUCCESS,
            "already_completed" to TaskOutcome.SUCCESS, "unavailable" to TaskOutcome.FAILURE,
            "requires_action" to TaskOutcome.FAILURE, "retryable_failure" to TaskOutcome.RETRYABLE_FAILURE)
        aliases.forEach { (old, expected) ->
            val json = """{"atMillis":1,"day":"2026-12-24","automatic":true,"outcome":"$old","credits":100}"""
            val migrated = gson.fromJson(json, TaskRunRecord::class.java)
            assertEquals(expected, migrated.outcome)
            assertFalse(gson.toJson(migrated).contains("credits"))
        }
    }

    @Test fun enablingAfterScheduledTimeDoesNotRetroactivelyCatchUp() {
        val before = DailyTaskConfig()
        val after = DailyTaskPolicy.applyConfiguration(before, before.copy(enabled = true), now(17, 22))
        assertFalse(DailyTaskPolicy.isDue(after, emptyList(), now(17, 23)))
        assertFalse(DailyTaskPolicy.isDue(after, emptyList(), now(7, 59, day = 25)))
        assertTrue(DailyTaskPolicy.isDue(after, emptyList(), now(8, day = 25)))
    }

    @Test fun enablingBeforeTimeAllowsGenuineSameDayCatchUp() {
        val before = DailyTaskConfig(minuteOfDay = 17 * 60 + 25)
        val after = DailyTaskPolicy.applyConfiguration(before, before.copy(enabled = true), now(17, 22))
        assertFalse(DailyTaskPolicy.isDue(after, emptyList(), now(17, 24)))
        assertTrue(DailyTaskPolicy.isDue(after, emptyList(), now(17, 25)))
        assertTrue(DailyTaskPolicy.isDue(after, emptyList(), now(20)))
    }

    @Test fun changingTimeStartsNewScheduleAndReenablingDoesNotInheritOldEligibility() {
        val before = DailyTaskPolicy.applyConfiguration(DailyTaskConfig(), enabled, now(7))
        val changedPast = DailyTaskPolicy.applyConfiguration(before, before.copy(minuteOfDay = 9 * 60), now(10))
        assertFalse(DailyTaskPolicy.isDue(changedPast, emptyList(), now(10)))
        val changedFuture = DailyTaskPolicy.applyConfiguration(before, before.copy(minuteOfDay = 11 * 60), now(10))
        assertTrue(DailyTaskPolicy.isDue(changedFuture, emptyList(), now(11)))
        val disabled = DailyTaskPolicy.applyConfiguration(before, before.copy(enabled = false), now(10))
        val reenabled = DailyTaskPolicy.applyConfiguration(disabled, disabled.copy(enabled = true), now(10))
        assertFalse(DailyTaskPolicy.isDue(reenabled, emptyList(), now(10)))
    }

    @Test fun catchUpOptionDoesNotResetARealMissedSchedule() {
        val before = DailyTaskPolicy.applyConfiguration(DailyTaskConfig(),
            enabled.copy(catchUp = false), now(7))
        assertFalse(DailyTaskPolicy.isDue(before, emptyList(), now(10)))
        val after = DailyTaskPolicy.applyConfiguration(before, before.copy(catchUp = true), now(10))
        assertEquals(before.firstEligibleAtMillis, after.firstEligibleAtMillis)
        assertTrue(DailyTaskPolicy.isDue(after, emptyList(), now(10)))
    }

    @Test fun legacyConfigAndRecordRetainMeaning() {
        val gson = Gson()
        val config = gson.fromJson("""{"enabled":true,"minuteOfDay":480,"catchUp":true}""", DailyTaskConfig::class.java)
        assertEquals(0L, config.firstEligibleAtMillis)
        assertTrue(config.retryEnabled)
        assertEquals(1, config.retryIntervalMinutes)
        assertEquals(3, config.maxRetries)
        assertTrue(DailyTaskPolicy.isDue(config, emptyList(), now(10)))
        val record = gson.fromJson("""{"atMillis":1,"day":"2026-12-24","automatic":true,"outcome":"completed"}""", TaskRunRecord::class.java)
        assertNull(record.trigger)
        assertEquals(TaskOutcome.SUCCESS, record.outcome)
    }

    @Test fun taskSpecificDefaultNeverEnablesAndDoesNotOverwriteSavedTime() {
        val fresh = TaskSavedState.initial(10)
        assertFalse(fresh.config.enabled)
        assertEquals(10, fresh.config.minuteOfDay)
        assertTrue(fresh.runs.isEmpty())
        val old = TaskSavedState(DailyTaskConfig(enabled = true, minuteOfDay = 17 * 60 + 25))
        val existingOrDefault = mapOf("task" to old)["task"] ?: TaskSavedState.initial(10)
        assertEquals(old, existingOrDefault)
    }

    @Test fun invalidTimeIsNeverDue() {
        assertFalse(DailyTaskPolicy.isDue(enabled.copy(minuteOfDay = -1), emptyList(), now(12)))
        assertFalse(DailyTaskPolicy.isDue(enabled.copy(minuteOfDay = 1440), emptyList(), now(12)))
    }

    @Test fun customIntervalCountsFromCompletionAndPersists() {
        val config = enabled.copy(retryIntervalMinutes = 5, maxRetries = 2)
        val first = run(now(8), TaskOutcome.RETRYABLE_FAILURE).copy(
            finishedAtMillis = now(8, 2).toInstant().toEpochMilli())
        val gson = Gson()
        val saved = gson.fromJson(gson.toJson(TaskSavedState(config, listOf(first))), TaskSavedState::class.java)
        assertEquals(config, saved.config)
        assertEquals(now(8, 7).toInstant().toEpochMilli(),
            DailyTaskPolicy.nextRetryAt(saved.config, saved.runs, now(8, 4)))
        assertFalse(DailyTaskPolicy.isDue(config, listOf(first), now(8, 6)))
        assertTrue(DailyTaskPolicy.isDue(config, listOf(first), now(8, 7)))
        assertFalse(DailyTaskPolicy.isDue(config, listOf(first, run(now(8, 7), TaskOutcome.RETRYABLE_FAILURE),
            run(now(8, 12), TaskOutcome.RETRYABLE_FAILURE)), now(8, 20)))
    }

    @Test fun disabledRetriesAndNonRetryableFailuresNeverSchedule() {
        val failed = listOf(run(now(8), TaskOutcome.RETRYABLE_FAILURE))
        assertNull(DailyTaskPolicy.nextRetryAt(enabled.copy(retryEnabled = false), failed, now(9)))
        assertNull(DailyTaskPolicy.nextRetryAt(enabled.copy(enabled = false), failed, now(9)))
        assertNull(DailyTaskPolicy.nextRetryAt(enabled, listOf(run(now(8), TaskOutcome.FAILURE)), now(9)))
        assertTrue(DailyTaskPolicy.isDue(enabled.copy(retryEnabled = false), emptyList(), now(8)))
    }

    @Test fun manualFailureDoesNotConsumeRetryBudgetOrStartRetryChain() {
        val manual = run(now(8), TaskOutcome.RETRYABLE_FAILURE, false)
        assertNull(DailyTaskPolicy.nextRetryAt(enabled, listOf(manual), now(8)))
        assertTrue(DailyTaskPolicy.isDue(enabled, listOf(manual), now(8)))
        val first = run(now(8), TaskOutcome.RETRYABLE_FAILURE)
        val runs = listOf(first, manual)
        assertEquals(1, DailyTaskPolicy.retryNumber(runs, now(8, 1)))
        assertTrue(DailyTaskPolicy.isDue(enabled, runs, now(8, 1)))
        assertNull(DailyTaskPolicy.nextRetryAt(enabled, runs + run(now(8, 1), TaskOutcome.SUCCESS, false), now(8, 2)))
    }

    @Test fun retryDoesNotCrossMidnightButMayFinishAfterInitialWindow() {
        val previous = run(now(23, 59), TaskOutcome.RETRYABLE_FAILURE)
        assertNull(DailyTaskPolicy.nextRetryAt(enabled, listOf(previous), now(23, 59)))
        assertTrue(DailyTaskPolicy.isDue(enabled, listOf(previous), now(8, day = 25)))
        val window = enabled.copy(catchUp = false, retryIntervalMinutes = 5)
        val last = run(now(8, 59), TaskOutcome.RETRYABLE_FAILURE)
        assertTrue(DailyTaskPolicy.isDue(window, listOf(last), now(9, 4)))
        assertFalse(DailyTaskPolicy.isDue(window, emptyList(), now(9, 4)))
    }

    @Test fun firstScheduledDateFollowsDeviceTimeZoneChanges() {
        val initial = DailyTaskConfig(minuteOfDay = 8 * 60)
        val planned = DailyTaskPolicy.applyConfiguration(initial, initial.copy(enabled = true), now(7))
        val west = ZoneId.of("America/Los_Angeles")
        val east = ZoneId.of("Pacific/Auckland")
        for (deviceZone in listOf(west, east)) {
            val before = now(7, 59).withZoneSameLocal(deviceZone)
            val due = now(8).withZoneSameLocal(deviceZone)
            assertFalse(DailyTaskPolicy.isDue(planned, emptyList(), before))
            assertTrue(DailyTaskPolicy.isDue(planned, emptyList(), due))
        }
        val tomorrow = DailyTaskPolicy.applyConfiguration(initial, initial.copy(enabled = true), now(9))
        assertFalse(DailyTaskPolicy.isDue(tomorrow, emptyList(), now(20).withZoneSameLocal(west)))
        assertTrue(DailyTaskPolicy.isDue(tomorrow, emptyList(), now(8, day = 25).withZoneSameLocal(west)))
    }

    @Test fun oldBeijingScheduleRetainsFirstLocalDateInNewZone() {
        val initial = DailyTaskConfig(minuteOfDay = 8 * 60)
        val planned = DailyTaskPolicy.applyConfiguration(initial, initial.copy(enabled = true), now(9))
            .copy(firstEligibleDate = null)
        val zone = ZoneId.of("Pacific/Auckland")
        assertFalse(DailyTaskPolicy.isDue(planned, emptyList(), now(20).withZoneSameLocal(zone)))
        assertTrue(DailyTaskPolicy.isDue(planned, emptyList(), now(8, day = 25).withZoneSameLocal(zone)))
    }

    @Test fun recordsAreGroupedByCurrentDeviceZoneNotStoredDayLabel() {
        val west = ZoneId.of("America/Los_Angeles")
        val record = run(now(0, 30, day = 25), TaskOutcome.SUCCESS)
        val local = now(9).withZoneSameLocal(west)
        assertEquals(listOf(record), DailyTaskPolicy.todayRuns(listOf(record), local))
        assertFalse(DailyTaskPolicy.isDue(enabled, listOf(record), local))
        assertTrue(DailyTaskPolicy.isDue(enabled, listOf(record), local.plusDays(1)))
    }
}
