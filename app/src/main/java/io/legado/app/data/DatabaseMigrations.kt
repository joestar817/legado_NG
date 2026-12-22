package io.legado.app.data

import androidx.room.migration.AutoMigrationSpec
import androidx.room.DeleteColumn
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import io.legado.app.constant.AppConst
import io.legado.app.constant.BookSourceType
import io.legado.app.constant.BookType
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject

object DatabaseMigrations {

    val migrations: Array<Migration> by lazy {
        arrayOf(
            migration_10_11, migration_11_12, migration_12_13, migration_13_14,
            migration_14_15, migration_15_17, migration_17_18, migration_18_19,
            migration_19_20, migration_20_21, migration_21_22, migration_22_23,
            migration_23_24, migration_24_25, migration_25_26, migration_26_27,
            migration_27_28, migration_28_29, migration_29_30, migration_30_31,
            migration_31_32, migration_32_33, migration_33_34, migration_34_35,
            migration_35_36, migration_36_37, migration_37_38, migration_38_39,
            migration_39_40, migration_40_41, migration_41_42, migration_42_43,
            migration_89_90, migration_90_91, migration_91_92, migration_92_93, migration_93_94,
            migration_94_95, migration_95_96, migration_96_97, migration_97_98, migration_98_99,
            migration_99_100, migration_100_101, migration_101_102, migration_102_103,
            migration_103_104, migration_104_105, migration_105_106, migration_106_107,
            migration_107_108, migration_108_109, migration_109_110, migration_110_111,
            migration_111_112, migration_112_113, migration_113_114, migration_119_120,
            migration_122_123, migration_125_126, migration_126_128, migration_127_128,
        )
    }

