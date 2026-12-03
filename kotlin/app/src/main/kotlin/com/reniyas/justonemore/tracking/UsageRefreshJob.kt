package com.reniyas.justonemore

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

internal object UsageRefresh {
    fun run(context: Context) {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val totals = AppUsage(context).summarize(
            listOf(today.minusDays(1), today), zone, now, TrackingSettings(context)
        ) ?: return
        StatsDatabase.get(context).saveUsage(totals, now)
        val dbTotals = StatsDatabase.get(context).totals(today, today)
        CapNotifier.notifyUsageCaps(context, dbTotals, today)
        GroupSync.scheduleBackgroundSync(context)
        GroupSync.scheduleWidgetRefresh(context)
        TrackingWidgets.refresh(context)
    }

    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        val existing = scheduler.getPendingJob(UsageRefreshJob.ID)
        val intervalMs = TimeUnit.MINUTES.toMillis(15)
        if (existing != null && existing.intervalMillis == intervalMs) return
        scheduler.schedule(
            JobInfo.Builder(UsageRefreshJob.ID, ComponentName(context, UsageRefreshJob::class.java))
                .setPersisted(true)
                .setPeriodic(intervalMs)
                .build()
        )
    }
}

class UsageRefreshJob : JobService() {
    private val executor = Executors.newSingleThreadExecutor()
    private var task: Future<*>? = null

    override fun onStartJob(params: JobParameters): Boolean {
        task = executor.submit {
            val retry = try {
                UsageRefresh.run(this)
                false
            } catch (failure: android.database.SQLException) {
                android.util.Log.w("UsageRefreshJob", "Could not update usage totals", failure)
                true
            }
            mainExecutor.execute { if (task?.isCancelled == false) jobFinished(params, retry) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel(true)
        task = null
        return true
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val ID = 101
    }
}
