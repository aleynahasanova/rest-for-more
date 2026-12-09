package com.example.rest_for_more

import android.app.Activity
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Process
import android.provider.Settings
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMethodCodec
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

internal class ScreenUsageChannel(private val activity: Activity, messenger: BinaryMessenger) {
    private companion object {
        const val USAGE_ACCESS_REQUEST = 1742
    }

    private val appOps = activity.getSystemService(AppOpsManager::class.java)
    private val methods = MethodChannel(
        messenger, "rest_for_more/screen_usage", StandardMethodCodec.INSTANCE,
        messenger.makeBackgroundTaskQueue(),
    )
    private val changes = EventChannel(messenger, "rest_for_more/screen_usage_access_changes")
    private var listener: AppOpsManager.OnOpChangedListener? = null
    private var settingsResult: MethodChannel.Result? = null

    init {
        methods.setMethodCallHandler { call, result ->
            when (call.method) {
                "getUsageSummary" -> readUsage(call.argument<String>("period"), result)
                "getUsageInsights" -> readUsage("insights", result)
                "openUsageAccessSettings" -> activity.runOnUiThread { openSettings(result) }
                else -> result.notImplemented()
            }
        }
        changes.setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, events: EventChannel.EventSink) {
                val watcher = AppOpsManager.OnOpChangedListener { _, _ ->
                    activity.runOnUiThread { events.success(null) }
                }
                appOps.startWatchingMode(
                    AppOpsManager.OPSTR_GET_USAGE_STATS, activity.packageName, watcher,
                )
                listener = watcher
            }

