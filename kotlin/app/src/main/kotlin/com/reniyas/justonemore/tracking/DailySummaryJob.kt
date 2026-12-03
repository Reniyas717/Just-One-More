package com.reniyas.justonemore

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal object DailySummarySchedule {
    const val ID = 102

    @Synchronized
    fun schedule(context: Context, replace: Boolean = false, afterAttempt: Boolean = false) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (!DailySummary.enabled(context) || !CapNotifier.hasPermission(context)) {
            scheduler.cancel(ID)
            return
        }
        val now = ZonedDateTime.now()
        val existing = scheduler.getPendingJob(ID)
        if (!replace && existing?.extras?.getString("zone") == now.zone.id) return
        val target = DailySummary.nextDelivery(now,
            afterAttempt || DailySummary.sent(context, now.toLocalDate()))
        val extras = PersistableBundle().apply {
            putString("day", target.toLocalDate().toString())
            putString("zone", target.zone.id)
        }
        scheduler.schedule(JobInfo.Builder(ID, ComponentName(context, DailySummaryJob::class.java))
            .setMinimumLatency(Duration.between(now, target).toMillis().coerceAtLeast(0))
            .setOverrideDeadline(Duration.between(now, target).toMillis().coerceAtLeast(0) + 15 * 60_000)
            .setPersisted(true)
            .setExtras(extras)
            .build())
    }
}

class DailySummaryJob : JobService() {
    private val executor = Executors.newSingleThreadExecutor()
    private var task: Future<*>? = null
    private var generation = 0

    override fun onStartJob(params: JobParameters): Boolean {
        val run = ++generation
        task = executor.submit {
            val retry = try {
                val day = LocalDate.parse(params.extras.getString("day"))
                val today = LocalDate.now()
                if (day == today || day == today.minusDays(1)) {
                    // Feed totals remain available when Usage access is disabled.
                    val now = System.currentTimeMillis()
                    val usage = try {
                        AppUsage(this).summarize(listOf(day), java.time.ZoneId.systemDefault(), now, TrackingSettings(this))
                    } catch (_: SecurityException) {
                        // A concurrent Usage access revocation must not suppress stored feed counts.
                        null
                    }
                    usage?.let { StatsDatabase.get(this).saveUsage(it, now) }
                    if (!Thread.currentThread().isInterrupted) DailySummary.deliver(this, day)
                }
                false
            } catch (failure: android.database.SQLException) {
                android.util.Log.w("DailySummaryJob", "Could not read daily activity", failure)
                true
            } catch (failure: SecurityException) {
                android.util.Log.w("DailySummaryJob", "Activity permission changed", failure)
                false
            }
            mainExecutor.execute {
                if (run == generation) {
                    jobFinished(params, retry)
                    if (!retry) DailySummarySchedule.schedule(this, replace = true, afterAttempt = true)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        generation++
        task?.cancel(true)
        task = null
        return true
    }

    override fun onDestroy() {
        generation++
        executor.shutdownNow()
        super.onDestroy()
    }
}

class DailySummaryRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)) {
            DailySummarySchedule.schedule(context, replace = true)
        }
    }
}
