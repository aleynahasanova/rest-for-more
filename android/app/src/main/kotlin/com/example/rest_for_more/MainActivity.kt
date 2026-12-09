package com.example.rest_for_more

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {

    companion object {
        private const val FOCUS_CHANNEL =
            "com.example.rest_for_more/focus_notification"

        private const val BLOCKING_CHANNEL =
            "rest_for_more/app_blocking"

        private const val DEEP_LINK_CHANNEL =
            "rest_for_more/deep_link"

        private const val NOTIFICATION_CHANNEL_ID =
            "focus_timer"

        private const val NOTIFICATION_ID = 1001

        private const val ROUTINE_NOTIFICATION_ID = 1003

        private const val NOTIFICATION_PERMISSION_REQUEST = 1002
    }

    private val pendingTimers =
        mutableMapOf<Boolean, Pair<Long, String>>()

    private var permissionRequestPending = false
    private var screenUsage: ScreenUsageChannel? = null

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        screenUsage?.onActivityResult(requestCode)
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        screenUsage?.dispose()
        screenUsage = null
        super.cleanUpFlutterEngine(flutterEngine)
    }

    private var deepLinkChannel: MethodChannel? = null

    private var pendingDeepLink: String? = null

    override fun configureFlutterEngine(
        flutterEngine: FlutterEngine,
    ) {
        super.configureFlutterEngine(flutterEngine)
        screenUsage = ScreenUsageChannel(this, flutterEngine.dartExecutor.binaryMessenger)

        // ----------------------------------
        // Existing focus/timer notifications
        // ----------------------------------

        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            FOCUS_CHANNEL,
        ).setMethodCallHandler { call, result ->

            when (call.method) {

                "showFocusTimer",
                "showRoutineTimer" -> {

                    val finishingAt =
                        call.argument<Number>(
                            "finishingAtMilliseconds",
                        )?.toLong()

                    if (finishingAt == null) {

                        result.error(
                            "missing_finishing_time",
                            "A finishing timestamp is required.",
                            null,
                        )

                    } else {

                        showFocusTimerWhenAllowed(
                            finishingAt,
                            call.method == "showRoutineTimer",
                            call.argument<String>("title")
                                ?: "Focus Mode",
                        )

                        result.success(null)
                    }
                }

                "hideFocusTimer" -> {

                    pendingTimers.remove(false)

                    notificationManager()
                        .cancel(NOTIFICATION_ID)

                    result.success(null)
                }

                "hideRoutineTimer" -> {

                    pendingTimers.remove(true)

                    notificationManager()
                        .cancel(ROUTINE_NOTIFICATION_ID)

                    result.success(null)
                }

                else -> result.notImplemented()
            }
        }

        // ----------------------------------
        // App blocking / Reading Mode
        // ----------------------------------

        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            BLOCKING_CHANNEL,
        ).setMethodCallHandler { call, result ->

            val preferences =
                getSharedPreferences(
                    AppBlockingService.PREFS_NAME,
                    MODE_PRIVATE,
                )

            when (call.method) {

                "getInstalledApps" -> {
                    result.success(installedLauncherApps())
                }

                // Existing selected app list.
                "setBlockedApps" -> {

                    val apps =
                        call.argument<List<String>>("apps")
                            ?: emptyList()

                    preferences
                        .edit()
                        .putStringSet(
                            "blocked_apps",
                            apps.toSet(),
                        )
                        .apply()

                    result.success(true)
                }

                // Existing app blocking.
                "startBlocking" -> {

                    preferences
                        .edit()
                        .putBoolean(
                            "blocking_enabled",
                            true,
                        )
                        .commit()

                    notifyBlockingChanged()

                    result.success(true)
                }

                "stopBlocking" -> {

                    preferences
                        .edit()
                        .putBoolean(
                            "blocking_enabled",
                            false,
                        )
                        .commit()

                    notifyBlockingChanged()

                    result.success(true)
                }

                "openAccessibilitySettings" -> {

                    startActivity(
                        Intent(
                            Settings.ACTION_ACCESSIBILITY_SETTINGS,
                        ),
                    )

                    result.success(true)
                }

                "isAccessibilityEnabled" -> {

                    result.success(
                        isBlockingServiceEnabled(),
                    )
                }

                // ----------------------------------
                // NEW:
                // Reading notification suppression
                // ----------------------------------

                "setNotificationSuppressionEnabled" -> {

                    val enabled =
                        call.argument<Boolean>("enabled")
                            ?: false

                    preferences
                        .edit()
                        .putBoolean(
                            ReadingNotificationListenerService
                                .PREF_NOTIFICATION_SUPPRESSION_ENABLED,
                            enabled,
                        )
                        .apply()

                    result.success(true)
                }

                "isNotificationAccessEnabled" -> {

                    result.success(
                        isNotificationListenerEnabled(),
                    )
                }

                "openNotificationAccessSettings" -> {

                    startActivity(
                        Intent(
                            Settings
                                .ACTION_NOTIFICATION_LISTENER_SETTINGS,
                        ),
                    )

                    result.success(true)
                }

                // ----------------------------------
                // Existing temporary unblock system
                // ----------------------------------

                "setTemporaryUnblock" -> {

                    val packageName =
                        call.argument<String>(
                            "packageName",
                        )

                    val untilEpochMs =
                        call.argument<Number>(
                            "untilEpochMs",
                        )?.toLong()

                    if (
                        packageName.isNullOrBlank() ||
                        untilEpochMs == null
                    ) {

                        result.error(
                            "invalid_arguments",
                            "packageName and untilEpochMs are required",
                            null,
                        )

                    } else {

                        preferences
                            .edit()
                            .putLong(
                                AppBlockingService
                                    .unblockKey(packageName),
                                untilEpochMs,
                            )
                            .apply()

                        result.success(true)
                    }
                }

                "clearTemporaryUnblock" -> {

                    val packageName =
                        call.argument<String>(
                            "packageName",
                        )

                    if (packageName.isNullOrBlank()) {

                        result.error(
                            "invalid_arguments",
                            "packageName is required",
                            null,
                        )

                    } else {

                        preferences
                            .edit()
                            .remove(
                                AppBlockingService
                                    .unblockKey(packageName),
                            )
                            .apply()

                        result.success(true)
                    }
                }

                else -> result.notImplemented()
            }
        }

        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            DEEP_LINK_CHANNEL,
        ).also { channel ->
            deepLinkChannel = channel
            channel.setMethodCallHandler { call, result ->
                if (call.method == "getInitial") {
                    val initial = pendingDeepLink
                        ?: deepLinkFrom(intent)
                    pendingDeepLink = null
                    result.success(initial)
                } else {
                    result.notImplemented()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val data = deepLinkFrom(intent) ?: return
        val channel = deepLinkChannel
        if (channel == null) {
            pendingDeepLink = data
        } else {
            channel.invokeMethod("opened", data)
        }
    }

    private fun deepLinkFrom(intent: Intent?): String? {
        val data = intent?.dataString ?: return null
        return data.takeIf {
            it.startsWith("restformore:", ignoreCase = true)
        }
    }

    // ----------------------------------
    // Existing app blocking
    // ----------------------------------

    private fun notifyBlockingChanged() {

        sendBroadcast(
            Intent(
                AppBlockingService.ACTION_BLOCKING_CHANGED,
            ).setPackage(packageName),
        )
    }

    private fun isBlockingServiceEnabled(): Boolean {

        val manager =
            getSystemService(
                ACCESSIBILITY_SERVICE,
            ) as AccessibilityManager

        if (!manager.isEnabled) {
            return false
        }

        val enabledServices =
            Settings.Secure.getString(
                contentResolver,
                Settings.Secure
                    .ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false

        val serviceName =
            "${packageName}/${AppBlockingService::class.java.name}"

        val shortName =
            "${packageName}/.${AppBlockingService::class.java.simpleName}"

        return enabledServices
            .split(':')
            .any { enabled ->

                enabled.equals(
                    serviceName,
                    ignoreCase = true,
                ) ||
                    enabled.equals(
                        shortName,
                        ignoreCase = true,
                    )
            }
    }

    // ----------------------------------
    // NEW:
    // Check Notification Access
    // ----------------------------------

    private fun isNotificationListenerEnabled(): Boolean {

        val componentName =
            ComponentName(
                this,
                ReadingNotificationListenerService::class.java,
            )

        if (
            Build.VERSION.SDK_INT >=
            Build.VERSION_CODES.O_MR1
        ) {

            return notificationManager()
                .isNotificationListenerAccessGranted(
                    componentName,
                )
        }

        val enabledListeners =
            Settings.Secure.getString(
                contentResolver,
                "enabled_notification_listeners",
            ) ?: return false

        val fullName =
            componentName.flattenToString()

        val shortName =
            componentName.flattenToShortString()

        return enabledListeners
            .split(':')
            .any { enabled ->

                enabled.equals(
                    fullName,
                    ignoreCase = true,
                ) ||
                    enabled.equals(
                        shortName,
                        ignoreCase = true,
                    )
            }
    }

    // ----------------------------------
    // Existing timer notification
    // ----------------------------------

    private fun showFocusTimerWhenAllowed(
        finishingAt: Long,
        routine: Boolean = false,
        title: String = "Focus Mode",
    ) {

        if (
            Build.VERSION.SDK_INT >=
            Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {

            pendingTimers[routine] =
                Pair(
                    finishingAt,
                    title,
                )

            if (!permissionRequestPending) {

                permissionRequestPending = true

                requestPermissions(
                    arrayOf(
                        Manifest.permission
                            .POST_NOTIFICATIONS,
                    ),
                    NOTIFICATION_PERMISSION_REQUEST,
                )
            }

            return
        }

        showFocusTimer(
            finishingAt,
            routine,
            title,
        )
    }

    private fun showFocusTimer(
        finishingAt: Long,
        routine: Boolean = false,
        title: String = "Focus Mode",
    ) {

        if (
            finishingAt <=
            System.currentTimeMillis()
        ) {
            return
        }

        val remainingMilliseconds =
            (
                finishingAt -
                    System.currentTimeMillis()
                ).coerceAtLeast(1L)

        val channelId =
            if (routine) {
                "routine_timer"
            } else {
                NOTIFICATION_CHANNEL_ID
            }

        createNotificationChannel(routine)

        val openAppIntent =
            Intent(
                this,
                MainActivity::class.java,
            ).apply {

                flags =
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
            }

        val openAppPendingIntent =
            PendingIntent.getActivity(
                this,
                0,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE,
            )

        val builder =
            if (
                Build.VERSION.SDK_INT >=
                Build.VERSION_CODES.O
            ) {

                Notification.Builder(
                    this,
                    channelId,
                )

            } else {

                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }

        builder
            .setSmallIcon(
                android.R.drawable
                    .ic_lock_idle_alarm,
            )
            .setContentTitle(
                if (routine) {
                    "Morning routine"
                } else {
                    title
                },
            )
            .setContentText(

                if (routine) {

                    "Time remaining in your morning routine."

                } else if (
                    title == "Reading Mode"
                ) {

                    "Stay with the page in front of you."

                } else {

                    "Stay with the task in front of you."
                },
            )
            .setContentIntent(
                openAppPendingIntent,
            )
            .setCategory(
                Notification.CATEGORY_STOPWATCH,
            )
            .setWhen(finishingAt)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)

        if (
            Build.VERSION.SDK_INT >=
            Build.VERSION_CODES.N
        ) {

            builder.setChronometerCountDown(
                true,
            )
        }

        if (
            Build.VERSION.SDK_INT >=
            Build.VERSION_CODES.O
        ) {

            builder.setTimeoutAfter(
                remainingMilliseconds,
            )
        }

        if (
            Build.VERSION.SDK_INT >= 36
        ) {

            builder.extras.putBoolean(
                "android.requestPromotedOngoing",
                true,
            )
        }

        notificationManager()
            .notify(
                if (routine) {
                    ROUTINE_NOTIFICATION_ID
                } else {
                    NOTIFICATION_ID
                },
                builder.build(),
            )
    }

    private fun createNotificationChannel(
        routine: Boolean = false,
    ) {

        if (
            Build.VERSION.SDK_INT <
            Build.VERSION_CODES.O
        ) {
            return
        }

        val channel =
            NotificationChannel(
                if (routine) {
                    "routine_timer"
                } else {
                    NOTIFICATION_CHANNEL_ID
                },
                if (routine) {
                    "Routine timer"
                } else {
                    "Focus timer"
                },
                NotificationManager
                    .IMPORTANCE_LOW,
            ).apply {

                description =
                    if (routine) {

                        "Displays the remaining time for an active routine."

                    } else {

                        "Displays the remaining time for an active focus session."
                    }

                setSound(
                    null,
                    null,
                )

                enableVibration(false)
            }

        notificationManager()
            .createNotificationChannel(
                channel,
            )
    }

    private fun notificationManager(): NotificationManager =
        getSystemService(
            NotificationManager::class.java,
        )

    private fun installedLauncherApps(): List<Map<String, Any?>> {
        val launcherIntent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(0),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcherIntent, 0)
        }

        return resolved
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != packageName }
            .sortedBy {
                packageManager.getApplicationLabel(it).toString().lowercase()
            }
            .mapNotNull { info ->
                runCatching {
                    hashMapOf(
                        "packageName" to info.packageName,
                        "name" to packageManager.getApplicationLabel(info).toString(),
                    )
                }.getOrNull()
            }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {

        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults,
        )

        if (
            requestCode !=
            NOTIFICATION_PERMISSION_REQUEST
        ) {
            return
        }

        permissionRequestPending = false

        val timers =
            pendingTimers.toMap()

        pendingTimers.clear()

        if (
            grantResults.firstOrNull() ==
            PackageManager.PERMISSION_GRANTED
        ) {

            timers.forEach {
                (routine, timer) ->

                showFocusTimer(
                    timer.first,
                    routine,
                    timer.second,
                )
            }
        }
    }
}
