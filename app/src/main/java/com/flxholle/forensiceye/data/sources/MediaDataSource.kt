package com.flxholle.forensiceye.data.sources

import android.Manifest
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.flxholle.forensiceye.data.ContentProviderDataSource
import com.flxholle.forensiceye.data.PermissionWrapper

/**
 * Data source that enumerates the user's media (images, video, audio) and the
 * generic files table from [MediaStore].
 *
 * This only reports the metadata columns the MediaStore exposes to the app
 * (display name, size, dates, resolution, relative path, mime type, ...). The
 * precise GPS location stored in a photo's EXIF is NOT part of these columns:
 * it is redacted by the platform unless the app both holds
 * [Manifest.permission.ACCESS_MEDIA_LOCATION] and re-reads the file with
 * MediaStore.setRequireOriginal(). That is handled by a dedicated collector,
 * so here ACCESS_MEDIA_LOCATION is only requested (as optional) to make the
 * grant visible for the OS comparison.
 */
class MediaDataSource(context: Context) : ContentProviderDataSource(context) {

    override fun getURIs(): List<Uri> {
        return listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
        )
    }

    override fun getPermissions(): List<PermissionWrapper> {
        val perms = mutableListOf<PermissionWrapper>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms += PermissionWrapper(Manifest.permission.READ_MEDIA_IMAGES)
            perms += PermissionWrapper(Manifest.permission.READ_MEDIA_VIDEO)
            perms += PermissionWrapper(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            perms += PermissionWrapper(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        // Partial media access tier (API 34+): optional, so the "Selected photos"
        // grant is surfaced for the OS comparison without forcing it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            perms += PermissionWrapper(
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                isOptional = true
            )
        }
        perms += PermissionWrapper(Manifest.permission.ACCESS_MEDIA_LOCATION, isOptional = true)
        return perms
    }
}
