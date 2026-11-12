package com.dong.homeworkbuddy.feature.reward

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.sync.outboxKeys
import com.dong.homeworkbuddy.core.sync.profile
import com.dong.homeworkbuddy.core.sync.rewardGrant
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class RoomRewardRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: RoomRewardRepository

    @Before
    fun setUp() = runBlocking {
        db = AppDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
        repo = RoomRewardRepository(db)
        db.profileDao().insertAll(listOf(profile("p1"), profile("p2")))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun noGrants_hidesTheButton() = runBlocking {
        assertEquals(RewardMenuInfo(unused = 0, total = 0, newOnes = emptyList()), repo.menuInfo("p1"))
        assertTrue(repo.grants("p1").isEmpty())
    }

    @Test
    fun menuInfo_countsUnusedAndTotal_andListsTheUnseenOldestFirst() = runBlocking {
        val dao = db.rewardGrantDao()
        dao.insertIfNew(rewardGrant("g-old", earnedAt = 1_000, seenByKid = true))
        dao.insertIfNew(rewardGrant("g-used", earnedAt = 2_000, usedAt = 2_500, seenByKid = true))
        // Two grants of the same push (a 5-day run): the smaller streak comes first in the popup.
        dao.insertIfNew(rewardGrant("g-five", earnedAt = 3_000, streakDays = 5))
        dao.insertIfNew(rewardGrant("g-three", earnedAt = 3_000, streakDays = 3))
        dao.insertIfNew(rewardGrant("other-kid", profileId = "p2"))

        val info = repo.menuInfo("p1")

        assertEquals(3, info.unused)
        assertEquals(4, info.total)
        assertEquals(listOf("g-three", "g-five"), info.newOnes.map { it.id })
    }

    @Test
    fun grants_newestFirst_withTheirValues() = runBlocking {
        val dao = db.rewardGrantDao()
        dao.insertIfNew(rewardGrant("g1", earnedAt = 1_000, usedAt = 1_500))
        dao.insertIfNew(rewardGrant("g2", earnedAt = 2_000))

        val grants = repo.grants("p1")

        assertEquals(listOf("g2", "g1"), grants.map { it.id })
        val used = grants[1]
        assertEquals("🍦", used.emoji)
        assertEquals("Ăn kem", used.title)
        assertEquals(3, used.streakDays)
        assertEquals(Instant.ofEpochMilli(1_500), used.usedAt)
    }

    @Test
    fun markSeen_onlyTheShownGrants_andQueuesNothing() = runBlocking {
        val dao = db.rewardGrantDao()
        dao.insertIfNew(rewardGrant("g1"))
        dao.insertIfNew(rewardGrant("g2", profileId = "p2"))
        // g3 came by a pull while the popup with g1 was open: it was not shown, so it keeps its popup.
        dao.insertIfNew(rewardGrant("g3"))
        val outboxBefore = db.outboxKeys()

        repo.markSeen(listOf("g1"))
        repo.markSeen(emptyList())

        assertEquals(listOf("g3"), repo.menuInfo("p1").newOnes.map { it.id })
        assertEquals(listOf("g2"), repo.menuInfo("p2").newOnes.map { it.id })
        assertEquals(outboxBefore, db.outboxKeys())
    }
}
