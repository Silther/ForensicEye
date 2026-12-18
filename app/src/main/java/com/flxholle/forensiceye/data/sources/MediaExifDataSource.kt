package com.flxholle.forensiceye.data.sources

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.flxholle.forensiceye.data.KeyValueDataSource
import com.flxholle.forensiceye.data.PermissionWrapper

/**
 * Reads the embedded EXIF metadata of every image in MediaStore, including GPS.
 *
 * MediaStore's own columns do not expose a photo's embedded location (the
 * latitude/longitude columns are deprecated and always null), and by default
 * the bytes returned by [android.content.ContentResolver.openInputStream] have
 * location redacted. This source reads each file twice to make the difference
 * visible:
 *  - the default (location-redacted) stream, and
 *  - the stream from [MediaStore.setRequireOriginal], which returns the
 *    original bytes WITH location but requires ACCESS_MEDIA_LOCATION.
 *
 * Comparing `exif_default` and `exif_original` per image shows exactly what the
 * ACCESS_MEDIA_LOCATION permission un-redacts, and what each camera app embeds.
 */
class MediaExifDataSource(context: Context) : KeyValueDataSource(context) {

    override fun getFilename(): String = "media_exif.json"

    override fun getContentMap(): Map<String, Any> {
        val images = mutableListOf<Map<String, Any?>>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH,
        )
        val cursor = context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, null, null, null
        ) ?: return mapOf("images" to images)

        cursor.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val pathCol = c.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                val uri = ContentUris.withAppendedId(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id
                )
                images.add(
                    mapOf(
                        "display_name" to c.getString(nameCol),
                        "relative_path" to (if (pathCol >= 0) c.getString(pathCol) else null),
                        "uri" to uri.toString(),
                        // Default read: non-GPS EXIF plus whatever location survives redaction.
                        "exif_default" to readExif(uri, requireOriginal = false),
                        // Original read: location present only with ACCESS_MEDIA_LOCATION.
                        "exif_original" to readExif(uri, requireOriginal = true),
                    )
                )
            }
        }
        return mapOf("images" to images)
    }

    /**
     * Reads the selected EXIF tags (and the decoded lat/long) from [uri]. When
     * [requireOriginal] is set, the read goes through [MediaStore.setRequireOriginal]
     * so a missing ACCESS_MEDIA_LOCATION surfaces as an error rather than silent
     * redaction.
     */
    private fun readExif(uri: Uri, requireOriginal: Boolean): Map<String, Any?> {
        val readUri = try {
            if (requireOriginal && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.setRequireOriginal(uri)
            } else {
                uri
            }
        } catch (e: Exception) {
            return mapOf("error" to "setRequireOriginal: ${e.javaClass.simpleName}: ${e.message}")
        }

        val result = mutableMapOf<String, Any?>()
        try {
            context.contentResolver.openInputStream(readUri)?.use { stream ->
                val exif = ExifInterface(stream)
                for (tag in TAGS) {
                    exif.getAttribute(tag)?.let { result[tag] = it }
                }
                val latLong = exif.latLong
                result["_latLong"] = if (latLong != null) "${latLong[0]},${latLong[1]}" else "none"
            } ?: run { result["error"] = "openInputStream returned null" }
        } catch (e: Exception) {
            result["error"] = "${e.javaClass.simpleName}: ${e.message}"
        }
        return result
    }

    override fun getPermissions(): List<PermissionWrapper> {
        val perms = mutableListOf<PermissionWrapper>()
        perms += if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PermissionWrapper(Manifest.permission.READ_MEDIA_IMAGES)
        } else {
            PermissionWrapper(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        // Partial media access tier (API 34+): optional, so the "Selected photos"
        // grant is surfaced for the OS comparison. Under partial access MediaStore
        // returns only user-selected images, which is the observable difference.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            perms += PermissionWrapper(
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                isOptional = true
            )
        }
        perms += PermissionWrapper(Manifest.permission.ACCESS_MEDIA_LOCATION, isOptional = true)
        return perms
    }

    companion object {
        /** EXIF tags collected per image (location tags included to show redaction). */
        private val TAGS = listOf(
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_SOFTWARE,
            ExifInterface.TAG_IMAGE_WIDTH,
            ExifInterface.TAG_IMAGE_LENGTH,
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_FLASH,
            ExifInterface.TAG_WHITE_BALANCE,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP,
            ExifInterface.TAG_GPS_PROCESSING_METHOD,
        )
    }
}
