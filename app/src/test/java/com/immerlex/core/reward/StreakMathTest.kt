package com.immerlex.core.reward

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreakMathTest {

    @Test
    fun everyFiveConsecutiveAnswersIsOneFish() {
        assertEquals(0, StreakMath.quizFish(4))
        assertEquals(1, StreakMath.quizFish(5))
        assertEquals(2, StreakMath.quizFish(10))
        assertEquals(8, StreakMath.quizFish(40))
    }

    @Test
    fun milestoneNodesAreSevenThirtyEveryHundredAndThreeSixtyFive() {
        assertTrue(StreakMath.isMilestone(7))
        assertTrue(StreakMath.isMilestone(30))
        assertTrue(StreakMath.isMilestone(100))
        assertTrue(StreakMath.isMilestone(200))
        assertTrue(StreakMath.isMilestone(365))
        assertFalse(StreakMath.isMilestone(8))
        assertFalse(StreakMath.isMilestone(150))
        assertFalse(StreakMath.isMilestone(401))
    }

    @Test
    fun milestoneRewardsFollowTheAgreedTable() {
        assertEquals(3, StreakMath.milestoneFish(7))
        assertEquals(0, StreakMath.milestoneFish(30))
        assertTrue(StreakMath.milestoneGivesCard(30))
        assertEquals(5, StreakMath.milestoneFish(100))
        assertEquals(5, StreakMath.milestoneFish(300))
        assertEquals(10, StreakMath.milestoneFish(365))
    }
}
