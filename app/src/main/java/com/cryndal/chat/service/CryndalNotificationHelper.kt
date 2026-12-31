/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.cryndal.chat.MainActivity
import com.cryndal.chat.R

object CryndalNotificationHelper {

    const val CHANNEL_SERVICE = "cryndal_background_service"
    const val CHANNEL_MESSAGES = "cryndal_messages_v2"

    const val NOTIF_ID_SERVICE = 1001
    const val EXTRA_OPEN_PEER_ID = "extra_open_peer_id"

    @Volatile
    var activeChatPeerId: String? = null

    private fun pendingIntentFlags(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
    }

    private fun smsSoundUri(context: Context): Uri =
        Uri.parse("android.resource://${context.packageName}/${R.raw.cryndal_sms_tone}")

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val serviceChannel = NotificationChannel(
            CHANNEL_SERVICE,
            "Cryndal Background Connection",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps Cryndal encrypted messaging & offline mesh ready"
            setShowBadge(false)
        }

        val smsAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val messageChannel = NotificationChannel(
            CHANNEL_MESSAGES,
            "Incoming Messages",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Encrypted direct, offline mesh & cross-city messages"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 120, 80, 120)
            setSound(smsSoundUri(context), smsAttrs)
        }

        nm.createNotificationChannel(serviceChannel)
        nm.createNotificationChannel(messageChannel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun buildServiceNotification(context: Context, statusText: String): Notification {
        ensureChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(context, 0, openIntent, pendingIntentFlags())
        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_cryndal_notif)
            .setContentTitle("Cryndal Chat is Active")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    fun showIncomingMessageNotification(
        context: Context,
        peerId: String,
        senderName: String,
        preview: String,
        notificationsEnabled: Boolean = true
    ) {
        if (!notificationsEnabled) return
        if (activeChatPeerId == peerId) return
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_PEER_ID, peerId)
        }
        val pi = PendingIntent.getActivity(
            context,
            peerId.hashCode(),
            openIntent,
            pendingIntentFlags()
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_cryndal_notif)
            .setContentTitle(senderName.ifBlank { "Cryndal Friend" })
            .setContentText(preview)
            .setStyle(NotificationCompat.BigTextStyle().bigText(preview))
            .setSound(smsSoundUri(context))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(peerId.hashCode(), notif)
        }
    }
}
