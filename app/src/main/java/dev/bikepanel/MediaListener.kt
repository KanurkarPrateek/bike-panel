package dev.bikepanel

import android.service.notification.NotificationListenerService

/**
 * Empty on purpose. Android only lets an app see and control other apps' music sessions
 * (Spotify, YouTube Music, etc.) if the user has enabled it as a notification listener.
 */
class MediaListener : NotificationListenerService()
