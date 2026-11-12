package com.dong.homeworkbuddy.core.sync

import com.dong.homeworkbuddy.core.data.dao.PhotoUploadDao
import com.dong.homeworkbuddy.core.remote.PhotoUploads
import com.dong.homeworkbuddy.core.time.AppClock

/** [PhotoUploads] with the Room table photo_uploads. HomeworkAi and SyncEngine share it. */
class RoomPhotoUploads(private val dao: PhotoUploadDao, private val clock: AppClock) : PhotoUploads {
    override suspend fun isUploaded(photoId: String): Boolean = dao.count(photoId) > 0

    override suspend fun markUploaded(photoId: String) {
        dao.markUploaded(photoId, clock.now())
    }
}
