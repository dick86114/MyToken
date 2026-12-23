package ai.routin.mytoken.feature.credentials

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialEditorUiStateRedactionTest {

    @Test
    fun `toString never exposes secret fields`() {
        val state = CredentialEditorUiState(
            name = "主账号",
            apiKey = "sk-live-secret-api-key",
            accessKeyID = "AKTP-SECRET-ID",
            secretAccessKey = "secret-access-key-value",
        )

        val text = state.toString()

        assertFalse(text.contains("sk-live-secret-api-key"))
        assertFalse(text.contains("AKTP-SECRET-ID"))
        assertFalse(text.contains("secret-access-key-value"))
        assertTrue(text.contains("apiKey=<redacted>"))
        assertTrue(text.contains("accessKeyID=<redacted>"))
        assertTrue(text.contains("secretAccessKey=<redacted>"))
        assertTrue(text.contains("name=主账号"))
        // copy() 仍保留真实值供保存流程使用，只是不进入 toString。
        assertTrue(state.copy().apiKey == "sk-live-secret-api-key")
    }

    @Test
    fun `toString keeps empty secrets as empty`() {
        val text = CredentialEditorUiState(name = "空").toString()
        assertTrue(text.contains("apiKey=, accessKeyID=, secretAccessKey=,"))
    }
}
