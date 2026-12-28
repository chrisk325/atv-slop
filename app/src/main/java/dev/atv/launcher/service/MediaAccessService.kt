package dev.atv.launcher.service

import android.service.notification.NotificationListenerService

/**
 * Android only reveals the current media session to apps with notification access, so this
 * service exists to hold that permission. It ignores notifications entirely.
 */
class MediaAccessService : NotificationListenerService()
