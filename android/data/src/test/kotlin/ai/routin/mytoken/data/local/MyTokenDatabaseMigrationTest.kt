package ai.routin.mytoken.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Room 迁移回归：1→2 与 2→3 的 ALTER TABLE 必须保留既有凭证行，并让新增列默认 NULL。
 * 通过 Robolectric 在 JVM 单元测试中运行，CI 的 `./gradlew test` 会真实执行。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MyTokenDatabaseMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        MyTokenDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migrate1To2_preservesCredentialAndDefaultsBalanceThresholdNull() {
        helper.createDatabase(TEST_DB, 1).apply {
            insertV1Credential(
                id = "cred-v1",
                name = "v1-credential",
                isEnabled = 1,
                sortOrder = 3,
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(
            TEST_DB,
            2,
            true,
            MyTokenDatabase.MIGRATION_1_2,
        )
        migrated.query(
            "SELECT id, name, isEnabled, sortOrder, balanceWarningThreshold FROM credentials",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("cred-v1", cursor.getString(0))
            assertEquals("v1-credential", cursor.getString(1))
            assertEquals(1, cursor.getInt(2))
            assertEquals(3, cursor.getInt(3))
            assertTrue("旧凭证的 balanceWarningThreshold 应为 NULL", cursor.isNull(4))
        }
        migrated.close()
    }

    @Test
    fun migrate2To3_preservesCredentialAndDefaultsWorkspaceIdNull() {
        helper.createDatabase(TEST_DB, 2).apply {
            insertV2Credential(
                id = "cred-v2",
                name = "v2-credential",
                balanceWarningThreshold = "10",
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(
            TEST_DB,
            3,
            true,
            MyTokenDatabase.MIGRATION_2_3,
        )
        migrated.query(
            "SELECT id, name, balanceWarningThreshold, workspaceId FROM credentials",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("cred-v2", cursor.getString(0))
            assertEquals("v2-credential", cursor.getString(1))
            assertEquals("10", cursor.getString(2))
            assertTrue("旧凭证的 workspaceId 应为 NULL", cursor.isNull(3))
        }
        migrated.close()
    }

    @Test
    fun migrate1To3_runsBothMigrationsAndPreservesCredential() {
        helper.createDatabase(TEST_DB, 1).apply {
            insertV1Credential(
                id = "cred-v1-to-3",
                name = "v1-to-v3",
                isEnabled = 0,
                sortOrder = 7,
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(
            TEST_DB,
            3,
            true,
            MyTokenDatabase.MIGRATION_1_2,
            MyTokenDatabase.MIGRATION_2_3,
        )
        migrated.query(
            "SELECT id, name, isEnabled, sortOrder, balanceWarningThreshold, workspaceId " +
                "FROM credentials",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("cred-v1-to-3", cursor.getString(0))
            assertEquals("v1-to-v3", cursor.getString(1))
            assertEquals(0, cursor.getInt(2))
            assertEquals(7, cursor.getInt(3))
            assertTrue(cursor.isNull(4))
            assertTrue(cursor.isNull(5))
        }
        migrated.close()
    }

    private fun androidx.sqlite.db.SupportSQLiteDatabase.insertV1Credential(
        id: String,
        name: String,
        isEnabled: Int,
        sortOrder: Int,
    ) {
        execSQL(
            """
            INSERT INTO credentials
                (id, providerId, credentialKind, name, isEnabled, sortOrder,
                 baseURL, userID, region, planType, usageKind, websiteURL)
            VALUES (?, 'routin', 'bearerAPIKey', ?, ?, ?, NULL, NULL, NULL, 'agent', NULL, NULL)
            """.trimIndent(),
            arrayOf(id, name, isEnabled, sortOrder),
        )
    }

    private fun androidx.sqlite.db.SupportSQLiteDatabase.insertV2Credential(
        id: String,
        name: String,
        balanceWarningThreshold: String?,
    ) {
        execSQL(
            """
            INSERT INTO credentials
                (id, providerId, credentialKind, name, isEnabled, sortOrder,
                 baseURL, userID, region, planType, usageKind, websiteURL,
                 balanceWarningThreshold)
            VALUES (?, 'deepseek', 'apiKey', ?, 1, 0, NULL, NULL, NULL, NULL, NULL, NULL, ?)
            """.trimIndent(),
            arrayOf(id, name, balanceWarningThreshold),
        )
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
    }
}
