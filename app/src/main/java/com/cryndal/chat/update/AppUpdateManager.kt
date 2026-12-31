/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.cryndal.chat.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class UpdateReleaseInfo(
    val versionName: String,
    val changelog: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val htmlUrl: String = ""
)

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data class UpToDate(val currentVersion: String) : AppUpdateState
    data class Available(val info: UpdateReleaseInfo) : AppUpdateState
    data class Downloading(
        val info: UpdateReleaseInfo,
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : AppUpdateState
    data class ReadyToInstall(
        val info: UpdateReleaseInfo,
        val apkFile: File,
        val needsInstallPermission: Boolean = false
    ) : AppUpdateState
    data class Error(
        val message: String,
        val info: UpdateReleaseInfo? = null
    ) : AppUpdateState
}

enum class InstallLaunchResult {
    LAUNCHED,
    NEEDS_PERMISSION,
    FAILED
}

class AppUpdateManager(
    private val context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        fun normalizeGitHubRepoOrUrl(raw: String): String {
            val trimmed = raw.trim().removeSuffix("/")
            if (trimmed.isEmpty()) return ""
            if (trimmed.startsWith("https://api.github.com/", ignoreCase = true) ||
                trimmed.endsWith(".json", ignoreCase = true)
            ) {
                return trimmed
            }
            val cleanedRepo = trimmed
                .removePrefix("https://github.com/")
                .removePrefix("http://github.com/")
                .removePrefix("github.com/")
                .trim('/')
            val parts = cleanedRepo.split("/").filter { it.isNotBlank() }
            return if (parts.size >= 2) {
                "https://api.github.com/repos/${parts[0]}/${parts[1]}/releases/latest"
            } else {
                ""
            }
        }

        fun compareVersions(remote: String, current: String): Int {
            val rParts = extractVersionParts(remote)
            val cParts = extractVersionParts(current)
            val maxLen = maxOf(rParts.size, cParts.size)
            for (i in 0 until maxLen) {
                val r = rParts.getOrElse(i) { 0 }
                val c = cParts.getOrElse(i) { 0 }
                if (r != c) return r.compareTo(c)
            }
            return 0
        }

        private fun extractVersionParts(version: String): List<Int> {
            val cleaned = version.trim().removePrefix("v").removePrefix("V")
            return Regex("\\d+")
                .findAll(cleaned)
                .mapNotNull { it.value.toIntOrNull() }
                .toList()
        }
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _updateState = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val updateState: StateFlow<AppUpdateState> = _updateState.asStateFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null

    fun checkForUpdates(rawSource: String, manual: Boolean) {
        val endpoint = normalizeGitHubRepoOrUrl(rawSource)
        if (endpoint.isEmpty()) {
            if (manual) {
                _updateState.value = AppUpdateState.Error(
                    message = "Set a valid GitHub repo (e.g. username/Cryndal-Chat) in App Updates settings."
                )
            }
            return
        }
        if (_updateState.value is AppUpdateState.Downloading) return

        checkJob?.cancel()
        checkJob = scope.launch(Dispatchers.IO) {
            if (manual) {
                _updateState.value = AppUpdateState.Checking
            }
            val parsedResult = runCatching {
                val req = Request.Builder()
                    .url(endpoint)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "CryndalChat/${BuildConfig.VERSION_NAME}")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        if (resp.code == 404) {
                            throw IllegalStateException("No published release found yet on GitHub.")
                        }
                        throw IllegalStateException("Update server returned HTTP ${resp.code}")
                    }
                    val bodyStr = resp.body?.string().orEmpty()
                    parseReleasePayload(bodyStr)
                }
            }

            parsedResult.onSuccess { info ->
                if (compareVersions(info.versionName, BuildConfig.VERSION_NAME) > 0) {
                    if (info.downloadUrl.isBlank()) {
                        if (manual) {
                            _updateState.value = AppUpdateState.Error(
                                message = "New version v${info.versionName} found, but no APK asset is attached yet."
                            )
                        }
                    } else {
                        _updateState.value = AppUpdateState.Available(info)
                    }
                } else {
                    _updateState.value = if (manual) {
                        AppUpdateState.UpToDate(BuildConfig.VERSION_NAME)
                    } else {
                        AppUpdateState.Idle
                    }
                }
            }.onFailure { err ->
                if (manual) {
                    _updateState.value = AppUpdateState.Error(
                        message = err.localizedMessage ?: "Unable to check for updates right now."
                    )
                }
            }
        }
    }

    private fun parseReleasePayload(rawJson: String): UpdateReleaseInfo {
        val json = JSONObject(rawJson)
        // Supports both GitHub Releases API JSON and direct custom JSON manifest
        val tagName = json.optString("tag_name")
            .ifBlank { json.optString("versionName") }
            .ifBlank { json.optString("version") }
            .trim()
            .removePrefix("v")
            .removePrefix("V")
        val rawBody = json.optString("body")
            .ifBlank { json.optString("changelog") }
            .ifBlank { "Bug fixes, stability improvements, and performance upgrades." }
        val cleanChangelog = rawBody.trim()
        val htmlUrl = json.optString("html_url")

        var apkUrl = json.optString("apkUrl").ifBlank { json.optString("downloadUrl") }
        var sizeBytes = json.optLong("sizeBytes", 0L)

        if (apkUrl.isBlank()) {
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = asset.optString("browser_download_url")
                        sizeBytes = asset.optLong("size", 0L)
                        break
                    }
                }
            }
        }

        if (tagName.isBlank()) {
            throw IllegalStateException("Release metadata is missing a version tag.")
        }
        return UpdateReleaseInfo(
            versionName = tagName,
            changelog = cleanChangelog,
            downloadUrl = apkUrl,
            sizeBytes = sizeBytes,
            htmlUrl = htmlUrl
        )
    }

    fun startDownload(info: UpdateReleaseInfo) {
        downloadJob?.cancel()
        downloadJob = scope.launch(Dispatchers.IO) {
            val initialTotal = info.sizeBytes.coerceAtLeast(0L)
            _updateState.value = AppUpdateState.Downloading(
                info = info,
                progress = 0f,
                downloadedBytes = 0L,
                totalBytes = initialTotal
            )
            runCatching {
                val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
                // Clean old cached APKs
                updatesDir.listFiles()?.forEach { old -> old.delete() }

                val safeVersion = info.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val tmpFile = File(updatesDir, "CryndalChat-$safeVersion.apk.tmp")
                val finalFile = File(updatesDir, "CryndalChat-$safeVersion.apk")

                val req = Request.Builder()
                    .url(info.downloadUrl)
                    .header("User-Agent", "CryndalChat/${BuildConfig.VERSION_NAME}")
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Download failed (HTTP ${resp.code})")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty APK response")
                    val total = body.contentLength().takeIf { it > 0L } ?: initialTotal

                    body.byteStream().use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            val buf = ByteArray(16 * 1024)
                            var downloaded = 0L
                            var lastUiUpdateAt = 0L
                            while (true) {
                                val read = input.read(buf)
                                if (read < 0) break
                                output.write(buf, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastUiUpdateAt >= 120L) {
                                    lastUiUpdateAt = now
                                    val progress = if (total > 0L) {
                                        (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 0.99f)
                                    } else 0f
                                    _updateState.value = AppUpdateState.Downloading(
                                        info = info,
                                        progress = progress,
                                        downloadedBytes = downloaded,
                                        totalBytes = total
                                    )
                                }
                            }
                            output.flush()
                        }
                    }
                }
                if (finalFile.exists()) finalFile.delete()
                if (!tmpFile.renameTo(finalFile)) {
                    tmpFile.copyTo(finalFile, overwrite = true)
                    tmpFile.delete()
                }
                finalFile
            }.onSuccess { apkFile ->
                val needsPerm = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    !context.packageManager.canRequestPackageInstalls()
                _updateState.value = AppUpdateState.ReadyToInstall(
                    info = info,
                    apkFile = apkFile,
                    needsInstallPermission = needsPerm
                )
            }.onFailure { err ->
                _updateState.value = AppUpdateState.Error(
                    message = err.localizedMessage ?: "Download failed. Check your connection and retry.",
                    info = info
                )
            }
        }
    }

    fun launchInstaller(apkFile: File): InstallLaunchResult {
        if (!apkFile.exists()) return InstallLaunchResult.FAILED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val current = _updateState.value as? AppUpdateState.ReadyToInstall
            if (current != null) {
                _updateState.value = current.copy(needsInstallPermission = true)
            }
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(settingsIntent) }
            return InstallLaunchResult.NEEDS_PERMISSION
        }

        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            InstallLaunchResult.LAUNCHED
        }.getOrDefault(InstallLaunchResult.FAILED)
    }

    fun refreshInstallPermissionState() {
        val current = _updateState.value as? AppUpdateState.ReadyToInstall ?: return
        val needsPerm = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        if (current.needsInstallPermission != needsPerm) {
            _updateState.value = current.copy(needsInstallPermission = needsPerm)
        }
    }

    fun cancelDownloadOrDismiss() {
        downloadJob?.cancel()
        downloadJob = null
        _updateState.value = AppUpdateState.Idle
    }
}