            override fun onCancel(arguments: Any?) = stopWatching()
        })
    }

    fun dispose() {
        settingsResult?.success(null)
        settingsResult = null
        stopWatching()
        methods.setMethodCallHandler(null)
        changes.setStreamHandler(null)
    }

    @Suppress("DEPRECATION")
    private fun openSettings(result: MethodChannel.Result) {
        if (settingsResult != null) {
            result.error("settings_open", "Usage Access settings are already open.", null)
            return
        }
        try {
            settingsResult = result
            activity.startActivityForResult(
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS), USAGE_ACCESS_REQUEST,
            )
        } catch (_: ActivityNotFoundException) {
            settingsResult = null
            result.error("settings_unavailable", "Usage Access settings are unavailable.", null)
        }
    }

    fun onActivityResult(requestCode: Int) {
        if (requestCode != USAGE_ACCESS_REQUEST) return
        val result = settingsResult
        settingsResult = null
        // Settings does not report whether access was granted. Flutter reads it again.
        result?.success(null)
    }

    private fun stopWatching() {
        listener?.let { appOps.stopWatchingMode(it) }
        listener = null
    }

    @Suppress("DEPRECATION")
    private fun readUsage(period: String?, result: MethodChannel.Result) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            result.success(null)
            return
        }
        try {
            val mode = appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), activity.packageName,
            )
            if (mode != AppOpsManager.MODE_ALLOWED) {
                result.error("usage_access", "Usage Access is required.", null)
                return
            }

            val manager = activity.getSystemService(UsageStatsManager::class.java)
            val zone = ZoneId.systemDefault()
            val now = System.currentTimeMillis()
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            if (period == "day" || period == "insights") {
                val midnight = today.atStartOfDay(zone).toInstant().toEpochMilli()
                val yesterday = today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                val events = manager.queryEvents(yesterday, now)
                if (period == "insights") {
                    if (events == null) {
                        result.success(null)
                        return
                    }
                    val hours = LongArray(24)
                    forEachInteractiveSession(events, midnight, now) { start, end ->
                        var cursor = start
                        while (cursor < end) {
                            val local = Instant.ofEpochMilli(cursor).atZone(zone)
                            val next = local.truncatedTo(ChronoUnit.HOURS)
                                .plusHours(1).toInstant().toEpochMilli()
                            val boundary = minOf(end, next)
                            hours[local.hour] += boundary - cursor
                            cursor = boundary
                        }
                    }
                    val packages = activity.packageManager
                    val apps = manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, midnight, now)
                        .orEmpty()
                        .groupBy { it.packageName }
                        .values
                        .mapNotNull { entries -> entries.maxByOrNull { it.firstTimeStamp } }
                        .asSequence()
                        .filter { it.totalTimeInForeground > 0 && it.lastTimeUsed >= midnight }
                        .mapNotNull { stats ->
                            try {
                                @Suppress("DEPRECATION")
                                val app = packages.getApplicationInfo(stats.packageName, 0)
                                mapOf(
                                    "name" to packages.getApplicationLabel(app).toString(),
                                    "total" to stats.totalTimeInForeground,
                                )
                            } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                                null
                            }
                        }
                        .sortedByDescending { it["total"] as Long }
                        .toList()
                    result.success(mapOf(
                        "apps" to apps,
                        "hours" to hours.toList(),
                        "week" to trend(manager, UsageStatsManager.INTERVAL_WEEKLY,
                            today.minusWeeks(4).atStartOfDay(zone).toInstant().toEpochMilli(), now, zone),
                        "month" to trend(manager, UsageStatsManager.INTERVAL_MONTHLY,
                            today.minusMonths(4).atStartOfDay(zone).toInstant().toEpochMilli(), now, zone),
                    ))
                    return
                }
                result.success(events?.let {
                    mapOf("total" to interactiveTime(it, midnight, now), "days" to 1)
                })
                return
            }

            val (interval, lookback) = when (period) {
                "week" -> UsageStatsManager.INTERVAL_WEEKLY to today.minusWeeks(2)
                "month" -> UsageStatsManager.INTERVAL_MONTHLY to today.minusMonths(2)
                "year" -> UsageStatsManager.INTERVAL_YEARLY to today.minusYears(2)
                else -> {
                    result.error("invalid_period", "Unknown screen time period.", null)
                    return
                }
            }
            val start = lookback.atStartOfDay(zone).toInstant().toEpochMilli()
            val stats = manager.queryEventStats(interval, start, now)
                ?.filter { it.eventType == UsageEvents.Event.SCREEN_INTERACTIVE }
                ?.maxByOrNull { it.firstTimeStamp }
            result.success(stats?.let {
                val first = Instant.ofEpochMilli(it.firstTimeStamp).atZone(zone).toLocalDate()
                val last = Instant.ofEpochMilli(it.lastTimeStamp).atZone(zone).toLocalDate()
                mapOf(
                    "total" to it.totalTime,
                    "days" to (ChronoUnit.DAYS.between(first, last) + 1).coerceAtLeast(1),
                    "start" to first.toString(),
                    "end" to last.toString(),
                )
            })
        } catch (_: SecurityException) {
            result.error("usage_access", "Usage Access is required.", null)
        }
    }

    private fun interactiveTime(events: UsageEvents, midnight: Long, now: Long): Long {
        var total = 0L
        forEachInteractiveSession(events, midnight, now) { start, end -> total += end - start }
        return total
    }

    private fun trend(manager: UsageStatsManager, interval: Int, start: Long, now: Long, zone: ZoneId) =
        manager.queryEventStats(interval, start, now).orEmpty()
            .filter { it.eventType == UsageEvents.Event.SCREEN_INTERACTIVE }
            .sortedByDescending { it.firstTimeStamp }
            .take(2)
            .map {
                val first = Instant.ofEpochMilli(it.firstTimeStamp).atZone(zone).toLocalDate()
                val last = Instant.ofEpochMilli(it.lastTimeStamp).atZone(zone).toLocalDate()
                val days = (ChronoUnit.DAYS.between(first, last) + 1).coerceAtLeast(1)
                mapOf("start" to first.toString(), "end" to last.toString(),
                    "total" to it.totalTime, "average" to it.totalTime / days)
            }

    private inline fun forEachInteractiveSession(
        events: UsageEvents, midnight: Long, now: Long, record: (Long, Long) -> Unit,
    ) {
        val event = UsageEvents.Event()
        var activeSince: Long? = null
        var stateKnown = false
        while (events.hasNextEvent() && events.getNextEvent(event)) {
            val time = event.timeStamp.coerceIn(midnight, now)
            when (event.eventType) {
                UsageEvents.Event.SCREEN_INTERACTIVE -> {
                    if (activeSince == null) activeSince = time
                    stateKnown = true
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                UsageEvents.Event.DEVICE_SHUTDOWN,
                UsageEvents.Event.DEVICE_STARTUP -> {
                    if (!stateKnown && event.eventType == UsageEvents.Event.SCREEN_NON_INTERACTIVE) {
                        activeSince = midnight
                    }
                    activeSince?.let { record(it, time) }
                    activeSince = null
                    stateKnown = true
                }
            }
        }
        activeSince?.let { record(it, now) }
    }
}
