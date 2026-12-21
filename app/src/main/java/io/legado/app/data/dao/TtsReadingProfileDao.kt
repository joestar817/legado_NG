package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import io.legado.app.data.entities.TtsReadingProfile

@Dao
interface TtsReadingProfileDao {

    @Query("SELECT * FROM ttsReadingProfiles WHERE workKey = :key")
    fun profile(key: String): TtsReadingProfile?

    @Upsert
    fun save(profile: TtsReadingProfile)
}
