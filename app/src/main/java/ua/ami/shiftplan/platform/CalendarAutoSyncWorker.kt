package ua.ami.shiftplan.platform

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ua.ami.shiftplan.R
import ua.ami.shiftplan.ShiftPlanApp
import java.util.concurrent.TimeUnit

/**
 * Debounced WorkManager worker that performs one-way shift sync (App -> Google Calendar).
 * Coalesces rapid edits (such as Fill Mode taps or batch edits) using ExistingWorkPolicy.REPLACE.
 */
class CalendarAutoSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? ShiftPlanApp ?: return Result.failure()
        val container = app.container
        val config = container.extrasStore.getState().calendarAutoSync
        val calendarId = config.calendarId
        if (!config.enabled || calendarId == null) {
            return Result.success()
        }

        return try {
            val entries = container.repository.getAllEntries()
            val shifts = container.repository.getShiftTypes()
            CalendarSyncManager.syncAllShiftsOneWay(
                context = applicationContext,
                calendarId = calendarId,
                entries = entries,
                shifts = shifts,
            )
            container.extrasStore.updateCalendarAutoSync {
                it.copy(
                    lastSyncMillis = System.currentTimeMillis(),
                    lastError = "",
                )
            }
            Result.success()
        } catch (_: CalendarPermissionRevokedException) {
            val msg = applicationContext.getString(R.string.auto_sync_error_permission)
            container.extrasStore.updateCalendarAutoSync { it.copy(lastError = msg) }
            Result.failure()
        } catch (_: CalendarNotFoundException) {
            val msg = applicationContext.getString(R.string.auto_sync_error_calendar_deleted)
            container.extrasStore.updateCalendarAutoSync { it.copy(lastError = msg) }
            Result.failure()
        } catch (t: Throwable) {
            val msg = applicationContext.getString(
                R.string.sync_error,
                t.message ?: t.javaClass.simpleName,
            )
            container.extrasStore.updateCalendarAutoSync { it.copy(lastError = msg) }
            Result.failure()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "shiftplan_calendar_auto_sync"
        private const val DEBOUNCE_SECONDS = 6L

        fun enqueueDebounced(context: Context, immediate: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<CalendarAutoSyncWorker>()
                .apply {
                    if (!immediate) {
                        setInitialDelay(DEBOUNCE_SECONDS, TimeUnit.SECONDS)
                    }
                }
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}
