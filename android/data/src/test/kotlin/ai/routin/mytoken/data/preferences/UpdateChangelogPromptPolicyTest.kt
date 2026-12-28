package ai.routin.mytoken.data.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateChangelogPromptPolicyTest {

    @Test
    fun freshInstallDetectionUsesTenSecondToleranceAndUnknownTimestamps() {
        assertTrue(UpdateChangelogPromptPolicy.isFreshInstall(0L, 0L))
        assertTrue(UpdateChangelogPromptPolicy.isFreshInstall(0L, 1_700_000_000_000L))
        assertTrue(UpdateChangelogPromptPolicy.isFreshInstall(1_700_000_000_000L, 0L))
        assertTrue(UpdateChangelogPromptPolicy.isFreshInstall(-1L, 1_700_000_000_000L))
        assertTrue(UpdateChangelogPromptPolicy.isFreshInstall(1_700_000_000_000L, 1_700_000_000_000L))
        assertTrue(UpdateChangelogPromptPolicy.isFreshInstall(1_700_000_000_000L, 1_700_000_005_000L))
        assertTrue(UpdateChangelogPromptPolicy.isFreshInstall(1_700_000_000_000L, 1_700_000_010_000L))
        assertFalse(UpdateChangelogPromptPolicy.isFreshInstall(1_700_000_000_000L, 1_700_000_010_001L))
        assertFalse(UpdateChangelogPromptPolicy.isFreshInstall(1_700_000_000_000L, 1_700_000_000_001L + 20_000L))
    }

    @Test
    fun invalidCurrentVersionCodeAlwaysSkipsAndNeverWritesBaseline() {
        assertEquals(
            UpdateChangelogClaimResult.Skip,
            UpdateChangelogPromptPolicy.decide(
                storedVersionCode = null,
                storedVersionName = null,
                currentVersionCode = 0L,
                isFreshInstall = false,
            ),
        )
        assertEquals(
            UpdateChangelogClaimResult.Skip,
            UpdateChangelogPromptPolicy.decide(
                storedVersionCode = 6604L,
                storedVersionName = "6.6.4",
                currentVersionCode = -1L,
                isFreshInstall = false,
            ),
        )
        assertFalse(UpdateChangelogPromptPolicy.shouldWriteBaseline(0L))
        assertFalse(UpdateChangelogPromptPolicy.shouldWriteBaseline(-10L))
        assertTrue(UpdateChangelogPromptPolicy.shouldWriteBaseline(1L))
    }

    @Test
    fun freshInstallWithoutStoredBaselineSkips() {
        assertEquals(
            UpdateChangelogClaimResult.Skip,
            UpdateChangelogPromptPolicy.decide(
                storedVersionCode = null,
                storedVersionName = null,
                currentVersionCode = 6605L,
                isFreshInstall = true,
            ),
        )
    }

    @Test
    fun upgradeToFirstFeatureVersionShowsWithNullPreviousVersion() {
        assertEquals(
            UpdateChangelogClaimResult.Show(previousVersionName = null),
            UpdateChangelogPromptPolicy.decide(
                storedVersionCode = null,
                storedVersionName = null,
                currentVersionCode = 6605L,
                isFreshInstall = false,
            ),
        )
        // 旧值缺失但残留旧版本名时，首次展示仍按未知上一版本处理。
        assertEquals(
            UpdateChangelogClaimResult.Show(previousVersionName = null),
            UpdateChangelogPromptPolicy.decide(
                storedVersionCode = null,
                storedVersionName = "6.6.4",
                currentVersionCode = 6605L,
                isFreshInstall = false,
            ),
        )
    }

    @Test
    fun sameVersionSkips() {
        assertEquals(
            UpdateChangelogClaimResult.Skip,
            UpdateChangelogPromptPolicy.decide(
                storedVersionCode = 6605L,
                storedVersionName = "6.6.5",
                currentVersionCode = 6605L,
                isFreshInstall = true,
            ),
        )
        assertEquals(
            UpdateChangelogClaimResult.Skip,
            UpdateChangelogPromptPolicy.decide(
                storedVersionCode = 6605L,
                storedVersionName = "6.6.5",
                currentVersionCode = 6605L,
                isFreshInstall = false,
            ),
        )
    }

    @Test
    fun newerVersionShowsWithStoredPreviousVersionName() {
        assertEquals(
            UpdateChangelogClaimResult.Show(previousVersionName = "6.6.5"),
            UpdateChangelogPromptPolicy.decide(
                storedVersionCode = 6605L,
                storedVersionName = "6.6.5",
                currentVersionCode = 6606L,
                isFreshInstall = false,
            ),
        )
        // 不管时间戳如何，只要已有基线且版本号严格增大就展示。
        assertEquals(
            UpdateChangelogClaimResult.Show(previousVersionName = "6.6.5"),
            UpdateChangelogPromptPolicy.decide(
                storedVersionCode = 6605L,
                storedVersionName = "6.6.5",
                currentVersionCode = 6606L,
                isFreshInstall = true,
            ),
        )
    }

    @Test
    fun olderVersionDowngradeSkips() {
        assertEquals(
            UpdateChangelogClaimResult.Skip,
            UpdateChangelogPromptPolicy.decide(
                storedVersionCode = 6606L,
                storedVersionName = "6.6.6",
                currentVersionCode = 6605L,
                isFreshInstall = false,
            ),
        )
    }

    @Test
    fun blankStoredVersionNameFallsBackToNullPreviousVersion() {
        assertEquals(
            UpdateChangelogClaimResult.Show(previousVersionName = null),
            UpdateChangelogPromptPolicy.decide(
                storedVersionCode = 6605L,
                storedVersionName = "   ",
                currentVersionCode = 6606L,
                isFreshInstall = false,
            ),
        )
    }
}