    private fun createTtsReadingProfiles(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE ttsReadingProfiles (
                workKey TEXT NOT NULL PRIMARY KEY, singleEngine TEXT, singleVoice TEXT,
                narratorEngine TEXT, narratorVoice TEXT, roleEngine TEXT
            )
        """.trimIndent())
    }

    private val migration_127_128 = object : Migration(127, 128) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE ttsReadingProfiles RENAME TO oldTtsReadingProfiles")
            createTtsReadingProfiles(db)
            // 仅保留已由本书确认且来源唯一的引擎。多来源选择不按顺序猜测，预选也不转为默认值。
            db.execSQL("""
                INSERT INTO ttsReadingProfiles
                    (workKey, singleEngine, singleVoice, narratorEngine, narratorVoice, roleEngine)
                SELECT p.workKey,
                       CASE WHEN p.singleRemoved = 0 THEN p.singleEngine END,
                       CASE WHEN p.singleRemoved = 0 THEN p.singleVoice END,
                       CASE WHEN p.narratorRemoved = 0 THEN p.narratorEngine END,
                       CASE WHEN p.narratorRemoved = 0 THEN p.narratorVoice END,
                       CASE WHEN p.workKey != '' AND p.confirmed = 1
                                 AND COUNT(DISTINCT m.engineId) = 1 THEN MIN(m.engineId) END
                FROM oldTtsReadingProfiles p
                LEFT JOIN ttsSelectedPools s ON s.workKey = p.workKey
                LEFT JOIN ttsPoolMembers m ON m.poolId = s.poolId
                GROUP BY p.workKey
            """.trimIndent())
            db.execSQL("DROP TABLE ttsSelectedPools")
            db.execSQL("DROP TABLE ttsPoolMembers")
            db.execSQL("DROP TABLE ttsVoicePools")
            db.execSQL("DROP TABLE oldTtsReadingProfiles")
        }
    }

    private val migration_126_128 = object : Migration(126, 128) {
        override fun migrate(db: SupportSQLiteDatabase) {
            createTtsReadingProfiles(db)
            // 旧版按更新时间选择本书旁白。只迁入明确的手选值，最新记录并列时不代替用户选声。
            db.execSQL("""
                INSERT INTO ttsReadingProfiles (workKey, narratorEngine, narratorVoice)
                SELECT n.workKey, n.engineId, n.voiceId
                FROM bookCharacterTtsBindings n
                WHERE n.targetType = 'narrator' AND n.targetId = 0 AND n.slot = 'all'
                  AND n.bindingMode = 'manual' AND trim(n.workKey) != ''
                  AND trim(n.engineId) != '' AND trim(n.voiceId) != ''
                  AND NOT EXISTS (
                      SELECT 1 FROM bookCharacterTtsBindings other
                      WHERE other.workKey = n.workKey AND other.targetType = n.targetType
                        AND other.targetId = n.targetId AND other.slot = n.slot
                        AND other.engineId != n.engineId AND other.updatedAt >= n.updatedAt
                  )
            """.trimIndent())
            // 同一角色同一阶段的多套历史绑定保留在配音记录中，不替用户决定当前人选。
            db.execSQL("""
                CREATE TABLE newTtsBindings (
                    workKey TEXT NOT NULL DEFAULT '', targetType TEXT NOT NULL DEFAULT 'character',
                    targetId INTEGER NOT NULL DEFAULT 0, engineId TEXT NOT NULL DEFAULT '', voiceId TEXT,
                    bindingMode TEXT NOT NULL DEFAULT 'manual', emotionStyleMapJson TEXT NOT NULL DEFAULT '{}',
                    autoConfidence REAL NOT NULL DEFAULT 1.0, autoEvidenceSignature TEXT NOT NULL DEFAULT '',
                    createdAt INTEGER NOT NULL DEFAULT 0, updatedAt INTEGER NOT NULL DEFAULT 0,
                    slot TEXT NOT NULL DEFAULT 'all', pending INTEGER NOT NULL DEFAULT 0,
                    archived TEXT NOT NULL DEFAULT '',
                    PRIMARY KEY(workKey, targetType, targetId, slot, archived),
                    FOREIGN KEY(workKey) REFERENCES bookCharacterProfiles(workKey) ON DELETE CASCADE
                )
            """.trimIndent())
            db.execSQL("""
                INSERT INTO newTtsBindings
                SELECT workKey, targetType, targetId, engineId, voiceId, bindingMode, emotionStyleMapJson,
                       autoConfidence, autoEvidenceSignature, createdAt, updatedAt, slot, 0,
                       CASE WHEN (a.targetType = 'cast_role' AND a.bindingMode = 'inherit') OR EXISTS (
                           SELECT 1 FROM bookCharacterTtsBindings b
                           WHERE b.workKey = a.workKey AND b.targetType = a.targetType
                             AND b.targetId = a.targetId AND b.slot = a.slot AND b.engineId != a.engineId
                       ) THEN '126:' || engineId ELSE '' END
                FROM bookCharacterTtsBindings a
            """.trimIndent())
            // 旧版的“继承”指默认对白，并非由旁白代读。旧记录可查看，手选冲突也留待读者决定。
            db.execSQL("""
                INSERT INTO newTtsBindings(workKey, targetType, targetId, slot, pending)
                SELECT DISTINCT workKey, targetType, targetId, slot, 1 FROM newTtsBindings
                WHERE targetType = 'cast_role' AND slot = 'all' AND archived != ''
            """.trimIndent())
            db.execSQL("DROP TABLE bookCharacterTtsBindings")
            db.execSQL("ALTER TABLE newTtsBindings RENAME TO bookCharacterTtsBindings")
            db.execSQL("CREATE INDEX index_bookCharacterTtsBindings_workKey ON bookCharacterTtsBindings(workKey)")
        }
    }

    private val migration_125_126 = object : Migration(125, 126) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // 原绑定没有声龄坐标。手选和继承覆盖全书，已有自动声音只作为常规声音。
            db.execSQL("""
                CREATE TABLE newTtsBindings (
                    workKey TEXT NOT NULL DEFAULT '', targetType TEXT NOT NULL DEFAULT 'character',
                    targetId INTEGER NOT NULL DEFAULT 0, engineId TEXT NOT NULL DEFAULT '', voiceId TEXT,
                    bindingMode TEXT NOT NULL DEFAULT 'manual', emotionStyleMapJson TEXT NOT NULL DEFAULT '{}',
                    autoConfidence REAL NOT NULL DEFAULT 1.0, autoEvidenceSignature TEXT NOT NULL DEFAULT '',
                    createdAt INTEGER NOT NULL DEFAULT 0, updatedAt INTEGER NOT NULL DEFAULT 0,
                    slot TEXT NOT NULL DEFAULT 'all',
                    PRIMARY KEY(workKey, targetType, targetId, engineId, slot),
                    FOREIGN KEY(workKey) REFERENCES bookCharacterProfiles(workKey) ON DELETE CASCADE
                )
            """.trimIndent())
            db.execSQL("""
                INSERT INTO newTtsBindings
                SELECT workKey, targetType, targetId, engineId, voiceId, bindingMode, emotionStyleMapJson,
                       autoConfidence, autoEvidenceSignature, createdAt, updatedAt,
                       CASE WHEN targetType = 'cast_role' AND bindingMode = 'auto' THEN 'base' ELSE 'all' END
                FROM bookCharacterTtsBindings
            """.trimIndent())
            db.execSQL("DROP TABLE bookCharacterTtsBindings")
            db.execSQL("ALTER TABLE newTtsBindings RENAME TO bookCharacterTtsBindings")
            db.execSQL("CREATE INDEX index_bookCharacterTtsBindings_workKey ON bookCharacterTtsBindings(workKey)")
            db.execSQL("""
                CREATE TABLE bookTtsVoiceChapters (
                    workKey TEXT NOT NULL, bookUrl TEXT NOT NULL, chapterIndex INTEGER NOT NULL,
                    chapterUrl TEXT NOT NULL, sourceHash TEXT NOT NULL, revision INTEGER NOT NULL, memo TEXT NOT NULL,
                    PRIMARY KEY(bookUrl, chapterIndex),
                    FOREIGN KEY(workKey) REFERENCES bookCharacterProfiles(workKey) ON DELETE CASCADE
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX index_bookTtsVoiceChapters_workKey ON bookTtsVoiceChapters(workKey)")
            db.execSQL("""
                CREATE TABLE bookTtsVoiceEvents (
                    bookUrl TEXT NOT NULL, chapterIndex INTEGER NOT NULL, roleId INTEGER NOT NULL,
                    paragraph INTEGER NOT NULL, startOffset INTEGER NOT NULL, endParagraph INTEGER,
                    endOffset INTEGER, band TEXT NOT NULL,
                    PRIMARY KEY(bookUrl, chapterIndex, roleId, paragraph, startOffset),
                    FOREIGN KEY(bookUrl, chapterIndex) REFERENCES bookTtsVoiceChapters(bookUrl, chapterIndex) ON DELETE CASCADE,
                    FOREIGN KEY(roleId) REFERENCES bookTtsCastRoles(id) ON DELETE CASCADE
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX index_bookTtsVoiceEvents_roleId ON bookTtsVoiceEvents(roleId)")
            db.execSQL("""
                CREATE INDEX index_bookTtsVoiceEvents_bookUrl_roleId_endParagraph_chapterIndex
                ON bookTtsVoiceEvents(bookUrl, roleId, endParagraph, chapterIndex)
            """.trimIndent())
        }
    }

    private val migration_119_120 = object : Migration(119, 120) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `readingTimeTotal` (`id` INTEGER NOT NULL, `readTime` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))")
            // Preserve the displayed historical total once. Old book/day rows are never recalculated.
            db.execSQL("INSERT INTO `readingTimeTotal` (`id`, `readTime`) SELECT 1, COALESCE(SUM(`readTime`), 0) FROM `readRecord`")
        }
    }

    private val migration_122_123 = object : Migration(122, 123) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // Reuse a compatible role's ID without merging two different explicit voice choices.
            db.execSQL(
                """
                CREATE TEMP TABLE castingCardMigration AS
                SELECT card.id AS cardId, card.workKey, card.name, card.enabled, (
                    SELECT role.id FROM bookTtsCastRoles AS role
                    WHERE role.workKey = card.workKey AND (
                        (role.linkedCharacterId = card.id AND (card.enabled = 0 OR role.ignored = 0 OR NOT EXISTS (
                            SELECT 1 FROM bookCharacterTtsBindings AS binding
                            WHERE binding.workKey = card.workKey AND binding.targetType = 'character'
                              AND binding.targetId = card.id
                        ))) OR (role.linkedCharacterId IS NULL AND role.name = card.name AND role.ignored = (card.enabled = 0))
                    ) AND NOT EXISTS (
                        SELECT 1 FROM bookCharacterTtsBindings AS cardVoice
                        JOIN bookCharacterTtsBindings AS roleVoice ON roleVoice.workKey = cardVoice.workKey
                            AND roleVoice.targetType = 'cast_role' AND roleVoice.targetId = role.id
                            AND roleVoice.engineId = cardVoice.engineId
                        WHERE cardVoice.workKey = card.workKey AND cardVoice.targetType = 'character'
                          AND cardVoice.targetId = card.id
                          AND cardVoice.bindingMode IN ('manual', 'inherit')
                          AND roleVoice.bindingMode IN ('manual', 'inherit')
                          AND (cardVoice.voiceId IS NOT roleVoice.voiceId OR cardVoice.bindingMode != roleVoice.bindingMode
                              OR cardVoice.emotionStyleMapJson != roleVoice.emotionStyleMapJson)
                    )
                    ORDER BY role.linkedCharacterId IS NULL, role.id LIMIT 1
                ) AS castId
                FROM bookCharacters AS card
                WHERE card.enabled = 0 OR EXISTS (
                    SELECT 1 FROM bookCharacterTtsBindings AS binding
                    WHERE binding.workKey = card.workKey AND binding.targetType = 'character'
                      AND binding.targetId = card.id
                ) OR EXISTS (
                    SELECT 1 FROM bookTtsCastRoles AS role
                    WHERE role.workKey = card.workKey AND role.linkedCharacterId = card.id
                )
                """.trimIndent()
            )
            db.execSQL("CREATE UNIQUE INDEX castingCardMigration_castId ON castingCardMigration(castId)")
            data class UnmappedCard(val id: Long, val workKey: String, val name: String)
            val unmapped = db.query(
                "SELECT cardId, workKey, name FROM castingCardMigration WHERE castId IS NULL ORDER BY cardId"
            ).use { rows ->
                buildList {
                    while (rows.moveToNext()) add(UnmappedCard(rows.getLong(0), rows.getString(1), rows.getString(2)))
                }
            }
            unmapped.forEach { card ->
                var name = card.name
                var suffix = 2
                while (db.query(
                        """
                        SELECT 1 FROM bookTtsCastRoles WHERE workKey = ? AND name = ?
                        UNION ALL
                        SELECT 1 FROM bookCharacters WHERE workKey = ? AND name = ? AND id != ?
                        LIMIT 1
                        """.trimIndent(),
                        arrayOf<Any>(card.workKey, name, card.workKey, name, card.id)
                    ).use { it.moveToFirst() }
                ) name = "${card.name}（${suffix++}）"
                db.execSQL(
                    """
                    INSERT INTO bookTtsCastRoles (
                        workKey, name, gender, aliasesJson, linkedCharacterId, source,
                        identityState, nameType, identityEvidence, genderEvidence, ignored, createdAt, updatedAt
                    )
                    SELECT workKey, ?, gender, COALESCE(aliasesJson, '[]'), id,
                        'character_pool', 'stable', 'proper_name', 'explicit', 'explicit', enabled = 0, createdAt, updatedAt
                    FROM bookCharacters WHERE id = ?
                    """.trimIndent(),
                    arrayOf<Any>(name, card.id)
                )
                db.execSQL("UPDATE castingCardMigration SET castId = last_insert_rowid() WHERE cardId = ?", arrayOf(card.id))
            }
            // Keep the old IDs and their bindings addressable, but link each card to just one role.
            db.execSQL(
                """
                UPDATE bookTtsCastRoles SET
                    ignored = CASE WHEN EXISTS (
                        SELECT 1 FROM castingCardMigration AS entry WHERE entry.cardId = linkedCharacterId AND entry.enabled = 0
                    ) THEN 1 ELSE ignored END,
                    linkedCharacterId = NULL,
                    source = 'character_pool'
                WHERE EXISTS (
                    SELECT 1 FROM castingCardMigration AS entry
                    WHERE entry.workKey = bookTtsCastRoles.workKey AND entry.cardId = linkedCharacterId AND entry.castId != id
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                UPDATE bookTtsCastRoles SET
                    linkedCharacterId = (SELECT cardId FROM castingCardMigration WHERE castId = bookTtsCastRoles.id),
                    source = 'character_pool',
                    identityState = 'stable',
                    ignored = CASE WHEN EXISTS (
                        SELECT 1 FROM castingCardMigration WHERE castId = bookTtsCastRoles.id AND enabled = 0
                    ) THEN 1 ELSE ignored END
                WHERE id IN (SELECT castId FROM castingCardMigration)
                """.trimIndent()
            )
            val aliasUpdates = db.query(
                """
                SELECT role.id, role.name, role.aliasesJson, card.name, card.aliasesJson
                FROM castingCardMigration AS entry
                JOIN bookCharacters AS card ON card.id = entry.cardId
                JOIN bookTtsCastRoles AS role ON role.id = entry.castId
                """.trimIndent()
            ).use { rows ->
                buildMap {
                    while (rows.moveToNext()) {
                        val roleId = rows.getLong(0)
                        val roleName = rows.getString(1)
                        val aliases = get(roleId) ?: rows.getString(2).let {
                            GSON.fromJsonObject<List<String>>(it).getOrNull().orEmpty()
                        }
                        val cardAliases = rows.getString(4)?.let {
                            GSON.fromJsonObject<List<String>>(it).getOrNull()
                        }.orEmpty()
                        put(roleId, (aliases + rows.getString(3) + cardAliases)
                            .map(String::trim)
                            .filter { it.isNotBlank() && !it.equals(roleName, ignoreCase = true) }
                            .distinctBy { it.lowercase() })
                    }
                }
            }
            aliasUpdates.forEach { (roleId, aliases) ->
                db.execSQL("UPDATE bookTtsCastRoles SET aliasesJson = ? WHERE id = ?", arrayOf(GSON.toJson(aliases), roleId))
            }
            // Compatibility above excludes conflicting explicit choices. Prefer explicit over automatic.
            db.execSQL(
                """
                INSERT OR REPLACE INTO bookCharacterTtsBindings (
                    workKey, targetType, targetId, engineId, voiceId, bindingMode, emotionStyleMapJson,
                    autoConfidence, autoEvidenceSignature, createdAt, updatedAt
                )
                SELECT old.workKey, 'cast_role', entry.castId, old.engineId, old.voiceId, old.bindingMode,
                    old.emotionStyleMapJson, old.autoConfidence, old.autoEvidenceSignature,
                    old.createdAt, old.updatedAt
                FROM bookCharacterTtsBindings AS old
                JOIN castingCardMigration AS entry ON entry.workKey = old.workKey AND entry.cardId = old.targetId
                WHERE old.targetType = 'character' AND entry.castId IS NOT NULL
                  AND (old.bindingMode IN ('manual', 'inherit') OR NOT EXISTS (
                    SELECT 1 FROM bookCharacterTtsBindings AS current
                    WHERE current.workKey = old.workKey AND current.targetType = 'cast_role'
                      AND current.targetId = entry.castId AND current.engineId = old.engineId
                      AND current.bindingMode IN ('manual', 'inherit')
                  ))
                """.trimIndent()
            )
            db.execSQL(
                """
                DELETE FROM bookCharacterTtsBindings WHERE targetType = 'character' AND EXISTS (
                    SELECT 1 FROM castingCardMigration AS entry
                    WHERE entry.workKey = bookCharacterTtsBindings.workKey AND entry.cardId = bookCharacterTtsBindings.targetId
                )
                """.trimIndent()
            )
            db.execSQL("UPDATE bookCharacters SET enabled = 1 WHERE enabled = 0")
            db.execSQL(
                """
                UPDATE bookTtsCastRoles SET linkedCharacterId = NULL, source = 'character_pool'
                WHERE linkedCharacterId IS NOT NULL AND NOT EXISTS (
                    SELECT 1 FROM bookCharacters AS card
                    WHERE card.workKey = bookTtsCastRoles.workKey AND card.id = bookTtsCastRoles.linkedCharacterId
                )
                """.trimIndent()
            )
            db.execSQL("DROP TABLE castingCardMigration")
        }
    }

    private val migration_10_11 = object : Migration(10, 11) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP TABLE txtTocRules")
            db.execSQL(
                """CREATE TABLE txtTocRules(id INTEGER NOT NULL, 
                    name TEXT NOT NULL, rule TEXT NOT NULL, serialNumber INTEGER NOT NULL, 
                    enable INTEGER NOT NULL, PRIMARY KEY (id))"""
            )
        }
    }

    private val migration_11_12 = object : Migration(11, 12) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE rssSources ADD style TEXT ")
        }
    }

    private val migration_12_13 = object : Migration(12, 13) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE rssSources ADD articleStyle INTEGER NOT NULL DEFAULT 0 ")
        }
    }

    private val migration_13_14 = object : Migration(13, 14) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `books_new` (`bookUrl` TEXT NOT NULL, `tocUrl` TEXT NOT NULL, `origin` TEXT NOT NULL,
                    `originName` TEXT NOT NULL, `name` TEXT NOT NULL, `author` TEXT NOT NULL, `kind` TEXT, `customTag` TEXT, `coverUrl` TEXT, 
                    `customCoverUrl` TEXT, `intro` TEXT, `customIntro` TEXT, `charset` TEXT, `type` INTEGER NOT NULL, `group` INTEGER NOT NULL, 
                    `latestChapterTitle` TEXT, `latestChapterTime` INTEGER NOT NULL, `lastCheckTime` INTEGER NOT NULL, `lastCheckCount` INTEGER NOT NULL, 
                    `totalChapterNum` INTEGER NOT NULL, `durChapterTitle` TEXT, `durChapterIndex` INTEGER NOT NULL, `durChapterPos` INTEGER NOT NULL, 
                    `durChapterTime` INTEGER NOT NULL, `wordCount` TEXT, `canUpdate` INTEGER NOT NULL, `order` INTEGER NOT NULL, 
                    `originOrder` INTEGER NOT NULL, `useReplaceRule` INTEGER NOT NULL, `variable` TEXT, PRIMARY KEY(`bookUrl`))"""
            )
            db.execSQL("INSERT INTO books_new select * from books ")
            db.execSQL("DROP TABLE books")
            db.execSQL("ALTER TABLE books_new RENAME TO books")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_books_name_author` ON `books` (`name`, `author`) ")
        }
    }

    private val migration_14_15 = object : Migration(14, 15) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE bookmarks ADD bookAuthor TEXT NOT NULL DEFAULT ''")
        }
    }

    private val migration_15_17 = object : Migration(15, 17) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `readRecord` (`bookName` TEXT NOT NULL, `readTime` INTEGER NOT NULL, PRIMARY KEY(`bookName`))")
        }
    }

    private val migration_17_18 = object : Migration(17, 18) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `httpTTS` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, `url` TEXT NOT NULL, PRIMARY KEY(`id`))")
        }
    }

    private val migration_18_19 = object : Migration(18, 19) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `readRecordNew` (`androidId` TEXT NOT NULL, `bookName` TEXT NOT NULL, `readTime` INTEGER NOT NULL, 
                    PRIMARY KEY(`androidId`, `bookName`))"""
            )
            db.execSQL("INSERT INTO readRecordNew(androidId, bookName, readTime) select '${AppConst.androidId}' as androidId, bookName, readTime from readRecord")
            db.execSQL("DROP TABLE readRecord")
            db.execSQL("ALTER TABLE readRecordNew RENAME TO readRecord")
        }
    }
    private val migration_19_20 = object : Migration(19, 20) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE book_sources ADD bookSourceComment TEXT")
        }
    }

    private val migration_20_21 = object : Migration(20, 21) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE book_groups ADD show INTEGER NOT NULL DEFAULT 1")
        }
    }

    private val migration_21_22 = object : Migration(21, 22) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `books_new` (`bookUrl` TEXT NOT NULL, `tocUrl` TEXT NOT NULL, `origin` TEXT NOT NULL, 
                    `originName` TEXT NOT NULL, `name` TEXT NOT NULL, `author` TEXT NOT NULL, `kind` TEXT, `customTag` TEXT, 
                    `coverUrl` TEXT, `customCoverUrl` TEXT, `intro` TEXT, `customIntro` TEXT, `charset` TEXT, `type` INTEGER NOT NULL, 
                    `group` INTEGER NOT NULL, `latestChapterTitle` TEXT, `latestChapterTime` INTEGER NOT NULL, `lastCheckTime` INTEGER NOT NULL, 
                    `lastCheckCount` INTEGER NOT NULL, `totalChapterNum` INTEGER NOT NULL, `durChapterTitle` TEXT, `durChapterIndex` INTEGER NOT NULL, 
                    `durChapterPos` INTEGER NOT NULL, `durChapterTime` INTEGER NOT NULL, `wordCount` TEXT, `canUpdate` INTEGER NOT NULL, 
                    `order` INTEGER NOT NULL, `originOrder` INTEGER NOT NULL, `variable` TEXT, `readConfig` TEXT, PRIMARY KEY(`bookUrl`))"""
            )
            db.execSQL(
                """INSERT INTO books_new select `bookUrl`, `tocUrl`, `origin`, `originName`, `name`, `author`, `kind`, `customTag`, `coverUrl`, 
                    `customCoverUrl`, `intro`, `customIntro`, `charset`, `type`, `group`, `latestChapterTitle`, `latestChapterTime`, `lastCheckTime`, 
                    `lastCheckCount`, `totalChapterNum`, `durChapterTitle`, `durChapterIndex`, `durChapterPos`, `durChapterTime`, `wordCount`, `canUpdate`, 
                    `order`, `originOrder`, `variable`, null
                    from books"""
            )
            db.execSQL("DROP TABLE books")
            db.execSQL("ALTER TABLE books_new RENAME TO books")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_books_name_author` ON `books` (`name`, `author`) ")
        }
    }

    private val migration_22_23 = object : Migration(22, 23) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE chapters ADD baseUrl TEXT NOT NULL DEFAULT ''")
        }
    }

    private val migration_23_24 = object : Migration(23, 24) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `caches` (`key` TEXT NOT NULL, `value` TEXT, `deadline` INTEGER NOT NULL, PRIMARY KEY(`key`))")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_caches_key` ON `caches` (`key`)")
        }
    }

    private val migration_24_25 = object : Migration(24, 25) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `sourceSubs` 
                    (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, `url` TEXT NOT NULL, `type` INTEGER NOT NULL, `customOrder` INTEGER NOT NULL, 
                    PRIMARY KEY(`id`))"""
            )
        }
    }

    private val migration_25_26 = object : Migration(25, 26) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `ruleSubs` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, `url` TEXT NOT NULL, `type` INTEGER NOT NULL, 
                    `customOrder` INTEGER NOT NULL, `autoUpdate` INTEGER NOT NULL, `update` INTEGER NOT NULL, PRIMARY KEY(`id`))"""
            )
            db.execSQL(" insert into `ruleSubs` select *, 0, 0 from `sourceSubs` ")
            db.execSQL("DROP TABLE `sourceSubs`")
        }
    }

    private val migration_26_27 = object : Migration(26, 27) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(" ALTER TABLE rssSources ADD singleUrl INTEGER NOT NULL DEFAULT 0 ")
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `bookmarks1` (`time` INTEGER NOT NULL, `bookUrl` TEXT NOT NULL, `bookName` TEXT NOT NULL, 
                        `bookAuthor` TEXT NOT NULL, `chapterIndex` INTEGER NOT NULL, `chapterPos` INTEGER NOT NULL, `chapterName` TEXT NOT NULL, 
                        `bookText` TEXT NOT NULL, `content` TEXT NOT NULL, PRIMARY KEY(`time`))"""
            )
            db.execSQL(
                """insert into `bookmarks1` 
                        select `time`, `bookUrl`, `bookName`, `bookAuthor`, `chapterIndex`, `pageIndex`, `chapterName`, '', `content` 
                        from bookmarks"""
            )
            db.execSQL(" DROP TABLE `bookmarks` ")
            db.execSQL(" ALTER TABLE bookmarks1 RENAME TO bookmarks ")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_bookmarks_time` ON `bookmarks` (`time`)")
        }
    }

    private val migration_27_28 = object : Migration(27, 28) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE rssArticles ADD variable TEXT")
            db.execSQL("ALTER TABLE rssStars ADD variable TEXT")
        }
    }

    private val migration_28_29 = object : Migration(28, 29) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE rssSources ADD sourceComment TEXT")
        }
    }

    private val migration_29_30 = object : Migration(29, 30) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE chapters ADD `startFragmentId` TEXT")
            db.execSQL("ALTER TABLE chapters ADD `endFragmentId` TEXT")
            db.execSQL(
                """
                    CREATE TABLE IF NOT EXISTS `epubChapters` 
                    (`bookUrl` TEXT NOT NULL, `href` TEXT NOT NULL, `parentHref` TEXT, 
                    PRIMARY KEY(`bookUrl`, `href`), FOREIGN KEY(`bookUrl`) REFERENCES `books`(`bookUrl`) ON UPDATE NO ACTION ON DELETE CASCADE )
                """
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_epubChapters_bookUrl` ON `epubChapters` (`bookUrl`)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_epubChapters_bookUrl_href` ON `epubChapters` (`bookUrl`, `href`)")
        }
    }

    private val migration_30_31 = object : Migration(30, 31) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE readRecord RENAME TO readRecord1")
            db.execSQL(
                """
                    CREATE TABLE IF NOT EXISTS `readRecord` (`deviceId` TEXT NOT NULL, `bookName` TEXT NOT NULL, `readTime` INTEGER NOT NULL, PRIMARY KEY(`deviceId`, `bookName`))
                """
            )
            db.execSQL("insert into readRecord (deviceId, bookName, readTime) select androidId, bookName, readTime from readRecord1")
        }
    }

    private val migration_31_32 = object : Migration(31, 32) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP TABLE `epubChapters`")
        }
    }

    private val migration_32_33 = object : Migration(32, 33) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE bookmarks RENAME TO bookmarks_old")
            db.execSQL(
                """
                    CREATE TABLE IF NOT EXISTS `bookmarks` (`time` INTEGER NOT NULL,
                    `bookName` TEXT NOT NULL, `bookAuthor` TEXT NOT NULL, `chapterIndex` INTEGER NOT NULL, 
                    `chapterPos` INTEGER NOT NULL, `chapterName` TEXT NOT NULL, `bookText` TEXT NOT NULL, 
                    `content` TEXT NOT NULL, PRIMARY KEY(`time`))
                """
            )
            db.execSQL(
                """
                    CREATE INDEX IF NOT EXISTS `index_bookmarks_bookName_bookAuthor` ON `bookmarks` (`bookName`, `bookAuthor`)
                """
            )
            db.execSQL(
                """
                    insert into bookmarks (time, bookName, bookAuthor, chapterIndex, chapterPos, chapterName, bookText, content)
                    select time, ifNull(b.name, bookName) bookName, ifNull(b.author, bookAuthor) bookAuthor, 
                    chapterIndex, chapterPos, chapterName, bookText, content from bookmarks_old o
                    left join books b on o.bookUrl = b.bookUrl
                """
            )
        }
    }

    private val migration_33_34 = object : Migration(33, 34) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `book_groups` ADD `cover` TEXT")
        }
    }

    private val migration_34_35 = object : Migration(34, 35) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `book_sources` ADD `concurrentRate` TEXT")
        }
    }

    private val migration_35_36 = object : Migration(35, 36) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `book_sources` ADD `loginUi` TEXT")
            db.execSQL("ALTER TABLE `book_sources` ADD`loginCheckJs` TEXT")
        }
    }

    private val migration_36_37 = object : Migration(36, 37) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `rssSources` ADD `loginUrl` TEXT")
            db.execSQL("ALTER TABLE `rssSources` ADD `loginUi` TEXT")
            db.execSQL("ALTER TABLE `rssSources` ADD `loginCheckJs` TEXT")
        }
    }

    private val migration_37_38 = object : Migration(37, 38) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `book_sources` ADD `respondTime` INTEGER NOT NULL DEFAULT 180000")
        }
    }

    private val migration_38_39 = object : Migration(38, 39) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `rssSources` ADD `concurrentRate` TEXT")
        }
    }

    private val migration_39_40 = object : Migration(39, 40) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `chapters` ADD `isVip` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `chapters` ADD `isPay` INTEGER NOT NULL DEFAULT 0")
        }
    }

    private val migration_40_41 = object : Migration(40, 41) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `httpTTS` ADD `loginUrl` TEXT")
            db.execSQL("ALTER TABLE `httpTTS` ADD `loginUi` TEXT")
            db.execSQL("ALTER TABLE `httpTTS` ADD `loginCheckJs` TEXT")
            db.execSQL("ALTER TABLE `httpTTS` ADD `header` TEXT")
            db.execSQL("ALTER TABLE `httpTTS` ADD `concurrentRate` TEXT")
        }
    }

    private val migration_41_42 = object : Migration(41, 42) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE 'httpTTS' ADD `contentType` TEXT")
        }
    }

    private val migration_42_43 = object : Migration(42, 43) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `chapters` ADD `isVolume` INTEGER NOT NULL DEFAULT 0")
        }
    }

    private val migration_89_90 = object : Migration(89, 90) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP VIEW IF EXISTS `book_sources_part`")
            db.execSQL(
                "CREATE VIEW `book_sources_part` AS select bookSourceUrl, bookSourceName, " +
                    "bookSourceGroup, customOrder, enabled, enabledExplore, \n" +
                    "    (loginUrl is not null and trim(loginUrl) <> '') hasLoginUrl, " +
                    "lastUpdateTime, respondTime, weight, \n" +
                    "    (searchUrl is not null and trim(searchUrl) <> '') hasSearchUrl,\n" +
                    "    (exploreUrl is not null and trim(exploreUrl) <> '') hasExploreUrl, " +
                    "eventListener, bookSourceType\n" +
                    "    from book_sources"
            )
        }
    }

    private val migration_90_91 = object : Migration(90, 91) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `bookCharacterProfiles` (
                    `workKey` TEXT NOT NULL,
                    `bookName` TEXT NOT NULL DEFAULT '',
                    `bookAuthor` TEXT NOT NULL DEFAULT '',
                    `latestBookUrl` TEXT,
                    `characterCount` INTEGER NOT NULL DEFAULT 0,
                    `enabled` INTEGER NOT NULL DEFAULT 1,
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`workKey`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `bookCharacters` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `workKey` TEXT NOT NULL DEFAULT '',
                    `name` TEXT NOT NULL DEFAULT '',
                    `gender` TEXT NOT NULL DEFAULT 'unknown',
                    `roleTag` TEXT NOT NULL DEFAULT 'unknown',
                    `identity` TEXT,
                    `aliasesJson` TEXT,
                    `intro` TEXT,
                    `shortIntro` TEXT,
                    `avatarUri` TEXT,
                    `portraitUri` TEXT,
                    `imagePrompt` TEXT,
                    `enabled` INTEGER NOT NULL DEFAULT 1,
                    `sortOrder` INTEGER NOT NULL DEFAULT 0,
                    `source` TEXT NOT NULL DEFAULT 'manual',
                    `confidence` REAL NOT NULL DEFAULT 1,
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    FOREIGN KEY(`workKey`) REFERENCES `bookCharacterProfiles`(`workKey`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookCharacters_workKey` ON `bookCharacters` (`workKey`)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_bookCharacters_workKey_name` ON `bookCharacters` (`workKey`, `name`)")
        }
    }

    private val migration_91_92 = object : Migration(91, 92) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `aiChatConversations` (
                    `id` TEXT NOT NULL,
                    `assistantId` TEXT NOT NULL DEFAULT 'default',
                    `title` TEXT NOT NULL DEFAULT '',
                    `createAt` INTEGER NOT NULL DEFAULT 0,
                    `updateAt` INTEGER NOT NULL DEFAULT 0,
                    `isPinned` INTEGER NOT NULL DEFAULT 0,
                    `customSystemPrompt` TEXT NOT NULL DEFAULT '',
                    `uploadMessages` TEXT NOT NULL DEFAULT '[]',
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `aiChatMessageNodes` (
                    `id` TEXT NOT NULL,
                    `conversationId` TEXT NOT NULL DEFAULT '',
                    `nodeIndex` INTEGER NOT NULL DEFAULT 0,
                    `messages` TEXT NOT NULL DEFAULT '[]',
                    `selectIndex` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`id`),
                    FOREIGN KEY(`conversationId`) REFERENCES `aiChatConversations`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_aiChatMessageNodes_conversationId` ON `aiChatMessageNodes` (`conversationId`)")
        }
    }

    private val migration_92_93 = object : Migration(92, 93) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `aiSkills` (
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `description` TEXT NOT NULL,
                    `content` TEXT NOT NULL,
                    `scope` TEXT NOT NULL DEFAULT 'AGENT',
                    `builtIn` INTEGER NOT NULL DEFAULT 0,
                    `enabled` INTEGER NOT NULL DEFAULT 1,
                    `customOrder` INTEGER NOT NULL DEFAULT 0,
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
        }
    }

    private val migration_93_94 = object : Migration(93, 94) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `aiChatConversations` ADD COLUMN `loadedSkillIds` TEXT NOT NULL DEFAULT '[]'")
            db.execSQL("ALTER TABLE `aiSkills` ADD COLUMN `userModified` INTEGER NOT NULL DEFAULT 0")
        }
    }

    private val migration_94_95 = object : Migration(94, 95) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `agentMemories` (
                    `id` TEXT NOT NULL,
                    `scopeType` TEXT NOT NULL DEFAULT '',
                    `scopeKey` TEXT NOT NULL DEFAULT '',
                    `subject` TEXT NOT NULL DEFAULT '',
                    `domain` TEXT NOT NULL DEFAULT '',
                    `memoryType` TEXT NOT NULL DEFAULT 'checkpoint',
                    `title` TEXT NOT NULL DEFAULT '',
                    `content` TEXT NOT NULL DEFAULT '',
                    `dataJson` TEXT NOT NULL DEFAULT '{}',
                    `tags` TEXT NOT NULL DEFAULT '',
                    `confidence` REAL NOT NULL DEFAULT 1,
                    `source` TEXT NOT NULL DEFAULT 'ai',
                    `status` TEXT NOT NULL DEFAULT 'active',
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_agentMemories_scopeType_scopeKey` ON `agentMemories` (`scopeType`, `scopeKey`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_agentMemories_domain_memoryType_status` ON `agentMemories` (`domain`, `memoryType`, `status`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_agentMemories_updatedAt` ON `agentMemories` (`updatedAt`)")
        }
    }

    private val migration_95_96 = object : Migration(95, 96) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `ttsVoices` (
                    `engineId` TEXT NOT NULL,
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `language` TEXT,
                    `gender` TEXT,
                    `style` TEXT,
                    `tagsJson` TEXT NOT NULL DEFAULT '[]',
                    `sampleText` TEXT,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`engineId`, `id`)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ttsVoices_engineId` ON `ttsVoices` (`engineId`)")
        }
    }

    private val migration_96_97 = object : Migration(96, 97) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `ttsEngineRuntime` (
                    `engineId` TEXT NOT NULL,
                    `speed` INTEGER NOT NULL DEFAULT 50,
                    `volume` INTEGER NOT NULL DEFAULT 50,
                    `pitch` INTEGER NOT NULL DEFAULT 50,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`engineId`)
                )
                """.trimIndent()
            )
        }
    }

    private val migration_97_98 = object : Migration(97, 98) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `ttsVoices` ADD COLUMN `extraJson` TEXT NOT NULL DEFAULT '{}'")
        }
    }

    private val migration_98_99 = object : Migration(98, 99) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `bookCharacterTtsBindings` (
                    `workKey` TEXT NOT NULL DEFAULT '',
                    `targetType` TEXT NOT NULL DEFAULT 'character',
                    `targetId` INTEGER NOT NULL DEFAULT 0,
                    `engineId` TEXT NOT NULL DEFAULT '',
                    `voiceId` TEXT,
                    `styleId` TEXT,
                    `emotionStyleMapJson` TEXT NOT NULL DEFAULT '{}',
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`workKey`, `targetType`, `targetId`),
                    FOREIGN KEY(`workKey`) REFERENCES `bookCharacterProfiles`(`workKey`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookCharacterTtsBindings_workKey` ON `bookCharacterTtsBindings` (`workKey`)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_bookCharacterTtsBindings_workKey_targetType_targetId` ON `bookCharacterTtsBindings` (`workKey`, `targetType`, `targetId`)")
        }
    }

    private val migration_99_100 = object : Migration(99, 100) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `bookCharacterTtsBindings_new` (
                    `workKey` TEXT NOT NULL DEFAULT '',
                    `targetType` TEXT NOT NULL DEFAULT 'character',
                    `targetId` INTEGER NOT NULL DEFAULT 0,
                    `engineId` TEXT NOT NULL DEFAULT '',
                    `voiceId` TEXT,
                    `emotionStyleMapJson` TEXT NOT NULL DEFAULT '{}',
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`workKey`, `targetType`, `targetId`),
                    FOREIGN KEY(`workKey`) REFERENCES `bookCharacterProfiles`(`workKey`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT OR REPLACE INTO `bookCharacterTtsBindings_new` (
                    `workKey`, `targetType`, `targetId`, `engineId`, `voiceId`,
                    `emotionStyleMapJson`, `createdAt`, `updatedAt`
                )
                SELECT
                    `workKey`, `targetType`, `targetId`, `engineId`, `voiceId`,
                    `emotionStyleMapJson`, `createdAt`, `updatedAt`
                FROM `bookCharacterTtsBindings`
                """.trimIndent()
            )
            db.execSQL("DROP TABLE `bookCharacterTtsBindings`")
            db.execSQL("ALTER TABLE `bookCharacterTtsBindings_new` RENAME TO `bookCharacterTtsBindings`")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookCharacterTtsBindings_workKey` ON `bookCharacterTtsBindings` (`workKey`)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_bookCharacterTtsBindings_workKey_targetType_targetId` ON `bookCharacterTtsBindings` (`workKey`, `targetType`, `targetId`)")
        }
    }

    private val migration_100_101 = object : Migration(100, 101) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE aiChatConversations " +
                    "ADD COLUMN enabledMcpCapabilityIds TEXT NOT NULL DEFAULT '[]'"
            )
        }
    }

    private val migration_101_102 = object : Migration(101, 102) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `agentToolResultArtifacts` (
                    `receiptId` TEXT NOT NULL DEFAULT '',
                    `conversationId` TEXT NOT NULL DEFAULT '',
                    `turnId` TEXT NOT NULL DEFAULT '',
                    `toolCallId` TEXT NOT NULL DEFAULT '',
                    `toolName` TEXT NOT NULL DEFAULT '',
                    `skillRevision` TEXT NOT NULL DEFAULT '',
                    `contentHash` TEXT NOT NULL DEFAULT '',
                    `argumentsHash` TEXT NOT NULL DEFAULT '',
                    `resultHash` TEXT NOT NULL DEFAULT '',
                    `payload` TEXT NOT NULL DEFAULT '',
                    `success` INTEGER NOT NULL DEFAULT 0,
                    `complete` INTEGER NOT NULL DEFAULT 0,
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`receiptId`)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_agentToolResultArtifacts_conversationId_turnId_toolCallId` ON `agentToolResultArtifacts` (`conversationId`, `turnId`, `toolCallId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_agentToolResultArtifacts_turnId` ON `agentToolResultArtifacts` (`turnId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_agentToolResultArtifacts_createdAt` ON `agentToolResultArtifacts` (`createdAt`)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `agentCheckpoints` (
                    `id` TEXT NOT NULL DEFAULT '',
                    `scopeType` TEXT NOT NULL DEFAULT '',
                    `scopeKey` TEXT NOT NULL DEFAULT '',
                    `checkpointKey` TEXT NOT NULL DEFAULT '',
                    `schemaVersion` INTEGER NOT NULL DEFAULT 1,
                    `revision` INTEGER NOT NULL DEFAULT 0,
                    `itemsJson` TEXT NOT NULL DEFAULT '[]',
                    `skillRevision` TEXT NOT NULL DEFAULT '',
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_agentCheckpoints_scopeType_scopeKey_checkpointKey` ON `agentCheckpoints` (`scopeType`, `scopeKey`, `checkpointKey`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_agentCheckpoints_updatedAt` ON `agentCheckpoints` (`updatedAt`)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `agentCheckpointCommits` (
                    `checkpointId` TEXT NOT NULL DEFAULT '',
                    `idempotencyKey` TEXT NOT NULL DEFAULT '',
                    `requestHash` TEXT NOT NULL DEFAULT '',
                    `revision` INTEGER NOT NULL DEFAULT 0,
                    `itemCount` INTEGER NOT NULL DEFAULT 0,
                    `acknowledgedReceiptIdsJson` TEXT NOT NULL DEFAULT '[]',
                    `skillRevision` TEXT NOT NULL DEFAULT '',
                    `committedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`checkpointId`, `idempotencyKey`),
                    FOREIGN KEY(`checkpointId`) REFERENCES `agentCheckpoints`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_agentCheckpointCommits_checkpointId` ON `agentCheckpointCommits` (`checkpointId`)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_agentCheckpointCommits_checkpointId_revision` ON `agentCheckpointCommits` (`checkpointId`, `revision`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_agentCheckpointCommits_committedAt` ON `agentCheckpointCommits` (`committedAt`)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `agentCheckpointReceiptLinks` (
                    `checkpointId` TEXT NOT NULL DEFAULT '',
                    `revision` INTEGER NOT NULL DEFAULT 0,
                    `receiptId` TEXT NOT NULL DEFAULT '',
                    `acknowledgedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`checkpointId`, `revision`, `receiptId`),
                    FOREIGN KEY(`checkpointId`) REFERENCES `agentCheckpoints`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                    FOREIGN KEY(`receiptId`) REFERENCES `agentToolResultArtifacts`(`receiptId`) ON UPDATE NO ACTION ON DELETE NO ACTION
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_agentCheckpointReceiptLinks_checkpointId` ON `agentCheckpointReceiptLinks` (`checkpointId`)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_agentCheckpointReceiptLinks_checkpointId_receiptId` ON `agentCheckpointReceiptLinks` (`checkpointId`, `receiptId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_agentCheckpointReceiptLinks_receiptId` ON `agentCheckpointReceiptLinks` (`receiptId`)")
        }
    }

    private val migration_102_103 = object : Migration(102, 103) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `agentToolExecutionIntents` (
                    `receiptId` TEXT NOT NULL DEFAULT '',
                    `conversationId` TEXT NOT NULL DEFAULT '',
                    `turnId` TEXT NOT NULL DEFAULT '',
                    `toolCallId` TEXT NOT NULL DEFAULT '',
                    `toolName` TEXT NOT NULL DEFAULT '',
                    `skillRevision` TEXT NOT NULL DEFAULT '',
                    `contentHash` TEXT NOT NULL DEFAULT '',
                    `argumentsHash` TEXT NOT NULL DEFAULT '',
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`receiptId`)
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_agentToolExecutionIntents_conversationId_turnId_toolName_argumentsHash` " +
                    "ON `agentToolExecutionIntents` (`conversationId`, `turnId`, `toolName`, `argumentsHash`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_agentToolExecutionIntents_createdAt` " +
                    "ON `agentToolExecutionIntents` (`createdAt`)"
            )
        }
    }

    private val migration_103_104 = object : Migration(103, 104) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `aiChatConversations` " +
                    "ADD COLUMN `agentModeRevision` TEXT NOT NULL DEFAULT ''"
            )
        }
    }

    private val migration_104_105 = object : Migration(104, 105) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `agentToolReceiptAcknowledgements` (
                    `receiptId` TEXT NOT NULL DEFAULT '',
                    `consumerType` TEXT NOT NULL DEFAULT '',
                    `consumerKey` TEXT NOT NULL DEFAULT '',
                    `conversationId` TEXT NOT NULL DEFAULT '',
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`receiptId`, `consumerType`, `consumerKey`),
                    FOREIGN KEY(`receiptId`) REFERENCES `agentToolResultArtifacts`(`receiptId`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_agentToolReceiptAcknowledgements_receiptId` " +
                    "ON `agentToolReceiptAcknowledgements` (`receiptId`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_agentToolReceiptAcknowledgements_conversationId` " +
                    "ON `agentToolReceiptAcknowledgements` (`conversationId`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_agentToolReceiptAcknowledgements_consumerType_consumerKey` " +
                    "ON `agentToolReceiptAcknowledgements` (`consumerType`, `consumerKey`)"
            )
        }
    }

    private val migration_105_106 = object : Migration(105, 106) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP TABLE IF EXISTS `agentCheckpointReceiptLinks`")
            db.execSQL("DROP TABLE IF EXISTS `agentCheckpointCommits`")
            db.execSQL("DROP TABLE IF EXISTS `agentCheckpoints`")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `agentMemories_new` (
                    `id` TEXT NOT NULL,
                    `scopeType` TEXT NOT NULL DEFAULT '',
                    `scopeKey` TEXT NOT NULL DEFAULT '',
                    `subject` TEXT NOT NULL DEFAULT '',
                    `domain` TEXT NOT NULL DEFAULT '',
                    `memoryType` TEXT NOT NULL DEFAULT 'note',
                    `title` TEXT NOT NULL DEFAULT '',
                    `content` TEXT NOT NULL DEFAULT '',
                    `dataJson` TEXT NOT NULL DEFAULT '{}',
                    `tags` TEXT NOT NULL DEFAULT '',
                    `confidence` REAL NOT NULL DEFAULT 1,
                    `source` TEXT NOT NULL DEFAULT 'ai',
                    `status` TEXT NOT NULL DEFAULT 'active',
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO `agentMemories_new` (
                    `id`, `scopeType`, `scopeKey`, `subject`, `domain`, `memoryType`,
                    `title`, `content`, `dataJson`, `tags`, `confidence`, `source`,
                    `status`, `createdAt`, `updatedAt`
                )
                SELECT
                    `id`, `scopeType`, `scopeKey`, `subject`, `domain`,
                    CASE WHEN `memoryType` = 'checkpoint' THEN 'note' ELSE `memoryType` END,
                    `title`, `content`, `dataJson`, `tags`, `confidence`, `source`,
                    `status`, `createdAt`, `updatedAt`
                FROM `agentMemories`
                """.trimIndent()
            )
            db.execSQL("DROP TABLE `agentMemories`")
            db.execSQL("ALTER TABLE `agentMemories_new` RENAME TO `agentMemories`")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_agentMemories_scopeType_scopeKey` ON `agentMemories` (`scopeType`, `scopeKey`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_agentMemories_domain_memoryType_status` ON `agentMemories` (`domain`, `memoryType`, `status`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_agentMemories_updatedAt` ON `agentMemories` (`updatedAt`)")
        }
    }

    private val migration_106_107 = object : Migration(106, 107) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `aiChatConversations` " +
                    "ADD COLUMN `modeEntryContext` TEXT NOT NULL DEFAULT ''"
            )
            db.execSQL(
                "ALTER TABLE `aiChatConversations` " +
                    "ADD COLUMN `modeEntryStarted` INTEGER NOT NULL DEFAULT 0"
            )
        }
    }

    private val migration_107_108 = object : Migration(107, 108) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `bookTtsCastRoles` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `workKey` TEXT NOT NULL DEFAULT '',
                    `name` TEXT NOT NULL DEFAULT '',
                    `gender` TEXT NOT NULL DEFAULT 'unknown',
                    `aliasesJson` TEXT NOT NULL DEFAULT '[]',
                    `firstChapterIndex` INTEGER NOT NULL DEFAULT 0,
                    `lastChapterIndex` INTEGER NOT NULL DEFAULT 0,
                    `occurrenceCount` INTEGER NOT NULL DEFAULT 0,
                    `representativeTextsJson` TEXT NOT NULL DEFAULT '[]',
                    `linkedCharacterId` INTEGER,
                    `source` TEXT NOT NULL DEFAULT 'ai_storyboard',
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    FOREIGN KEY(`workKey`) REFERENCES `bookCharacterProfiles`(`workKey`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookTtsCastRoles_workKey` ON `bookTtsCastRoles` (`workKey`)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_bookTtsCastRoles_workKey_name` ON `bookTtsCastRoles` (`workKey`, `name`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookTtsCastRoles_linkedCharacterId` ON `bookTtsCastRoles` (`linkedCharacterId`)")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `bookCharacterTtsBindings_new` (
                    `workKey` TEXT NOT NULL DEFAULT '',
                    `targetType` TEXT NOT NULL DEFAULT 'character',
                    `targetId` INTEGER NOT NULL DEFAULT 0,
                    `engineId` TEXT NOT NULL DEFAULT '',
                    `voiceId` TEXT,
                    `bindingMode` TEXT NOT NULL DEFAULT 'manual',
                    `emotionStyleMapJson` TEXT NOT NULL DEFAULT '{}',
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`workKey`, `targetType`, `targetId`, `engineId`),
                    FOREIGN KEY(`workKey`) REFERENCES `bookCharacterProfiles`(`workKey`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT OR REPLACE INTO `bookCharacterTtsBindings_new` (
                    `workKey`, `targetType`, `targetId`, `engineId`, `voiceId`,
                    `bindingMode`, `emotionStyleMapJson`, `createdAt`, `updatedAt`
                )
                SELECT `workKey`, `targetType`, `targetId`, `engineId`, `voiceId`,
                    'manual', `emotionStyleMapJson`, `createdAt`, `updatedAt`
                FROM `bookCharacterTtsBindings`
                """.trimIndent()
            )
            db.execSQL("DROP TABLE `bookCharacterTtsBindings`")
            db.execSQL("ALTER TABLE `bookCharacterTtsBindings_new` RENAME TO `bookCharacterTtsBindings`")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookCharacterTtsBindings_workKey` ON `bookCharacterTtsBindings` (`workKey`)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_bookCharacterTtsBindings_workKey_targetType_targetId_engineId` ON `bookCharacterTtsBindings` (`workKey`, `targetType`, `targetId`, `engineId`)")
        }
    }

    private val migration_108_109 = object : Migration(108, 109) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `bookTtsCastRoles` " +
                    "ADD COLUMN `ignored` INTEGER NOT NULL DEFAULT 0"
            )
        }
    }

    private val migration_109_110 = object : Migration(109, 110) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `bookTtsCastRoles` " +
                    "ADD COLUMN `identityState` TEXT NOT NULL DEFAULT 'stable'"
            )
            db.execSQL(
                "ALTER TABLE `bookTtsCastRoles` " +
                    "ADD COLUMN `nameType` TEXT NOT NULL DEFAULT 'unknown'"
            )
            db.execSQL(
                "ALTER TABLE `bookTtsCastRoles` " +
                    "ADD COLUMN `identityEvidence` TEXT NOT NULL DEFAULT 'unknown'"
            )
            db.execSQL(
                "ALTER TABLE `bookTtsCastRoles` " +
                    "ADD COLUMN `genderEvidence` TEXT NOT NULL DEFAULT 'unknown'"
            )
            db.execSQL(
                "ALTER TABLE `bookTtsCastRoles` " +
                    "ADD COLUMN `chapterOccurrencesJson` TEXT NOT NULL DEFAULT '{}'"
            )
            db.execSQL(
                "ALTER TABLE `bookTtsCastRoles` " +
                    "ADD COLUMN `identityEvidenceJson` TEXT NOT NULL DEFAULT '[]'"
            )
        }
    }

    private val migration_110_111 = object : Migration(110, 111) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `bookTtsCastRoleContributions` (
                    `workKey` TEXT NOT NULL DEFAULT '',
                    `chapterIndex` INTEGER NOT NULL DEFAULT 0,
                    `roleId` INTEGER NOT NULL DEFAULT 0,
                    `cacheKey` TEXT NOT NULL DEFAULT '',
                    `cacheRevision` INTEGER NOT NULL DEFAULT 0,
                    `namesJson` TEXT NOT NULL DEFAULT '[]',
                    `gender` TEXT NOT NULL DEFAULT 'unknown',
                    `identityState` TEXT NOT NULL DEFAULT 'pending',
                    `nameType` TEXT NOT NULL DEFAULT 'unknown',
                    `identityEvidence` TEXT NOT NULL DEFAULT 'unknown',
                    `genderEvidence` TEXT NOT NULL DEFAULT 'unknown',
                    `occurrenceCount` INTEGER NOT NULL DEFAULT 0,
                    `representativeTextsJson` TEXT NOT NULL DEFAULT '[]',
                    `identityEvidenceJson` TEXT NOT NULL DEFAULT '[]',
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`workKey`, `chapterIndex`, `roleId`),
                    FOREIGN KEY(`workKey`) REFERENCES `bookCharacterProfiles`(`workKey`) ON UPDATE NO ACTION ON DELETE CASCADE,
                    FOREIGN KEY(`roleId`) REFERENCES `bookTtsCastRoles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookTtsCastRoleContributions_workKey_chapterIndex` ON `bookTtsCastRoleContributions` (`workKey`, `chapterIndex`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookTtsCastRoleContributions_roleId` ON `bookTtsCastRoleContributions` (`roleId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookTtsCastRoleContributions_cacheKey` ON `bookTtsCastRoleContributions` (`cacheKey`)")
        }
    }

    private val migration_111_112 = object : Migration(111, 112) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `bookCharacterTtsBindings` " +
                    "ADD COLUMN `autoConfidence` REAL NOT NULL DEFAULT 1.0"
            )
            db.execSQL(
                "ALTER TABLE `bookCharacterTtsBindings` " +
                    "ADD COLUMN `autoEvidenceSignature` TEXT NOT NULL DEFAULT ''"
            )
        }
    }

    private val migration_112_113 = object : Migration(112, 113) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP TABLE IF EXISTS `httpTTS`")
        }
    }

    private val migration_113_114 = object : Migration(113, 114) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `bookmarks` " +
                    "ADD COLUMN `bookmarkType` INTEGER NOT NULL DEFAULT 0"
            )
            db.execSQL(
                "ALTER TABLE `bookmarks` " +
                    "ADD COLUMN `endChapterIndex` INTEGER NOT NULL DEFAULT 0"
            )
            db.execSQL(
                "ALTER TABLE `bookmarks` " +
                    "ADD COLUMN `endChapterPos` INTEGER NOT NULL DEFAULT 0"
            )
            db.execSQL(
                "ALTER TABLE `bookmarks` " +
                    "ADD COLUMN `highlightStyle` INTEGER NOT NULL DEFAULT 0"
            )
            db.execSQL(
                "ALTER TABLE `bookmarks` " +
                    "ADD COLUMN `highlightColor` INTEGER NOT NULL DEFAULT -32885"
            )
        }
    }


    @Suppress("ClassName")
    class Migration_54_55 : AutoMigrationSpec {

        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                update books set type = ${BookType.audio}
                where type = ${BookSourceType.audio}
            """.trimIndent()
            )
            db.execSQL(
                """
                update books set type = ${BookType.image}
                where type = ${BookSourceType.image}
            """.trimIndent()
            )
            db.execSQL(
                """
                update books set type = ${BookType.webFile}
                where type = ${BookSourceType.file}
            """.trimIndent()
            )
            db.execSQL(
                """
                update books set type = ${BookType.text}
                where type = ${BookSourceType.default}
            """.trimIndent()
            )
            db.execSQL(
                """
                update books set type = type | ${BookType.local}
                where origin like '${BookType.localTag}%' or origin like '${BookType.webDavTag}%'
            """.trimIndent()
            )
        }

    }


    @Suppress("ClassName")
    @DeleteColumn(
        tableName = "book_sources",
        columnName = "enabledReview"
    )
    class Migration_64_65 : AutoMigrationSpec

    @Suppress("ClassName")
    class Migration_80_81 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("""
            CREATE TABLE rssArticles_new (
                origin TEXT NOT NULL DEFAULT '',
                sort TEXT NOT NULL DEFAULT '',
                title TEXT NOT NULL DEFAULT '',
                `order` INTEGER NOT NULL DEFAULT 0,
                link TEXT NOT NULL DEFAULT '',
                pubDate TEXT,
                description TEXT,
                content TEXT,
                image TEXT,
                `group` TEXT NOT NULL DEFAULT '默认分组',
                read INTEGER NOT NULL DEFAULT 0,
                variable TEXT,
                PRIMARY KEY (origin, link, sort)
            )
        """.trimIndent())
            db.execSQL("""
            INSERT INTO rssArticles_new (origin, sort, title, `order`, link, pubDate, description, content, image, `group`, read, variable)
            SELECT origin, sort, title, `order`, link, pubDate, description, content, image, `group`, read, variable FROM rssArticles
        """.trimIndent())
            db.execSQL("DROP TABLE rssArticles")
            db.execSQL("ALTER TABLE rssArticles_new RENAME TO rssArticles")
        }
    }

    @Suppress("ClassName")
    @DeleteColumn(
        tableName = "rssArticles",
        columnName = "ratio"
    )
    class Migration_83_84 : AutoMigrationSpec

    @Suppress("ClassName")
    @DeleteColumn(
        tableName = "chapters",
        columnName = "lyric"
    )
    @DeleteColumn(
        tableName = "chapters",
        columnName = "reviewImg"
    )
    class Migration_84_85 : AutoMigrationSpec

    @Suppress("ClassName")
    @DeleteColumn(
        tableName = "book_sources",
        columnName = "enabledReview"
    )
    @DeleteColumn(
        tableName = "rssArticles",
        columnName = "ratio"
    )
    @DeleteColumn(
        tableName = "chapters",
        columnName = "lyric"
    )
    class Migration_115_116 : AutoMigrationSpec

}
